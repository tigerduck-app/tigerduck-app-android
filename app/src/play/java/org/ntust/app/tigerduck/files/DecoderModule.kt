package org.ntust.app.tigerduck.files

import android.content.Context
import android.util.Log
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import com.google.android.gms.tasks.Task
import com.google.android.play.core.splitcompat.SplitCompat
import com.google.android.play.core.splitinstall.SplitInstallException
import com.google.android.play.core.splitinstall.SplitInstallManager
import com.google.android.play.core.splitinstall.SplitInstallManagerFactory
import com.google.android.play.core.splitinstall.SplitInstallRequest
import com.google.android.play.core.splitinstall.SplitInstallSessionState
import com.google.android.play.core.splitinstall.SplitInstallStateUpdatedListener
import com.google.android.play.core.splitinstall.model.SplitInstallSessionStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.ntust.app.tigerduck.files.DecoderInstaller.Step
import org.ntust.app.tigerduck.util.logSummary
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The decoder as Google Play delivers it, the bundle's on-demand `:decoder` module. A build Play did
 * not install has no module to get: Play answers with an error, and the download with [Step.Failed].
 * Called on the main thread, where Play's listener is too, but for [makeLoadable].
 *
 * The download is the process's, not the page's: Play hands over what it fetched in a broadcast its
 * library hears only while the app has a listener, and unpacks there. So the one listener stays.
 */
@Singleton
class DecoderModule(private val context: Context, managerOf: () -> SplitInstallManager) : DecoderInstaller {

    @Inject
    constructor(@ApplicationContext context: Context) : this(context, { SplitInstallManagerFactory.create(context) })

    private val manager by lazy(managerOf)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Where the download stands; null from its start until Play tells of it. */
    private val step = MutableStateFlow<Step?>(null)

    /** Brings the download about, up to Play's taking it on. */
    private var bringing: Job? = null

    /** What Play was last asked for, which [cancel] may come before the answer to. */
    private var asked: Task<Int>? = null

    /** The download under way: its number, and what Play last told of it. */
    private var number: Int? = null
    private var session: SplitInstallSessionState? = null

    /** Goes up with each word from Play. */
    private val heard = MutableStateFlow(0)
    private val listener = SplitInstallStateUpdatedListener {
        if (it.isOurs()) {
            heard.value++
            tell(it)
        }
    }
    private var listens = false

    /** Downloads the student stopped, whose last words Play still sends, maybe into the next one. */
    private val stopped = mutableSetOf<Int>()

    /** Goes up with each [cancel], for one that comes before Play has given the download a number. */
    private var cancels = 0

    override val canInstall = FROM_STORE

    /**
     * Adds the module's files to the app's class loader, where the libraries' own
     * System.loadLibrary looks. Play hands a module to the running app only once this ran.
     */
    override fun makeLoadable() {
        runCatching { SplitCompat.install(context) }
            .onFailure { Log.w(TAG, "split files not added: ${it.logSummary()}") }
    }

    private fun isUnderWay() = bringing?.isActive == true || step.value.let { it is Step.Running || it == Step.NeedsConsent }

    override suspend fun isRunning(): Boolean = isUnderWay() || running() != null

    private suspend fun running() = sessions().firstOrNull { it.isOurs() && it.status() != SplitInstallSessionStatus.CANCELING }

    /** The downloads Play has not ended, or none where it does not say. */
    private suspend fun sessions(): List<SplitInstallSessionState> = try {
        withTimeoutOrNull(PATIENCE_MS) { manager.sessionStates.await() }.orEmpty().filterNot { it.hasTerminalStatus() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "downloads not listed: ${e.logSummary()}")
        emptyList()
    }

    private fun SplitInstallSessionState.isOurs() = NAME in moduleNames() && sessionId() !in stopped

    private fun tell(state: SplitInstallSessionState) {
        session = state.takeUnless { it.hasTerminalStatus() }
        number = session?.sessionId()
        if (state.status() == SplitInstallSessionStatus.FAILED) Log.w(TAG, "download failed: ${state.errorCode()}")
        step.value = stepOf(state.status(), state.bytesDownloaded(), state.totalBytesToDownload())
    }

    override fun install(): Flow<Step> = flow {
        if (!isUnderWay()) {
            step.value = null
            bringing = scope.launch { bring() }
        }
        emitAll(
            step.filterNotNull().transformWhile {
                emit(it)
                it is Step.Running || it == Step.NeedsConsent
            },
        )
    }

    private suspend fun bring() {
        try {
            withContext(Dispatchers.IO) { makeLoadable() }
            if (!listens) manager.registerListener(listener)
            listens = true
            letGo()
            val running = running()
            if (running != null) tell(running)
            if (running == null || wentUnheard(running)) {
                if (start() == ALREADY_INSTALLED) step.value = Step.Installed
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // No Play Store, an app it did not install, no network, a full phone.
            Log.w(TAG, "download not started: ${e.logSummary()} ${(e as? SplitInstallException)?.errorCode ?: ""}")
            step.value = Step.Failed
        }
    }

    /**
     * Whether [found] finished in an earlier process, with nobody to hand it to: it would stand so
     * for good, and is stopped. One that only just finished still has its word on the way.
     */
    private suspend fun wentUnheard(found: SplitInstallSessionState): Boolean {
        if (found.status() != SplitInstallSessionStatus.DOWNLOADED) return false
        val before = heard.value
        if (withTimeoutOrNull(HANDOVER_MS) { heard.first { it != before } } != null) return false
        stop(found.sessionId())
        letGo()
        return true
    }

    /** Waits for Play to end what was stopped: until then it refuses to start the module anew. */
    private suspend fun letGo() {
        withTimeoutOrNull(LET_GO_MS) {
            // One stopped before it had a number has it once Play answers, and is stopped then (start).
            asked?.let { runCatching { it.await() } }
            while (sessions().any { it.sessionId() in stopped }) delay(ASK_AGAIN_MS)
        }
    }

    /** Asks Play for the module: the download's number. */
    private suspend fun start(): Int {
        val before = cancels
        val asked = manager.startInstall(SplitInstallRequest.newBuilder().addModule(NAME).build())
        this.asked = asked
        // Apart from the coroutine, which a cancel ends before the number comes.
        asked.addOnSuccessListener { if (cancels != before) stop(it) else number = it }
        return asked.await()
    }

    override fun askConsent(launcher: ActivityResultLauncher<IntentSenderRequest>): Boolean {
        val waiting = session ?: return false
        return runCatching { manager.startConfirmationDialogForResult(waiting, launcher) }
            .onFailure { Log.w(TAG, "consent not asked: ${it.logSummary()}") }
            .getOrDefault(false)
    }

    override fun cancel() {
        cancels++
        bringing?.cancel()
        number?.let(::stop)
        number = null
        session = null
        step.value = Step.Canceled
    }

    private fun stop(id: Int) {
        if (id == ALREADY_INSTALLED) return
        stopped += id
        runCatching { manager.cancelInstall(id) }.onFailure { Log.w(TAG, "download not stopped: ${it.logSummary()}") }
    }

    companion object {
        /** This build may have come from Google Play without the decoder. */
        const val FROM_STORE = true

        private const val TAG = "DecoderModule"

        /** As settings.gradle.kts names the module. */
        private const val NAME = "decoder"

        /** How long the page waits to hear whether a download runs, before it asks without knowing. */
        private const val PATIENCE_MS = 3_000L

        /** How long a finished download may take to be handed over: the unpacking comes after it. */
        private const val HANDOVER_MS = 10_000L

        /** How long Play may take to end a stopped download, and how often it is asked. */
        private const val LET_GO_MS = 10_000L
        private const val ASK_AGAIN_MS = 250L

        /** What Play gives in place of a number when there is nothing to download. */
        private const val ALREADY_INSTALLED = 0

        internal fun stepOf(status: Int, bytes: Long, total: Long): Step = when (status) {
            SplitInstallSessionStatus.REQUIRES_USER_CONFIRMATION -> Step.NeedsConsent
            SplitInstallSessionStatus.INSTALLED -> Step.Installed
            SplitInstallSessionStatus.CANCELED, SplitInstallSessionStatus.CANCELING -> Step.Canceled
            SplitInstallSessionStatus.FAILED -> Step.Failed
            else -> Step.Running(bytes, total.takeIf { it > 0 })
        }
    }
}
