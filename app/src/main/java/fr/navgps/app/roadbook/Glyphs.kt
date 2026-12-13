package fr.navgps.app.roadbook

/**
 * Symboles vectoriels du carnet de route, dans une boîte de 24 × 24 (y vers le bas, comme en SVG).
 * Dessinées dans le carnet de route PDF.
 */
object Glyphs {
    sealed class Op {
        data class M(val x: Double, val y: Double) : Op()
        data class L(val x: Double, val y: Double) : Op()
        data class C(val x1: Double, val y1: Double, val x2: Double, val y2: Double, val x: Double, val y: Double) : Op()
        object Z : Op()
    }

    /** [fill] : forme pleine, sinon trait d'épaisseur [width]. [knock] : dessinée avec la couleur du fond (évidement). */
    data class Shape(val ops: List<Op>, val fill: Boolean, val width: Double = 2.6, val knock: Boolean = false)

    /** Mini-langage de chemins : « M 12 20 L 12 7 C ... Z ». */
    private fun p(d: String): List<Op> {
        val t = d.trim().split(Regex("[\\s,]+"))
        val out = ArrayList<Op>(); var i = 0
        fun n() = t[i++].toDouble()
        while (i < t.size) {
            when (t[i++]) {
                "M" -> out += Op.M(n(), n())
                "L" -> out += Op.L(n(), n())
                "C" -> out += Op.C(n(), n(), n(), n(), n(), n())
                "Z" -> out += Op.Z
            }
        }
        return out
    }

    private fun circle(cx: Double, cy: Double, r: Double): List<Op> {
        val k = 0.5523 * r
        return listOf(
            Op.M(cx + r, cy),
            Op.C(cx + r, cy + k, cx + k, cy + r, cx, cy + r),
            Op.C(cx - k, cy + r, cx - r, cy + k, cx - r, cy),
            Op.C(cx - r, cy - k, cx - k, cy - r, cx, cy - r),
            Op.C(cx + k, cy - r, cx + r, cy - k, cx + r, cy),
            Op.Z,
        )
    }

    private fun mirror(shapes: List<Shape>): List<Shape> = shapes.map { s ->
        s.copy(ops = s.ops.map { o ->
            when (o) {
                is Op.M -> Op.M(24 - o.x, o.y)
                is Op.L -> Op.L(24 - o.x, o.y)
                is Op.C -> Op.C(24 - o.x1, o.y1, 24 - o.x2, o.y2, 24 - o.x, o.y)
                Op.Z -> Op.Z
            }
        })
    }

    private val RIGHT = listOf(Shape(p("M 7 21 L 7 13 C 7 11.5 8 10.5 9.5 10.5 L 15 10.5"), false), Shape(p("M 14 5 L 21 10.5 L 14 16 Z"), true))
    private val SLIGHT_RIGHT = listOf(Shape(p("M 9 21 L 9 14 L 15.5 7.5"), false), Shape(p("M 12.5 4.5 L 19.5 4.5 L 19.5 11.5 Z"), true))
    private val SHARP_RIGHT = listOf(Shape(p("M 8 21 L 8 7 L 15.5 14.5"), false), Shape(p("M 19.5 11 L 19.5 19 L 11.5 19 Z"), true))
    private val KEEP_RIGHT = listOf(Shape(p("M 10 14 L 5 9"), false, 1.6), Shape(p("M 10 21 L 10 14 L 16 8"), false),
        Shape(p("M 13 4.5 L 20 4.5 L 20 11.5 Z"), true))

    fun shapes(g: Glyph): List<Shape> = when (g) {
        Glyph.DEPART -> listOf(Shape(circle(12.0, 12.0, 8.0), false, 2.2), Shape(circle(12.0, 12.0, 4.5), true))
        Glyph.STRAIGHT -> listOf(Shape(p("M 12 21 L 12 8"), false), Shape(p("M 6 11 L 12 3 L 18 11 Z"), true))
        Glyph.RIGHT -> RIGHT
        Glyph.LEFT -> mirror(RIGHT)
        Glyph.SLIGHT_RIGHT -> SLIGHT_RIGHT
        Glyph.SLIGHT_LEFT -> mirror(SLIGHT_RIGHT)
        Glyph.SHARP_RIGHT -> SHARP_RIGHT
        Glyph.SHARP_LEFT -> mirror(SHARP_RIGHT)
        Glyph.KEEP_RIGHT -> KEEP_RIGHT
        Glyph.KEEP_LEFT -> mirror(KEEP_RIGHT)
        Glyph.UTURN -> listOf(Shape(p("M 16 21 L 16 10 C 16 5 8 5 8 10 L 8 13"), false), Shape(p("M 3.5 12.5 L 12.5 12.5 L 8 19 Z"), true))
        Glyph.ROUNDABOUT -> listOf(Shape(circle(12.0, 11.0, 5.0), false, 2.4), Shape(p("M 12 22 L 12 16"), false),
            Shape(p("M 15.5 7.5 L 18.5 4.5"), false), Shape(p("M 15 3 L 21.5 2.5 L 21 9 Z"), true))
        Glyph.FLAG -> listOf(Shape(p("M 6 22 L 6 3"), false, 2.4), Shape(p("M 6 3 L 19.5 7.5 L 6 12 Z"), true))
        Glyph.PIN -> listOf(Shape(p("M 12 22 C 12 22 5 14 5 9.5 C 5 5.4 8.1 2.5 12 2.5 C 15.9 2.5 19 5.4 19 9.5 C 19 14 12 22 12 22 Z"), true),
            Shape(circle(12.0, 9.5, 2.8), true, knock = true))
        Glyph.CUP -> listOf(Shape(p("M 5 9 L 17 9 L 16 17 C 16 19 14.5 20 13 20 L 9 20 C 7.5 20 6 19 6 17 Z"), true),
            Shape(p("M 16.8 11 C 21 11 21 16 16.3 16"), false, 2.0), Shape(p("M 9 3 L 9 6.5"), false, 1.8), Shape(p("M 13 3 L 13 6.5"), false, 1.8))
        Glyph.TREE -> listOf(Shape(p("M 12 2 L 18.5 11.5 L 5.5 11.5 Z"), true), Shape(p("M 12 6.5 L 20 17.5 L 4 17.5 Z"), true),
            Shape(p("M 10.6 17 L 13.4 17 L 13.4 22 L 10.6 22 Z"), true))
        Glyph.PUMP -> listOf(Shape(p("M 4.5 4 L 13.5 4 L 13.5 21 L 4.5 21 Z"), true), Shape(p("M 6.5 6.5 L 11.5 6.5 L 11.5 10.5 L 6.5 10.5 Z"), true, knock = true),
            Shape(p("M 13.5 9 L 16.5 9 L 17.5 11 L 17.5 17 C 17.5 19.5 20.5 19.5 20.5 17 L 20.5 8 L 18 5.5"), false, 1.8))
        Glyph.BOLT -> listOf(Shape(p("M 13.5 2 L 4.5 13.5 L 11 13.5 L 9.5 22 L 19.5 9.5 L 13 9.5 Z"), true))
        Glyph.TOLL -> listOf(Shape(p("M 2.5 19.5 L 21.5 19.5"), false, 2.0))
        Glyph.DANGER -> listOf(Shape(p("M 12 3 L 22 20.5 L 2 20.5 Z"), false, 2.2), Shape(p("M 10.9 8.5 L 13.1 8.5 L 12.6 15 L 11.4 15 Z"), true),
            Shape(circle(12.0, 17.6, 1.25), true))
        Glyph.CAMERA -> listOf(Shape(p("M 2.5 8 L 16 8 L 16 17.5 L 2.5 17.5 Z"), true), Shape(p("M 16 11 L 21.5 8 L 21.5 17.5 L 16 14.5 Z"), true),
            Shape(circle(7.0, 12.75, 2.2), true, knock = true))
    }

    /** Texte à poser au centre du symbole (péage : « € », rond-point : numéro de sortie). */
    fun label(g: Glyph, exit: Int): String? = when {
        g == Glyph.TOLL -> "€"
        g == Glyph.ROUNDABOUT && exit > 0 -> "$exit"
        else -> null
    }

}
