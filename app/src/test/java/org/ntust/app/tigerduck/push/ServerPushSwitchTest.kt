package org.ntust.app.tigerduck.push

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A change kept without a request, as the demo's is, begins and ends before anything that collects
 * the switch runs: on Main.immediate, as on Unconfined here, a collector waits for the one running.
 */
class ServerPushSwitchTest {

    private val page = CoroutineScope(Job() + Dispatchers.Unconfined)
    private var kept = true
    private val switch = ServerPushSwitch { kept }
    private val on = switch.isOn(page)
    private val changing = switch.isChanging(page)

    @After
    fun closePage() = page.cancel()

    private fun turn(to: Boolean, taken: Boolean = true) {
        page.launch { switch.change(to) { if (taken) kept = to; taken } }
    }

    @Test
    fun `a change kept at once shows, each way`() {
        turn(false)
        assertFalse(on.value)
        assertFalse(changing.value)

        turn(true)
        assertTrue(on.value)
    }

    @Test
    fun `a change refused at once goes back to the kept choice, and is told`() {
        var failures = 0
        page.launch { switch.failures.collect { failures++ } }

        turn(false, taken = false)

        assertTrue(on.value)
        assertFalse(changing.value)
        assertEquals(1, failures)
    }
}
