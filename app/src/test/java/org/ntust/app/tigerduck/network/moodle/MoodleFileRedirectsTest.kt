package org.ntust.app.tigerduck.network.moodle

import kotlinx.coroutines.test.runTest
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile

/**
 * The redirect rule an attachment, a member's picture and an inline image share, each through its
 * own call of the live API. The vectors of iOS `MoodleKeyCheckTests`, on NTUST's site.
 */
@RunWith(Parameterized::class)
internal class MoodleFileRedirectsTest(private val caller: Caller) {

    enum class Caller { ATTACHMENT, PICTURE, INLINE_IMAGE }

    @get:Rule val tmp = TemporaryFolder()

    private val moodle = MoodleStandIn()
    private val rest = "/1/user/icon/moove/f1"
    private val source = "$SITE/webservice/pluginfile.php$rest"

    /** The request the file goes out as: with no key, the token's POST. A sign-in of its own asks for the key again. */
    private fun first(key: String?): String {
        moodle.series.end()
        moodle.series.open()
        moodle.keys = listOf(key ?: "")
        return if (key == null) source else "$SITE/tokenpluginfile.php/$key$rest"
    }

    private fun redirect(to: String, code: Int = 302): (Request) -> Response =
        { MoodleStandIn.answer(it, code, "text/html", ByteArray(0), location = to) }

    private val image: (Request) -> Response = { MoodleStandIn.answer(it, 200, "image/png", byteArrayOf(1, 2)) }

    private suspend fun load() {
        val signIn = moodle.series.current
        when (caller) {
            Caller.ATTACHMENT -> moodle.api.download(MoodleFile("f1", 2, source, null, null, "/"), tmp.newFile(), maxBytes = 100) {}
            Caller.PICTURE -> moodle.api.picture(source)
            Caller.INLINE_IMAGE -> moodle.api.inlineImage(source) { signIn.isCurrent }
        }
    }

    private suspend fun assertRefused(key: String?, target: String, code: Int = 302) {
        val first = first(key)
        moodle.pages = mapOf(first to redirect(target, code), target to image)
        val before = moodle.sentTo(first)

        val failure = runCatching { load() }.exceptionOrNull()

        assertTrue("$key to $target: followed", failure != null)
        assertEquals("$key to $target", before + 1, moodle.sentTo(first))
        assertEquals("$key to $target", 0, moodle.sentTo(target))
    }

    private suspend fun assertFollowed(key: String?, target: String, code: Int = 302) {
        moodle.pages = mapOf(first(key) to redirect(target, code), target to image)

        load()

        assertEquals("$key to $target", 1, moodle.sentTo(target))
        assertEquals("GET", moodle.sent.last().method)
    }

    @Test
    fun `a redirect answered after a sign-out is not followed`() = runTest {
        for (key in listOf(null, "K3Y")) {
            val next = "$SITE/pluginfile.php/2/f1"
            moodle.pages = mapOf(
                first(key) to { request -> moodle.series.end(); redirect(next)(request) },
                next to image,
            )

            val failure = runCatching { load() }.exceptionOrNull()

            assertTrue("$key: followed", failure != null)
            assertEquals(0, moodle.sentTo(next))
        }
    }

    @Test
    fun `a redirect to the keyed file script is followed with the request's own key`() = runTest {
        assertFollowed("K3Y", "$SITE/tokenpluginfile.php/K3Y/2/f1")
    }

    @Test
    fun `a redirect within the site's files is followed`() = runTest { assertFollowed("K3Y", "$SITE/pluginfile.php/2/f1") }

    @Test
    fun `the token's POST is followed as a GET`() = runTest { assertFollowed(null, "$SITE/pluginfile.php/2/f1") }

    @Test
    fun `a redirect holding any other key, or the key anywhere else, is refused`() = runTest {
        for ((key, target) in listOf(
            "K3Y" to "$SITE/tokenpluginfile.php/0THER/2/f1",
            "K3Y" to "$SITE/tokenpluginfile.php/k3y/2/f1",
            null to "$SITE/tokenpluginfile.php/K3Y/2/f1",
            "K3Y" to "https://other.example/tokenpluginfile.php/K3Y/2/f1",
            "K3Y" to "$SITE:8443/tokenpluginfile.php/K3Y/2/f1",
            "K3Y" to "https://other.example/files/k3y/2/f1",
            "K3Y" to "https://other.example/files/%4B3Y/2/f1",
            "K3Y" to "https://other.example/files/f1?next=%252Ftokenplugin%2566ile.php%252FOTHER",
            "K3Y" to "$SITE/tokenpluginfile.php/K3Y/K3Y/2/f1",
            "K3Y" to "$SITE/pluginfile.php/wstoken/abc/2/f1",
            "K3Y" to "$SITE/pluginfile.php/2/f1?token=abc",
            "K3Y" to "$SITE/pluginfile.php/${moodle.token}/f1",
            null to "https://other.example/f1?t=${moodle.token}",
        )) {
            assertRefused(key, target)
        }
    }

    @Test
    fun `a redirect off HTTPS is refused, and the token's POST never sent again`() = runTest {
        assertRefused("K3Y", "http://moodle2.ntust.edu.tw/pluginfile.php/2/f1")
        assertRefused(null, "$SITE/pluginfile.php/2/f1", code = 307)
    }

    @Test
    fun `a loop of redirects ends`() = runTest {
        val next = "$SITE/pluginfile.php/2/f1"
        moodle.pages = mapOf(first("K3Y") to redirect(next), next to redirect(next))

        assertTrue(runCatching { load() }.isFailure)
        assertEquals(MoodleFileRedirects.MAX_HOPS, moodle.sentTo(next))
    }

    @Test
    fun `another host without a credential is followed by an attachment and a picture, not by an inline image`() = runTest {
        val target = "https://files.example/2/f1"
        if (caller == Caller.INLINE_IMAGE) assertRefused("K3Y", target) else assertFollowed("K3Y", target)
    }

    companion object {
        private const val SITE = MoodleSite.NTUST_ORIGIN

        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun callers() = Caller.entries.map { arrayOf<Any>(it) }
    }
}
