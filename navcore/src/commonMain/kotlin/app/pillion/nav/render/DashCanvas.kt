package app.pillion.nav.render

enum class TextAlign { LEFT, CENTER, RIGHT }

/**
 * The minimal 2-D drawing surface the dash renderer needs. Implemented by Java2D in the simulator
 * and (planned) CoreGraphics on iOS — CPU-only APIs that keep working while the app is backgrounded
 * (Metal/GPU work is not permitted in the background on iOS). Colours are 0xAARRGGBB.
 */
interface DashCanvas {
    val width: Int
    val height: Int
    fun fillRect(x: Float, y: Float, w: Float, h: Float, color: Int)
    fun fillRoundRect(x: Float, y: Float, w: Float, h: Float, radius: Float, color: Int)
    fun polyline(xs: FloatArray, ys: FloatArray, n: Int, width: Float, color: Int)
    fun fillPolygon(xs: FloatArray, ys: FloatArray, n: Int, color: Int)
    fun fillCircle(cx: Float, cy: Float, r: Float, color: Int)
    fun strokeCircle(cx: Float, cy: Float, r: Float, width: Float, color: Int)
    /** Draws text with its baseline at [y]. */
    fun text(s: String, x: Float, y: Float, sizePx: Float, color: Int, bold: Boolean, align: TextAlign = TextAlign.LEFT)
    fun textWidth(s: String, sizePx: Float, bold: Boolean): Float
    fun clip(x: Float, y: Float, w: Float, h: Float)
    fun resetClip()
}

/** Shorten [s] with an ellipsis so it fits in [maxW] pixels. */
fun DashCanvas.fit(s: String, sizePx: Float, bold: Boolean, maxW: Float): String {
    if (textWidth(s, sizePx, bold) <= maxW) return s
    var n = s.length
    while (n > 1 && textWidth(s.take(n) + "…", sizePx, bold) > maxW) n--
    return s.take(n).trimEnd() + "…"
}
