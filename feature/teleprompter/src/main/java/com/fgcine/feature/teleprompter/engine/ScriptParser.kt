package com.fgcine.feature.teleprompter.engine

enum class TokenKind { WORD, MARK, COMMENT, HEADING }

/** As marcações da seção 17.7. */
enum class Mark(val tag: String, val label: String) {
    PAUSA("PAUSA", "pausa"),
    RESPIRA("RESPIRA", "respira"),
    CORTE("CORTE", "corte"),
    OLHE_AQUI("OLHE AQUI", "olhe aqui"),
    PRODUTO("PRODUTO", "produto"),
}

/** Um pedaço do roteiro como aparece na tela. Palavras ligam-se às palavras faladas por [firstWord]. */
data class Token(
    val text: String,
    val kind: TokenKind,
    val paragraph: Int,
    val section: Int,
    val block: Int,
    val startsParagraph: Boolean,
    val emphasis: Boolean = false,
    val mark: Mark? = null,
    val firstWord: Int = -1,
    val wordCount: Int = 0,
)

/** Uma palavra falada, que é o que o alinhamento enxerga. */
data class ScriptWord(
    val spoken: String,
    val key: String,
    val token: Int,
    val sentence: Int,
    val paragraph: Int,
    val section: Int,
    val block: Int,
    val weight: Double,
    val spelledKey: String? = null,
)

data class Section(val title: String, val token: Int, val firstWord: Int)

class Script(val tokens: List<Token>, val words: List<ScriptWord>, val sections: List<Section>) {
    val size: Int get() = words.size

    /** Palavras que o roteiro usa, para o reconhecedor procurar só entre elas. */
    val vocabulary: Set<String> by lazy { words.map { it.spoken }.toSortedSet() }

    private fun starts(selector: (ScriptWord) -> Int): IntArray {
        val out = ArrayList<Int>()
        words.forEachIndexed { i, w -> if (i == 0 || selector(words[i - 1]) != selector(w)) out += i }
        return out.toIntArray()
    }

    val sentenceStarts: IntArray by lazy { starts { it.sentence } }
    val paragraphStarts: IntArray by lazy { starts { it.paragraph } }
    val blockStarts: IntArray by lazy { starts { it.block } }

    /** Começo da unidade (frase, parágrafo, bloco) em que a palavra está, ou o da anterior se já está no começo. */
    fun previousStart(starts: IntArray, word: Int): Int {
        val current = starts.lastOrNull { it <= word } ?: 0
        return if (word - current >= 2) current else starts.lastOrNull { it < current } ?: 0
    }

    fun nextStart(starts: IntArray, word: Int): Int = starts.firstOrNull { it > word } ?: words.size

    fun tokenOfWord(word: Int): Int = words.getOrNull(word.coerceIn(0, (words.size - 1).coerceAtLeast(0)))?.token ?: 0
}

/** Lê o texto do roteiro com as marcações e prepara tudo que o alinhamento e a tela precisam. */
object ScriptParser {
    private val markers = Regex("""\[(PAUSA|RESPIRA|CORTE|OLHE AQUI|PRODUTO)]""", RegexOption.IGNORE_CASE)
    private val sentenceEnd = Regex("""[.!?…]+["'”’)\]]*$""")
    private val stopwords = setOf(
        "a", "o", "e", "é", "de", "da", "do", "das", "dos", "que", "em", "um", "uma", "uns", "umas", "para", "pra", "com",
        "não", "os", "as", "no", "na", "nos", "nas", "se", "por", "mais", "mas", "ao", "aos", "à", "às", "ou", "eu",
        "ele", "ela", "isso", "isto", "esse", "essa", "este", "esta", "foi", "ser", "ter", "tem", "já", "também",
        "me", "te", "lhe", "vai", "vou", "sua", "seu", "meu", "minha", "nosso", "nossa", "pelo", "pela", "como",
        "quando", "muito", "aqui", "lá", "então", "bem", "só", "num", "numa",
    )

    fun parse(text: String): Script {
        val tokens = ArrayList<Token>()
        val words = ArrayList<ScriptWord>()
        val sections = ArrayList<Section>()
        var paragraph = 0
        var section = 0
        var block = 0
        var sentence = 0
        var startParagraph = true
        var sentencePending = false
        var emphasis = false
        var anyContent = false

        fun newParagraph() {
            if (anyContent) {
                paragraph++
                sentence++
                sentencePending = false
            }
            startParagraph = true
        }

        fun addMark(mark: Mark) {
            tokens += Token("[${mark.tag}]", TokenKind.MARK, paragraph, section, block, startParagraph, mark = mark)
            startParagraph = false
            anyContent = true
            if (mark == Mark.CORTE) {
                block++
                newParagraph()
            }
        }

        fun addWords(segment: String) {
            val raw = ArrayList<Pair<String, Boolean>>()
            for (piece in segment.split(Regex("\\s+")).filter { it.isNotEmpty() }) {
                // "**" liga e desliga a ênfase em qualquer ponto: "**palavra**," fica "palavra," enfatizada.
                val current = StringBuilder()
                var currentEmphasis = emphasis
                piece.split("**").forEachIndexed { index, part ->
                    if (index > 0) emphasis = !emphasis
                    if (part.isEmpty()) return@forEachIndexed
                    if (current.isEmpty()) currentEmphasis = emphasis
                    current.append(part)
                }
                if (current.isNotEmpty()) raw += current.toString() to currentEmphasis
            }
            val spoken = PtNormalizer.spokenTokens(raw.map { it.first })
            raw.forEachIndexed { i, (display, emph) ->
                if (sentencePending) {
                    sentence++
                    sentencePending = false
                }
                val said = spoken[i]
                val tokenIndex = tokens.size
                val first = words.size
                said.words.forEachIndexed { k, word ->
                    val spelled = if (k == 0 && said.words.size == 1) said.spelled else null
                    words += ScriptWord(
                        spoken = word,
                        key = PtPhonetic.key(word),
                        token = tokenIndex,
                        sentence = sentence,
                        paragraph = paragraph,
                        section = section,
                        block = block,
                        weight = if (PtNormalizer.stripAccents(word) in stopwordKeys) STOPWORD_WEIGHT else 1.0,
                        spelledKey = spelled?.let { PtPhonetic.key(it.joinToString("")) },
                    )
                }
                tokens += Token(display, TokenKind.WORD, paragraph, section, block, startParagraph, emph, firstWord = first, wordCount = words.size - first)
                startParagraph = false
                anyContent = true
                if (sentenceEnd.containsMatchIn(display)) sentencePending = true
            }
        }

        for (line in text.replace("\r\n", "\n").split('\n')) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                newParagraph()
                continue
            }
            if (trimmed.startsWith("#")) {
                newParagraph()
                val title = trimmed.trimStart('#').trim()
                if (anyContent || sections.isNotEmpty()) section++
                sections += Section(title, tokens.size, words.size)
                tokens += Token(title, TokenKind.HEADING, paragraph, section, block, true)
                anyContent = true
                newParagraph()
                continue
            }
            val commentAt = commentStart(trimmed)
            val content = if (commentAt >= 0) trimmed.substring(0, commentAt) else trimmed
            var last = 0
            for (match in markers.findAll(content)) {
                addWords(content.substring(last, match.range.first))
                Mark.entries.firstOrNull { it.tag.equals(match.groupValues[1], ignoreCase = true) }?.let { addMark(it) }
                last = match.range.last + 1
            }
            addWords(content.substring(last))
            if (commentAt >= 0) {
                val comment = trimmed.substring(commentAt + 2).trim()
                if (comment.isNotEmpty()) {
                    tokens += Token(comment, TokenKind.COMMENT, paragraph, section, block, startParagraph)
                    startParagraph = false
                }
            }
        }
        return Script(tokens, reweightFrequent(words), sections)
    }

    /** O começo do que vai ser lido, sem títulos, comentários nem marcações: é por ele que se reconhece um roteiro na lista. */
    fun preview(text: String, max: Int = 160): String {
        val out = StringBuilder()
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("#")) continue
            val at = commentStart(trimmed)
            val spoken = markers.replace(if (at >= 0) trimmed.substring(0, at) else trimmed, " ").replace("**", "").replace(Regex("\\s+"), " ").trim()
            if (spoken.isEmpty()) continue
            if (out.isNotEmpty()) out.append(' ')
            out.append(spoken)
            if (out.length >= max) break
        }
        return out.toString().ifEmpty { text.replace(Regex("\\s+"), " ").trim() }.take(max)
    }

    private val stopwordKeys = stopwords.map { PtNormalizer.stripAccents(it) }.toSet()

    /** "//" que começa um comentário: no início ou depois de espaço, e não num endereço como https://. */
    private fun commentStart(line: String): Int {
        var from = 0
        while (true) {
            val at = line.indexOf("//", from)
            if (at < 0) return -1
            if ((at == 0 || line[at - 1].isWhitespace()) && line.getOrNull(at - 1) != ':') return at
            from = at + 2
        }
    }

    /** Palavras que se repetem muito no roteiro ajudam pouco a saber onde se está. */
    private fun reweightFrequent(words: List<ScriptWord>): List<ScriptWord> {
        if (words.size < 50) return words
        val counts = words.groupingBy { it.key }.eachCount()
        val limit = maxOf(4, (words.size * FREQUENT_SHARE).toInt())
        return words.map { word ->
            if ((counts[word.key] ?: 0) > limit && word.weight > FREQUENT_WEIGHT) word.copy(weight = FREQUENT_WEIGHT) else word
        }
    }

    private const val STOPWORD_WEIGHT = 0.35
    private const val FREQUENT_WEIGHT = 0.6
    private const val FREQUENT_SHARE = 0.012
}
