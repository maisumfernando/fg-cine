package com.fgcine.core.help

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HelpCatalogTest {
    private val catalog = HelpCatalog.parse(File("src/main/assets/help/catalog_pt_BR.json").readText())

    @Test
    fun everyVisibleControlHasAnEntry() {
        for (id in HelpIds.all) assertNotNull("sem ajuda para $id", catalog[id])
    }

    @Test
    fun everyEntryExplainsWhenToUseAndAvoid() {
        for (id in catalog.ids) {
            val entry = catalog[id]!!
            assertTrue(id, entry.resumo.isNotBlank())
            assertTrue(id, entry.paraQueServe.isNotBlank())
            assertTrue(id, entry.quandoUsar.isNotBlank())
            assertTrue(id, entry.quandoEvitar.isNotBlank())
        }
    }

    @Test
    fun relatedEntriesExist() {
        for (id in catalog.ids) {
            for (related in catalog[id]!!.relacionados) {
                assertNotNull("$id aponta para $related, que não existe", catalog[related])
            }
        }
    }

    @Test
    fun parsesTheFieldNamesFromTheSpecification() {
        val parsed = HelpCatalog.parse(
            """[{"id":"a","nome":"A","resumo":"r","para_que_serve":"p","quando_usar":"u","quando_evitar":"e",
                "nivel":"avancado","depende_de":["MANUAL_SENSOR"],"relacionados":[]}]""",
        )
        assertEquals(listOf("MANUAL_SENSOR"), parsed["a"]!!.dependeDe)
        assertEquals("p", parsed["a"]!!.paraQueServe)
    }
}
