package org.ntust.app.tigerduck.data.moodle

import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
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

    /** The pixels [bytes] decode to at most [maxWidth] wide, from the header alone: no pixel is decoded. */
    override fun pixels(bytes: ByteArray, maxWidth: Int): Long? {
        val (width, height) = bounds(bytes) ?: return null
        val (targetWidth, targetHeight) = targetSize(width, height, maxWidth)
        return targetWidth.toLong() * targetHeight
    }

    override fun decode(bytes: ByteArray, maxWidth: Int): ImageBitmap? {
        // The header alone first, so a picture past the cap is never decoded.
        bounds(bytes) ?: return null
        return runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                if (!fits(info.size.width, info.size.height)) throw IllegalArgumentException("image size")
                val (width, height) = targetSize(info.size.width, info.size.height, maxWidth)
                decoder.setTargetSize(width, height)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }.asImageBitmap()
        }.getOrNull()
    }

    /** [bytes]' size as sent, for a picture of the kinds this decodes within the cap; else null. */
    private fun bounds(bytes: ByteArray): Pair<Int, Int>? {
        if (RasterImage.of(bytes) == null) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return (bounds.outWidth to bounds.outHeight).takeIf { (width, height) -> fits(width, height) }
    }

    /** A picture of [width] by [height] at most [maxWidth] wide, never larger than sent. */
    private fun targetSize(width: Int, height: Int, maxWidth: Int): Pair<Int, Int> {
        val scale = minOf(1f, maxWidth.coerceIn(1, MoodleInlineImage.PIXEL_LIMIT).toFloat() / width)
        return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
    }

    private fun fits(width: Int, height: Int): Boolean =
        width > 0 && height > 0 && maxOf(width, height) <= MoodleInlineImage.PIXEL_LIMIT
}
