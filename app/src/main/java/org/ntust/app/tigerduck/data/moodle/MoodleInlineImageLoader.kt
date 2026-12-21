package org.ntust.app.tigerduck.data.moodle

import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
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

    /** It would take more pixels than the page has left; never decoded. */
    data object OverBudget : MoodleInlineImageResult

    data object Failed : MoodleInlineImageResult
}

/**
 * The pixels one page's decoded images may take together, safe from any thread. Each image takes
 * what its header says it decodes to before it is decoded ([reserve]), all or none, so loads side
 * by side never decode more than there is between them.
 */
class MoodlePixelBudget(private val limit: Long) {
    private val used = AtomicLong()

    /** The pixels not taken yet. */
    val left: Long get() = limit - used.get()

    /** Takes [pixels] of what is left, or none when that is less. */
    fun reserve(pixels: Long): Boolean {
        while (true) {
            val now = used.get()
            if (pixels > limit - now) return false
            if (used.compareAndSet(now, now + pixels)) return true
        }
    }

    /** Gives back [pixels] taken before. */
    fun release(pixels: Long) {
        used.addAndGet(-pixels)
    }
}

/**
 * The pixels an image of page text takes: at most [whileDecoding] as it decodes, since the decoder
 * may read the whole picture into a bitmap of its own before it resizes it, and [decoded] in the
 * bitmap it is drawn from.
 */
data class MoodleImagePixels(val whileDecoding: Long, val decoded: Long)

/** How an image of page text is measured and decoded; [MoodleInlineImageDecoder] on a device. */
interface MoodleInlineImageDecoding {
    /** What decoding [bytes] at most [maxWidth] wide takes, read from their header alone; null for no picture this decodes. */
    fun pixels(bytes: ByteArray, maxWidth: Int): MoodleImagePixels?

    fun decode(bytes: ByteArray, maxWidth: Int): ImageBitmap?

    companion object {
        /** Decodes nothing, for a store with no images. */
        val NONE = object : MoodleInlineImageDecoding {
            override fun pixels(bytes: ByteArray, maxWidth: Int): MoodleImagePixels? = null
            override fun decode(bytes: ByteArray, maxWidth: Int): ImageBitmap? = null
        }
    }
}

/**
 * The images of a course's page text for the page that shows them, as iOS
 * `MoodleCourseStore.inlineImage`: asked for only while the account that opened the page is signed
 * in, and dropped when it lands after a sign-out. Images download side by side but decode one at a
 * time in the whole app ([decodes]). An image takes what its header says decoding it takes from
 * the page's [MoodlePixelBudget] before it is decoded, the whole picture, and is never decoded when
 * that is not left; decoded, it keeps its bitmap's, and one that is not kept gives them back. A
 * failed one is [MoodleInlineImageResult.Failed], which the page shows as a link to it.
 */
internal class MoodleInlineImageLoader(
    private val api: MoodleCourseApi,
    private val isCurrent: () -> Boolean,
    private val decoding: MoodleInlineImageDecoding,
    /** Where images are decoded, off the main thread. */
    private val background: CoroutineDispatcher,
    /** The one decode at a time, every course's: each may hold a whole picture besides its bitmap. */
    private val decodes: Semaphore = DECODES,
) {
    suspend fun load(url: String, maxPixelSize: Int, budget: MoodlePixelBudget = MoodlePixelBudget(Long.MAX_VALUE)): MoodleInlineImageResult {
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
     * [bytes] decoded at most [maxWidth] wide once [budget] grants the pixels their header says
     * decoding takes, then settled to the bitmap's own; [hold] is told what the image holds at each step.
     */
    private fun decoded(bytes: ByteArray, maxWidth: Int, budget: MoodlePixelBudget, hold: (Long) -> Unit): MoodleInlineImageResult {
        val pixels = decoding.pixels(bytes, maxWidth)?.whileDecoding ?: return MoodleInlineImageResult.Failed
        if (!budget.reserve(pixels)) return MoodleInlineImageResult.OverBudget
        hold(pixels)
        val image = decoding.decode(bytes, maxWidth) ?: return MoodleInlineImageResult.Failed
        val actual = image.width.toLong() * image.height
        // The whole picture's pixels go back once it is resized; what the header understated is
        // taken, or the image let go.
        if (actual > pixels && !budget.reserve(actual - pixels)) return MoodleInlineImageResult.OverBudget
        if (actual < pixels) budget.release(pixels - actual)
        hold(actual)
        return MoodleInlineImageResult.Loaded(image)
    }

    private companion object {
        const val TAG = "MoodleInlineImages"

        val DECODES = Semaphore(1)
    }
}
