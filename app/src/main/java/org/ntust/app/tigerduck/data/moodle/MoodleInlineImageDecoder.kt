package org.ntust.app.tigerduck.data.moodle

import android.graphics.ImageDecoder
import android.graphics.PixelFormat
import android.util.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.ntust.app.tigerduck.files.RasterImage
import org.ntust.app.tigerduck.network.moodle.MoodleInlineImage
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/**
 * An image of course page text as its page draws it: only a picture its own bytes say is one
 * ([RasterImage]), at most [MoodleInlineImage.PIXEL_LIMIT] on its long side as sent, read at most
 * the width it is drawn at (`maxPixelSize`), so a tall image stays sharp and a wide one costs no
 * more than its width needs, its EXIF orientation applied. Ported from iOS
 * `MoodleFileTransfer.decodedImage`, which fits the long side instead.
 */
object MoodleInlineImageDecoder : MoodleInlineImageDecoding {

    /**
     * The pixels [bytes] decode to at most [maxWidth] wide, from the header alone: no pixel is
     * decoded. Read by the decoder [decode] uses, its EXIF orientation applied as there, so a photo
     * kept on its side and shown upright is measured upright.
     */
    override fun pixels(bytes: ByteArray, maxWidth: Int): Long? {
        val (width, height) = bounds(bytes) ?: return null
        val (targetWidth, targetHeight) = targetSize(width, height, maxWidth)
        return targetWidth.toLong() * targetHeight
    }

    override fun decode(bytes: ByteArray, maxWidth: Int): ImageBitmap? {
        if (RasterImage.of(bytes) == null) return null
        return runCatching {
            ImageDecoder.decodeBitmap(source(bytes)) { decoder, info, _ ->
                // Read from the header, before any pixel: a picture past the cap is never decoded.
                if (!fits(info.size.width, info.size.height)) throw IllegalArgumentException("image size")
                val (width, height) = targetSize(info.size.width, info.size.height, maxWidth)
                decoder.setTargetSize(width, height)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                // 8 bits a channel, ARGB_8888, as the page's budget counts it: by default a 16-bit
                // PNG decodes to RGBA_F16, twice the bytes. The low-RAM policy keeps it to 8 bits,
                // and would make an opaque picture RGB_565, which a post-process that changes
                // nothing keeps from it.
                decoder.memorySizePolicy = ImageDecoder.MEMORY_POLICY_LOW_RAM
                decoder.setPostProcessor { PixelFormat.UNKNOWN }
            }.asImageBitmap()
        }.getOrNull()
    }

    /**
     * [bytes]' size as shown, its EXIF orientation applied, for a picture of the kinds this decodes
     * within the cap; else null. The cap holds the long side, which a turn keeps.
     */
    private fun bounds(bytes: ByteArray): Pair<Int, Int>? {
        if (RasterImage.of(bytes) == null) return null
        val read = runCatching { ImageDecoder.decodeBitmap(source(bytes)) { _, info, _ -> throw HeaderRead(info.size) } }
        val size = (read.exceptionOrNull() as? HeaderRead)?.size ?: return null
        return (size.width to size.height).takeIf { (width, height) -> fits(width, height) }
    }

    private fun source(bytes: ByteArray) = ImageDecoder.createSource(ByteBuffer.wrap(bytes))

    /** Ends a decode once its header is read, which is all [bounds] asks of it: no pixel is decoded. */
    private class HeaderRead(val size: Size) : RuntimeException(null, null, false, false)

    /** A picture of [width] by [height] at most [maxWidth] wide, never larger than sent. */
    private fun targetSize(width: Int, height: Int, maxWidth: Int): Pair<Int, Int> {
        val scale = minOf(1f, maxWidth.coerceIn(1, MoodleInlineImage.PIXEL_LIMIT).toFloat() / width)
        return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
    }

    private fun fits(width: Int, height: Int): Boolean =
        width > 0 && height > 0 && maxOf(width, height) <= MoodleInlineImage.PIXEL_LIMIT
}
