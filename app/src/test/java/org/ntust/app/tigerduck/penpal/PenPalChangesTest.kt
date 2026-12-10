package org.ntust.app.tigerduck.penpal

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.testSignIn
import java.io.IOException

/** Whether turning a switch off here pauses every pen pal (iOS PenPalChanges.isLastSharingDevice). */
class PenPalChangesTest {

    private val backend = FakePenPalBackend()
    private val changes = PenPalChanges(backend, covers = { it.isDemo })

    private fun listing(lastSharingDevice: Boolean?) = backend.answer("list") {
        ETagged(PenPalList(emptyList(), lastSharingDevice, "1"), "\"etag-1\"")
    }

    @Test
    fun `the list says whether this is the last sharing device, read whole with no ETag`() = runTest {
        for (said in listOf(true, false, null)) {
            listing(said)
            assertEquals(said, changes.isLastSharingDevice(testSignIn()))
        }
        assertEquals(listOf<String?>(null, null, null), backend.listETags)
    }

    @Test
    fun `a failed read says nothing, so the student is asked`() = runTest {
        backend.answer("list") { throw IOException("offline") }

        assertNull(changes.isLastSharingDevice(testSignIn()))
    }

    @Test
    fun `the demo's pen pal pauses nothing, and no request goes`() = runTest {
        assertFalse(changes.isLastSharingDevice(SignInSeries(demo = true).current)!!)
        assertEquals(0, backend.count("list"))
    }
}
