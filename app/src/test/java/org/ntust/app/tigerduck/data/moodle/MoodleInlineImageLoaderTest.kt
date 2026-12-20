package org.ntust.app.tigerduck.data.moodle

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseSummary
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import org.ntust.app.tigerduck.network.model.moodle.MoodleMemberList
import org.ntust.app.tigerduck.network.moodle.MoodleCourseApi
import org.ntust.app.tigerduck.network.moodle.MoodleInlineImage
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

/**
 * An image of course page text, decoded within the caps and shown only to the account that asked
 * for it. iOS `MoodleFileTransferTests.inlineImageLimits` and `MoodleMaterialsTests.inlineImageAfterSignOut`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MoodleInlineImageLoaderTest {

    private fun png(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    @Test
    fun `an image is decoded to the width asked for`() {
        val image = MoodleInlineImageDecoder.decode(png(400, 200), maxPixelSize = 100)

        assertNotNull(image)
        assertEquals(100 to 50, image!!.width to image.height)
    }

    @Test
    fun `a tall image is decoded to the width it is drawn at, not its long side`() {
        val image = MoodleInlineImageDecoder.decode(png(100, 400), maxPixelSize = 50)

        assertEquals(50 to 200, image!!.width to image.height)
    }

    @Test
    fun `an image smaller than the size asked for keeps its own`() {
        val image = MoodleInlineImageDecoder.decode(png(20, 10), maxPixelSize = 100)

        assertEquals(20 to 10, image!!.width to image.height)
    }

    @Test
    fun `an image past 4,096 px on a side is refused`() {
        assertNull(MoodleInlineImageDecoder.decode(png(MoodleInlineImage.PIXEL_LIMIT + 1, 1), maxPixelSize = 100))
        assertNull(MoodleInlineImageDecoder.decode(png(1, MoodleInlineImage.PIXEL_LIMIT + 1), maxPixelSize = 100))
        assertNotNull(MoodleInlineImageDecoder.decode(png(MoodleInlineImage.PIXEL_LIMIT, 1), maxPixelSize = 100))
    }

    @Test
    fun `bytes that are no picture are not decoded`() {
        assertNull(MoodleInlineImageDecoder.decode("<svg xmlns=\"http://www.w3.org/2000/svg\"/>".toByteArray(), 100))
        assertNull(MoodleInlineImageDecoder.decode(ByteArray(0), 100))
    }

    private var signedIn = true
    private var answer: suspend (isCurrent: () -> Boolean) -> ByteArray = { png(10, 10) }
    private val asked = mutableListOf<String>()

    private val api = object : MoodleCourseApi {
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
            asked += url
            return answer(isCurrent)
        }
    }

    private val url = "https://moodle2.ntust.edu.tw/pluginfile.php/37/mod_label/intro/a.png"

    private fun loader(dispatcher: TestDispatcher): MoodleInlineImageLoader =
        MoodleInlineImageLoader(api, { signedIn }, MoodleInlineImageDecoder::decode, dispatcher)

    @Test
    fun `an image is loaded for the account signed in`() = runTest {
        val image: ImageBitmap? = loader(StandardTestDispatcher(testScheduler)).load(url, 10)

        assertNotNull(image)
        assertEquals(listOf(url), asked)
    }

    @Test
    fun `an image that arrives after a sign-out is not shown`() = runTest {
        answer = { signedIn = false; png(10, 10) }

        assertNull(loader(StandardTestDispatcher(testScheduler)).load(url, 10))
    }

    @Test
    fun `nothing is asked for once the account has signed out`() = runTest {
        signedIn = false

        assertNull(loader(StandardTestDispatcher(testScheduler)).load(url, 10))
        assertTrue(asked.isEmpty())
    }

    @Test
    fun `an image that fails, or that a sign-out stopped, is none`() = runTest {
        answer = { throw MoodleWebserviceError.MalformedResponse("not an image") }
        assertNull(loader(StandardTestDispatcher(testScheduler)).load(url, 10))

        answer = { throw CancellationException("signed out") }
        assertNull(loader(StandardTestDispatcher(testScheduler)).load(url, 10))
    }
}
