package app.pillion.navsim

import app.pillion.nav.render.DashCanvas
import app.pillion.nav.render.TextAlign
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage

/** Bundled Roboto so renders are identical on every OS. */
object Fonts {
    private fun load(name: String): Font =
        Fonts::class.java.getResourceAsStream("/fonts/$name")!!.use { Font.createFont(Font.TRUETYPE_FONT, it) }
    val regular: Font = load("Roboto-Regular.ttf")
    val bold: Font = load("Roboto-Bold.ttf")
    private val cache = HashMap<Pair<Boolean, Float>, Font>()
    fun get(bold: Boolean, size: Float): Font = cache.getOrPut(bold to size) { (if (bold) this.bold else regular).deriveFont(size) }
}

/** [DashCanvas] on a Java2D BufferedImage (CPU rendering, like CoreGraphics on iOS). */
class Java2DCanvas(val image: BufferedImage) : DashCanvas {
    override val width = image.width
    override val height = image.height
    val g: Graphics2D = image.createGraphics().apply {
        setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
    }
    private val strokes = HashMap<Float, BasicStroke>()

    private fun color(c: Int) = Color(c, true)

    override fun fillRect(x: Float, y: Float, w: Float, h: Float, color: Int) {
        g.color = color(color); g.fill(Rectangle2D.Float(x, y, w, h))
    }

    override fun fillRoundRect(x: Float, y: Float, w: Float, h: Float, radius: Float, color: Int) {
        g.color = color(color); g.fill(RoundRectangle2D.Float(x, y, w, h, radius * 2, radius * 2))
    }

    override fun polyline(xs: FloatArray, ys: FloatArray, n: Int, width: Float, color: Int) {
        if (n < 2) return
        val p = Path2D.Float()
        p.moveTo(xs[0], ys[0])
        for (i in 1 until n) p.lineTo(xs[i], ys[i])
        g.color = color(color)
        g.stroke = strokes.getOrPut(width) { BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND) }
        g.draw(p)
    }

    override fun fillPolygon(xs: FloatArray, ys: FloatArray, n: Int, color: Int) {
        val p = Path2D.Float()
        p.moveTo(xs[0], ys[0])
        for (i in 1 until n) p.lineTo(xs[i], ys[i])
        p.closePath()
        g.color = color(color); g.fill(p)
    }

    override fun fillCircle(cx: Float, cy: Float, r: Float, color: Int) {
        g.color = color(color); g.fill(Ellipse2D.Float(cx - r, cy - r, 2 * r, 2 * r))
    }

    override fun strokeCircle(cx: Float, cy: Float, r: Float, width: Float, color: Int) {
        g.color = color(color)
        g.stroke = strokes.getOrPut(width) { BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND) }
        g.draw(Ellipse2D.Float(cx - r, cy - r, 2 * r, 2 * r))
    }

    override fun text(s: String, x: Float, y: Float, sizePx: Float, color: Int, bold: Boolean, align: TextAlign) {
        g.font = Fonts.get(bold, sizePx)
        val w = g.fontMetrics.stringWidth(s)
        val dx = when (align) { TextAlign.LEFT -> 0f; TextAlign.CENTER -> -w / 2f; TextAlign.RIGHT -> -w.toFloat() }
        g.color = color(color)
        g.drawString(s, x + dx, y)
    }

    override fun textWidth(s: String, sizePx: Float, bold: Boolean): Float =
        g.getFontMetrics(Fonts.get(bold, sizePx)).stringWidth(s).toFloat()

    override fun clip(x: Float, y: Float, w: Float, h: Float) { g.clip = Rectangle2D.Float(x, y, w, h) }
    override fun resetClip() { g.clip = null }
}
