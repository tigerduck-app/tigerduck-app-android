package org.ntust.app.tigerduck.data.moodle

import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.network.moodle.MoodleCourseApi
import org.ntust.app.tigerduck.util.logSummary

/** What became of an image of page text: its bitmap, or why there is none. */
sealed interface MoodleInlineImageResult {
    data class Loaded(val image: ImageBitmap) : MoodleInlineImageResult

    /** It would take more pixels than the page has left; never decoded. */
    data object OverBudget : MoodleInlineImageResult

    data object Failed : MoodleInlineImageResult
}

/** How an image of page text is measured and decoded; [MoodleInlineImageDecoder] on a device. */
interface MoodleInlineImageDecoding {
    /** The pixels [bytes] decode to at most [maxWidth] wide, read from their header alone; null for no picture this decodes. */
    fun pixels(bytes: ByteArray, maxWidth: Int): Long?

    fun decode(bytes: ByteArray, maxWidth: Int): ImageBitmap?

    companion object {
        /** Decodes nothing, for a store with no images. */
        val NONE = object : MoodleInlineImageDecoding {
            override fun pixels(bytes: ByteArray, maxWidth: Int): Long? = null
            override fun decode(bytes: ByteArray, maxWidth: Int): ImageBitmap? = null
        }
    }
}

/**
 * The images of a course's page text for the page that shows them, as iOS
 * `MoodleCourseStore.inlineImage`: asked for only while the account that opened the page is signed
 * in, and dropped when it lands after a sign-out. An image whose header says it would take more
 * pixels than the page has left is never decoded. A failed one is [MoodleInlineImageResult.Failed],
 * which the page shows as a link to it.
 */
internal class MoodleInlineImageLoader(
    private val api: MoodleCourseApi,
    private val isCurrent: () -> Boolean,
    private val decoding: MoodleInlineImageDecoding,
    /** Where images are decoded, off the main thread. */
    private val background: CoroutineDispatcher,
) {
    suspend fun load(url: String, maxPixelSize: Int, pixelAllowance: Long = Long.MAX_VALUE): MoodleInlineImageResult {
        if (!isCurrent()) return MoodleInlineImageResult.Failed
        val bytes = try {
            api.inlineImage(url, isCurrent)
        } catch (e: CancellationException) {
            // The page that asked has gone, or the account signed out before the image went out.
            currentCoroutineContext().ensureActive()
            return MoodleInlineImageResult.Failed
        } catch (e: Exception) {
            Log.w(TAG, "page image not loaded: ${e.logSummary()}")
            return MoodleInlineImageResult.Failed
        }
        // The download is let go once this returns: only the bitmap, if any, is kept.
        val result = withContext(background) { measuredAndDecoded(bytes, maxPixelSize, pixelAllowance) }
        return if (result is MoodleInlineImageResult.Loaded && !isCurrent()) MoodleInlineImageResult.Failed else result
    }

    /** [bytes] decoded at most [maxWidth] wide, unless their header says that takes more than [pixelAllowance] pixels. */
    private fun measuredAndDecoded(bytes: ByteArray, maxWidth: Int, pixelAllowance: Long): MoodleInlineImageResult {
        val pixels = decoding.pixels(bytes, maxWidth) ?: return MoodleInlineImageResult.Failed
        if (pixels > pixelAllowance) return MoodleInlineImageResult.OverBudget
        return decoding.decode(bytes, maxWidth)?.let(MoodleInlineImageResult::Loaded) ?: MoodleInlineImageResult.Failed
    }

    private companion object {
        const val TAG = "MoodleInlineImages"
    }
}
