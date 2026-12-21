package org.ntust.app.tigerduck.data.moodle

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.asAndroidBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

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

    /**
     * A JPEG of [width] by [height] whose EXIF says to show it turned a quarter clockwise, as a
     * phone's portrait photo is kept.
     */
    private fun turnedJpeg(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val jpeg = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        // Big-endian TIFF, one entry: Orientation (0x0112), a SHORT, 6.
        val tiff = byteArrayOf(0x4D, 0x4D, 0, 0x2A, 0, 0, 0, 8, 0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0, 0, 0, 0, 0)
        val payload = "Exif".toByteArray() + byteArrayOf(0, 0) + tiff
        val length = payload.size + 2
        val exif = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (length shr 8).toByte(), length.toByte()) + payload
        // After the JFIF segment, which comes first when there is one.
        val at = if (jpeg[3] == 0xE0.toByte()) 4 + ((jpeg[4].toInt() and 0xFF) shl 8 or (jpeg[5].toInt() and 0xFF)) else 2
        return jpeg.copyOfRange(0, at) + exif + jpeg.copyOfRange(at, jpeg.size)
    }

    @Test
    fun `a photo its EXIF turns is measured turned, as it decodes`() {
        val bytes = turnedJpeg(400, 300)

        val image = MoodleInlineImageDecoder.decode(bytes, maxWidth = 200)!!

        // Shown 300 by 400, so 200 wide and 267 tall: not the 200 by 150 its stored size gives.
        assertEquals(200 to 267, image.width to image.height)
        assertEquals(200L * 267, MoodleInlineImageDecoder.pixels(bytes, 200))
    }

    /** A PNG of [width] by [height] at 16 bits a channel (RGBA), as a scan or a diagram's export may be. */
    private fun png16(width: Int, height: Int): ByteArray {
        fun chunk(type: String, data: ByteArray): ByteArray {
            val body = type.toByteArray(Charsets.US_ASCII) + data
            val crc = CRC32().apply { update(body) }.value.toInt()
            return ByteBuffer.allocate(4).putInt(data.size).array() + body + ByteBuffer.allocate(4).putInt(crc).array()
        }
        val header = ByteBuffer.allocate(13).putInt(width).putInt(height).put(16).put(6).put(0).put(0).put(0).array()
        val rows = ByteArrayOutputStream()
        repeat(height) {
            rows.write(0)
            rows.write(ByteArray(width * 8) { 0x7F })
        }
        val pixels = ByteArrayOutputStream().also { out -> DeflaterOutputStream(out).use { it.write(rows.toByteArray()) } }.toByteArray()
        val signature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        return signature + chunk("IHDR", header) + chunk("IDAT", pixels) + chunk("IEND", ByteArray(0))
    }

    @Test
    fun `a 16-bit picture decodes to 8 bits a channel, as the budget counts it`() {
        val image = MoodleInlineImageDecoder.decode(png16(40, 20), maxWidth = 20)!!

        assertEquals(20 to 10, image.width to image.height)
        assertEquals(Bitmap.Config.ARGB_8888, image.asAndroidBitmap().config)
    }

    @Test
    fun `an opaque photo decodes to 8 bits a channel too, never 565`() {
        val bitmap = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888)
        val jpeg = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()

        assertEquals(Bitmap.Config.ARGB_8888, MoodleInlineImageDecoder.decode(jpeg, maxWidth = 40)!!.asAndroidBitmap().config)
    }

    @Test
    fun `an image is decoded to the width asked for`() {
        val image = MoodleInlineImageDecoder.decode(png(400, 200), maxWidth = 100)

        assertNotNull(image)
        assertEquals(100 to 50, image!!.width to image.height)
    }

    @Test
    fun `a tall image is decoded to the width it is drawn at, not its long side`() {
        val image = MoodleInlineImageDecoder.decode(png(100, 400), maxWidth = 50)

        assertEquals(50 to 200, image!!.width to image.height)
    }

    @Test
    fun `an image smaller than the size asked for keeps its own`() {
        val image = MoodleInlineImageDecoder.decode(png(20, 10), maxWidth = 100)

        assertEquals(20 to 10, image!!.width to image.height)
    }

    @Test
    fun `an image past 4,096 px on a side is refused`() {
        assertNull(MoodleInlineImageDecoder.decode(png(MoodleInlineImage.PIXEL_LIMIT + 1, 1), maxWidth = 100))
        assertNull(MoodleInlineImageDecoder.decode(png(1, MoodleInlineImage.PIXEL_LIMIT + 1), maxWidth = 100))
        assertNotNull(MoodleInlineImageDecoder.decode(png(MoodleInlineImage.PIXEL_LIMIT, 1), maxWidth = 100))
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

    private fun loader(dispatcher: TestDispatcher, decoding: MoodleInlineImageDecoding = MoodleInlineImageDecoder): MoodleInlineImageLoader =
        MoodleInlineImageLoader(api, { signedIn }, decoding, dispatcher)

    @Test
    fun `an image is loaded for the account signed in`() = runTest {
        val image = loader(StandardTestDispatcher(testScheduler)).load(url, 10)

        assertTrue("$image", image is MoodleInlineImageResult.Loaded)
        assertEquals(listOf(url), asked)
    }

    @Test
    fun `an image that arrives after a sign-out is not shown`() = runTest {
        answer = { signedIn = false; png(10, 10) }

        assertEquals(MoodleInlineImageResult.Failed, loader(StandardTestDispatcher(testScheduler)).load(url, 10))
    }

    @Test
    fun `nothing is asked for once the account has signed out`() = runTest {
        signedIn = false

        assertEquals(MoodleInlineImageResult.Failed, loader(StandardTestDispatcher(testScheduler)).load(url, 10))
        assertTrue(asked.isEmpty())
    }

    @Test
    fun `an image that fails, or that a sign-out stopped, is none`() = runTest {
        answer = { throw MoodleWebserviceError.MalformedResponse("not an image") }
        assertEquals(MoodleInlineImageResult.Failed, loader(StandardTestDispatcher(testScheduler)).load(url, 10))

        answer = { throw CancellationException("signed out") }
        assertEquals(MoodleInlineImageResult.Failed, loader(StandardTestDispatcher(testScheduler)).load(url, 10))
    }

    @Test
    fun `an image's decoded pixels are read from its header alone`() {
        assertEquals(5_000L, MoodleInlineImageDecoder.pixels(png(400, 200), 100))
        assertEquals(200L, MoodleInlineImageDecoder.pixels(png(20, 10), 100))
        assertNull(MoodleInlineImageDecoder.pixels(png(MoodleInlineImage.PIXEL_LIMIT + 1, 1), 100))
        assertNull(MoodleInlineImageDecoder.pixels("<svg xmlns=\"http://www.w3.org/2000/svg\"/>".toByteArray(), 100))
    }

    @Test
    fun `an image that would take more bytes than the page has left is never decoded`() = runTest {
        var decoded = 0
        val counting = object : MoodleInlineImageDecoding {
            override fun pixels(bytes: ByteArray, maxWidth: Int) = MoodleInlineImageDecoder.pixels(bytes, maxWidth)
            override fun decode(bytes: ByteArray, maxWidth: Int) = MoodleInlineImageDecoder.decode(bytes, maxWidth).also { decoded++ }
        }
        answer = { png(400, 200) }
        val loader = loader(StandardTestDispatcher(testScheduler), counting)

        // 100 by 50, 4 bytes a pixel.
        assertEquals(MoodleInlineImageResult.OverBudget, loader.load(url, 100, MoodleImageBudget(19_999L)))
        assertEquals(0, decoded)
        val budget = MoodleImageBudget(20_000L)
        assertTrue(loader.load(url, 100, budget) is MoodleInlineImageResult.Loaded)
        assertEquals(1, decoded)
        assertEquals(0L, budget.left)
    }

    @Test(timeout = 20_000)
    fun `two images never decode at once, whichever course's page asks`() = runBlocking {
        val decoding = object : MoodleInlineImageDecoding {
            val inside = AtomicInteger()
            val most = AtomicInteger()
            val both = CountDownLatch(2)
            override fun pixels(bytes: ByteArray, maxWidth: Int) = MoodleInlineImageDecoder.pixels(bytes, maxWidth)
            override fun decode(bytes: ByteArray, maxWidth: Int): ImageBitmap? {
                most.accumulateAndGet(inside.incrementAndGet()) { a, b -> maxOf(a, b) }
                // A second decode beside this one would arrive while it waits.
                both.countDown()
                both.await(1, TimeUnit.SECONDS)
                inside.decrementAndGet()
                return MoodleInlineImageDecoder.decode(bytes, maxWidth)
            }
        }
        answer = { png(400, 400) }
        val courses = List(2) { MoodleInlineImageLoader(api, { signedIn }, decoding, Dispatchers.Default) }

        val results = courses.map { async { it.load(url, 100) } }.awaitAll()

        assertTrue("$results", results.all { it is MoodleInlineImageResult.Loaded })
        assertEquals(1, decoding.most.get())
    }

    @Test
    fun `while an image decodes it holds only its bitmap's bytes, not the picture it is read from`() = runTest {
        val budget = MoodleImageBudget(800_000L)
        var whileDecoding = -1L
        val decoding = object : MoodleInlineImageDecoding {
            override fun pixels(bytes: ByteArray, maxWidth: Int) = MoodleInlineImageDecoder.pixels(bytes, maxWidth)
            override fun decode(bytes: ByteArray, maxWidth: Int) = MoodleInlineImageDecoder.decode(bytes, maxWidth).also { whileDecoding = budget.left }
        }
        answer = { png(400, 400) }

        val image = loader(StandardTestDispatcher(testScheduler), decoding).load(url, 100, budget)

        assertTrue("$image", image is MoodleInlineImageResult.Loaded)
        // The 400 by 400 the decoder may read before it resizes them is bounded by decoding one
        // image at a time, not by the page's budget, which counts the 100 by 100 bitmap kept.
        assertEquals(800_000L - 40_000L, whileDecoding)
        assertEquals(800_000L - 40_000L, budget.left)
    }

    @Test
    fun `the page is charged the bytes its bitmap takes`() = runTest {
        val budget = MoodleImageBudget(100_000L)
        answer = { png(400, 200) }

        val image = loader(StandardTestDispatcher(testScheduler)).load(url, 100, budget)

        val bitmap = (image as MoodleInlineImageResult.Loaded).image.asAndroidBitmap()
        assertEquals(20_000, bitmap.allocationByteCount)
        assertEquals(100_000L - bitmap.allocationByteCount, budget.left)
    }

    @Test
    fun `a bitmap of 8 bytes a pixel is charged twice what one of 4 is`() = runTest {
        suspend fun charged(config: ImageBitmapConfig): Long {
            val decoding = object : MoodleInlineImageDecoding {
                override fun pixels(bytes: ByteArray, maxWidth: Int) = MoodleInlineImageDecoder.pixels(bytes, maxWidth)
                override fun decode(bytes: ByteArray, maxWidth: Int) = ImageBitmap(100, 100, config)
            }
            val budget = MoodleImageBudget(1_000_000L)
            val result = loader(StandardTestDispatcher(testScheduler), decoding).load(url, 100, budget)
            assertTrue("$result", result is MoodleInlineImageResult.Loaded)
            return 1_000_000L - budget.left
        }
        answer = { png(100, 100) }

        assertEquals(40_000L, charged(ImageBitmapConfig.Argb8888))
        assertEquals(80_000L, charged(ImageBitmapConfig.F16))
    }

    /** Says each image takes [estimate] pixels, and decodes it to [actual]'s size, or to none. */
    private class Measured(private val estimate: Long, private val actual: Pair<Int, Int>?) : MoodleInlineImageDecoding {
        var onDecode: () -> Unit = {}
        override fun pixels(bytes: ByteArray, maxWidth: Int) = estimate
        override fun decode(bytes: ByteArray, maxWidth: Int) = actual?.let { (width, height) -> onDecode(); ImageBitmap(width, height) }
    }

    @Test
    fun `an image keeps its bitmap's bytes of the page's, giving back what its header overstated`() = runTest {
        val budget = MoodleImageBudget(100_000L)

        // 60,000 bytes reserved, 40,000 kept.
        val image = loader(StandardTestDispatcher(testScheduler), Measured(15_000L, 100 to 100)).load(url, 100, budget)

        assertTrue(image is MoodleInlineImageResult.Loaded)
        assertEquals(60_000L, budget.left)
    }

    @Test
    fun `an image its header understated takes the rest, or is let go when that is not left`() = runTest {
        val understated = loader(StandardTestDispatcher(testScheduler), Measured(10_000L, 100 to 150))

        // 40,000 bytes reserved, 60,000 taken.
        val fits = MoodleImageBudget(60_000L)
        assertTrue(understated.load(url, 100, fits) is MoodleInlineImageResult.Loaded)
        assertEquals(0L, fits.left)

        val short = MoodleImageBudget(48_000L)
        assertEquals(MoodleInlineImageResult.OverBudget, understated.load(url, 100, short))
        assertEquals(48_000L, short.left)
    }

    @Test
    fun `an image not kept gives its bytes back`() = runTest {
        val budget = MoodleImageBudget(80_000L)

        assertEquals(MoodleInlineImageResult.Failed, loader(StandardTestDispatcher(testScheduler), Measured(10_000L, null)).load(url, 100, budget))
        assertEquals(80_000L, budget.left)

        answer = { signedIn = false; png(10, 10) }
        assertEquals(MoodleInlineImageResult.Failed, loader(StandardTestDispatcher(testScheduler), Measured(10_000L, 100 to 100)).load(url, 100, budget))
        assertEquals(80_000L, budget.left)
    }

    @Test
    fun `an image whose page went while it decoded gives its bytes back`() = runTest {
        val budget = MoodleImageBudget(80_000L)
        val decoding = Measured(10_000L, 100 to 100)
        val loader = loader(StandardTestDispatcher(testScheduler), decoding)
        val page = launch { loader.load(url, 100, budget) }
        decoding.onDecode = { page.cancel() }

        page.join()

        assertTrue(page.isCancelled)
        assertEquals(80_000L, budget.left)
    }
}
