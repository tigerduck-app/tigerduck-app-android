package org.ntust.app.tigerduck.files

import android.content.Context
import android.util.Log
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.core.content.edit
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
 * Called on the main thread, where Play's words and answers come too, but for [makeLoadable].
 *
 * The download is the process's, not the page's: Play hands over what it fetched in a broadcast its
 * library hears only while the app has a listener, and unpacks there. So the one listener stays,
 * from a process's first look at Play, which an earlier process's download brings about ([resume]).
 *
 * Play's words on a download, its answers and its lists overtake one another. So each word is kept
 * under its download's number ([words]), and a page is told only those of the download its [Request]
 * turned out to be.
 */
@Singleton
class DecoderModule(private val context: Context, managerOf: () -> SplitInstallManager) : DecoderInstaller {

    @Inject
    constructor(@ApplicationContext context: Context) : this(context, { SplitInstallManagerFactory.create(context) })

    /** One Download, from the tap to its end or its Cancel. */
    private class Request {
        /** Where it stands; null until Play tells of it. An end is its last. */
        val step = MutableStateFlow<Step?>(null)
        val isOpen get() = step.value.let { it == null || it is Step.Running || it == Step.NeedsConsent }

        /** The number of the download it is, once known. */
        var session: Int? = null

        /** Brings the download about, up to Play's taking it on. */
        var bringing: Job? = null

        fun tell(next: Step) {
            if (isOpen) step.value = next
        }
    }

    private val manager by lazy(managerOf)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** The student's last Download, unless stopped. */
    private var request: Request? = null

    /** Whose number Play has yet to give, which a [cancel] may come before. */
    private var asking: Request? = null

    /** The last word on each of the module's downloads, by number. A list gives only a download's first. */
    private val words = mutableMapOf<Int, SplitInstallSessionState>()

    /** The downloads stopped here, which Play may take its time to end. */
    private val stopped = mutableSetOf<Int>()

    private val listener = SplitInstallStateUpdatedListener(::hear)
    private var listens = false

    /** Holds, for the next process, whether a download is to be heard out. */
    private val prefs by lazy { context.getSharedPreferences("decoder_module", Context.MODE_PRIVATE) }

    override val canInstall = FROM_STORE

    /**
     * Adds the module's files to the app's class loader, where the libraries' own
     * System.loadLibrary looks. Play hands a module to the running app only once this ran.
     */
    override fun makeLoadable() {
        runCatching { SplitCompat.install(context) }
            .onFailure { Log.w(TAG, "split files not added: ${it.logSummary()}") }
    }

    override fun resume() {
        val _ = scope.launch {
            if (withContext(Dispatchers.IO) { prefs.getBoolean(KEY_AWAITED, false) } && look() != null) remember()
        }
    }

    /** Called wherever a download may have begun or ended. */
    private fun remember() {
        val awaited = request?.isOpen == true || words.any { (id, word) -> !word.hasTerminalStatus() && id !in stopped }
        if (prefs.getBoolean(KEY_AWAITED, false) != awaited) prefs.edit { putBoolean(KEY_AWAITED, awaited) }
    }

    private suspend fun listen() {
        if (listens) return
        withContext(Dispatchers.IO) { makeLoadable() }
        if (!listens) manager.registerListener(listener)
        listens = true
    }

    private fun hear(word: SplitInstallSessionState) {
        val id = word.sessionId()
        if (NAME !in word.moduleNames() || words[id]?.hasTerminalStatus() == true) return
        words[id] = word
        if (word.status() == SplitInstallSessionStatus.FAILED) Log.w(TAG, "download failed: ${word.errorCode()}")
        // Handed over, the module is there, whichever download it came with.
        if (id == request?.session || word.status() == SplitInstallSessionStatus.INSTALLED) request?.tell(stepOf(word))
        remember()
    }

    /** [request] is the download [id]. */
    private fun take(request: Request, id: Int) {
        request.session = id
        words[id]?.let { request.tell(stepOf(it)) }
    }

    /**
     * The module's downloads Play lists as not ended, each by the last word on it: a list may be older
     * than what the listener heard while it was on its way. Null where Play does not say.
     */
    private suspend fun look(): List<SplitInstallSessionState>? = try {
        listen()
        val ended = words.filterValues { it.hasTerminalStatus() }.keys
        withTimeoutOrNull(PATIENCE_MS) { manager.sessionStates.await() }
            ?.filter { NAME in it.moduleNames() && !it.hasTerminalStatus() && it.sessionId() !in ended }
            ?.map { words[it.sessionId()] ?: it.also(::hear) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "downloads not listed: ${e.logSummary()}")
        null
    }

    private fun SplitInstallSessionState.isBeingStopped() = sessionId() in stopped || status() == SplitInstallSessionStatus.CANCELING

    override suspend fun isRunning(): Boolean =
        request?.isOpen == true || look().orEmpty().any { !it.isBeingStopped() && !it.hasTerminalStatus() }

    override fun install(): Flow<Step> = flow {
        val request = request?.takeIf { it.isOpen } ?: Request().also {
            request = it
            it.bringing = scope.launch { bring(it) }
        }
        emitAll(
            request.step.filterNotNull().transformWhile {
                emit(it)
                it is Step.Running || it == Step.NeedsConsent
            },
        )
    }

    private suspend fun bring(request: Request) {
        try {
            listen()
            val found = settled()
            if (found != null) {
                take(request, found.sessionId())
                if (!wentUnheard(request, found.sessionId())) return
                request.session = null
                stop(found.sessionId())
                val _ = settled()
            }
            if (request.isOpen) start(request)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // No Play Store, an app it did not install, no network, a full phone.
            Log.w(TAG, "download not started: ${e.logSummary()} ${(e as? SplitInstallException)?.errorCode ?: ""}")
            request.tell(Step.Failed)
            remember()
        }
    }

    /**
     * The download under way, once Play has ended what was stopped: until then it refuses to start
     * the module anew. Null for none, or where Play takes too long.
     */
    private suspend fun settled(): SplitInstallSessionState? = withTimeoutOrNull(LET_GO_MS) {
        var listed = look().orEmpty()
        // One stopped before it had a number is stopped once Play gives it (answer).
        while (asking != null || listed.any { it.isBeingStopped() }) {
            delay(ASK_AGAIN_MS)
            listed = look().orEmpty()
        }
        listed.firstOrNull()
    }

    /**
     * Whether the download [id] was finished when this process first saw it, and is not being handed
     * over: then an earlier process was to hear of it, and it would stand so for good. One seen before
     * it finished is heard, and takes as long to unpack as it takes: Play's library is silent meanwhile.
     */
    private suspend fun wentUnheard(request: Request, id: Int): Boolean {
        if (words[id]?.status() != SplitInstallSessionStatus.DOWNLOADED) return false
        withTimeoutOrNull(HANDOVER_MS) { request.step.first { !request.isOpen } }
        return words[id]?.status() == SplitInstallSessionStatus.DOWNLOADED
    }

    /** Asks Play for the module. */
    private suspend fun start(request: Request) {
        // Should Play give a number again, it is a new download's.
        words.values.removeAll { it.hasTerminalStatus() }
        remember()
        val number = manager.startInstall(SplitInstallRequest.newBuilder().addModule(NAME).build())
        asking = request
        // Apart from the coroutine, which a cancel ends before the number comes.
        number.addOnCompleteListener {
            if (asking === request) asking = null
            if (it.isSuccessful) answer(request, it.result)
        }
        number.await()
    }

    /** Play gave [asker]'s download the number [id]. */
    private fun answer(asker: Request, id: Int) {
        when {
            id == ALREADY_INSTALLED -> asker.tell(Step.Installed)
            asker === request -> {
                stopped -= id
                take(asker, id)
            }
            // Stopped before it had a number, unless a later Download found it and goes on with it.
            id != request?.session -> stop(id)
        }
        remember()
    }

    override fun askConsent(launcher: ActivityResultLauncher<IntentSenderRequest>): Boolean {
        val waiting = words[request?.session] ?: return false
        return runCatching { manager.startConfirmationDialogForResult(waiting, launcher) }
            .onFailure { Log.w(TAG, "consent not asked: ${it.logSummary()}") }
            .getOrDefault(false)
    }

    override fun cancel() {
        // Also one Play told of but has yet to give the number of, or that a page only saw so far.
        val running = words.keys + listOfNotNull(request?.session)
        request?.bringing?.cancel()
        request?.tell(Step.Canceled)
        request = null
        running.forEach(::stop)
        remember()
    }

    private fun stop(id: Int) {
        if (words[id]?.hasTerminalStatus() == true || !stopped.add(id)) return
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

        /** How long a download found finished is given to be handed over after all: its word may be on the way. */
        private const val HANDOVER_MS = 10_000L

        /** How long Play may take to end a stopped download, and how often it is asked. */
        private const val LET_GO_MS = 10_000L
        private const val ASK_AGAIN_MS = 250L

        /** What Play gives in place of a number when there is nothing to download. */
        private const val ALREADY_INSTALLED = 0

        private const val KEY_AWAITED = "awaited"

        private fun stepOf(word: SplitInstallSessionState) = stepOf(word.status(), word.bytesDownloaded(), word.totalBytesToDownload())

        internal fun stepOf(status: Int, bytes: Long, total: Long): Step = when (status) {
            SplitInstallSessionStatus.REQUIRES_USER_CONFIRMATION -> Step.NeedsConsent
            SplitInstallSessionStatus.INSTALLED -> Step.Installed
            SplitInstallSessionStatus.CANCELED, SplitInstallSessionStatus.CANCELING -> Step.Canceled
            SplitInstallSessionStatus.FAILED -> Step.Failed
            else -> Step.Running(bytes, total.takeIf { it > 0 })
        }
    }
}
