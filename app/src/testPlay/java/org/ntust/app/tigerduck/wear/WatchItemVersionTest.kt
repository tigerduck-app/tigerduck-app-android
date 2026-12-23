package org.ntust.app.tigerduck.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The version of a push stays ahead of what the watch took, a reinstall included, for the library
 * credentials as for the TLS pins (A8): the watch drops any other, a sign-out's wipe too.
 */
class WatchItemVersionTest {

    @Test
    fun `a reinstalled phone, its counter gone, starts ahead of the watch's last`() {
        val watchTook = 1_793_000_000_000L
        val afterReinstall = watchItemVersion(last = 0, now = watchTook + 60_000)

        assertTrue(afterReinstall > watchTook)
    }

    @Test
    fun `a clock behind the last push still moves forward`() {
        assertEquals(1_000_001L, watchItemVersion(last = 1_000_000, now = 5))
    }

    @Test
    fun `a phone that counted from 1 before this moves on to the clock`() {
        assertEquals(1_793_000_000_000L, watchItemVersion(last = 57, now = 1_793_000_000_000L))
    }

    @Test
    fun `the library credentials and the TLS pins both go under such a version`() {
        val source = File("src/play/java/org/ntust/app/tigerduck/wear/WearScheduleBridge.kt").readText()

        assertTrue("LibraryCredentials.KEY_VERSION, nextVersion(KEY_CRED_EPOCH)" in source)
        assertTrue("TlsPins.KEY_VERSION, nextVersion(KEY_TLS_PINS_EPOCH)" in source)
    }
}
