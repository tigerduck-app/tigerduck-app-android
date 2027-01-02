package org.ntust.app.tigerduck.network.moodle

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/** A student's public picture, by the rules and the vectors of iOS `MoodleCourseMembersServiceTests`. */
class MoodlePublicPictureTest {
    private val site = MoodleSite.NTUST_ORIGIN
    private val public = "$site/user/pix.php/43/f1.jpg"
    private val small = "$site/pluginfile.php/88/user/icon/f1"
    private val large = "$site/pluginfile.php/88/user/icon/f3"

    private val sent = CopyOnWriteArrayList<Request>()
    private val answers = mutableMapOf<String, Response.Builder.() -> Unit>()
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request().also(sent::add)
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(404).message("").body("".toResponseBody("text/html".toMediaType()))
            .apply { answers[request.url.toString()]?.invoke(this) }.build()
    }.build()

    private fun image(text: String, maxAge: Int = 31_536_000): Response.Builder.() -> Unit =
        { code(200).header("Cache-Control", "public, max-age=$maxAge").body(text.toResponseBody("image/png".toMediaType())) }

    private fun redirect(to: String): Response.Builder.() -> Unit = { code(302).header("Location", to) }

    private fun load(large: Boolean = false, isCurrent: () -> Boolean = { true }) =
        runBlocking { MoodlePublicPicture.load(client, 43, large, isCurrent).decodeToString() }

    @Test
    fun `the public address leads to the small picture, asked for with no token`() {
        answers[public] = redirect(small)
        answers[small] = image("small")

        assertEquals("small", load())
        assertEquals(listOf(public, small), sent.map { it.url.toString() })
        assertTrue(sent.all { it.method == "GET" && it.header("Authorization") == null && it.body == null })
    }

    @Test
    fun `the large one is beside where the small one leads`() {
        answers[public] = redirect("$small?rev=5")
        answers["$small?rev=5"] = image("small")
        answers["$large?rev=5"] = image("large")

        assertEquals("large", load(large = true))
    }

    @Test
    fun `an address that answers by itself has no large one beside it`() {
        answers[public] = image("small")

        assertEquals("small", load(large = true))
        assertEquals(1, sent.size)
    }

    @Test
    fun `a student with Moodle's default picture has none of their own`() {
        for (answer in listOf(redirect("$site/theme/image.php/moove/core/1/u/f1"), image("default", maxAge = 1_209_600), redirect("$site/login/index.php"))) {
            answers[public] = answer
            assertThrows(MoodlePublicPicture.NoOwnPicture::class.java) { load() }
        }
        assertTrue("no redirect was followed", sent.all { it.url.toString() == public })
    }

    @Test
    fun `a redirect to another site is not followed`() {
        answers[public] = redirect("https://example.com/pluginfile.php/88/user/icon/f1")

        assertThrows(MoodlePublicPicture.NoOwnPicture::class.java) { load() }
        assertEquals(1, sent.size)
    }

    @Test
    fun `a page in the picture's place, or an error, is a failure, not a student without one`() {
        assertThrows(MoodleWebserviceError::class.java) { load() }
    }

    @Test
    fun `nothing is sent once the sign-in has ended`() {
        answers[public] = image("small")

        assertThrows(IOException::class.java) { load(isCurrent = { false }) }
        assertEquals(0, sent.size)
    }
}
