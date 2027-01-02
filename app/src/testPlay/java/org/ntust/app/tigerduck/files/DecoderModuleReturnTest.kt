package org.ntust.app.tigerduck.files

import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.android.play.core.splitinstall.SplitInstallException
import com.google.android.play.core.splitinstall.SplitInstallSessionState
import com.google.android.play.core.splitinstall.model.SplitInstallErrorCode
import com.google.android.play.core.splitinstall.model.SplitInstallSessionStatus
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.files.DecoderInstaller.Step
import java.time.Duration

/** A download an earlier process started, which Play may have finished with no app to hear of it. */
class DecoderModuleReturnTest : OverPlay() {

    @Test
    fun `a download that finished unheard, in an earlier process, is asked for again`() {
        plays(state(SplitInstallSessionStatus.DOWNLOADED, 20, 20, id = 3))
        onStop = { plays(); Tasks.forResult(null) }
        val steps = follow()
        assertEquals(listOf(3), stopped)
        say(state(SplitInstallSessionStatus.INSTALLED, 20, 20))
        assertEquals(Step.Installed, steps.last())
    }

    @Test
    fun `one found as it finishes is let finish`() {
        plays(state(SplitInstallSessionStatus.DOWNLOADED, 20, 20, id = 3))
        val steps = follow { it.last() == Step.Running(20, 20) }
        say(state(SplitInstallSessionStatus.INSTALLED, 20, 20, id = 3))
        assertEquals(Step.Installed, steps.last())
        assertTrue(stopped.isEmpty())
    }

    @Test
    fun `a list from before a failure does not bring the download back, and nothing starts without a tap`() {
        val list = TaskCompletionSource<List<SplitInstallSessionState>>()
        var asked = false
        sessions = { asked = true; list.task }
        val steps = watch()
        val _ = scope.launch { module.find() }
        until { asked }
        say(state(SplitInstallSessionStatus.FAILED, error = SplitInstallErrorCode.NETWORK_ERROR))
        list.setResult(listOf(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20)))
        pass(Duration.ofSeconds(20))
        assertEquals(emptyList<Step>(), steps)
        assertEquals(0, started)
    }

    @Test
    fun `a page that looks follows the download there is, and a failure of it waits for a tap`() {
        plays(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        val steps = watch()
        val _ = scope.launch { module.find() }
        until { steps.isNotEmpty() }
        plays()
        say(state(SplitInstallSessionStatus.FAILED, error = SplitInstallErrorCode.NETWORK_ERROR))
        pass(Duration.ofSeconds(20))
        assertEquals(listOf(Step.Running(5, 20), Step.Failed), steps)
        assertEquals(0, started)

        starts = { Tasks.forResult(8) }
        val retry = follow()
        say(state(SplitInstallSessionStatus.DOWNLOADING, 1, 20, id = 8))
        assertEquals(Step.Running(1, 20), retry.last())
    }

    @Test
    fun `a download from an earlier process is heard out with no page open, however long it unpacks`() {
        follow()
        say(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        plays(state(SplitInstallSessionStatus.DOWNLOADING, 9, 20))
        nextProcess()
        assertEquals("with no page", 1, listeners.size)

        // Finished: Play's library unpacks it and says nothing until that is done.
        plays(state(SplitInstallSessionStatus.DOWNLOADED, 20, 20))
        started = 0
        val steps = watch()
        val _ = scope.launch { module.find() }
        pass(Duration.ofMinutes(1))
        say(state(SplitInstallSessionStatus.INSTALLED, 20, 20))
        assertEquals(Step.Installed, steps.last())
        assertEquals(emptyList<Int>(), stopped)
        assertEquals(0, started)
    }

    @Test
    fun `a process goes to Play by itself only for a download left under way`() {
        nextProcess()
        assertEquals("none was ever asked for", 0, managers)

        follow()
        say(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        say(state(SplitInstallSessionStatus.INSTALLED, 20, 20))
        nextProcess()
        assertEquals("it came", 0, managers)

        follow()
        cancel()
        nextProcess()
        assertEquals("it was stopped", 0, managers)

        starts = { Tasks.forException(SplitInstallException(SplitInstallErrorCode.NETWORK_ERROR)) }
        follow { it.last() == Step.Failed }
        nextProcess()
        assertEquals("it did not start", 0, managers)

        starts = { Tasks.forResult(9) }
        follow()
        sessions = { Tasks.forException(SplitInstallException(SplitInstallErrorCode.INTERNAL_ERROR)) }
        nextProcess()
        assertEquals("it may still be under way", 1, managers)
        plays()
        nextProcess()
        assertEquals("Play does not say otherwise", 1, managers)
        nextProcess()
        assertEquals("it ended while no process ran", 0, managers)
    }

    @Test
    fun `a handover slower than the wait for it still counts, and nothing else starts before the old one ended`() {
        plays(state(SplitInstallSessionStatus.DOWNLOADED, 20, 20, id = 3))
        val steps = follow { it.last() == Step.Running(20, 20) }
        pass(Duration.ofSeconds(15))
        assertEquals("as it may have gone unheard", listOf(3), stopped)
        assertEquals("Play has yet to end it", 0, started)
        say(state(SplitInstallSessionStatus.INSTALLED, 20, 20, id = 3))
        pass(Duration.ofSeconds(15))
        assertEquals(listOf(Step.Running(), Step.Running(20, 20), Step.Installed), steps)
        assertEquals(0, started)
    }

    @Test
    fun `a handover that comes once Play was asked again counts too, whichever number Play gave`() {
        for (number in listOf(3, 8)) {
            plays(state(SplitInstallSessionStatus.DOWNLOADED, 20, 20, id = 3))
            starts = { Tasks.forResult(number) }
            val steps = follow { it.last() == Step.Running(20, 20) }
            pass(Duration.ofSeconds(25))
            assertEquals(1, started)
            say(state(SplitInstallSessionStatus.INSTALLED, 20, 20, id = 3))
            assertEquals("$number", listOf(Step.Running(), Step.Running(20, 20), Step.Installed), steps)
            say(state(SplitInstallSessionStatus.PENDING, id = number))
            assertEquals("the other one's words say nothing more", Step.Installed, steps.last())
            nextProcess()
        }
    }

    @Test
    fun `the next process hears out a download Play refused to cancel`() {
        onStop = { Tasks.forException(SplitInstallException(SplitInstallErrorCode.INTERNAL_ERROR)) }
        follow()
        plays(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        say(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        module.cancel()
        pass(Duration.ofSeconds(1))
        nextProcess()
        assertEquals(1, managers)
    }

    @Test
    fun `a cancel ends one that finished unheard even if Play refuses, as nothing more comes of it`() {
        plays(state(SplitInstallSessionStatus.DOWNLOADED, 20, 20, id = 3))
        onStop = { Tasks.forException(SplitInstallException(SplitInstallErrorCode.INVALID_REQUEST)) }
        val steps = follow { it.last() == Step.Running(20, 20) }
        module.cancel()
        pass(Duration.ofSeconds(1))
        assertEquals(Step.Canceled, steps.last())
        pass(Duration.ofSeconds(30))
        assertEquals("nothing starts without a tap", 0, started)
        say(state(SplitInstallSessionStatus.INSTALLED, 20, 20, id = 3))
        assertEquals("it was on its way after all", Step.Installed, steps.last())
    }

    @Test
    fun `a download that finished while the app was not running is fetched to its end with no viewer open`() {
        follow()
        say(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        started = 0
        plays(state(SplitInstallSessionStatus.DOWNLOADED, 20, 20))
        onStop = { plays(); Tasks.forResult(null) }
        starts = { Tasks.forResult(8) }
        nextProcess()
        until { started > 0 }
        assertEquals(listOf(7), stopped)

        say(state(SplitInstallSessionStatus.INSTALLED, 20, 20, id = 8))
        nextProcess()
        assertEquals("it came", 0, managers)
    }

    @Test
    fun `it is left as it is until the app is on the screen, as Play starts nothing for one that is not`() {
        follow()
        plays(state(SplitInstallSessionStatus.DOWNLOADED, 20, 20))
        onStop = { plays(); Tasks.forResult(null) }
        started = 0
        isInFront.value = false
        nextProcess()
        pass(Duration.ofMinutes(5))
        assertEquals(emptyList<Int>(), stopped)
        assertEquals(1, listeners.size)

        isInFront.value = true
        until { started > 0 }
        assertEquals(listOf(7), stopped)
    }
}
