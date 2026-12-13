package fr.navgps.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.navgps.app.routing.Lane
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Schéma des voies (à la Sygic) : flèches de chaque voie, voies à emprunter en blanc vif. */
@Composable
fun LanesRow(lanes: List<Lane>, laneWidth: Dp = 40.dp, height: Dp = 44.dp) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        lanes.forEachIndexed { i, lane ->
            if (i > 0) Canvas(Modifier.width(2.dp).height(height)) {
                drawLine(Color.White.copy(alpha = 0.45f), Offset(size.width / 2, 0f), Offset(size.width / 2, size.height),
                    strokeWidth = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
            }
            Box(Modifier.size(laneWidth, height), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(laneWidth - 6.dp, height - 4.dp)) {
                    val color = if (lane.active) Color.White else Color.White.copy(alpha = 0.32f)
                    lane.indications.distinct().forEach { drawArrow(it, color) }
                }
            }
        }
    }
}

private fun angleOf(ind: String): Float? = when (ind) {
    "through" -> 0f
    "slight_right", "merge_to_right" -> 40f
    "right" -> 88f
    "sharp_right" -> 135f
    "slight_left", "merge_to_left" -> -40f
    "left" -> -88f
    "sharp_left" -> -135f
    "reverse" -> 180f
    else -> null
}

private fun DrawScope.drawArrow(ind: String, color: Color) {
    val a = angleOf(ind) ?: return
    val w = size.width; val h = size.height
    val cx = w / 2
    val stroke = 3.2.dp.toPx()
    val head = 6.dp.toPx()
    val path = Path()
    val bottom = h * 0.97f
    val end: Offset
    val ctrl: Offset
    if (a == 0f) {
        path.moveTo(cx, bottom); end = Offset(cx, h * 0.14f); ctrl = Offset(cx, h * 0.5f); path.lineTo(end.x, end.y)
    } else if (a == 180f) {
        val mid = h * 0.32f
        path.moveTo(cx + w * 0.12f, bottom); path.lineTo(cx + w * 0.12f, mid)
        ctrl = Offset(cx - w * 0.28f, mid - h * 0.32f)
        end = Offset(cx - w * 0.28f, h * 0.62f)
        path.cubicTo(cx + w * 0.12f, mid - h * 0.3f, cx - w * 0.28f, mid - h * 0.3f, cx - w * 0.28f, mid)
        path.lineTo(end.x, end.y)
    } else if (kotlin.math.abs(a) < 60f) {
        // Légèrement : courbe douce
        val knee = h * 0.55f
        path.moveTo(cx, bottom); path.lineTo(cx, knee)
        val len = h * 0.42f
        val rad = Math.toRadians(a.toDouble())
        end = Offset((cx + len * sin(rad)).toFloat().coerceIn(head, w - head), (knee - len * cos(rad)).toFloat())
        ctrl = Offset(cx, knee - len * 0.55f)
        path.quadraticTo(ctrl.x, ctrl.y, end.x, end.y)
    } else if (kotlin.math.abs(a) <= 100f) {
        // À gauche / à droite : coude arrondi, pointe horizontale
        val sign = if (a > 0) 1f else -1f
        val y = h * 0.36f
        path.moveTo(cx, bottom); path.lineTo(cx, y + h * 0.18f)
        ctrl = Offset(cx, y)
        end = Offset((cx + sign * w * 0.42f).coerceIn(head, w - head), y)
        path.quadraticTo(ctrl.x, ctrl.y, end.x, end.y)
    } else {
        // Franchement : trait de biais vers l'arrière
        val sign = if (a > 0) 1f else -1f
        val knee = h * 0.32f
        path.moveTo(cx, bottom); path.lineTo(cx, knee)
        ctrl = Offset(cx, knee)
        end = Offset((cx + sign * w * 0.38f).coerceIn(head, w - head), knee + h * 0.34f)
        path.lineTo(end.x, end.y)
    }
    drawPath(path, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    // Pointe de flèche dans l'axe de la fin du tracé
    val from = if (a == 180f) Offset(end.x, end.y - 10f) else ctrl
    val ang = atan2(end.y - from.y, end.x - from.x)
    val tip = Path().apply {
        moveTo(end.x + head * cos(ang), end.y + head * sin(ang))
        lineTo(end.x + head * cos(ang + 2.3f), end.y + head * sin(ang + 2.3f))
        lineTo(end.x + head * cos(ang - 2.3f), end.y + head * sin(ang - 2.3f))
        close()
    }
    drawPath(tip, color)
}
