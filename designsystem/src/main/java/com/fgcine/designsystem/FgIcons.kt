package com.fgcine.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Ícones próprios do FG Cine, em traço fino e cantos arredondados, numa grade de 24. Desenhados aqui
 * (nenhum vem de outro app ou marca), todos no mesmo peso de linha para a interface parecer uma só.
 */
object FgIcons {
    private const val STROKE = 1.7f

    private fun icon(name: String, draw: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .apply {
                path(
                    stroke = SolidColor(Color.White),
                    strokeLineWidth = STROKE,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                    pathBuilder = draw,
                )
            }
            .build()

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx + r, cy)
        arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = cx - r, y1 = cy)
        arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = cx + r, y1 = cy)
        close()
    }

    private fun PathBuilder.roundRect(l: Float, t: Float, r: Float, b: Float, radius: Float) {
        moveTo(l + radius, t)
        lineTo(r - radius, t)
        arcTo(radius, radius, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = r, y1 = t + radius)
        lineTo(r, b - radius)
        arcTo(radius, radius, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = r - radius, y1 = b)
        lineTo(l + radius, b)
        arcTo(radius, radius, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = l, y1 = b - radius)
        lineTo(l, t + radius)
        arcTo(radius, radius, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = l + radius, y1 = t)
        close()
    }

    private fun PathBuilder.line(x1: Float, y1: Float, x2: Float, y2: Float) {
        moveTo(x1, y1)
        lineTo(x2, y2)
    }

    val Settings by lazy {
        icon("ajustes") {
            line(4f, 7f, 6.6f, 7f); line(11.4f, 7f, 20f, 7f); circle(9f, 7f, 2.4f)
            line(4f, 17f, 12.6f, 17f); line(17.4f, 17f, 20f, 17f); circle(15f, 17f, 2.4f)
        }
    }
    val Help by lazy {
        icon("ajuda") {
            circle(12f, 12f, 9f)
            moveTo(9.5f, 9.6f); curveTo(9.5f, 8.1f, 10.6f, 7f, 12f, 7f); curveTo(13.4f, 7f, 14.5f, 8f, 14.5f, 9.3f)
            curveTo(14.5f, 11.1f, 12f, 11.3f, 12f, 13.4f)
            line(12f, 16.7f, 12f, 16.9f)
        }
    }
    val Flip by lazy {
        icon("trocar") {
            moveTo(4.5f, 11f); arcTo(7.5f, 7.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 18.2f, y1 = 7.6f)
            moveTo(18.6f, 4f); lineTo(18.6f, 7.8f); lineTo(14.8f, 7.8f)
            moveTo(19.5f, 13f); arcTo(7.5f, 7.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 5.8f, y1 = 16.4f)
            moveTo(5.4f, 20f); lineTo(5.4f, 16.2f); lineTo(9.2f, 16.2f)
        }
    }
    val Gallery by lazy {
        icon("galeria") {
            roundRect(3f, 5f, 21f, 19f, 3f)
            moveTo(6f, 16f); lineTo(10f, 11.5f); lineTo(13f, 14.5f); lineTo(15f, 12.5f); lineTo(18f, 16f)
            circle(15.5f, 8.8f, 1.3f)
        }
    }
    val Info by lazy { icon("detalhes") { circle(12f, 12f, 9f); line(12f, 11f, 12f, 16.5f); line(12f, 7.6f, 12f, 7.7f) } }
    val Flash by lazy { icon("flash") { moveTo(13f, 3f); lineTo(5.5f, 13.5f); lineTo(11f, 13.5f); lineTo(10f, 21f); lineTo(18.5f, 10f); lineTo(13f, 10f); close() } }
    val Grid by lazy {
        icon("grade") {
            roundRect(4f, 4f, 20f, 20f, 2.5f)
            line(9.3f, 4f, 9.3f, 20f); line(14.7f, 4f, 14.7f, 20f); line(4f, 9.3f, 20f, 9.3f); line(4f, 14.7f, 20f, 14.7f)
        }
    }
    val Prompter by lazy {
        icon("teleprompter") {
            line(5f, 6f, 19f, 6f); line(5f, 10f, 16f, 10f); line(5f, 14f, 19f, 14f); line(5f, 18f, 12f, 18f)
            moveTo(15.5f, 16.2f); lineTo(19f, 18f); lineTo(15.5f, 19.8f); close()
        }
    }
    val Mic by lazy {
        icon("microfone") {
            roundRect(9f, 3f, 15f, 14f, 3f)
            moveTo(6f, 11f); arcTo(6f, 6f, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = 18f, y1 = 11f)
            line(12f, 17f, 12f, 20.5f); line(9f, 20.5f, 15f, 20.5f)
        }
    }
    val Flower by lazy {
        icon("macro") {
            circle(12f, 10f, 2.2f)
            circle(12f, 5.6f, 2.2f); circle(16.2f, 8.6f, 2.2f); circle(14.6f, 13.5f, 2.2f); circle(9.4f, 13.5f, 2.2f); circle(7.8f, 8.6f, 2.2f)
            moveTo(12f, 15.8f); lineTo(12f, 21f)
            moveTo(12f, 19f); arcTo(4f, 4f, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = 7.5f, y1 = 16.5f)
        }
    }
    val Looks by lazy { icon("looks") { circle(9f, 9.5f, 4.6f); circle(15f, 9.5f, 4.6f); circle(12f, 14.8f, 4.6f) } }
    val Lock by lazy {
        icon("trava") {
            roundRect(6f, 11f, 18f, 20.5f, 2.2f)
            moveTo(8.5f, 11f); lineTo(8.5f, 8f); arcTo(3.5f, 3.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 15.5f, y1 = 8f); lineTo(15.5f, 11f)
        }
    }
    val Timer by lazy { icon("timer") { circle(12f, 13.5f, 7.2f); line(12f, 13.5f, 12f, 10f); line(10f, 3f, 14f, 3f); line(12f, 3f, 12f, 6.3f) } }
    val Close by lazy { icon("fechar") { line(6.5f, 6.5f, 17.5f, 17.5f); line(17.5f, 6.5f, 6.5f, 17.5f) } }
    val Back by lazy { icon("voltar") { moveTo(15f, 5f); lineTo(8f, 12f); lineTo(15f, 19f) } }
    val Chevron by lazy { icon("seta") { moveTo(9.5f, 5.5f); lineTo(16f, 12f); lineTo(9.5f, 18.5f) } }
    val Check by lazy { icon("certo") { moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19f, 7f) } }
    val Warning by lazy {
        icon("atencao") {
            moveTo(12f, 4f); lineTo(21f, 19.5f); lineTo(3f, 19.5f); close()
            line(12f, 10f, 12f, 14f); line(12f, 16.8f, 12f, 17f)
        }
    }
    val Play by lazy { icon("tocar") { moveTo(8f, 5f); lineTo(19f, 12f); lineTo(8f, 19f); close() } }
    val Pause by lazy { icon("pausar") { line(9f, 5.5f, 9f, 18.5f); line(15f, 5.5f, 15f, 18.5f) } }
    val Plus by lazy { icon("mais") { line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f) } }
    val Trash by lazy {
        icon("apagar") {
            line(4.5f, 7f, 19.5f, 7f); line(10f, 4f, 14f, 4f)
            moveTo(6.8f, 7f); lineTo(7.8f, 20f); lineTo(16.2f, 20f); lineTo(17.2f, 7f)
        }
    }
    val Folder by lazy {
        icon("pasta") {
            moveTo(3f, 7f); curveTo(3f, 6f, 3.5f, 5.5f, 4.5f, 5.5f); lineTo(9f, 5.5f); lineTo(11f, 7.5f); lineTo(19.5f, 7.5f)
            curveTo(20.5f, 7.5f, 21f, 8f, 21f, 9f); lineTo(21f, 17.5f); curveTo(21f, 18.5f, 20.5f, 19f, 19.5f, 19f)
            lineTo(4.5f, 19f); curveTo(3.5f, 19f, 3f, 18.5f, 3f, 17.5f); close()
        }
    }
    val Search by lazy { icon("buscar") { circle(10.8f, 10.8f, 6.3f); line(15.5f, 15.5f, 20f, 20f) } }
    val Star by lazy {
        icon("favorito") {
            moveTo(12f, 3.5f); lineTo(14.6f, 9f); lineTo(20.5f, 9.6f); lineTo(16f, 13.6f); lineTo(17.3f, 19.5f)
            lineTo(12f, 16.5f); lineTo(6.7f, 19.5f); lineTo(8f, 13.6f); lineTo(3.5f, 9.6f); lineTo(9.4f, 9f); close()
        }
    }
    val Document by lazy {
        icon("roteiro") {
            moveTo(7f, 3f); lineTo(14f, 3f); lineTo(18.5f, 7.5f); lineTo(18.5f, 21f); lineTo(7f, 21f); close()
            moveTo(14f, 3f); lineTo(14f, 7.5f); lineTo(18.5f, 7.5f)
            line(9.5f, 12f, 16f, 12f); line(9.5f, 15.5f, 16f, 15.5f)
        }
    }
    val Import by lazy {
        icon("importar") {
            moveTo(4f, 15f); lineTo(4f, 19.5f); lineTo(20f, 19.5f); lineTo(20f, 15f)
            line(12f, 4f, 12f, 14.5f); moveTo(8f, 10.5f); lineTo(12f, 14.5f); lineTo(16f, 10.5f)
        }
    }
    val Share by lazy {
        icon("compartilhar") {
            circle(18f, 6f, 2.4f); circle(6f, 12f, 2.4f); circle(18f, 18f, 2.4f)
            line(8.2f, 10.9f, 15.8f, 7.1f); line(8.2f, 13.1f, 15.8f, 16.9f)
        }
    }
    val Pulse by lazy { icon("diagnostico") { moveTo(3f, 12f); lineTo(7f, 12f); lineTo(9.5f, 6.5f); lineTo(13f, 17.5f); lineTo(15.5f, 12f); lineTo(21f, 12f) } }
    val Camera by lazy {
        icon("foto") {
            roundRect(3f, 7f, 21f, 19.5f, 3f)
            moveTo(8.5f, 7f); lineTo(10f, 4.5f); lineTo(14f, 4.5f); lineTo(15.5f, 7f)
            circle(12f, 13.2f, 3.6f)
        }
    }
    val Video by lazy {
        icon("video") {
            roundRect(3f, 6.5f, 15f, 17.5f, 2.5f)
            moveTo(15f, 10.5f); lineTo(21f, 7f); lineTo(21f, 17f); lineTo(15f, 13.5f)
        }
    }
    val Moon by lazy {
        icon("tela_apagada") {
            moveTo(19.5f, 14.5f); arcTo(8f, 8f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 9.5f, y1 = 4.5f)
            arcTo(6.4f, 6.4f, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = 19.5f, y1 = 14.5f); close()
        }
    }
    val Mirror by lazy {
        icon("espelhar") {
            line(12f, 3f, 12f, 21f)
            moveTo(9f, 7f); lineTo(4f, 12f); lineTo(9f, 17f); close()
            moveTo(15f, 7f); lineTo(20f, 12f); lineTo(15f, 17f); close()
        }
    }
    val TextSize by lazy {
        icon("tamanho_do_texto") {
            moveTo(3.5f, 18f); lineTo(7.5f, 6f); lineTo(11.5f, 18f); line(5f, 14f, 10f, 14f)
            moveTo(13.5f, 18f); lineTo(16.5f, 10f); lineTo(19.5f, 18f); line(14.6f, 15.2f, 18.4f, 15.2f)
        }
    }
    val Speed by lazy {
        icon("velocidade") {
            moveTo(4.6f, 17f); arcTo(8.5f, 8.5f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 19.4f, y1 = 17f)
            line(12f, 13.5f, 16f, 9.2f)
        }
    }
    val Thermometer by lazy {
        icon("calor") {
            moveTo(10f, 13.5f); lineTo(10f, 5f); arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 14f, y1 = 5f); lineTo(14f, 13.5f)
            arcTo(4f, 4f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 10f, y1 = 13.5f)
            line(12f, 9f, 12f, 16f)
        }
    }
    val Waveform by lazy { icon("som") { line(4f, 11f, 4f, 13f); line(7.2f, 8.5f, 7.2f, 15.5f); line(10.4f, 5.5f, 10.4f, 18.5f); line(13.6f, 8.5f, 13.6f, 15.5f); line(16.8f, 6.5f, 16.8f, 17.5f); line(20f, 10f, 20f, 14f) } }
    val Peaking by lazy {
        icon("foco_realcado") {
            moveTo(4f, 8.5f); lineTo(4f, 4f); lineTo(8.5f, 4f); moveTo(15.5f, 4f); lineTo(20f, 4f); lineTo(20f, 8.5f)
            moveTo(20f, 15.5f); lineTo(20f, 20f); lineTo(15.5f, 20f); moveTo(8.5f, 20f); lineTo(4f, 20f); lineTo(4f, 15.5f)
            circle(12f, 12f, 3f)
        }
    }
    val Zebra by lazy {
        icon("zebra") {
            roundRect(4f, 4f, 20f, 20f, 2.5f)
            line(4f, 10f, 10f, 4f); line(4f, 16f, 16f, 4f); line(8f, 20f, 20f, 8f); line(14f, 20f, 20f, 14f)
        }
    }
    val Histogram by lazy { icon("histograma") { line(3.5f, 20f, 20.5f, 20f); line(6f, 20f, 6f, 15f); line(9f, 20f, 9f, 9f); line(12f, 20f, 12f, 5f); line(15f, 20f, 15f, 11f); line(18f, 20f, 18f, 16f) } }
    val Sun by lazy {
        icon("exposicao") {
            circle(12f, 12f, 4f)
            line(12f, 2.8f, 12f, 4.6f); line(12f, 19.4f, 12f, 21.2f); line(2.8f, 12f, 4.6f, 12f); line(19.4f, 12f, 21.2f, 12f)
            line(5.5f, 5.5f, 6.8f, 6.8f); line(17.2f, 17.2f, 18.5f, 18.5f); line(5.5f, 18.5f, 6.8f, 17.2f); line(17.2f, 6.8f, 18.5f, 5.5f)
        }
    }
    val Drop by lazy {
        icon("balanco_de_branco") {
            moveTo(12f, 3.5f); curveTo(12f, 3.5f, 6f, 10f, 6f, 14.2f)
            arcTo(6f, 6f, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = 18f, y1 = 14.2f)
            curveTo(18f, 10f, 12f, 3.5f, 12f, 3.5f); close()
        }
    }
    val Focus by lazy { icon("foco") { circle(12f, 12f, 7.5f); circle(12f, 12f, 2f); line(12f, 2.5f, 12f, 5f); line(12f, 19f, 12f, 21.5f); line(2.5f, 12f, 5f, 12f); line(19f, 12f, 21.5f, 12f) } }
    val Layers by lazy {
        icon("camadas") {
            moveTo(12f, 4f); lineTo(21f, 9f); lineTo(12f, 14f); lineTo(3f, 9f); close()
            moveTo(3f, 13.5f); lineTo(12f, 18.5f); lineTo(21f, 13.5f)
        }
    }
    val Edit by lazy { icon("editar") { moveTo(4f, 20f); lineTo(8.5f, 19f); lineTo(19f, 8.5f); lineTo(15.5f, 5f); lineTo(5f, 15.5f); close(); line(13.5f, 7f, 17f, 10.5f) } }
    val Restart by lazy {
        icon("reiniciar") {
            // Seta girando para trás: o arco dá a volta por baixo e termina na ponta, no alto à esquerda.
            moveTo(5.4f, 14.5f); arcTo(7.5f, 7.5f, 0f, isMoreThanHalf = true, isPositiveArc = false, x1 = 7.2f, y1 = 6.7f)
            lineTo(3.3f, 10.3f)
            moveTo(3.3f, 5.3f); lineTo(3.3f, 10.3f); lineTo(8.3f, 10.3f)
        }
    }
    val SkipBack by lazy { icon("voltar_frase") { moveTo(18f, 6f); lineTo(11f, 12f); lineTo(18f, 18f); close(); line(7f, 6f, 7f, 18f) } }
    val SkipForward by lazy { icon("avancar_frase") { moveTo(6f, 6f); lineTo(13f, 12f); lineTo(6f, 18f); close(); line(17f, 6f, 17f, 18f) } }
}
