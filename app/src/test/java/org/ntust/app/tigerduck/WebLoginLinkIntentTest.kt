package org.ntust.app.tigerduck

import android.app.Application
import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test
    fun `an App Link or the custom scheme opens the sign-in page with the code, and not the import`() {
        for (link in listOf(
            "https://share.tigerduck.app/WEBLOGIN#$code",
            "https://share.tigerduck.app/weblogin#$code",
            "https://share.tigerduck.app/WebLogin/?utm=x#$code",
            "tigerduck://share/WEBLOGIN#$code",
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
        for (link in listOf("https://share.tigerduck.app/WEBLOGIN", "https://share.tigerduck.app/WEBLOGIN#")) {
            val (text, opened) = take(intentOf(link))
            assertNull(text)
            assertEquals(listOf(WebLoginLink.Invalid), opened)
        }
    }

    @Test
    fun `a rebuilt Activity or one from Recents opens nothing, and drops the code`() {
        val restored = intentOf("https://share.tigerduck.app/WEBLOGIN#$code")
        assertEquals(null to emptyList<WebLoginLink>(), take(restored, restored = true))
        assertNull(restored.data)

        val fromRecents = intentOf("https://share.tigerduck.app/WEBLOGIN#$code")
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
}
