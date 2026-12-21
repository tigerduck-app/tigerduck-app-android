package org.ntust.app.tigerduck.data.moodle

import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.network.moodle.MoodleCourseApi
import org.ntust.app.tigerduck.util.logSummary
import java.util.concurrent.atomic.AtomicLong

/** What became of an image of page text: its bitmap, or why there is none. */
sealed interface MoodleInlineImageResult {
    data class Loaded(val image: ImageBitmap) : MoodleInlineImageResult

    /** It would take more bytes than the page has left; never decoded. */
    data object OverBudget : MoodleInlineImageResult

    data object Failed : MoodleInlineImageResult
}

/**
 * The bytes one page's decoded images may take together, safe from any thread. Each image takes
 * what its header says its bitmap takes before it is decoded ([reserve]), all or none, so loads
 * side by side never decode more than there is between them.
 */
class MoodleImageBudget(private val limit: Long) {
    private val used = AtomicLong()

    /** The bytes not taken yet. */
    val left: Long get() = limit - used.get()

    /** Takes [bytes] of what is left, or none when that is less. */
    fun reserve(bytes: Long): Boolean {
        while (true) {
            val now = used.get()
            if (bytes > limit - now) return false
            if (used.compareAndSet(now, now + bytes)) return true
        }
    }

    /** Gives back [bytes] taken before. */
    fun release(bytes: Long) {
        used.addAndGet(-bytes)
    }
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
 * in, and dropped when it lands after a sign-out. Images download side by side but decode one at a
 * time in the whole app ([decodes]), so the full-size bitmap a decoder may make before it resizes
 * a picture is never more than one at the cap. An image takes the bytes its header says its
 * bitmap takes, 4 a pixel, from the page's [MoodleImageBudget] before it is decoded, and is never
 * decoded when they are not left; decoded, it keeps what its bitmap really takes, and one that is
 * not kept gives them back. A failed one is [MoodleInlineImageResult.Failed], which the page
 * shows as a link to it.
 */
internal class MoodleInlineImageLoader(
    private val api: MoodleCourseApi,
    private val isCurrent: () -> Boolean,
    private val decoding: MoodleInlineImageDecoding,
    /** Where images are decoded, off the main thread. */
    private val background: CoroutineDispatcher,
    /**
     * The one decode at a time, every course's: ImageDecoder may decode a picture at full size into
     * a bitmap of its own before it resizes it, as Android 14's does for a PNG shrunk by less than half.
     */
    private val decodes: Semaphore = DECODES,
) {
    suspend fun load(url: String, maxPixelSize: Int, budget: MoodleImageBudget = MoodleImageBudget(Long.MAX_VALUE)): MoodleInlineImageResult {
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
        // What the image holds of the budget, given back unless it reaches the page: on a failure,
        // a sign-out, or the page gone while it decoded.
        var held = 0L
        try {
            // The download is let go once this returns: only the bitmap, if any, is kept.
            val result = decodes.withPermit { withContext(background) { decoded(bytes, maxPixelSize, budget) { held = it } } }
            if (result !is MoodleInlineImageResult.Loaded) return result
            if (!isCurrent()) return MoodleInlineImageResult.Failed
            held = 0
            return result
        } finally {
            budget.release(held)
        }
    }

    /**
     * [bytes] decoded at most [maxWidth] wide once [budget] grants what their header says the
     * bitmap takes, then settled to what it really takes; [hold] is told what the image holds at
     * each step.
     */
    private fun decoded(bytes: ByteArray, maxWidth: Int, budget: MoodleImageBudget, hold: (Long) -> Unit): MoodleInlineImageResult {
        val estimate = (decoding.pixels(bytes, maxWidth) ?: return MoodleInlineImageResult.Failed) * BYTES_PER_PIXEL
        if (!budget.reserve(estimate)) return MoodleInlineImageResult.OverBudget
        hold(estimate)
        val image = decoding.decode(bytes, maxWidth) ?: return MoodleInlineImageResult.Failed
        // A bitmap of a config wider than ARGB_8888, should a device still make one, is counted as it is.
        val actual = image.asAndroidBitmap().allocationByteCount.toLong()
        // What the estimate overstated is given back; what it understated is taken, or the image let go.
        if (actual > estimate && !budget.reserve(actual - estimate)) return MoodleInlineImageResult.OverBudget
        if (actual < estimate) budget.release(estimate - actual)
        hold(actual)
        return MoodleInlineImageResult.Loaded(image)
    }

    private companion object {
        const val TAG = "MoodleInlineImages"

        /** ARGB_8888, which [MoodleInlineImageDecoder] decodes to. */
        const val BYTES_PER_PIXEL = 4L

        val DECODES = Semaphore(1)
    }
}
