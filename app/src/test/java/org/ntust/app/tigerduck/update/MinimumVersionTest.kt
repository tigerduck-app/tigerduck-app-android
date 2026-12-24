package org.ntust.app.tigerduck.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which running versions a minimum leaves out, by the backend's own comparison (`version_below`). */
class MinimumVersionTest {

    private fun refuses(minimum: String?, running: String = "4.2.0") = MinimumVersion("play", running, OFFICIAL).refuses(minimum)

    @Test
    fun `an older version is refused, the minimum itself and a newer one are not`() {
        assertTrue(refuses("4.2.1"))
        assertTrue(refuses("4.10"))
        assertTrue(refuses("5"))
        assertFalse(refuses("4.2.0"))
        assertFalse("4.2 is 4.2.0", refuses("4.2"))
        assertFalse(refuses("4.1.9"))
        assertFalse("numbers, not text", refuses("4.9.0", running = "4.10.0"))
    }

    @Test
    fun `each channel has its own minimum, F-Droid's version name read past its suffix`() {
        val minimums = mapOf("play" to "9.0.0", "fdroid" to "4.2.0")
        assertEquals("9.0.0", MinimumVersion("play", "4.2.0", OFFICIAL).of(minimums))
        val fdroid = MinimumVersion("fdroid", "4.2.0-fdroid", OFFICIAL)
        assertFalse(fdroid.refuses(fdroid.of(minimums)))
        assertTrue(fdroid.refuses("4.3.0"))
        assertNull(MinimumVersion("other", "4.2.0", OFFICIAL).of(minimums))
    }

    @Test
    fun `no minimum, or one that is no version, refuses nothing`() {
        for (minimum in listOf(null, "", "latest", "v9", "99999999999999999999")) {
            assertFalse("$minimum", refuses(minimum))
        }
        assertFalse("nor can a build without a version be judged", refuses("9.0", running = "dev"))
    }

    @Test
    fun `only the official backend counts, whichever API version names it`() {
        val minimum = MinimumVersion("play", "4.2.0", OFFICIAL)
        assertTrue(minimum.isOfficial(OFFICIAL))
        assertTrue(minimum.isOfficial("https://API.example.test:443/v3/"))
        assertFalse(minimum.isOfficial("https://duck.example.test/v4"))
    }

    private companion object {
        const val OFFICIAL = "https://api.example.test/v4"
    }
}
