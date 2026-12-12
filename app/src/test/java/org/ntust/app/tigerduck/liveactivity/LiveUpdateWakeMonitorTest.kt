package org.ntust.app.tigerduck.liveactivity

import android.app.Application
import android.content.Intent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Pins [LiveUpdateWakeMonitor]: only listens for screen-on / unlock while a
 * static-countdown island is active, coalesces back-to-back wake + unlock
 * broadcasts, stays idempotent on repeated activation, and unregisters cleanly
 * once inactive.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LiveUpdateWakeMonitorTest {

    private lateinit var context: Application
    private var elapsedMs = 0L
    private lateinit var monitor: LiveUpdateWakeMonitor

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        elapsedMs = 0L
        monitor = LiveUpdateWakeMonitor(context) { elapsedMs }
    }

    @After
    fun tearDown() {
        monitor.setActive(false)
    }

    private fun send(action: String) {
        context.sendBroadcast(Intent(action))
        shadowOf(context.mainLooper).idle()
    }

    private fun hasReceiverFor(action: String): Boolean =
        shadowOf(context).registeredReceivers.any { it.intentFilter.hasAction(action) }

    @Test
    fun `inactive monitor registers no wake receiver`() {
        assertFalse(hasReceiverFor(Intent.ACTION_SCREEN_ON))
        assertFalse(hasReceiverFor(Intent.ACTION_USER_PRESENT))
    }

    @Test
    fun `active monitor coalesces immediate screen on and unlock then fires again after cooldown`() {
        var wakes = 0
        monitor.setActive(true) { wakes++ }

        send(Intent.ACTION_SCREEN_ON)
        elapsedMs += 300L
        send(Intent.ACTION_USER_PRESENT)
        assertEquals(1, wakes)

        elapsedMs += LiveUpdateWakeMonitor.WAKE_COALESCE_MS
        send(Intent.ACTION_USER_PRESENT)
        assertEquals(2, wakes)
    }

    @Test
    fun `activating repeatedly does not register duplicate receivers`() {
        var wakes = 0
        monitor.setActive(true) { wakes++ }
        monitor.setActive(true) { wakes++ }

        send(Intent.ACTION_USER_PRESENT)

        assertEquals(1, wakes)
    }

    @Test
    fun `deactivating unregisters the receiver and resets cooldown`() {
        var wakes = 0
        monitor.setActive(true) { wakes++ }
        send(Intent.ACTION_SCREEN_ON)
        assertEquals(1, wakes)

        monitor.setActive(false)
        monitor.setActive(false)
        send(Intent.ACTION_USER_PRESENT)
        assertEquals(1, wakes)
        assertFalse(hasReceiverFor(Intent.ACTION_SCREEN_ON))
        assertFalse(hasReceiverFor(Intent.ACTION_USER_PRESENT))

        // Re-activating responds immediately even without elapsed time advancing.
        monitor.setActive(true) { wakes++ }
        send(Intent.ACTION_SCREEN_ON)
        assertEquals(2, wakes)
    }
}
