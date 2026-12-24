package org.ntust.app.tigerduck.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which running versions a minimum leaves out, by the backend's own comparison (`version_below`). */
class MinimumVersionTest {

    private fun refuses(
        minimum: String?,
        running: String = "4.2.0",
        channel: String = "play",
        base: String = OFFICIAL,
    ) = MinimumVersion(channel, running, OFFICIAL)
        .refuses(if (minimum == null) emptyMap() else mapOf("play" to minimum), base)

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
        assertFalse("Play's minimum is not F-Droid's", refuses("9.0.0", channel = "fdroid"))
        val fdroid = MinimumVersion("fdroid", "4.2.0-fdroid", OFFICIAL)
        assertTrue(fdroid.refuses(mapOf("play" to "1.0", "fdroid" to "4.3.0"), OFFICIAL))
        assertFalse(fdroid.refuses(mapOf("play" to "9.0", "fdroid" to "4.2.0"), OFFICIAL))
    }

    @Test
    fun `no minimum, or one that is no version, refuses nothing`() {
        for (minimum in listOf(null, "", "latest", "v9", "99999999999999999999")) {
            assertFalse("$minimum", refuses(minimum))
        }
        assertFalse("nor can a build without a version be judged", refuses("9.0", running = "dev"))
    }

    @Test
    fun `a self-hosted backend's minimum never shuts the app`() {
        assertFalse(refuses("9.0.0", base = "https://duck.example.test/v4"))
    }

    /** A signed-in student below the minimum meets the 410 as well as the answer: one prompt, the firm one. */
    @Test
    fun `both signals make one need`() {
        assertEquals(UpdateNeed.NONE, UpdateNeed.of(apiRetired = false, belowMinimum = false))
        assertEquals(UpdateNeed.ADVISED, UpdateNeed.of(apiRetired = true, belowMinimum = false))
        assertEquals(UpdateNeed.REQUIRED, UpdateNeed.of(apiRetired = false, belowMinimum = true))
        assertEquals(UpdateNeed.REQUIRED, UpdateNeed.of(apiRetired = true, belowMinimum = true))
    }

    /** Closed, the 410 notice holds back no other prompt; the firm one holds them all. */
    @Test
    fun `the notice is up until it is read, and below the minimum for good`() {
        assertFalse(UpdateNeed.NONE.noticeShowing(read = false))
        assertTrue(UpdateNeed.ADVISED.noticeShowing(read = false))
        assertFalse(UpdateNeed.ADVISED.noticeShowing(read = true))
        assertTrue(UpdateNeed.REQUIRED.noticeShowing(read = false))
        assertTrue(UpdateNeed.REQUIRED.noticeShowing(read = true))
    }

    private companion object {
        const val OFFICIAL = "https://api.example.test/v4"
    }
}
