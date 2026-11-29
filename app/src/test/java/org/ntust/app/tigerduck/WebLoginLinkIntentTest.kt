package org.ntust.app.tigerduck

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.weblogin.WebLoginLink
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A TigerDuck Web sign-in link opened by the system camera or another app: it opens the sign-in
 * page with its code, never the class table import, and the code leaves the intent with it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WebLoginLinkIntentTest {
    private val code = "aB3_-xYz09QwErTyUiOpAsDfGhJkLzXcVbNm1234567"

    private fun intentOf(link: String) = Intent(Intent.ACTION_VIEW, Uri.parse(link))

    /** What [intent] opens: the import's text, and the sign-in links handed on. */
    private fun take(intent: Intent, restored: Boolean = false): Pair<String?, List<WebLoginLink>> {
        val opened = mutableListOf<WebLoginLink>()
        return takeSharedClassTableCode(intent, restored) { opened += it } to opened
    }

    private fun codeOf(link: WebLoginLink) = (link as WebLoginLink.Code).code.value

    /** The build's own TigerDuck Web site: a debug build's local one, as these tests run. */
    private val site = AppUrls.WEB

    @Test
    fun `an App Link opens the sign-in page with the code, and not the import`() {
        for (link in listOf(
            "$site/WEBLOGIN#$code",
            "$site/weblogin#$code",
            "$site/WebLogin/?utm=x#$code",
        )) {
            val intent = intentOf(link)
            val (text, opened) = take(intent)
            assertNull(link, text)
            assertEquals(link, listOf(code), opened.map(::codeOf))
            // Taken off the intent, so it opens once and the code is not kept there.
            assertNull(link, intent.data)
        }
    }

    @Test
    fun `a sign-in link without a code opens the page to say so`() {
        for (link in listOf("$site/WEBLOGIN", "$site/WEBLOGIN#")) {
            val (text, opened) = take(intentOf(link))
            assertNull(text)
            assertEquals(listOf(WebLoginLink.Invalid), opened)
        }
    }

    @Test
    fun `a rebuilt Activity or one from Recents opens nothing, and drops the code`() {
        val restored = intentOf("$site/WEBLOGIN#$code")
        assertEquals(null to emptyList<WebLoginLink>(), take(restored, restored = true))
        assertNull(restored.data)

        val fromRecents = intentOf("$site/WEBLOGIN#$code")
            .addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        assertEquals(null to emptyList<WebLoginLink>(), take(fromRecents))
    }

    @Test
    fun `a class table link still goes to the import, and another link is left alone`() {
        val (text, opened) = take(intentOf("https://share.tigerduck.app/CLASSTABLE/1ABC"))
        assertEquals("https://share.tigerduck.app/CLASSTABLE/1ABC", text)
        assertEquals(emptyList<WebLoginLink>(), opened)

        val other = intentOf("tigerduck://assignment/12")
        assertEquals(null to emptyList<WebLoginLink>(), take(other))
        assertEquals(Uri.parse("tigerduck://assignment/12"), other.data)
    }

    @Test
    fun `a sign-in link on another site or the share page's custom scheme opens the page too`() {
        for (link in listOf(
            "https://share.tigerduck.app/WEBLOGIN#$code",
            "https://example.com/WEBLOGIN#$code",
            "tigerduck://share/WEBLOGIN#$code",
        )) {
            val intent = intentOf(link)
            val (text, opened) = take(intent)
            assertNull(link, text)
            assertEquals(link, listOf(code), opened.map(::codeOf))
            assertNull(link, intent.data)
        }
        // The custom scheme's host is matched exactly, as the manifest's filter matches it.
        assertEquals(null to emptyList<WebLoginLink>(), take(intentOf("tigerduck://Share/WEBLOGIN#$code")))
    }

    @Test
    fun `the manifest hands the build's sign-in link to the app, and leaves the rest of the site to the browser`() {
        val packages = ApplicationProvider.getApplicationContext<Application>().packageManager
        fun opensHere(link: String) = packages.queryIntentActivities(
            intentOf(link).addCategory(Intent.CATEGORY_BROWSABLE), 0,
        ).any { it.activityInfo.packageName == BuildConfig.APPLICATION_ID }

        assertTrue(opensHere("$site/WEBLOGIN#$code"))
        assertFalse(opensHere("$site/"))
        assertFalse(opensHere("$site/classtable"))
        assertFalse(opensHere("https://example.com/WEBLOGIN#$code"))
    }
}
