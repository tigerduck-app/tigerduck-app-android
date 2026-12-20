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

/**
 * The images of a course's page text for the page that shows them, as iOS
 * `MoodleCourseStore.inlineImage`: asked for only while the account that opened the page is signed
 * in, and dropped when it lands after a sign-out. A failed one is null, which the page shows as a
 * link to it.
 */
internal class MoodleInlineImageLoader(
    private val api: MoodleCourseApi,
    private val isCurrent: () -> Boolean,
    private val decode: (bytes: ByteArray, maxPixelSize: Int) -> ImageBitmap?,
    /** Where images are decoded, off the main thread. */
    private val background: CoroutineDispatcher,
) {
    suspend fun load(url: String, maxPixelSize: Int): ImageBitmap? {
        if (!isCurrent()) return null
        val bytes = try {
            api.inlineImage(url, isCurrent)
        } catch (e: CancellationException) {
            // The page that asked has gone, or the account signed out before the image went out.
            currentCoroutineContext().ensureActive()
            return null
        } catch (e: Exception) {
            Log.w(TAG, "page image not loaded: ${e.logSummary()}")
            return null
        }
        val image = withContext(background) { decode(bytes, maxPixelSize) }
        return image?.takeIf { isCurrent() }
    }

    private companion object {
        const val TAG = "MoodleInlineImages"
    }
}
