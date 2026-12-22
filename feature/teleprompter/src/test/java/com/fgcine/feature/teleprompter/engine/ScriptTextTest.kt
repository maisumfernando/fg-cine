package com.fgcine.feature.teleprompter.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptTextTest {
    private fun said(text: String) = PtNormalizer.spoken(text).words.joinToString(" ")

    @Test
    fun numbersAreSpokenTheBrazilianWay() {
        assertEquals("dois mil e vinte e seis", said("2026"))
        assertEquals("mil e quinhentos", said("1.500"))
        assertEquals("mil quinhentos e vinte", said("1520"))
        assertEquals("cem", said("100"))
        assertEquals("cento e um", said("101"))
        assertEquals("trezentos e quarenta e cinco mil", said("345000"))
        assertEquals("um milhão e quinhentos mil", said("1500000"))
        assertEquals("quatro vírgula cinco por cento", said("4,5%"))
        assertEquals("primeiro", said("1º"))
        assertEquals("dezesseis horas", said("16h"))
    }

    @Test
    fun moneyIsSpokenWithReais() {
        val spoken = PtNormalizer.spokenTokens(listOf("custa", "R$", "6.499", "hoje")).map { it.words.joinToString(" ") }
        assertEquals(listOf("custa", "", "seis mil quatrocentos e noventa e nove reais", "hoje"), spoken)
        assertEquals("um real e cinquenta centavos", said("R$1,50"))
        assertEquals("cinquenta reais", said("R$50"))
    }

    @Test
    fun abbreviationsAndAcronyms() {
        assertEquals("doutor", said("Dr."))
        assertEquals("senhora", said("Sra."))
        val inss = PtNormalizer.spoken("INSS")
        assertEquals(listOf("inss"), inss.words)
        assertEquals(listOf("i", "ene", "esse", "esse"), inss.spelled)
        assertEquals("mundo", said("mundo,"))
    }

    @Test
    fun soundsAlikeGetTheSameKey() {
        assertEquals(PtPhonetic.key("sessão"), PtPhonetic.key("seção"))
        assertEquals(PtPhonetic.key("sessão"), PtPhonetic.key("cessão"))
        assertEquals(PtPhonetic.key("chave"), PtPhonetic.key("xave"))
        assertEquals(PtPhonetic.key("filho"), PtPhonetic.key("filio"))
        assertEquals(PtPhonetic.key("mal"), PtPhonetic.key("mau"))
        assertTrue(PtPhonetic.similarity(PtPhonetic.key("leite"), PtPhonetic.key("leiti")) == 1.0)
        assertTrue(PtPhonetic.similarity(PtPhonetic.key("casa"), PtPhonetic.key("mesa")) < 0.7)
    }

    @Test
    fun thePreviewShowsOnlyWhatIsRead() {
        assertEquals("Olá pessoal, tudo bem? Hoje eu mostro.", ScriptParser.preview("# Abertura\n\nOlá **pessoal**, tudo bem? [PAUSA]\n// sorrir\nHoje eu mostro. // devagar"))
        // Um roteiro que ainda é só um esqueleto mostra o que há nele.
        assertEquals("# Abertura", ScriptParser.preview("# Abertura\n"))
        assertEquals(20, ScriptParser.preview("palavra ".repeat(40), 20).length)
    }

    @Test
    fun markupBecomesMarksSectionsBlocksAndComments() {
        val script = ScriptParser.parse(
            """
            # Abertura
            Olá **pessoal**, tudo bem? [PAUSA]
            // não ler isto
            Hoje tem novidade.
            [CORTE]
            # Segunda parte
            Vamos lá.
            """.trimIndent(),
        )
        assertEquals(listOf("Abertura", "Segunda parte"), script.sections.map { it.title })
        assertEquals(listOf("olá", "pessoal", "tudo", "bem", "hoje", "tem", "novidade", "vamos", "lá"), script.words.map { it.spoken })
        assertFalse(script.words.any { it.spoken == "ler" })
        assertNotNull(script.tokens.firstOrNull { it.mark == Mark.PAUSA })
        assertTrue(script.tokens.first { it.text == "pessoal," }.emphasis)
        assertFalse(script.tokens.first { it.text == "Olá" }.emphasis)
        assertEquals(1, script.words.last().block)
        assertEquals(1, script.words.last().section)
        assertEquals(3, script.sentenceStarts.size)
        assertEquals("não ler isto", script.tokens.first { it.kind == TokenKind.COMMENT }.text)
    }

    @Test
    fun addressesAreNotComments() {
        val script = ScriptParser.parse("Veja em https://exemplo.com.br agora")
        assertTrue(script.tokens.none { it.kind == TokenKind.COMMENT })
    }

    @Test
    fun navigationMovesBySentenceAndParagraph() {
        val script = ScriptParser.parse("Primeira frase aqui. Segunda frase também.\n\nOutro parágrafo começa.")
        assertEquals(3, script.nextStart(script.sentenceStarts, 0))
        assertEquals(6, script.nextStart(script.paragraphStarts, 0))
        assertEquals(3, script.previousStart(script.sentenceStarts, 5))
        assertEquals(0, script.previousStart(script.sentenceStarts, 3))
    }
}
