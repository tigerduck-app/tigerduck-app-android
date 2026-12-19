package org.ntust.app.tigerduck.ui.screen.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.penpal.PenPalPausingSwitch
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import java.io.IOException
import kotlin.reflect.KClass

/**
 * Turning TigerSync or course sync off on the last device that has both on pauses every pen pal,
 * so a student with one is asked there first, and the switch goes off only once the backend took
 * it (iOS SyncOffQuestion.swift:39-97, PenPalsOwnSyncOffTests).
 */
class SyncOffQuestionTest {

    @get:Rule
    val main = MainDispatcherRule()

    private var series = SignInSeries()
    private var hasPenPals = true
    private var isLast: suspend (SignIn) -> Boolean? = { true }
    private val lastReads = mutableListOf<SignIn>()
    private var send: suspend (PenPalPausingSwitch, SignIn) -> Unit = { which, _ -> sent += which }
    private val sent = mutableListOf<PenPalPausingSwitch>()
    private val penPalReads = mutableListOf<SignIn>()

    // The switch on its screen, and every write to it.
    private var on = true
    private val writes = mutableListOf<Boolean>()
    private val set: (Boolean) -> Unit = { on = it; writes += it }

    // Each write to the stored switches.
    private val storage = MutableStateFlow(0)

    private val question by lazy {
        SyncOffQuestion(
            hasPenPals = { hasPenPals },
            isLastSharingDevice = { lastReads += it; isLast(it) },
            send = { which, signIn -> send(which, signIn) },
            read = { penPalReads += it },
            isOn = { on },
            stores = storage.map { },
            currentSignIn = { series.current },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
    }

    private fun turnOff(which: PenPalPausingSwitch = PenPalPausingSwitch.TIGER_SYNC) = question.set(which, false, set)

    @Test
    fun `without a pen pal a switch goes off at once, and turning one on is never asked about`() {
        hasPenPals = false
        turnOff()

        assertFalse(on)
        assertNull(question.asked.value)
        assertTrue("no read of the backend", lastReads.isEmpty())

        hasPenPals = true
        question.set(PenPalPausingSwitch.COURSES, true, set)
        assertTrue(on)
        assertNull(question.asked.value)
    }

    /**
     * Whether to ask is read past the screen, as iOS's read runs in a task of its own
     * (SyncOffQuestion.swift:46-70): a student without a pen pal who turns a switch off and leaves
     * before the list is read still has it off, as a turn-off with nothing to ask always did.
     */
    @Test
    fun `a switch turned off as its screen goes still goes off once the list is read`() {
        val listRead = CompletableDeferred<Boolean>()
        val owners = ViewModelStore()
        val leaving = ViewModelProvider.create(
            owners,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: KClass<T>, extras: CreationExtras): T = SyncOffQuestion(
                    hasPenPals = { listRead.await() },
                    isLastSharingDevice = { true },
                    send = { _, _ -> },
                    read = {},
                    isOn = { on },
                    stores = storage.map { },
                    currentSignIn = { series.current },
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                ) as T
            },
        )[SyncOffQuestion::class]

        leaving.set(PenPalPausingSwitch.TIGER_SYNC, false, set)
        owners.clear()
        listRead.complete(false)

        assertFalse(on)
    }

    @Test
    fun `a device that is not the last to share turns off without a question, and the last one, or one not answered, asks`() {
        for (which in PenPalPausingSwitch.entries) {
            for ((last, asks) in listOf(false to false, true to true, null to true)) {
                on = true
                question.dismiss()
                isLast = { last }

                turnOff(which)

                assertEquals("$which, $last", asks, question.asked.value != null)
                assertEquals("$which, $last", asks, on)
                assertFalse(question.isSending.value)
            }
        }
        assertEquals(listOf(series.current), lastReads.distinct())
    }

    @Test
    fun `the question names the switch that was turned`() {
        turnOff(PenPalPausingSwitch.TIGER_SYNC)
        assertEquals(R.string.sync_courses_toggle, question.asked.value!!.name)
        question.dismiss()

        turnOff(PenPalPausingSwitch.COURSES)
        val asked = question.asked.value!!
        assertEquals(PenPalPausingSwitch.COURSES, asked.which)
        assertEquals(R.string.sync_content_class_table_all, asked.name)
        assertEquals(series.current, asked.signIn)
    }

    @Test
    fun `the switch shows off while the answer is read, and on again calls the read off and turns off nothing`() {
        val answer = CompletableDeferred<Boolean?>()
        isLast = { answer.await() }

        turnOff(PenPalPausingSwitch.COURSES)
        assertEquals(PenPalPausingSwitch.COURSES, question.readingOff.value)
        assertTrue("stored on still", on)

        question.set(PenPalPausingSwitch.COURSES, true, set)
        assertNull(question.readingOff.value)
        answer.complete(false)

        assertTrue(on)
        assertTrue(writes.isEmpty())
        assertNull(question.asked.value)
    }

    @Test
    fun `an answer after a sign-out, or after the switch went off another way, asks and turns off nothing`() {
        isLast = { series.end(); false }
        turnOff()
        assertTrue(on)
        assertNull(question.asked.value)
        assertNull(question.readingOff.value)

        series = SignInSeries()
        isLast = { on = false; true }
        turnOff()
        assertNull(question.asked.value)
    }

    @Test
    fun `confirmed, the switch stays on while the change is sent and goes off once the backend took it`() = runTest {
        for (which in PenPalPausingSwitch.entries) {
            on = true
            sent.clear()
            val landed = CompletableDeferred<Unit>()
            send = { w, _ ->
                assertTrue("on while sent", on)
                sent += w
                landed.await()
            }
            turnOff(which)
            val asked = question.asked.value!!

            val sending = question.confirm(asked)
            assertNotNull(sending)
            assertNull(question.asked.value)
            assertTrue(question.isSending.value)
            assertTrue(on)
            landed.complete(Unit)
            sending!!.join()

            assertFalse(on)
            assertEquals(listOf(which), sent)
            assertFalse(question.isSending.value)
            assertFalse(question.showsFailed.value)
        }
    }

    @Test
    fun `a switch stays on and the failure shows when the backend cannot be reached`() = runTest {
        send = { _, _ -> throw IOException("offline") }
        turnOff()

        question.confirm(question.asked.value!!)!!.join()

        assertTrue(on)
        assertTrue(question.showsFailed.value)
        assertFalse(question.isSending.value)
        question.dismissFailure()
        assertFalse(question.showsFailed.value)
    }

    @Test
    fun `an answer for an account that signed out sends nothing, a failure after one shows nothing, and a second answer sends nothing`() = runTest {
        turnOff()
        val stale = question.asked.value!!
        series.end()
        assertNull(question.confirm(stale))
        assertTrue(sent.isEmpty())

        series = SignInSeries()
        send = { _, _ -> series.end(); throw IOException("timed out") }
        turnOff()
        question.confirm(question.asked.value!!)!!.join()
        assertFalse(question.showsFailed.value)
        assertTrue(on)

        series = SignInSeries()
        val landed = CompletableDeferred<Unit>()
        send = { which, _ -> sent += which; landed.await() }
        turnOff()
        val asked = question.asked.value!!
        val first = question.confirm(asked)
        assertNull("one at a time", question.confirm(asked))
        turnOff()
        assertNull("no question while one is sent", question.asked.value)
        landed.complete(Unit)
        first!!.join()
        assertEquals(1, sent.size)
        assertFalse(on)
    }

    /**
     * A screen built again (a rotation, a return) while a confirmed turn-off is out reads the
     * switch still on, and the turn-off is stored after: the screen follows the switch as stored,
     * as iOS's toggles are bound to it, so it shows off then.
     */
    @Test
    fun `a screen follows its switch as stored, so a turn-off confirmed after it was built again shows`() = runTest {
        for (which in PenPalPausingSwitch.entries) {
            on = true
            val shown = mutableListOf<Boolean>()
            val following = launch(Dispatchers.Unconfined) { question.stored(which).collect { shown += it } }
            storage.value++
            turnOff(which)
            val landed = CompletableDeferred<Unit>()
            send = { _, _ -> landed.await() }
            val sending = question.confirm(question.asked.value!!)!!
            storage.value++
            assertEquals("$which: on while sent, whatever else is written", listOf(true), shown)

            landed.complete(Unit)
            sending.join()
            storage.value++
            following.cancel()

            assertEquals("$which", listOf(true, false), shown)
        }
    }

    @Test
    fun `the pen pals are read once a switch's change was sent, and only with one`() = runTest {
        val change = Job()
        question.readPenPals(after = change)
        assertTrue("not before the change is sent", penPalReads.isEmpty())
        change.complete()
        change.join()
        assertEquals(listOf(series.current), penPalReads)

        hasPenPals = false
        question.readPenPals(after = Job().apply { complete() })
        assertEquals(1, penPalReads.size)
    }
}
