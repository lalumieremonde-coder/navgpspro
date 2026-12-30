package fr.navgps.app.car

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.core.graphics.drawable.IconCompat
import fr.navgps.app.routing.Lane
import fr.navgps.app.routing.ManeuverType
import kotlin.math.cos
import kotlin.math.sin

/** Pictogrammes dessinés pour l'écran de la voiture (flèches de manœuvre, voies, recentrer). */
object CarGlyphs {
    private fun paint(color: Int, w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; style = Paint.Style.STROKE; strokeWidth = w; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

    /** Angle de la flèche (0 = tout droit, + = à droite) pour un type de manœuvre. */
    fun angleOf(t: ManeuverType, turnAngle: Int? = null): Int = when (t) {
        ManeuverType.SLIGHT_LEFT, ManeuverType.KEEP_LEFT, ManeuverType.EXIT_LEFT -> -45
        ManeuverType.LEFT -> -90
        ManeuverType.SHARP_LEFT -> -135
        ManeuverType.SLIGHT_RIGHT, ManeuverType.KEEP_RIGHT, ManeuverType.EXIT_RIGHT -> 45
        ManeuverType.RIGHT -> 90
        ManeuverType.SHARP_RIGHT -> 135
        ManeuverType.ROUNDABOUT, ManeuverType.LEAVE_ROUNDABOUT -> turnAngle ?: 0
        else -> 0
    }

    /** Flèche : tige depuis le bas, puis branche vers [angle] avec une pointe. */
    fun drawArrow(c: Canvas, cx: Float, cy: Float, size: Float, angle: Int, color: Int) {
        val p = paint(color, size * 0.13f)
        val stemBottom = cy + size * 0.42f
        val a = Math.toRadians(angle.toDouble())
        val len = size * 0.38f
        val tx = cx + (len * sin(a)).toFloat(); val ty = cy - (len * cos(a)).toFloat()
        val path = Path().apply { moveTo(cx, stemBottom); lineTo(cx, cy); lineTo(tx, ty) }
        c.drawPath(path, p)
        // Pointe
        val head = size * 0.2f
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL }
        val bx = tx - (head * 0.2f * sin(a)).toFloat(); val by = ty + (head * 0.2f * cos(a)).toFloat()
        val tip = Path().apply {
            moveTo(tx + (head * sin(a)).toFloat(), ty - (head * cos(a)).toFloat())
            lineTo(bx + (head * 0.8f * cos(a)).toFloat(), by + (head * 0.8f * sin(a)).toFloat())
            lineTo(bx - (head * 0.8f * cos(a)).toFloat(), by - (head * 0.8f * sin(a)).toFloat())
            close()
        }
        c.drawPath(tip, fill)
    }

    private fun canvasIcon(w: Int, h: Int, draw: (Canvas) -> Unit): IconCompat {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        draw(Canvas(b))
        return IconCompat.createWithBitmap(b)
    }

    /** Pictogramme de la manœuvre (blanc, le système de la voiture l'adapte). */
    fun maneuver(t: ManeuverType, turnAngle: Int? = null): IconCompat = canvasIcon(192, 192) { c ->
        val s = 192f
        when (t) {
            ManeuverType.ARRIVE, ManeuverType.VIA -> {
                val p = paint(Color.WHITE, s * 0.07f)
                c.drawLine(s * 0.35f, s * 0.15f, s * 0.35f, s * 0.88f, p)
                val f = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
                c.drawPath(Path().apply { moveTo(s * 0.37f, s * 0.15f); lineTo(s * 0.8f, s * 0.3f); lineTo(s * 0.37f, s * 0.46f); close() }, f)
            }
            ManeuverType.UTURN -> {
                val p = paint(Color.WHITE, s * 0.13f)
                c.drawPath(Path().apply {
                    moveTo(s * 0.62f, s * 0.88f); lineTo(s * 0.62f, s * 0.42f)
                    arcTo(RectF(s * 0.3f, s * 0.22f, s * 0.62f, s * 0.6f), 0f, -180f); lineTo(s * 0.3f, s * 0.6f)
                }, p)
                val f = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
                c.drawPath(Path().apply { moveTo(s * 0.3f, s * 0.8f); lineTo(s * 0.16f, s * 0.6f); lineTo(s * 0.44f, s * 0.6f); close() }, f)
            }
            ManeuverType.ROUNDABOUT, ManeuverType.LEAVE_ROUNDABOUT -> {
                c.drawCircle(s / 2, s * 0.5f, s * 0.18f, paint(Color.WHITE, s * 0.07f))
                drawArrow(c, s / 2, s * 0.5f, s * 0.95f, turnAngle ?: 0, Color.WHITE)
            }
            else -> drawArrow(c, s / 2, s * 0.5f, s * 0.95f, angleOf(t, turnAngle), Color.WHITE)
        }
    }

    /** Angle d'une indication de voie OSM (left, slight_right, through…). */
    fun laneAngle(ind: String): Int = when (ind.trim()) {
        "left" -> -90; "slight_left", "merge_to_left" -> -45; "sharp_left" -> -135
        "right" -> 90; "slight_right", "merge_to_right" -> 45; "sharp_right" -> 135
        "reverse" -> -180
        else -> 0
    }

    /** Schéma des voies : une flèche par voie, en blanc les voies à prendre, en gris les autres. */
    fun lanes(lanes: List<Lane>): IconCompat {
        val n = lanes.size.coerceAtLeast(1)
        val cell = 96
        return canvasIcon(cell * n, cell) { c ->
            lanes.forEachIndexed { i, l ->
                val color = if (l.active) Color.WHITE else Color.argb(150, 160, 160, 160)
                val inds = l.indications.ifEmpty { listOf("through") }
                inds.forEach { drawArrow(c, cell * i + cell / 2f, cell / 2f, cell * 0.85f, laneAngle(it).coerceIn(-135, 135), color) }
            }
        }
    }

    /** Bouton « recentrer » (cible). */
    fun recenter(): IconCompat = canvasIcon(96, 96) { c ->
        val p = paint(Color.WHITE, 8f)
        c.drawCircle(48f, 48f, 26f, p)
        c.drawLine(48f, 6f, 48f, 22f, p); c.drawLine(48f, 74f, 48f, 90f, p)
        c.drawLine(6f, 48f, 22f, 48f, p); c.drawLine(74f, 48f, 90f, 48f, p)
        c.drawCircle(48f, 48f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
    }

    /** Boutons zoom (+ / −). */
    fun zoom(plus: Boolean): IconCompat = canvasIcon(96, 96) { c ->
        val p = paint(Color.WHITE, 10f)
        c.drawLine(20f, 48f, 76f, 48f, p)
        if (plus) c.drawLine(48f, 20f, 48f, 76f, p)
    }
}
