package com.fgcine.core.capabilities

import com.fgcine.core.capabilities.probe.JsonValues
import com.fgcine.core.capabilities.probe.ProbeBudget
import com.fgcine.core.capabilities.probe.ProbeJournal
import com.fgcine.core.capabilities.report.ReportExporter
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Calendar
import java.util.TimeZone

class ProbeInfrastructureTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun budgetTracksTimeAndAllotsByWeight() {
        var now = 1_000L
        val budget = ProbeBudget(totalMs = 100_000, now = { now })
        assertTrue(budget.canAfford(100_000))
        now += 40_000
        assertEquals(60_000, budget.remainingMs)
        assertEquals(40_000, budget.allotment(weight = 2, remainingWeight = 3))
        assertFalse(budget.canAfford(70_000))
    }

    @Test
    fun budgetKeepsUnderThreeMinutes() {
        assertTrue(ProbeBudget.DEFAULT_TOTAL_MS < 180_000)
    }

    @Test
    fun cleanRunLeavesNothingToSkip() {
        val journal = ProbeJournal(folder.root)
        journal.beginRun()
        journal.begin("camera.0.isp")
        journal.end("camera.0.isp")
        journal.finishRun()
        assertNull(journal.interruptedStep())
        assertTrue(journal.beginRun().isEmpty())
    }

    @Test
    fun crashedStepIsSkippedOnTheNextRun() {
        val first = ProbeJournal(folder.root)
        first.beginRun()
        first.begin("sistema")
        first.end("sistema")
        first.begin("camera.0.video.4K60")
        // Aqui o processo morreria. O próximo diário lê o mesmo arquivo.

        val second = ProbeJournal(folder.root)
        assertEquals("camera.0.video.4K60", second.interruptedStep())
        assertEquals(setOf("camera.0.video.4K60"), second.beginRun())
        assertEquals(ProbeJournal.BETWEEN_STEPS, second.interruptedStep())
    }

    @Test
    fun stoppingBetweenStepsBlamesNoTest() {
        // Caso real: erro depois do último teste não pode mandar nenhum teste para a lista de pulados.
        val first = ProbeJournal(folder.root)
        first.beginRun()
        first.begin("sistema")
        first.end("sistema")

        val second = ProbeJournal(folder.root)
        assertEquals(ProbeJournal.BETWEEN_STEPS, second.interruptedStep())
        assertTrue(second.beginRun().isEmpty())
    }

    @Test
    fun testThatBroughtTheCameraDownIsSkippedNextTime() {
        val journal = ProbeJournal(folder.root)
        journal.addSkip("camera.0.video.1080p120")
        journal.addSkip("camera.0.video.1080p120")
        journal.addSkip("")
        assertEquals(setOf("camera.0.video.1080p120"), journal.beginRun())
    }

    @Test
    fun skipListSurvivesUntilCleared() {
        val journal = ProbeJournal(folder.root)
        journal.beginRun()
        journal.begin("a")
        journal.beginRun()
        journal.finishRun()
        assertEquals(setOf("a"), journal.skipList())
        journal.clearSkipList()
        assertTrue(journal.skipList().isEmpty())
    }

    @Test
    fun partialSurvivesAndIsRemovedWhenFinished() {
        val journal = ProbeJournal(folder.root)
        journal.beginRun()
        journal.savePartial("{\"a\":1}")
        assertEquals("{\"a\":1}", journal.partialFile.readText())
        journal.finishRun()
        assertFalse(journal.partialFile.exists())
    }

    @Test
    fun jsonValuesHandlesEveryArrayKind() {
        assertEquals(3, (JsonValues.toJson(intArrayOf(1, 2, 3)) as JsonArray).size)
        assertEquals(2, (JsonValues.toJson(longArrayOf(1, 2)) as JsonArray).size)
        assertEquals(2, (JsonValues.toJson(floatArrayOf(1f, 2f)) as JsonArray).size)
        assertEquals(2, (JsonValues.toJson(booleanArrayOf(true, false)) as JsonArray).size)
        assertEquals(1, (JsonValues.toJson(arrayOf("a")) as JsonArray).size)
        assertEquals(JsonNull, JsonValues.toJson(null))
    }

    @Test
    fun jsonValuesTruncatesHugeVendorBlobs() {
        val huge = JsonValues.toJson(ByteArray(100_000)) as JsonObject
        assertEquals("100000", huge["total"]!!.jsonPrimitive.content)
        assertEquals(2048, (huge["itens"] as JsonArray).size)
    }

    @Test
    fun jsonValuesTurnsNonFiniteNumbersIntoText() {
        assertEquals("NaN", JsonValues.toJson(Float.NaN).jsonPrimitive.content)
    }

    @Test
    fun jsonValuesFallsBackToTextForUnknownTypes() {
        val value = object {
            override fun toString() = "tipo de fabricante"
        }
        assertEquals("tipo de fabricante", JsonValues.toJson(value).jsonPrimitive.content)
    }

    @Test
    fun jsonValuesSurvivesAFallbackThatThrows() {
        val element = JsonValues.toJson(Any(), fallback = { error("vendor") })
        assertTrue(element.jsonPrimitive.content.startsWith("<erro"))
    }

    @Test
    fun reportNameFollowsTheSpecification() {
        val date = Calendar.getInstance(TimeZone.getDefault()).apply { set(2026, Calendar.NOVEMBER, 4, 8, 30, 15) }.time
        assertEquals("fgcine_probe_HBP-LX9_20261104_083015", ReportExporter.fileBaseName("HBP-LX9", date))
        assertEquals("fgcine_probe_Pura-80-Pro_20261104_083015", ReportExporter.fileBaseName(" Pura 80 Pro ", date))
        assertEquals("fgcine_probe_aparelho_20261104_083015", ReportExporter.fileBaseName("///", date))
    }
}
