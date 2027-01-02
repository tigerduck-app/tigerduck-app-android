package org.ntust.app.tigerduck.files

import android.app.Application
import android.os.Looper
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.android.play.core.splitinstall.SplitInstallException
import com.google.android.play.core.splitinstall.SplitInstallManager
import com.google.android.play.core.splitinstall.SplitInstallSessionState
import com.google.android.play.core.splitinstall.SplitInstallStateUpdatedListener
import com.google.android.play.core.splitinstall.model.SplitInstallErrorCode
import com.google.android.play.core.splitinstall.model.SplitInstallSessionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.files.DecoderInstaller.Step
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import java.time.Duration

/** What Google Play's module installer says, as the file viewer's page is told it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DecoderModuleTest {
    private val listeners = mutableListOf<SplitInstallStateUpdatedListener>()
    private val stopped = mutableListOf<Int>()
    private var sessions: () -> Task<List<SplitInstallSessionState>> = { Tasks.forResult(emptyList()) }
    private var starts: () -> Task<Int> = { Tasks.forResult(7) }

    private var onStop = {}

    // By name, as the interface has methods of Play's own no class outside can mean to write.
    private val play = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SplitInstallManager::class.java)) { _, method, args ->
        when (method.name) {
            "registerListener" -> { listeners += args[0] as SplitInstallStateUpdatedListener; null }
            "unregisterListener" -> { listeners -= args[0] as SplitInstallStateUpdatedListener; null }
            "getSessionStates" -> sessions()
            "startInstall" -> starts().also { started++ }
            "cancelInstall" -> { stopped += args[0] as Int; onStop(); Tasks.forResult<Void>(null) }
            else -> error(method.name)
        }
    } as SplitInstallManager

    /** How often a process went to Play at all. */
    private var managers = 0

    private fun process() = DecoderModule(RuntimeEnvironment.getApplication()) { play.also { managers++ } }

    private var module = process()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @After
    fun leave() = scope.cancel()

    private fun state(status: Int, bytes: Long = 0, total: Long = 0, id: Int = 7, name: String = "decoder", error: Int = 0) =
        SplitInstallSessionState.create(id, status, error, bytes, total, listOf(name), emptyList())

    /** The app's process dies, with its listener, and a new one starts. */
    private fun nextProcess() {
        page?.cancel()
        listeners.clear()
        managers = 0
        module = process()
        module.resume()
        // What it does off the main thread.
        repeat(10) { pass(Duration.ofMillis(50)); Thread.sleep(5) }
    }

    private fun pass(time: Duration) = shadowOf(Looper.getMainLooper()).idleFor(time)

    private fun until(what: () -> Boolean) {
        repeat(400) {
            pass(Duration.ofMillis(50))
            if (what()) return
            Thread.sleep(5)
        }
        throw AssertionError("not in time")
    }

    private fun plays(vararg running: SplitInstallSessionState) { sessions = { Tasks.forResult(running.toList()) } }

    /** The page that follows the download. */
    private var page: Job? = null

    private var started = 0

    /** A page that follows the download, once Play was asked for it or it was told of one. */
    private fun follow(until: () -> Boolean = { started > 0 }): List<Step> {
        started = 0
        val steps = mutableListOf<Step>()
        page = scope.launch { module.install().collect { steps += it } }
        until { until() || steps.isNotEmpty() }
        shadowOf(Looper.getMainLooper()).idle()
        return steps
    }

    private fun say(state: SplitInstallSessionState) {
        listeners.toList().forEach { it.onStateUpdate(state) }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `a download is told to its end`() {
        val steps = follow()
        say(state(SplitInstallSessionStatus.PENDING))
        say(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        say(state(SplitInstallSessionStatus.DOWNLOADING, 9, 99, name = "another"))
        say(state(SplitInstallSessionStatus.INSTALLING, 20, 20))
        say(state(SplitInstallSessionStatus.INSTALLED, 20, 20))

        assertEquals(listOf(Step.Running(), Step.Running(5, 20), Step.Running(20, 20), Step.Installed), steps)
    }

    @Test
    fun `no Play Store, an app it did not install, no network and a full phone are failures`() {
        for (code in listOf(SplitInstallErrorCode.PLAY_STORE_NOT_FOUND, SplitInstallErrorCode.APP_NOT_OWNED, SplitInstallErrorCode.NETWORK_ERROR, SplitInstallErrorCode.INSUFFICIENT_STORAGE)) {
            starts = { Tasks.forException(SplitInstallException(code)) }
            assertEquals("$code", listOf(Step.Failed), follow { false })
        }
        starts = { error("a broken Play") }
        assertEquals(listOf(Step.Failed), follow { false })
    }

    @Test
    fun `a full phone found out on the way is a failure too`() {
        val steps = follow()
        say(state(SplitInstallSessionStatus.FAILED, error = SplitInstallErrorCode.INSUFFICIENT_STORAGE))
        assertEquals(listOf(Step.Failed), steps)
    }

    @Test
    fun `a module that is there already is installed at once`() {
        starts = { Tasks.forResult(0) }
        assertEquals(listOf(Step.Installed), follow { false })
    }

    @Test
    fun `a download under way is followed, not started again`() {
        plays(state(SplitInstallSessionStatus.CANCELED, id = 3), state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        starts = { error("started again") }
        assertEquals(listOf(Step.Running(5, 20)), follow { false })
    }

    @Test
    fun `cancel stops the download, whose last words do not reach the next one`() {
        follow()
        say(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        page?.cancel()
        module.cancel()
        assertEquals(listOf(7), stopped)

        starts = { Tasks.forResult(8) }
        val next = follow()
        say(state(SplitInstallSessionStatus.CANCELED))
        say(state(SplitInstallSessionStatus.DOWNLOADING, 1, 20, id = 8))
        assertEquals(listOf<Step>(Step.Running(1, 20)), next)
    }

    @Test
    fun `cancel before Play gave it a number stops it once it has one`() {
        val number = TaskCompletionSource<Int>()
        var asked = false
        starts = { asked = true; number.task }
        follow { asked }
        module.cancel()
        assertTrue(stopped.isEmpty())
        number.setResult(7)
        until { stopped.isNotEmpty() }
        assertEquals(listOf(7), stopped)
    }

    @Test
    fun `a download goes on being heard with no page open, as Play unpacks it only for a listener`() {
        follow()
        say(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        page?.cancel()
        until { page?.isCompleted == true }
        assertEquals(1, listeners.size)

        say(state(SplitInstallSessionStatus.DOWNLOADING, 9, 20))
        assertEquals("the next page takes it up where it is", Step.Running(9, 20), follow { false }.first())
        say(state(SplitInstallSessionStatus.INSTALLED, 20, 20))
        assertEquals("one for the process", 1, listeners.size)
        assertEquals(0, started)
    }

    @Test
    fun `a download that finished unheard, in an earlier process, is asked for again`() {
        plays(state(SplitInstallSessionStatus.DOWNLOADED, 20, 20, id = 3))
        onStop = { plays() }
        val steps = follow { started > 0 }
        until { started > 0 }
        assertEquals(listOf(3), stopped)
        say(state(SplitInstallSessionStatus.INSTALLED, 20, 20))
        assertEquals(Step.Installed, steps.last())
    }

    @Test
    fun `one found as it finishes is let finish`() {
        plays(state(SplitInstallSessionStatus.DOWNLOADED, 20, 20, id = 3))
        val steps = follow { false }
        say(state(SplitInstallSessionStatus.INSTALLED, 20, 20, id = 3))
        assertEquals(Step.Installed, steps.last())
        assertTrue(stopped.isEmpty())
    }

    @Test
    fun `Download right after Cancel waits until Play let go of the old one`() {
        follow()
        say(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        var asked = 0
        sessions = {
            asked++
            Tasks.forResult(if (asked < 4) listOf(state(SplitInstallSessionStatus.CANCELING, 5, 20)) else emptyList())
        }
        starts = {
            if (asked < 4) Tasks.forException(SplitInstallException(SplitInstallErrorCode.INCOMPATIBLE_WITH_EXISTING_SESSION)) else Tasks.forResult(8)
        }
        page?.cancel()
        module.cancel()

        val next = follow { started > 0 }
        until { started > 0 }
        say(state(SplitInstallSessionStatus.DOWNLOADING, 1, 20, id = 8))
        assertEquals(Step.Running(1, 20), next.last())
        assertTrue("$next", Step.Failed !in next)
    }

    // The orders Play's answers and its words can come in.

    @Test
    fun `a canceled download's words before its number comes are not the next one's`() {
        val number = TaskCompletionSource<Int>()
        var asked = false
        starts = { asked = true; number.task }
        follow { asked }
        page?.cancel()
        module.cancel()
        say(state(SplitInstallSessionStatus.PENDING))

        starts = { Tasks.forResult(8) }
        val next = follow { true }
        pass(Duration.ofSeconds(2))
        assertEquals("until Play answers the first, it is not asked again", 0, started)
        number.setResult(7)
        until { 7 in stopped }
        say(state(SplitInstallSessionStatus.CANCELED))
        until { started > 0 }
        say(state(SplitInstallSessionStatus.DOWNLOADING, 1, 20, id = 8))
        assertEquals(listOf<Step>(Step.Running(1, 20)), next)
    }

    @Test
    fun `cancel stops a download Play told of before it gave its number`() {
        var asked = false
        starts = { asked = true; TaskCompletionSource<Int>().task }
        follow { asked }
        say(state(SplitInstallSessionStatus.PENDING))
        module.cancel()
        assertEquals(listOf(7), stopped)
    }

    @Test
    fun `a list from before a failure does not bring the download back`() {
        val list = TaskCompletionSource<List<SplitInstallSessionState>>()
        var asked = false
        sessions = { asked = true; list.task }
        val steps = follow { asked }
        say(state(SplitInstallSessionStatus.FAILED, error = SplitInstallErrorCode.NETWORK_ERROR))
        list.setResult(listOf(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20)))
        until { steps.isNotEmpty() }
        pass(Duration.ofSeconds(1))
        assertEquals(listOf(Step.Failed), steps)

        plays()
        starts = { Tasks.forResult(8) }
        val retry = follow()
        assertEquals("Retry asks Play anew", 1, started)
        say(state(SplitInstallSessionStatus.DOWNLOADING, 1, 20, id = 8))
        assertEquals(listOf<Step>(Step.Running(1, 20)), retry)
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
        val steps = follow { false }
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
        module.cancel()
        nextProcess()
        assertEquals("it was stopped", 0, managers)

        starts = { Tasks.forException(SplitInstallException(SplitInstallErrorCode.NETWORK_ERROR)) }
        follow { false }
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
        val steps = follow { false }
        pass(Duration.ofSeconds(15))
        assertEquals("as it may have gone unheard", listOf(3), stopped)
        assertEquals("Play has yet to end it", 0, started)
        say(state(SplitInstallSessionStatus.INSTALLED, 20, 20, id = 3))
        pass(Duration.ofSeconds(15))
        assertEquals(listOf(Step.Running(20, 20), Step.Installed), steps)
        assertEquals(0, started)
    }

    @Test
    fun `a handover that comes once Play was asked again counts too, whichever number Play gave`() {
        for (number in listOf(3, 8)) {
            plays(state(SplitInstallSessionStatus.DOWNLOADED, 20, 20, id = 3))
            starts = { Tasks.forResult(number) }
            val steps = follow { false }
            pass(Duration.ofSeconds(25))
            assertEquals(1, started)
            say(state(SplitInstallSessionStatus.INSTALLED, 20, 20, id = 3))
            assertEquals("$number", listOf(Step.Running(20, 20), Step.Installed), steps)
            nextProcess()
        }
    }

    @Test
    fun `Play's question is passed on`() {
        // By its parts: the library's own factory refuses to make a state of this kind.
        assertEquals(Step.NeedsConsent, DecoderModule.stepOf(SplitInstallSessionStatus.REQUIRES_USER_CONFIRMATION, 0, 20))
    }
}
