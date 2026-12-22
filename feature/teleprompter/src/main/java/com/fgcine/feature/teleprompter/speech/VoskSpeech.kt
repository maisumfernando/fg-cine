package com.fgcine.feature.teleprompter.speech

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Reconhecimento de fala offline em português (Vosk, seção 17.3). Nada passa pela internet nem pelo
 * Google. O áudio chega em 16 kHz mono e é processado numa thread própria, para nunca segurar a captura.
 */
class VoskSpeech(private val context: Context) {
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var worker: Thread? = null
    private class Block(val samples: ShortArray, val atMs: Long)

    private val queue = ArrayBlockingQueue<Block>(QUEUE_BLOCKS)
    @Volatile private var running = false

    /** Cada começo de escuta tem um número: um trabalhador antigo que demorou a sair nunca disputa o som com o novo. */
    @Volatile private var generation = 0
    private var lastPartial: List<String> = emptyList()

    /** Palavras da fala atual: parciais enquanto a pessoa fala, e a final quando a frase fecha. O instante é o do som que as trouxe. */
    @Volatile var onWords: ((words: List<String>, final: Boolean, soundMs: Long) -> Unit)? = null

    @Volatile var droppedBlocks = 0
        private set

    /** Blocos de som esperando o reconhecedor: se cresce, ele está mais lento que a fala. */
    val pendingBlocks: Int get() = queue.size

    val ready: Boolean get() = model != null

    /**
     * Copia o modelo para o armazenamento do app (só na primeira vez) e carrega. Leva alguns segundos.
     * @return nulo se deu certo, ou o motivo em português.
     */
    suspend fun prepare(): String? = withContext(Dispatchers.IO) {
        if (model != null) return@withContext null
        try {
            model = Shared.acquire { load() }
            null
        } catch (t: Throwable) {
            "O modelo de voz não carregou: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    private fun load(): Model {
        runCatching { LibVosk.setLogLevel(LogLevel.WARNINGS) }
        val folder = File(context.filesDir, MODEL_FOLDER)
        val ready = File(folder, "pronto")
        if (!ready.exists()) {
            folder.deleteRecursively()
            for ((from, to) in LAYOUT) copyAssets("$ASSET_FOLDER/$from", File(folder, to))
            File(folder, "conf/model.conf").writeText(TUNING)
            ready.writeText("vosk-model-small-pt-0.3")
            // A arrumação de versões antigas do app não serve mais e ocupa o mesmo tanto.
            File(context.filesDir, OLD_FOLDER).deleteRecursively()
        }
        return Model(folder.absolutePath)
    }

    /**
     * Um modelo só para o app inteiro (teleprompter e comandos de voz): carregar duas vezes gastaria o
     * dobro de memória e de tempo. Fecha quando o último que usa solta.
     */
    private object Shared {
        private val lock = Any()
        private var model: Model? = null
        private var users = 0

        fun acquire(load: () -> Model): Model = synchronized(lock) {
            val loaded = model ?: load().also { model = it }
            users++
            loaded
        }

        fun release() = synchronized(lock) {
            if (users == 0) return@synchronized
            users--
            if (users == 0) {
                model?.let { runCatching { it.close() } }
                model = null
            }
        }
    }

    private fun copyAssets(path: String, target: File) {
        val assets = context.assets
        val children = assets.list(path).orEmpty()
        if (children.isEmpty()) {
            target.parentFile?.mkdirs()
            assets.open(path).use { input -> target.outputStream().use { input.copyTo(it) } }
            return
        }
        target.mkdirs()
        for (child in children) copyAssets("$path/$child", File(target, child))
    }

    /**
     * Começa a ouvir.
     * @param vocabulary se dado, o reconhecedor procura só estas palavras (as do roteiro) e marca o resto
     * como desconhecido. Deixa a leitura bem mais precisa e faz o improviso aparecer como "[unk]".
     */
    fun start(vocabulary: Collection<String>?) {
        stop()
        val loaded = model ?: return
        val created = if (vocabulary.isNullOrEmpty()) {
            Recognizer(loaded, SAMPLE_RATE)
        } else {
            val grammar = JsonArray(vocabulary.map { JsonPrimitive(it) } + JsonPrimitive("[unk]")).toString()
            runCatching { Recognizer(loaded, SAMPLE_RATE, grammar) }.getOrElse { Recognizer(loaded, SAMPLE_RATE) }
        }
        recognizer = created
        queue.clear()
        lastPartial = emptyList()
        running = true
        val mine = ++generation
        worker = Thread({ loop(created, mine) }, "fg-voz").apply {
            priority = Thread.NORM_PRIORITY + 1
            start()
        }
    }

    /** Chamado na thread de áudio: só copia e enfileira. Se o reconhecedor atrasar, descarta o mais antigo. */
    fun accept(samples: ShortArray, count: Int) {
        if (!running || count <= 0) return
        val copy = Block(samples.copyOf(count), System.currentTimeMillis())
        if (!queue.offer(copy)) {
            queue.poll()
            droppedBlocks++
            queue.offer(copy)
        }
    }

    private fun loop(rec: Recognizer, mine: Int) {
        try {
            listen(rec, mine)
        } finally {
            // Quem fecha o reconhecedor é a própria thread que o usa: nunca é fechado no meio de um uso.
            runCatching { rec.close() }
        }
    }

    private fun listen(rec: Recognizer, mine: Int) {
        while (running && mine == generation) {
            val chunk = queue.poll(POLL_MS, TimeUnit.MILLISECONDS) ?: continue
            val final = runCatching { rec.acceptWaveForm(chunk.samples, chunk.samples.size) }.getOrDefault(false)
            if (final) {
                val words = words(rec.result, "text")
                lastPartial = emptyList()
                if (words.isNotEmpty()) onWords?.invoke(words, true, chunk.atMs)
            } else {
                val words = words(rec.partialResult, "partial")
                if (words != lastPartial) {
                    lastPartial = words
                    if (words.isNotEmpty()) onWords?.invoke(words, false, chunk.atMs)
                }
            }
        }
    }

    private fun words(json: String, key: String): List<String> = runCatching {
        Json.parseToJsonElement(json).jsonObject[key]?.jsonPrimitive?.content.orEmpty()
            .split(' ').filter { it.isNotBlank() }
    }.getOrDefault(emptyList())

    fun stop() {
        running = false
        generation++
        val old = worker
        worker = null
        recognizer = null
        old?.let { runCatching { it.join(JOIN_MS) } }
        queue.clear()
    }

    fun release() {
        val old = worker
        stop()
        // O modelo só fecha depois que o reconhecedor que o usa terminou (e quando ninguém mais o usa).
        if (model != null && (old == null || !old.isAlive)) Shared.release()
        model = null
    }

    companion object {
        const val SAMPLE_RATE = 16_000f
        private const val MODEL_FOLDER = "vosk-pt-0.3-ligeiro"
        private const val OLD_FOLDER = "vosk-pt-0.3"
        private const val ASSET_FOLDER = "vosk-pt"

        /**
         * O modelo vem na arrumação antiga do Vosk, em que nada se ajusta. Nesta, que é a de hoje, ele lê um arquivo de
         * ajustes ([TUNING]).
         */
        private val LAYOUT = listOf(
            "final.mdl" to "am/final.mdl",
            "mfcc.conf" to "conf/mfcc.conf",
            "HCLr.fst" to "graph/HCLr.fst",
            "Gr.fst" to "graph/Gr.fst",
            "disambig_tid.int" to "graph/disambig_tid.int",
            "phones.txt" to "graph/phones.txt",
            "word_boundary.int" to "graph/phones/word_boundary.int",
            "ivector" to "ivector",
        )

        /**
         * Os valores que o Vosk usa por conta própria na arrumação antiga, com uma diferença: `frames-per-chunk`. Em vez de
         * juntar um quarto de segundo de som para pensar, o reconhecedor pensa a cada nove centésimos, e as palavras saem antes.
         */
        private val TUNING = listOf(
            "--max-active=7000", "--beam=13.0", "--lattice-beam=6.0", "--acoustic-scale=1.0", "--frame-subsampling-factor=3",
            "--endpoint.silence-phones=1:2:3:4:5:6:7:8:9:10",
            "--endpoint.rule2.min-trailing-silence=0.5", "--endpoint.rule3.min-trailing-silence=1.0", "--endpoint.rule4.min-trailing-silence=2.0",
            "--frames-per-chunk=9",
        ).joinToString("\n", postfix = "\n")
        private const val QUEUE_BLOCKS = 48
        private const val POLL_MS = 100L
        private const val JOIN_MS = 1_500L
    }
}
