package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.app.Application
import android.os.Looper
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.moodle.MoodleInlineImageResult
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A page's images load a few at a time, and none is asked for once the page's pixels are spent. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MoodlePageImagesTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() = scope.cancel()

    private fun link(i: Int) = "https://moodle2.ntust.edu.tw/pluginfile.php/37/$i.png#moodle-image-$i"

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun `no more than a few images download and decode at once`() {
        var inFlight = 0
        var most = 0
        val gate = CompletableDeferred<Unit>()
        val images = MoodlePageImages(
            scope,
            { _, _, _ ->
                inFlight++
                most = maxOf(most, inFlight)
                gate.await()
                inFlight--
                MoodleInlineImageResult.Loaded(ImageBitmap(1, 1))
            },
            onOpen = {},
        )

        repeat(12) { images.start(link(it), 100) }
        idle()
        assertEquals(MoodlePageImages.MAX_LOADS, most)

        gate.complete(Unit)
        idle()
        assertTrue((0 until 12).all { images.state(link(it)) is MoodlePageImages.State.Loaded })
        assertEquals(MoodlePageImages.MAX_LOADS, most)
    }

    @Test
    fun `once the page's pixels are spent no further image is asked for, and each is asked within what is left`() {
        val asked = mutableListOf<String>()
        val allowances = mutableListOf<Long>()
        val images = MoodlePageImages(
            scope,
            { url, _, allowance ->
                asked += url
                allowances += allowance
                MoodleInlineImageResult.Loaded(ImageBitmap(100, 100))
            },
            pixelBudget = 20_000L,
            onOpen = {},
        )

        repeat(6) { images.start(link(it), 100) }
        idle()

        assertEquals(2, asked.size)
        assertEquals(listOf(20_000L, 10_000L), allowances)
        assertTrue((2 until 6).all { images.state(link(it)) == MoodlePageImages.State.OverBudget })
    }

    @Test
    fun `an image the loader finds past what is left shows as its link, and the next one is still asked`() {
        val images = MoodlePageImages(
            scope,
            { url, _, _ -> if ("/0.png" in url) MoodleInlineImageResult.OverBudget else MoodleInlineImageResult.Loaded(ImageBitmap(10, 10)) },
            pixelBudget = 20_000L,
            onOpen = {},
        )

        images.start(link(0), 100)
        images.start(link(1), 100)
        idle()

        assertEquals(MoodlePageImages.State.OverBudget, images.state(link(0)))
        assertTrue(images.state(link(1)) is MoodlePageImages.State.Loaded)
    }
}
