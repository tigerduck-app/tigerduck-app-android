package org.ntust.app.tigerduck.penpal

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.sync.SyncPolicy

/** Whether this device may read its pen pals or pair, as iOS's PenPalRefresh and PenPalPairingWorld decide. */
@OptIn(ExperimentalCoroutinesApi::class)
class PenPalGateTest {

    private var tigerSync = true
    private var courseSync = true
    private var flavorSyncs = true
    private var demoSignedIn = false

    private val gate = PenPalGate(
        policy = {
            SyncPolicy(
                cloudSync = tigerSync, flavorSyncs = flavorSyncs,
                switchedOn = if (courseSync) setOf(SyncCategory.COURSES) else emptySet(), held = emptySet(),
            )
        },
        covers = { it.isDemo },
        demoSignedIn = { demoSignedIn },
    )
    private val signIn = SignInSeries().current
    private val demo = SignInSeries(demo = true).current

    @Test
    fun `pen pals are read for a sign-in that stands with TigerSync on, and never for the demo`() {
        assertTrue(gate.mayRead(signIn))
        assertFalse(gate.mayRead(demo))
        assertFalse(gate.mayRead(SignInSeries().apply { end() }.current))

        tigerSync = false
        assertFalse(gate.mayRead(signIn))

        tigerSync = true
        flavorSyncs = false
        assertFalse("a build without TigerSync never reads them", gate.mayRead(signIn))
    }

    @Test
    fun `pairing is blocked for the demo, on F-Droid, signed out, and without TigerSync and course sync both on`() {
        assertNull(gate.blocked(signIn, signedIn = true))
        assertEquals(PenPalPairingFailure.DEMO, gate.blocked(demo, signedIn = true))
        assertEquals(PenPalPairingFailure.SIGNED_OUT, gate.blocked(signIn, signedIn = false))

        courseSync = false
        assertEquals(PenPalPairingFailure.NEEDS_SYNC, gate.blocked(signIn, signedIn = true))
        courseSync = true
        tigerSync = false
        assertEquals(PenPalPairingFailure.NEEDS_SYNC, gate.blocked(signIn, signedIn = true))
        assertEquals("the demo first", PenPalPairingFailure.DEMO, gate.blocked(demo, signedIn = true))

        flavorSyncs = false
        assertEquals(PenPalPairingFailure.FDROID, gate.blocked(signIn, signedIn = true))
        assertEquals("a build without TigerSync before the sign-in", PenPalPairingFailure.FDROID, gate.blocked(signIn, signedIn = false))
    }

    @Test
    fun `only a build with TigerSync pairs, whatever its switches say`() {
        tigerSync = false
        courseSync = false
        assertTrue(gate.buildPairs)

        flavorSyncs = false
        assertFalse(gate.buildPairs)
    }

    @Test
    fun `the device's own sync pauses its pen pals while TigerSync is off, except the demo's`() {
        assertFalse(gate.pausesPenPalsNow(signIn))

        tigerSync = false
        assertTrue(gate.pausesPenPalsNow(signIn))
        assertFalse("the demo's pen pal is drawn with TigerSync off", gate.pausesPenPalsNow(demo))

        tigerSync = true
        flavorSyncs = false
        assertTrue(gate.pausesPenPalsNow(signIn))
    }

    @Test
    fun `the device's own sync pauses its pen pals with TigerSync off, unless the demo is signed in`() {
        assertFalse(gate.ownSyncPausesPenPalsNow())

        tigerSync = false
        assertTrue(gate.ownSyncPausesPenPalsNow())
        demoSignedIn = true
        assertFalse(gate.ownSyncPausesPenPalsNow())
    }

    @Test
    fun `whether the device's own sync pauses its pen pals is read again at each change followed`() = runTest {
        val changes = MutableSharedFlow<Unit>()
        val following = launch(UnconfinedTestDispatcher(testScheduler)) { gate.follow(changes) }
        assertFalse(gate.ownSyncPausesPenPals.value)

        tigerSync = false
        assertFalse("read again only at a change", gate.ownSyncPausesPenPals.value)
        changes.emit(Unit)
        assertTrue(gate.ownSyncPausesPenPals.value)

        demoSignedIn = true
        changes.emit(Unit)
        assertFalse(gate.ownSyncPausesPenPals.value)
        following.cancel()
    }
}
