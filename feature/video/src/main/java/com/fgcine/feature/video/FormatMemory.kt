package com.fgcine.feature.video

import android.content.Context
import com.fgcine.core.camera.VendorRecipe
import com.fgcine.core.camera.VendorValue
import com.fgcine.core.capabilities.DeviceOverrides
import com.fgcine.core.capabilities.options.FormatKnowledge
import com.fgcine.core.capabilities.options.FormatRoute
import com.fgcine.core.capabilities.options.FormatRules
import com.fgcine.core.capabilities.options.RouteKind
import kotlinx.serialization.json.Json

/**
 * O que este aparelho já mostrou que grava além do que anuncia: que formato, em que câmera, por qual caminho e com
 * qual pedido de fabricante. Só entra aqui o que foi medido e teve a imagem conferida; um clipe com a imagem
 * estragada tira o formato da lista.
 */
class FormatMemory(context: Context) {
    private val prefs = context.getSharedPreferences("formatos", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    init {
        if (!prefs.getBoolean(IMPORTED, false)) {
            // O que as versões até a 0.5 comprovaram continua valendo.
            val edit = prefs.edit().putBoolean(IMPORTED, true)
            context.getSharedPreferences("taxas_comprovadas", Context.MODE_PRIVATE).all.forEach { (key, value) ->
                val parts = key.split("|")
                if (parts.size == 3 && value == true) edit.putString("${parts[0]}|${parts[1]}@${parts[2]}", json.encodeToString(FormatRoute.serializer(), FormatRoute(RouteKind.DIRETO, RATE_RECIPE)))
            }
            edit.apply()
        }
    }

    /** O que se sabe de uma câmera, juntando o arquivo do modelo com o que foi comprovado aqui. */
    fun of(cameraId: String, overrides: DeviceOverrides): FormatKnowledge {
        val proven = HashMap<String, FormatRoute>()
        val recipes = overrides.measuredRecipes[cameraId].orEmpty()
        overrides.measuredRates[cameraId].orEmpty().forEach { (size, rates) -> rates.forEach { proven["$size@$it"] = FormatRoute(RouteKind.DIRETO, recipes["$size@$it"] ?: RATE_RECIPE) } }
        val refused = HashSet<String>()
        val halved = HashSet<String>()
        prefs.all.forEach { (key, value) ->
            when {
                key.startsWith("$HALVED$cameraId|") -> halved += key.substringAfterLast('|')
                key.startsWith("$REFUSED$cameraId|") -> refused += key.substringAfterLast('|')
                key.startsWith("$cameraId|") -> runCatching { json.decodeFromString(FormatRoute.serializer(), value as String) }.getOrNull()?.let { proven[key.substringAfter('|')] = it }
            }
        }
        return FormatKnowledge(proven - refused, refused, halved)
    }

    fun prove(cameraId: String, width: Int, height: Int, fps: Int, route: FormatRoute) {
        val key = FormatRules.key(width, height, fps)
        prefs.edit().remove("$REFUSED$cameraId|$key").putString("$cameraId|$key", json.encodeToString(FormatRoute.serializer(), route)).apply()
    }

    fun refuse(cameraId: String, width: Int, height: Int, fps: Int) {
        val key = FormatRules.key(width, height, fps)
        prefs.edit().remove("$cameraId|$key").putLong("$REFUSED$cameraId|$key", System.currentTimeMillis()).apply()
    }

    /** A câmera anuncia o formato, mas pela GPU só entregou metade dos quadros: as próximas vezes usam outro caminho. */
    fun halve(cameraId: String, width: Int, height: Int, fps: Int) {
        prefs.edit().putLong("$HALVED$cameraId|${FormatRules.key(width, height, fps)}", System.currentTimeMillis()).apply()
    }

    /**
     * O pedido de fabricante de um formato. Nos que a câmera anuncia, é só o da taxa: sem ele, o Pura 80 Pro baixa de 30
     * para 27 e depois para 24 quadros conforme esquenta.
     */
    fun recipe(route: FormatRoute, width: Int, height: Int, fps: Int, overrides: DeviceOverrides, keepRate: Boolean = true): VendorRecipe {
        if (route.beyondAnnounced) return VendorRecipe.byId(route.recipe, width, height, fps) ?: VendorRecipe.PLAIN
        val tag = overrides.videoFpsTag
        if (tag == null || !keepRate || rateKeyIsBad) return VendorRecipe.PLAIN
        return VendorRecipe(RATE_RECIPE, mapOf(tag to VendorValue.Number(fps)))
    }

    /** A chave que segura a taxa com o calor já estragou uma imagem aqui? */
    var rateKeyIsBad: Boolean
        get() = prefs.getBoolean(BAD_RATE_KEY, false)
        set(value) = prefs.edit().putBoolean(BAD_RATE_KEY, value).apply()

    fun reset() {
        prefs.edit().clear().putBoolean(IMPORTED, true).apply()
    }

    companion object {
        /** O pedido que só diz a taxa ao fabricante: o que os formatos já medidos usavam. */
        const val RATE_RECIPE = FormatRules.DIRECT_RECIPE
        private const val HALVED = "metade|"
        private const val REFUSED = "recusado|"
        private const val IMPORTED = "importado_da_0_5"
        private const val BAD_RATE_KEY = "chave_de_taxa_estraga"
    }
}
