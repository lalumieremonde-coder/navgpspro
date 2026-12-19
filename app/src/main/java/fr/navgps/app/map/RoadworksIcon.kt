package fr.navgps.app.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path

/**
 * Panneau « travaux » jaune et noir : triangle jaune bordé de noir, ouvrier qui pellette et tas de terre.
 * Dessiné en vectoriel (carte et fenêtres), net à toutes les tailles.
 */
object RoadworksIcon {
    private const val YELLOW = 0xFFFFC400.toInt()

    fun draw(cv: Canvas, w: Float, h: Float) {
        val s = minOf(w, h)
        val ox = (w - s) / 2; val oy = (h - s) / 2
        fun x(v: Float) = ox + v * s
        fun y(v: Float) = oy + v * s
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
        // Triangle : contour blanc (visible sur carte sombre), bord noir épais, fond jaune
        val tri = Path().apply { moveTo(x(0.5f), y(0.04f)); lineTo(x(0.97f), y(0.9f)); lineTo(x(0.03f), y(0.9f)); close() }
        p.style = Paint.Style.STROKE; p.color = Color.WHITE; p.strokeWidth = s * 0.1f; cv.drawPath(tri, p)
        p.style = Paint.Style.FILL; p.color = Color.BLACK; cv.drawPath(tri, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.07f; cv.drawPath(tri, p)
        val inner = Path().apply { moveTo(x(0.5f), y(0.2f)); lineTo(x(0.83f), y(0.81f)); lineTo(x(0.17f), y(0.81f)); close() }
        p.style = Paint.Style.FILL; p.color = YELLOW; cv.drawPath(inner, p)
        p.color = Color.BLACK
        // Tas de terre
        cv.drawPath(Path().apply { moveTo(x(0.56f), y(0.79f)); quadTo(x(0.67f), y(0.6f), x(0.78f), y(0.79f)); close() }, p)
        // Ouvrier : tête, corps penché, jambes, bras et pelle
        cv.drawCircle(x(0.42f), y(0.42f), s * 0.045f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.055f
        cv.drawLine(x(0.41f), y(0.49f), x(0.37f), y(0.63f), p)       // corps
        cv.drawLine(x(0.37f), y(0.63f), x(0.31f), y(0.78f), p)       // jambe arrière
        cv.drawLine(x(0.37f), y(0.63f), x(0.45f), y(0.78f), p)       // jambe avant
        p.strokeWidth = s * 0.04f
        cv.drawLine(x(0.40f), y(0.53f), x(0.52f), y(0.62f), p)       // bras
        cv.drawLine(x(0.46f), y(0.52f), x(0.6f), y(0.73f), p)        // manche de pelle
        p.style = Paint.Style.FILL
        cv.drawPath(Path().apply { moveTo(x(0.57f), y(0.7f)); lineTo(x(0.65f), y(0.69f)); lineTo(x(0.63f), y(0.77f)); close() }, p)
    }

    fun bitmap(sizePx: Int): Bitmap {
        val b = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        draw(Canvas(b), sizePx.toFloat(), sizePx.toFloat())
        return b
    }
}
