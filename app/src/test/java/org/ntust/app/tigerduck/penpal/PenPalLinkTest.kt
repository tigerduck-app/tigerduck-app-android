package org.ntust.app.tigerduck.penpal

import android.app.Application
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.ShareCodeLink
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A pairing link, `HTTPS://SHARE.TIGERDUCK.APP/PENPAL/<code>`, read in every form a share code's
 * link is read, as iOS's `PenPalLink` reads it (PenPalPairingTests "a pairing link…").
 * Robolectric only for the `tigerduck://` link, which goes through an [Uri].
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PenPalLinkTest {

    private val code = "7K2M9XQ4T8RWN6C3HVPJ5YDA0B"
    private val link = "HTTPS://SHARE.TIGERDUCK.APP/PENPAL/$code"

    @Test
    fun `a pairing link reads in any letter case, scheme and trailing slash`() {
        val forms = listOf(
            link,
            "https://share.tigerduck.app/penpal/${code.lowercase()}",
            "http://share.tigerduck.app/PENPAL/$code",
            "share.tigerduck.app/PENPAL/$code/",
            "  https://share.tigerduck.app/PENPAL/$code\n",
        )
        for (form in forms) {
            assertTrue(form, PenPalLink.isOne(form))
            assertEquals(form, code, PenPalLink.code(form))
        }
    }

    @Test
    fun `a query or fragment a chat app adds is dropped`() {
        assertEquals(code, PenPalLink.code("https://share.tigerduck.app/PENPAL/$code?fbclid=IwAR0abc"))
        assertEquals(code, PenPalLink.code("https://share.tigerduck.app/penpal/${code.lowercase()}?openExternalBrowser=1#x"))
        assertEquals(code, PenPalLink.code("$link#frag"))
    }

    @Test
    fun `a percent-encoded link reads`() {
        assertEquals(code, PenPalLink.code("https%3A%2F%2Fshare.tigerduck.app%2FPENPAL%2F$code"))
        assertEquals(code, PenPalLink.code("https://share.tigerduck.app/%50ENPAL/$code"))
    }

    @Test
    fun `the share page's button opens the same link on the app's scheme`() {
        val text = ShareCodeLink.codeText(Uri.parse("tigerduck://share/PENPAL/$code"))!!

        assertTrue(PenPalLink.isOne(text))
        assertEquals(code, PenPalLink.code(text))
        assertEquals(code, PenPalLink.code(ShareCodeLink.codeText(Uri.parse("https://share.tigerduck.app/PENPAL/$code?fbclid=1"))!!))
    }

    @Test
    fun `a damaged code is a pairing link without a code`() {
        val damaged = listOf(
            "HTTPS://SHARE.TIGERDUCK.APP/PENPAL/${code.dropLast(1)}",
            "HTTPS://SHARE.TIGERDUCK.APP/PENPAL/${code}0",
            "HTTPS://SHARE.TIGERDUCK.APP/PENPAL/",
            "HTTPS://SHARE.TIGERDUCK.APP/PENPAL/$code/X",
        ) + listOf('I', 'L', 'O', 'U').map { "HTTPS://SHARE.TIGERDUCK.APP/PENPAL/${code.dropLast(1)}$it" }
        for (text in damaged) {
            assertTrue(text, PenPalLink.isOne(text))
            assertNull(text, PenPalLink.code(text))
        }
    }

    @Test
    fun `anything else is no pairing link`() {
        val others = listOf(
            "HTTPS://SHARE.TIGERDUCK.APP/CLASSTABLE/$code",
            "HTTPS://SHARE.TIGERDUCK.APP/CT/$code",
            "HTTPS://SHARE.TIGERDUCK.APP/PENPAL",
            "HTTPS://SHARE.TIGERDUCK.APP.EVIL/PENPAL/$code",
            "HTTPS://EXAMPLE.COM/PENPAL/$code",
            "tigerduck://share/PENPAL/$code",
            code,
            "",
        )
        for (text in others) {
            assertFalse(text, PenPalLink.isOne(text))
            assertNull(text, PenPalLink.code(text))
        }
    }

    @Test
    fun `the demo's link holds a code the backend never issues`() {
        assertEquals("HTTPS://SHARE.TIGERDUCK.APP/PENPAL/" + "0".repeat(26), PenPalLink.DEMO)
        assertEquals("0".repeat(26), PenPalLink.code(PenPalLink.DEMO))
    }

    @Test
    fun `the alphabet is Crockford's, without I, L, O or U`() {
        assertEquals(32, PenPalLink.ALPHABET.toSet().size)
        assertTrue(PenPalLink.ALPHABET.none { it in "ILOU" })
    }
}
