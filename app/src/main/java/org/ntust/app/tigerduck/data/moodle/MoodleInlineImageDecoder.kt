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
object MoodleInlineImageDecoder {

    fun decode(bytes: ByteArray, maxPixelSize: Int): ImageBitmap? {
        if (RasterImage.of(bytes) == null) return null
        // The header alone first, so a picture past the cap is never decoded.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (!fits(bounds.outWidth, bounds.outHeight)) return null
        val target = maxPixelSize.coerceIn(1, MoodleInlineImage.PIXEL_LIMIT)
        return runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                val width = info.size.width
                val height = info.size.height
                if (!fits(width, height)) throw IllegalArgumentException("image size")
                val scale = minOf(1f, target.toFloat() / width)
                decoder.setTargetSize((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }.asImageBitmap()
        }.getOrNull()
    }

    private fun fits(width: Int, height: Int): Boolean =
        width > 0 && height > 0 && maxOf(width, height) <= MoodleInlineImage.PIXEL_LIMIT
}
