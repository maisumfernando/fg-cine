package com.fgcine.feature.video

import android.content.Context
import com.fgcine.core.pipeline.ImageVerdict

/** Os jeitos de gravar que podem estragar a imagem neste aparelho, do mais arriscado ao menos. */
enum class RouteFeature(val key: String, val label: String) {
    DIRECT_SESSION_TAGS("direto_com_chaves", "chaves de sessão do caminho direto"),
    DIRECT("direto", "caminho direto da câmera ao codificador"),
    FPS_KEY("chave_de_taxa", "chave que mantém a taxa com calor"),
}

enum class RouteState { DESCONHECIDO, APROVADO, REPROVADO }

/**
 * Lembra quais caminhos de gravação já mostraram imagem certa ou corrompida neste aparelho. Um caminho
 * reprovado sai de uso sozinho; um que ainda não foi aprovado e é arriscado só entra depois de aprovado.
 */
class RouteHealth(context: Context) {
    private val prefs = context.getSharedPreferences("saude_dos_caminhos", Context.MODE_PRIVATE)

    init {
        // A versão 0.4.0 aprovou as chaves de sessão com uma conferência inconclusiva: o critério mudou,
        // e tudo que foi decidido antes dele é esquecido uma vez.
        if (prefs.getInt(CRITERIA_KEY, 0) < CRITERIA_VERSION) {
            prefs.edit().clear().putInt(CRITERIA_KEY, CRITERIA_VERSION).apply()
        }
    }

    fun state(feature: RouteFeature): RouteState =
        runCatching { RouteState.valueOf(prefs.getString(feature.key, null) ?: RouteState.DESCONHECIDO.name) }.getOrDefault(RouteState.DESCONHECIDO)

    fun set(feature: RouteFeature, state: RouteState) {
        prefs.edit().putString(feature.key, state.name).apply()
    }

    /**
     * Registra o resultado de um clipe. Imagem certa aprova tudo que foi usado; corrompida reprova o
     * recurso mais arriscado em uso, que é o suspeito mais provável.
     * @return o recurso reprovado agora, se houver.
     */
    fun record(used: Set<RouteFeature>, verdict: ImageVerdict): RouteFeature? {
        when (verdict) {
            ImageVerdict.CONFERE -> used.forEach { set(it, RouteState.APROVADO) }
            ImageVerdict.CORROMPIDA, ImageVerdict.SEM_QUADRO -> {
                val suspect = RouteFeature.entries.firstOrNull { it in used && state(it) != RouteState.APROVADO }
                    ?: RouteFeature.entries.firstOrNull { it in used }
                    ?: return null
                set(suspect, RouteState.REPROVADO)
                return suspect
            }
            ImageVerdict.INCONCLUSIVA -> Unit
        }
        return null
    }

    fun reset() {
        prefs.edit().clear().putInt(CRITERIA_KEY, CRITERIA_VERSION).apply()
    }

    private companion object {
        const val CRITERIA_KEY = "criterio"
        const val CRITERIA_VERSION = 2
    }
}
