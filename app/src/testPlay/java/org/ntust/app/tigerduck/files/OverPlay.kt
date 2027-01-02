package org.ntust.app.tigerduck.files

import android.app.Application
import android.os.Looper
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.android.play.core.splitinstall.SplitInstallManager
import com.google.android.play.core.splitinstall.SplitInstallSessionState
import com.google.android.play.core.splitinstall.SplitInstallStateUpdatedListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.files.DecoderInstaller.Step
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import java.time.Duration

/** A [DecoderModule] over a Google Play that says what the test has it say, and the pages that watch it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
abstract class OverPlay {
    protected val listeners = mutableListOf<SplitInstallStateUpdatedListener>()
    protected val stopped = mutableListOf<Int>()
    protected var sessions: () -> Task<List<SplitInstallSessionState>> = { Tasks.forResult(emptyList()) }
    protected var starts: () -> Task<Int> = { Tasks.forResult(7) }

    /** Play ends what it is asked to, unless told otherwise. */
    protected var onStop: () -> Task<Void> = { Tasks.forResult(null) }

    // By name, as the interface has methods of Play's own no class outside can mean to write.
    private val play = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SplitInstallManager::class.java)) { _, method, args ->
        when (method.name) {
            "registerListener" -> { listeners += args[0] as SplitInstallStateUpdatedListener; null }
            "unregisterListener" -> { listeners -= args[0] as SplitInstallStateUpdatedListener; null }
            "getSessionStates" -> sessions()
            "startInstall" -> starts().also { started++ }
            "startConfirmationDialogForResult" -> showsQuestion
            "cancelInstall" -> { stopped += args[0] as Int; onStop() }
            else -> error(method.name)
        }
    } as SplitInstallManager

    protected var showsQuestion = true

    /** How often a process went to Play at all. */
    protected var managers = 0

    protected val isInFront = MutableStateFlow(true)

    private fun process() = DecoderModule(RuntimeEnvironment.getApplication(), { isInFront.first { it } }) { play.also { managers++ } }

    protected var module = process()
    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @After
    fun leave() = scope.cancel()

    protected fun state(status: Int, bytes: Long = 0, total: Long = 0, id: Int = 7, name: String = "decoder", error: Int = 0) =
        SplitInstallSessionState.create(id, status, error, bytes, total, listOf(name), emptyList())

    /** The app's process dies, with its listener, and a new one starts. */
    protected fun nextProcess() {
        page?.cancel()
        listeners.clear()
        managers = 0
        module = process()
        module.resume()
        // What it does off the main thread.
        repeat(10) { pass(Duration.ofMillis(50)); Thread.sleep(5) }
    }

    protected fun pass(time: Duration) = shadowOf(Looper.getMainLooper()).idleFor(time)

    protected fun until(what: () -> Boolean) {
        repeat(400) {
            pass(Duration.ofMillis(50))
            if (what()) return
            Thread.sleep(5)
        }
        throw AssertionError("not in time")
    }

    protected fun plays(vararg running: SplitInstallSessionState) { sessions = { Tasks.forResult(running.toList()) } }

    /** The page that shows the download. */
    protected var page: Job? = null

    protected var started = 0

    /** What a page is told of the download. */
    protected fun watch(): List<Step> {
        val steps = mutableListOf<Step>()
        page = scope.launch { module.download.filterNotNull().collect { steps += it } }
        shadowOf(Looper.getMainLooper()).idle()
        return steps
    }

    /** As [watch], from a tap on Download [until] what Play then does, which is to be asked for it. */
    protected fun follow(until: (List<Step>) -> Boolean = { started > 0 }): List<Step> {
        started = 0
        module.install()
        val steps = watch()
        until { until(steps) }
        shadowOf(Looper.getMainLooper()).idle()
        return steps
    }

    protected fun cancel() {
        module.cancel()
        until { module.download.value == Step.Canceled }
    }

    protected fun say(state: SplitInstallSessionState) {
        listeners.toList().forEach { it.onStateUpdate(state) }
        shadowOf(Looper.getMainLooper()).idle()
    }
}
