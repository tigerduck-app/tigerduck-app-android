package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.moodle.MoodleInlineImageDecoder
import org.ntust.app.tigerduck.data.moodle.MoodleInlineImageDecoding
import org.ntust.app.tigerduck.data.moodle.MoodleInlineImageLoader
import org.ntust.app.tigerduck.data.moodle.MoodleInlineImageResult
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseSummary
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import org.ntust.app.tigerduck.network.model.moodle.MoodleMemberList
import org.ntust.app.tigerduck.network.moodle.MoodleCourseApi
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

/** A page's images load a few at a time, and none is asked for once the page's bytes are spent. */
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
    fun `once the page's bytes are spent no further image is asked for, and each is asked within what is left`() {
        val asked = mutableListOf<String>()
        val allowances = mutableListOf<Long>()
        val images = MoodlePageImages(
            scope,
            { url, _, budget ->
                asked += url
                allowances += budget.left
                if (budget.reserve(10_000L)) MoodleInlineImageResult.Loaded(ImageBitmap(100, 100)) else MoodleInlineImageResult.OverBudget
            },
            byteBudget = 20_000L,
            onOpen = {},
        )

        repeat(6) { images.start(link(it), 100) }
        idle()

        assertEquals(2, asked.size)
        assertEquals(listOf(20_000L, 10_000L), allowances)
        assertTrue((2 until 6).all { images.state(link(it)) == MoodlePageImages.State.OverBudget })
    }

    /** A site whose images all arrive once [arrive] completes. */
    private class Site(private val arrive: CompletableDeferred<Unit>, private val image: ByteArray = ByteArray(1)) : MoodleCourseApi {
        override suspend fun functions() = emptySet<String>()
        override suspend fun forums(courseIds: List<Int>) = emptyList<org.ntust.app.tigerduck.network.model.moodle.MoodleForum>()
        override suspend fun discussions(forumId: Int, page: Int) = emptyList<org.ntust.app.tigerduck.network.model.moodle.MoodleDiscussion>()
        override suspend fun markViewed(discussionId: Int, isCurrent: () -> Boolean) = Unit
        override suspend fun members(courseId: Int) = MoodleMemberList(null, emptyList())
        override suspend fun picture(url: String) = ByteArray(0)
        override suspend fun gradeItems(courseId: Int) = emptyList<org.ntust.app.tigerduck.network.model.moodle.MoodleGradeItem>()
        override suspend fun summary(courseId: Int) = MoodleCourseSummary.EMPTY
        override suspend fun download(file: MoodleFile, target: java.io.File, maxBytes: Long, progress: (Float) -> Unit) = Unit
        override suspend fun inlineImage(url: String, isCurrent: () -> Boolean): ByteArray {
            arrive.await()
            return image
        }
    }

    @Test
    fun `images loading side by side take their bytes before they decode, so none past the page's is decoded`() {
        val arrive = CompletableDeferred<Unit>()
        var decoded = 0
        val decoding = object : MoodleInlineImageDecoding {
            override fun pixels(bytes: ByteArray, maxWidth: Int) = 10_000L
            override fun decode(bytes: ByteArray, maxWidth: Int) = ImageBitmap(100, 100).also { decoded++ }
        }
        val loader = MoodleInlineImageLoader(Site(arrive), { true }, decoding, Dispatchers.Main.immediate)
        // Two of 100 by 100, 4 bytes a pixel.
        val images = MoodlePageImages(scope, loader::load, byteBudget = 80_000L, onOpen = {})

        // All three asked while the page's bytes are all still left.
        repeat(MoodlePageImages.MAX_LOADS) { images.start(link(it), 100) }
        idle()
        arrive.complete(Unit)
        idle()

        assertEquals(2, decoded)
        assertEquals(1, (0 until 3).count { images.state(link(it)) == MoodlePageImages.State.OverBudget })
    }

    @Test
    fun `closed, its loads stop, under way or waiting, its bitmaps go, and the page's scope stays`() {
        val asked = mutableListOf<Int>()
        val stopped = mutableListOf<Int>()
        val arrive = CompletableDeferred<Unit>()
        val images = MoodlePageImages(
            scope,
            { url, _, _ ->
                val image = url.substringAfterLast('/').substringBefore('.').toInt()
                asked += image
                if (image > 0) {
                    try {
                        arrive.await()
                    } catch (e: CancellationException) {
                        stopped += image
                        throw e
                    }
                }
                MoodleInlineImageResult.Loaded(ImageBitmap(1, 1))
            },
            onOpen = {},
        )
        images.start(link(0), 100)
        idle()
        repeat(5) { images.start(link(it + 1), 100) }
        idle()

        images.close()
        idle()
        arrive.complete(Unit)
        idle()

        assertEquals(null, images.state(link(0)))
        assertEquals(listOf(1, 2, 3), stopped.sorted())
        assertEquals(listOf(0, 1, 2, 3), asked)
        assertTrue(scope.isActive)
    }

    @Test
    fun `a page of ten 12 MP phone portraits at 1,080 px shows them all inline`() {
        val portrait = ByteArrayOutputStream().also {
            Bitmap.createBitmap(3024, 4032, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it)
        }.toByteArray()
        val decoding = object : MoodleInlineImageDecoding {
            // Measured from the photo's own header, as on a device.
            override fun pixels(bytes: ByteArray, maxWidth: Int) = MoodleInlineImageDecoder.pixels(bytes, maxWidth)
            // The bitmap the decoder makes at 1,080 px, without decoding 12 MP ten times.
            override fun decode(bytes: ByteArray, maxWidth: Int) = ImageBitmap(1080, 1440)
        }
        val loader = MoodleInlineImageLoader(Site(CompletableDeferred(Unit), portrait), { true }, decoding, Dispatchers.Main.immediate)
        val images = MoodlePageImages(scope, loader::load, onOpen = {})

        repeat(10) { images.start(link(it), 1080) }
        idle()

        assertEquals(10, (0 until 10).count { images.state(link(it)) is MoodlePageImages.State.Loaded })
    }

    @Test
    fun `an image the loader finds past what is left shows as its link, and the next one is still asked`() {
        val images = MoodlePageImages(
            scope,
            { url, _, _ -> if ("/0.png" in url) MoodleInlineImageResult.OverBudget else MoodleInlineImageResult.Loaded(ImageBitmap(10, 10)) },
            byteBudget = 20_000L,
            onOpen = {},
        )

        images.start(link(0), 100)
        images.start(link(1), 100)
        idle()

        assertEquals(MoodlePageImages.State.OverBudget, images.state(link(0)))
        assertTrue(images.state(link(1)) is MoodlePageImages.State.Loaded)
    }
}
