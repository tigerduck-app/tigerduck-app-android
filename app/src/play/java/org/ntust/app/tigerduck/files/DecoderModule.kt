package org.ntust.app.tigerduck.files

import android.content.Context
import android.util.Log
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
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
 */
@Singleton
class DecoderModule(private val context: Context, managerOf: () -> SplitInstallManager) : DecoderInstaller {

    @Inject
    constructor(@ApplicationContext context: Context) : this(context, { SplitInstallManagerFactory.create(context) })

    private val manager by lazy(managerOf)

    /** The download under way: its number, and what Play last told of it. */
    private var number: Int? = null
    private var session: SplitInstallSessionState? = null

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

    override suspend fun isRunning(): Boolean = running() != null

    private suspend fun running(): SplitInstallSessionState? = try {
        withTimeoutOrNull(PATIENCE_MS) { manager.sessionStates.await() }?.firstOrNull { it.isOurs() && !it.hasTerminalStatus() && it.status() != SplitInstallSessionStatus.CANCELING }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "downloads not listed: ${e.logSummary()}")
        null
    }

    private fun SplitInstallSessionState.isOurs() = NAME in moduleNames() && sessionId() !in stopped

    override fun install(): Flow<Step> = callbackFlow {
        fun tell(state: SplitInstallSessionState) {
            session = state.takeUnless { it.hasTerminalStatus() }
            number = session?.sessionId()
            if (state.status() == SplitInstallSessionStatus.FAILED) Log.w(TAG, "download failed: ${state.errorCode()}")
            trySend(stepOf(state.status(), state.bytesDownloaded(), state.totalBytesToDownload()))
            if (state.hasTerminalStatus()) close()
        }

        val listener = SplitInstallStateUpdatedListener { if (it.isOurs()) tell(it) }
        launch {
            try {
                withContext(Dispatchers.IO) { makeLoadable() }
                manager.registerListener(listener)
                val running = running()
                if (running != null) {
                    tell(running)
                } else if (start() == ALREADY_INSTALLED) {
                    trySend(Step.Installed)
                    close()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No Play Store, an app it did not install, no network, a full phone.
                Log.w(TAG, "download not started: ${e.logSummary()} ${(e as? SplitInstallException)?.errorCode ?: ""}")
                trySend(Step.Failed)
                close()
            }
        }
        awaitClose { runCatching { manager.unregisterListener(listener) } }
    }.buffer(Channel.UNLIMITED)

    /** Asks Play for the module: the download's number. */
    private suspend fun start(): Int {
        val before = cancels
        val asked = manager.startInstall(SplitInstallRequest.newBuilder().addModule(NAME).build())
        // Apart from the page, which may be gone when the number comes.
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
        number?.let(::stop)
        number = null
        session = null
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
