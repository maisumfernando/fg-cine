package com.fgcine.designsystem

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * Cantos contínuos (squircle): a curva começa antes e entra devagar, sem a "quina" visível do canto
 * redondo comum. É a forma dos cartões e botões dos sistemas de câmera mais cuidadosos.
 * @param smoothing 0 é o canto redondo comum; 0,6 é o contínuo.
 * @param topOnly só os cantos de cima: a folha que sai da borda de baixo da tela não tem cantos lá.
 */
class SquircleShape(private val radius: Dp, private val smoothing: Float = 0.6f, private val topOnly: Boolean = false) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { radius.toPx() }.coerceAtMost(minOf(size.width, size.height) / 2f)
        val path = Path()
        if (r <= 0f) {
            path.addRect(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height))
            return Outline.Generic(path)
        }
        // A curva ocupa um trecho maior do lado do que o raio: é isso que deixa a transição suave.
        val extent = (r * (1f + smoothing)).coerceAtMost(minOf(size.width, size.height) / 2f)
        val k = 0.5523f + 0.25f * smoothing
        val w = size.width
        val h = size.height
        path.moveTo(extent, 0f)
        path.lineTo(w - extent, 0f)
        path.cubicTo(w - extent + extent * k, 0f, w, extent - extent * k, w, extent)
        if (topOnly) {
            path.lineTo(w, h)
            path.lineTo(0f, h)
            path.lineTo(0f, extent)
            path.cubicTo(0f, extent - extent * k, extent - extent * k, 0f, extent, 0f)
            path.close()
            return Outline.Generic(path)
        }
        path.lineTo(w, h - extent)
        path.cubicTo(w, h - extent + extent * k, w - extent + extent * k, h, w - extent, h)
        path.lineTo(extent, h)
        path.cubicTo(extent - extent * k, h, 0f, h - extent + extent * k, 0f, h - extent)
        path.lineTo(0f, extent)
        path.cubicTo(0f, extent - extent * k, extent - extent * k, 0f, extent, 0f)
        path.close()
        return Outline.Generic(path)
    }

    override fun equals(other: Any?): Boolean = other is SquircleShape && other.radius == radius && other.smoothing == smoothing && other.topOnly == topOnly

    override fun hashCode(): Int = (radius.hashCode() * 31 + smoothing.hashCode()) * 31 + topOnly.hashCode()
}

/** Os raios do app. Quem está dentro tem o canto menor que quem está fora. */
object FgShapes {
    val Small = SquircleShape(10.dp)
    val Medium = SquircleShape(14.dp)
    val Large = SquircleShape(20.dp)
    val Dialog = SquircleShape(26.dp)
    val Sheet = SquircleShape(28.dp, topOnly = true)
}
