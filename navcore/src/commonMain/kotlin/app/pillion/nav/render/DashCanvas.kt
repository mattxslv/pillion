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
    /** Same, for the [n] points starting at index [from] (lets a renderer keep many paths in one buffer). */
    fun polyline(xs: FloatArray, ys: FloatArray, from: Int, n: Int, width: Float, color: Int) =
        polyline(xs.copyOfRange(from, from + n), ys.copyOfRange(from, from + n), n, width, color)
    fun fillPolygon(xs: FloatArray, ys: FloatArray, n: Int, color: Int)
    fun fillCircle(cx: Float, cy: Float, r: Float, color: Int)
    fun strokeCircle(cx: Float, cy: Float, r: Float, width: Float, color: Int)
    /** Draws text with its baseline at [y]. */
    fun text(s: String, x: Float, y: Float, sizePx: Float, color: Int, bold: Boolean, align: TextAlign = TextAlign.LEFT)
    fun textWidth(s: String, sizePx: Float, bold: Boolean): Float
    fun clip(x: Float, y: Float, w: Float, h: Float)
    fun resetClip()

    /** Text centred on ([cx],[cy]), rotated by [angleRad], with a [halo] outline (map labels). */
    fun textHalo(s: String, cx: Float, cy: Float, sizePx: Float, color: Int, bold: Boolean, angleRad: Float, halo: Int) {
        text(s, cx, cy + sizePx * 0.35f, sizePx, color, bold, TextAlign.CENTER)
    }

    /**
     * Raster map tile at [url] (256×256), mapped to the screen with the affine transform
     * x' = a·x + c·y + e, y' = b·x + d·y + f (tile pixel coordinates), clipped in tile space to the triangle
     * (u0,v0)(u1,v1)(u2,v2) — or, when [quad], to the parallelogram with corners u0v0, u1v1, u2v2.
     * Hosts load tiles asynchronously and skip them until ready.
     */
    fun tile(url: String, u0: Float, v0: Float, u1: Float, v1: Float, u2: Float, v2: Float,
             a: Float, b: Float, c: Float, d: Float, e: Float, f: Float, quad: Boolean) {}
}

/** Shorten [s] with an ellipsis so it fits in [maxW] pixels. */
fun DashCanvas.fit(s: String, sizePx: Float, bold: Boolean, maxW: Float): String {
    if (textWidth(s, sizePx, bold) <= maxW) return s
    var n = s.length
    while (n > 1 && textWidth(s.take(n) + "…", sizePx, bold) > maxW) n--
    return s.take(n).trimEnd() + "…"
}
