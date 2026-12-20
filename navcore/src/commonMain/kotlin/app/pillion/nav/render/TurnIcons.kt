package app.pillion.nav.render

import app.pillion.nav.geo.Geo
import app.pillion.nav.route.ManeuverType
import kotlin.math.cos
import kotlin.math.sin

/** Vector maneuver arrows, drawn from primitives so they stay crisp at any size on the TFT. */
object TurnIcons {
    /** Turn angle in degrees (0 = straight, +right, −left) used to draw each maneuver. */
    fun angle(t: ManeuverType): Double = when (t) {
        ManeuverType.SLIGHT_LEFT, ManeuverType.KEEP_LEFT -> -40.0
        ManeuverType.SLIGHT_RIGHT, ManeuverType.KEEP_RIGHT -> 40.0
        ManeuverType.EXIT_LEFT -> -50.0
        ManeuverType.EXIT_RIGHT -> 50.0
        ManeuverType.LEFT -> -90.0
        ManeuverType.RIGHT -> 90.0
        ManeuverType.SHARP_LEFT -> -135.0
        ManeuverType.SHARP_RIGHT -> 135.0
        else -> 0.0
    }

    fun draw(c: DashCanvas, t: ManeuverType, cx: Float, cy0: Float, size: Float, color: Int, exitNumber: Int) {
        val sw = size * 0.14f
        // Centre the glyph's visible ink (not its drawing origin) on cy, so every arrow sits mid-box.
        val cy = cy0 - inkMid(t, exitNumber) * size
        when {
            t.isArrival -> pin(c, cx, cy, size, color)
            t == ManeuverType.UTURN_LEFT || t == ManeuverType.UTURN_RIGHT -> uturn(c, cx, cy, size, sw, color, t == ManeuverType.UTURN_LEFT)
            t == ManeuverType.ROUNDABOUT || t == ManeuverType.ROUNDABOUT_EXIT -> roundabout(c, cx, cy, size, sw, color, exitNumber)
            else -> bent(c, cx, cy, size, sw, color, angle(t))
        }
    }

    /** Middle of the glyph's ink, top to bottom, for size 1 drawn at cy = 0. */
    private fun inkMid(t: ManeuverType, exit: Int): Float {
        val sw = 0.14; val hl = sw * 2.0; val hw = sw * 1.6
        fun headYs(ey: Double, a: Double) = listOf(ey - cos(a) * hl, ey + sin(a) * hw, ey - sin(a) * hw)
        val ys: List<Double> = when {
            t.isArrival -> listOf(-0.1 - 0.24, 0.42)
            t == ManeuverType.UTURN_LEFT || t == ManeuverType.UTURN_RIGHT -> listOf(-0.12 - 0.18 - sw / 2, 0.46 + sw / 2)
            t == ManeuverType.ROUNDABOUT || t == ManeuverType.ROUNDABOUT_EXIT -> {
                val deg = if (exit <= 0) 0.0 else (90.0 - (exit - 1) * 90.0).coerceIn(-90.0, 90.0)
                val a = Geo.toRad(deg); val ry = -0.02
                val ey = ry - cos(a) * 0.40
                listOf(ry - 0.2 - sw * 0.4, 0.46 + sw / 2) + headYs(ey, a)
            }
            else -> {
                val deg = angle(t); val a = Geo.toRad(deg)
                val jointY = if (deg == 0.0) 0.05 else 0.08
                val len = if (deg == 0.0) 0.36 else 0.34
                val ey = jointY - cos(a) * len
                listOf(0.46 + sw / 2, jointY - sw / 2, ey) + headYs(ey, a)
            }
        }
        return ((ys.min() + ys.max()) / 2).toFloat()
    }

    private fun bent(c: DashCanvas, cx: Float, cy: Float, size: Float, sw: Float, color: Int, deg: Double) {
        val bottom = cy + size * 0.46f
        val jointY = if (deg == 0.0) cy + size * 0.05f else cy + size * 0.08f
        val len = if (deg == 0.0) size * 0.36f else size * 0.34f
        val a = Geo.toRad(deg)
        // Shift the stem away from the turn so the whole glyph stays centred in its box.
        val shift = (-sin(a) * size * 0.14).toFloat()
        val jx = cx + shift
        val ex = (jx + sin(a) * len).toFloat()
        val ey = (jointY - cos(a) * len).toFloat()
        c.polyline(floatArrayOf(jx, jx, ex), floatArrayOf(bottom, jointY, ey), 3, sw, color)
        head(c, ex, ey, a, sw, color)
    }

    private fun head(c: DashCanvas, x: Float, y: Float, a: Double, sw: Float, color: Int) {
        val ux = sin(a).toFloat(); val uy = (-cos(a)).toFloat() // direction of travel
        val hl = sw * 2.0f; val hw = sw * 1.6f
        c.fillPolygon(
            floatArrayOf(x + ux * hl, x - uy * hw, x + uy * hw),
            floatArrayOf(y + uy * hl, y + ux * hw, y - ux * hw), 3, color,
        )
    }

    private fun uturn(c: DashCanvas, cx: Float, cy: Float, size: Float, sw: Float, color: Int, left: Boolean) {
        val dir = if (left) -1f else 1f
        val x0 = cx - dir * size * 0.18f // stem side
        val x1 = cx + dir * size * 0.18f // return side
        val top = cy - size * 0.12f
        val r = size * 0.18f
        val n = 12
        val xs = FloatArray(n + 3); val ys = FloatArray(n + 3)
        xs[0] = x0; ys[0] = cy + size * 0.46f
        for (i in 0..n) {
            val th = Math_PI * i / n
            xs[i + 1] = (cx - dir * r * cos(th)).toFloat()
            ys[i + 1] = (top - r * sin(th)).toFloat()
        }
        xs[n + 2] = x1; ys[n + 2] = cy + size * 0.12f
        c.polyline(xs, ys, n + 3, sw, color)
        head(c, x1, cy + size * 0.12f, Math_PI, sw, color)
    }

    private fun roundabout(c: DashCanvas, cx: Float, cy: Float, size: Float, sw: Float, color: Int, exit: Int) {
        val r = size * 0.2f
        val ry = cy - size * 0.02f
        c.strokeCircle(cx, ry, r, sw * 0.8f, color)
        c.polyline(floatArrayOf(cx, cx), floatArrayOf(cy + size * 0.46f, ry + r), 2, sw, color)
        // Right-hand traffic (Philippines): counter-clockwise, so exit 1 is to the right.
        val deg = if (exit <= 0) 0.0 else (90.0 - (exit - 1) * 90.0).coerceIn(-90.0, 90.0)
        val a = Geo.toRad(deg)
        val sx = (cx + sin(a) * r).toFloat(); val sy = (ry - cos(a) * r).toFloat()
        val ex = (cx + sin(a) * size * 0.40).toFloat(); val ey = (ry - cos(a) * size * 0.40).toFloat()
        c.polyline(floatArrayOf(sx, ex), floatArrayOf(sy, ey), 2, sw, color)
        head(c, ex, ey, a, sw, color)
        if (exit > 0) c.text(exit.toString(), cx, ry + size * 0.09f, size * 0.24f, color, true, TextAlign.CENTER)
    }

    private fun pin(c: DashCanvas, cx: Float, cy: Float, size: Float, color: Int) {
        val r = size * 0.24f
        val py = cy - size * 0.1f
        c.fillPolygon(
            floatArrayOf(cx - r * 0.85f, cx + r * 0.85f, cx),
            floatArrayOf(py + r * 0.5f, py + r * 0.5f, cy + size * 0.42f), 3, color,
        )
        c.fillCircle(cx, py, r, color)
        c.fillCircle(cx, py, r * 0.4f, 0x66000000)
    }

    private const val Math_PI = kotlin.math.PI
}
