package org.ntust.app.tigerduck.analytics

import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.ntust.app.tigerduck.shared.RequestStop
import org.ntust.app.tigerduck.util.RequestStopRule

/** Whether analytics are collected: the student's setting, and never while requests are stopped (#611). */
class AnalyticsSwitchTest {
    @get:Rule val stop = RequestStopRule()

    /** The setting as the preferences hold it, and what Firebase was last told. */
    private var setting = false
    private var collecting = false
    private var turnedOn = 0
    private var forgotten = 0
    private val switch = AnalyticsSwitch(
        setting = { setting },
        collect = { if (it && !collecting) turnedOn++; collecting = it },
        forget = { forgotten++ },
    )

    /** As the privacy page and Settings write it. */
    private fun choose(on: Boolean) {
        setting = on
        switch.chosen(on)
    }

    @Test
    fun `an app that started free stops collecting as the block falls, and goes on after each one`() = runTest(UnconfinedTestDispatcher()) {
        choose(true)
        switch.followStop(backgroundScope)
        assertTrue(collecting)
        repeat(2) {
            RequestStop.set(true)
            assertFalse(collecting)
            RequestStop.set(false)
            assertTrue(collecting)
        }
        assertEquals("a block is no opt-out", 0, forgotten)
    }

    @Test
    fun `one that starts blocked collects only once it is free`() = runTest(UnconfinedTestDispatcher()) {
        RequestStop.set(true)
        choose(true)
        switch.followStop(backgroundScope)
        assertFalse(collecting)
        RequestStop.set(false)
        assertTrue(collecting)
    }

    @Test
    fun `a student who had it off never has it turned on`() = runTest(UnconfinedTestDispatcher()) {
        choose(false)
        switch.followStop(backgroundScope)
        RequestStop.set(true)
        RequestStop.set(false)
        assertEquals(0, turnedOn)
    }

    @Test
    fun `a setting changed meanwhile holds once the block ends`() = runTest(UnconfinedTestDispatcher()) {
        choose(true)
        switch.followStop(backgroundScope)
        RequestStop.set(true)
        choose(false)
        assertEquals("an opt-out forgets at once", 1, forgotten)
        RequestStop.set(false)
        assertFalse(collecting)

        RequestStop.set(true)
        choose(true)
        assertFalse("not while blocked", collecting)
        RequestStop.set(false)
        assertTrue(collecting)
    }

    /** A full reset clears the setting and tells nobody. */
    @Test
    fun `a setting cleared from under it is read again as the block ends`() = runTest(UnconfinedTestDispatcher()) {
        choose(true)
        switch.followStop(backgroundScope)
        RequestStop.set(true)
        setting = false
        RequestStop.set(false)
        assertFalse(collecting)
    }
}
