package fr.navgps.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.cos
import kotlin.math.sin

/**
 * Rond-point dessiné selon la vraie géométrie : on entre par le bas, on tourne dans le sens de circulation
 * (anneau parcouru en trait plein) et la flèche sort dans la direction réelle de la sortie
 * ([angle] : 0 = en face, 90 = à droite, -90 = à gauche, par rapport au sens d'arrivée).
 */
@Composable
fun RoundaboutIcon(angle: Int, modifier: Modifier = Modifier, color: Color = Color.White) {
    Canvas(modifier) {
        val w = size.minDimension
        val stroke = w * 0.085f
        val r = w * 0.19f
        val c = Offset(size.width / 2, size.height * 0.5f)
        // Cap de sortie mesuré depuis le haut (0 = en face), dans le sens des aiguilles d'une montre
        val t = angle.coerceIn(-179, 180).toFloat()
        // Anneau complet, discret
        drawCircle(color.copy(alpha = 0.35f), r, c, style = Stroke(stroke * 0.55f))
        // Entrée par le bas
        val bottom = Offset(c.x, c.y + r)
        drawLine(color, Offset(c.x, size.height * 0.98f), bottom, stroke, StrokeCap.Round)
        // Parcours sur l'anneau (circulation à droite : bas -> droite -> haut -> gauche), en angles Compose (0 = 3 h)
        val sweep = -(180f - t)
        drawArc(color, startAngle = 90f, sweepAngle = sweep, useCenter = false,
            topLeft = Offset(c.x - r, c.y - r), size = Size(2 * r, 2 * r), style = Stroke(stroke, cap = StrokeCap.Round))
        // Branche de sortie et pointe de flèche
        val rad = Math.toRadians(t.toDouble())
        val dx = sin(rad).toFloat(); val dy = -cos(rad).toFloat()
        val start = Offset(c.x + dx * r, c.y + dy * r)
        val len = w * 0.2f
        val tip = Offset(start.x + dx * len, start.y + dy * len)
        drawLine(color, start, tip, stroke, StrokeCap.Round)
        val head = w * 0.12f
        val px = -dy; val py = dx // perpendiculaire
        val path = Path().apply {
            moveTo(tip.x + dx * head * 0.6f, tip.y + dy * head * 0.6f)
            lineTo(tip.x - dx * head * 0.4f + px * head * 0.75f, tip.y - dy * head * 0.4f + py * head * 0.75f)
            lineTo(tip.x - dx * head * 0.4f - px * head * 0.75f, tip.y - dy * head * 0.4f - py * head * 0.75f)
            close()
        }
        drawPath(path, color)
    }
}
