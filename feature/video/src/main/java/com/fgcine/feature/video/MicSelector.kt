package com.fgcine.feature.video

import com.fgcine.core.audio.MicInput
import com.fgcine.core.audio.MicKind
import com.fgcine.core.capabilities.options.MicChoice

/**
 * Qual microfone usar. No automático, o que é plugado assume sozinho. O Bluetooth só entra quando
 * é escolhido: fones pareados para ouvir música não podem trocar o som de uma tomada sem aviso.
 */
internal object MicSelector {
    fun choose(inputs: List<MicInput>, choice: MicChoice): MicInput? {
        val internal = inputs.firstOrNull { it.kind == MicKind.INTERNAL }
        return when (choice) {
            MicChoice.CELULAR -> internal
            MicChoice.BLUETOOTH -> inputs.firstOrNull { it.kind == MicKind.BLUETOOTH } ?: internal
            MicChoice.AUTOMATICO ->
                inputs.firstOrNull { it.kind == MicKind.USB }
                    ?: inputs.firstOrNull { it.kind == MicKind.WIRED }
                    ?: internal
        }
    }

    /** Como o microfone aparece para quem grava. */
    fun describe(input: MicInput?): String {
        val kind = input?.kind ?: MicKind.INTERNAL
        val name = input?.name.orEmpty().takeIf { kind != MicKind.INTERNAL && it.isNotBlank() }
        return if (name != null) "${kind.label} ($name)" else kind.label
    }

    /** O aviso quando o microfone muda sozinho. Nulo quando não há nada a dizer. */
    fun changeNotice(before: MicInput?, after: MicInput?): String? {
        val was = before?.kind ?: MicKind.INTERNAL
        val now = after?.kind ?: MicKind.INTERNAL
        if (was == now && before?.id == after?.id) return null
        return when {
            now != MicKind.INTERNAL -> "${describe(after).replaceFirstChar { it.uppercase() }} conectado: a gravação vai usar ele."
            else -> "${describe(before).replaceFirstChar { it.uppercase() }} desconectado: a gravação voltou para o microfone do celular."
        }
    }
}
