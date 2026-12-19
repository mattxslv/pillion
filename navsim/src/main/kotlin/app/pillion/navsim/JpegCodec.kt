package app.pillion.navsim

import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.stream.MemoryCacheImageOutputStream

/**
 * Baseline JPEG encode/decode via ImageIO. Note: ImageIO's quality scale is not identical to
 * CoreImage's on iOS, so byte sizes here are indicative, not exact predictions for the phone.
 */
class JpegCodec {
    private val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
    private val param = writer.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT }

    /** @param detail <1 softens the image (down+up scale) to cut size, like Pillion's iOS "detail" knob. */
    fun encode(src: BufferedImage, quality: Double, detail: Double = 1.0): ByteArray {
        val img = if (detail < 1.0) soften(src, detail) else src
        val out = ByteArrayOutputStream(16 * 1024)
        MemoryCacheImageOutputStream(out).use { ios ->
            writer.output = ios
            param.compressionQuality = quality.toFloat().coerceIn(0.01f, 1f)
            writer.write(null, IIOImage(img, null, null), param)
        }
        return out.toByteArray()
    }

    fun decode(jpeg: ByteArray): BufferedImage? = ImageIO.read(ByteArrayInputStream(jpeg))

    private fun soften(src: BufferedImage, detail: Double): BufferedImage {
        val w = (src.width * detail).toInt().coerceAtLeast(1)
        val h = (src.height * detail).toInt().coerceAtLeast(1)
        val small = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        small.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(src, 0, 0, w, h, null); dispose()
        }
        val back = BufferedImage(src.width, src.height, BufferedImage.TYPE_INT_RGB)
        back.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(small, 0, 0, src.width, src.height, null); dispose()
        }
        return back
    }
}
