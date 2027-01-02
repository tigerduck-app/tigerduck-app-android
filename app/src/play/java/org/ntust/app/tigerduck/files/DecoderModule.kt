package org.ntust.app.tigerduck.files

import android.content.Context
import android.util.Log
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.core.content.edit
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.withStarted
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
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
 * The [download] is whichever of the module Play has under way. Play hands over what it fetched in a
 * broadcast its library hears only while the app has a listener, and unpacks there. So the one
 * listener stays, from a process's first look at Play, which an earlier process's download brings
 * about ([resume]).
 *
 * Play's words on a download, its answers and its lists overtake one another, and a stopped one's may
 * come late. So how each ended is kept by its number ([ends]), and after that only its coming after
 * all counts.
 */
@Singleton
class DecoderModule(
    private val context: Context,
    /** Returns once the app is on the screen: for one that is not, Play starts nothing (ACCESS_DENIED). */
    private val inFront: suspend () -> Unit = { ProcessLifecycleOwner.get().lifecycle.withStarted {} },
    managerOf: () -> SplitInstallManager,
) : DecoderInstaller {

    @Inject
    constructor(@ApplicationContext context: Context) : this(context, managerOf = { SplitInstallManagerFactory.create(context) })

    private val manager by lazy(managerOf)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _download = MutableStateFlow<Step?>(null)
    override val download = _download.asStateFlow()
    private val isOpen get() = download.value.let { it != null && it !is Step.End }

    /** Brings the download about, up to Play's taking it on. */
    private var work: Job? = null

    /** Play's answer to the download's start, if it was started here. */
    private var number: Task<Int>? = null

    /** The download's number, which the first [word] may tell before the answer. */
    private var session: Int? = null

    /** The last word on the download. */
    private var word: SplitInstallSessionState? = null

    private val ends = mutableMapOf<Int, Step.End>()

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
        val _ = scope.launch { if (withContext(Dispatchers.IO) { prefs.getBoolean(KEY_AWAITED, false) }) find() }
    }

    override suspend fun find() {
        if (isOpen) return
        _download.value = null
        if (look() == null) return
        remember()
        val id = session ?: return
        if (isUnheard() && work?.isActive != true) work = scope.launch { fetchAgain(id) }
    }

    private fun remember() {
        if (prefs.getBoolean(KEY_AWAITED, false) != isOpen) prefs.edit { putBoolean(KEY_AWAITED, isOpen) }
    }

    private fun tell(step: Step) {
        if (step is Step.End) {
            session?.let { ends[it] = step }
            letGo()
        }
        _download.value = step
        remember()
    }

    private fun letGo() {
        number = null
        session = null
        word = null
    }

    private suspend fun listen() {
        if (listens) return
        withContext(Dispatchers.IO) { makeLoadable() }
        if (!listens) manager.registerListener(listener)
        listens = true
    }

    private fun hear(next: SplitInstallSessionState) {
        if (NAME !in next.moduleNames()) return
        if (next.status() == SplitInstallSessionStatus.FAILED) Log.w(TAG, "download failed: ${next.errorCode()}")
        val id = next.sessionId()
        val step = stepOf(next)
        // Handed over, the module is there, whichever download it came with. And one under way while
        // no number is known is the one just started, or an earlier process's.
        val counts = step == Step.Installed || id == session || (session == null && step !is Step.End && id !in ends)
        if (step is Step.End) ends[id] = step else if (counts) session = id
        if (!counts) return
        word = next
        tell(step)
    }

    /** The module's downloads Play lists as not ended, each heard too. Null where Play does not say. */
    private suspend fun look(): List<SplitInstallSessionState>? = try {
        listen()
        withTimeoutOrNull(PATIENCE_MS) { manager.sessionStates.await() }
            ?.filter { NAME in it.moduleNames() && !it.hasTerminalStatus() }
            // A list may be older than what was heard while it was on its way, but for a cancel.
            ?.onEach { if (it.sessionId() != word?.sessionId() || it.status() == SplitInstallSessionStatus.CANCELING) hear(it) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "downloads not listed: ${e.logSummary()}")
        null
    }

    override fun install() {
        if (isOpen) return
        work?.cancel()
        tell(Step.Running())
        work = scope.launch { bring() }
    }

    /** Takes up a download under way, else starts one, once Play has ended what was stopped: until then it refuses to. */
    private suspend fun bring() {
        val _ = withTimeoutOrNull(LET_GO_MS) { while (look().orEmpty().any { it.sessionId() in ends }) delay(ASK_AGAIN_MS) }
        if (!isOpen) return
        val id = session
        if (id == null) start() else if (isUnheard()) fetchAgain(id)
    }

    /**
     * Whether the download was finished when this process first saw it: then an earlier process was to
     * hear of it, and it may stand so for good. One seen before that is heard, and takes as long to
     * unpack as it takes: Play's library is silent meanwhile.
     */
    private fun isUnheard() = word?.status() == SplitInstallSessionStatus.DOWNLOADED

    /** Play hands the finished download [id] over after all, or is asked for it anew. */
    private suspend fun fetchAgain(id: Int) {
        val _ = withTimeoutOrNull(HANDOVER_MS) { download.first { it is Step.End } }
        inFront()
        if (session != id) return
        ends[id] = Step.Canceled
        letGo()
        val _ = askToStop(id)
        bring()
    }

    /** Asks Play for the module. */
    private suspend fun start() {
        // All over by now, and Play may give one of their numbers again.
        ends.clear()
        try {
            listen()
            val asked = manager.startInstall(SplitInstallRequest.newBuilder().addModule(NAME).build())
            number = asked
            take(asked.await())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // No Play Store, an app it did not install, no network, a full phone.
            Log.w(TAG, "download not started: ${e.logSummary()} ${(e as? SplitInstallException)?.errorCode ?: ""}")
            if (isOpen) tell(Step.Failed)
        }
    }

    /** Play gave the download the number [id]. */
    private fun take(id: Int) {
        if (id == ALREADY_INSTALLED) return tell(Step.Installed)
        session = id
        ends[id]?.let(::tell)
    }

    override fun askConsent(launcher: ActivityResultLauncher<IntentSenderRequest>) {
        val waiting = word ?: return
        val isAsked = runCatching { manager.startConfirmationDialogForResult(waiting, launcher) }
            .onFailure { Log.w(TAG, "consent not asked: ${it.logSummary()}") }
            .getOrDefault(false)
        if (isAsked) return
        tell(Step.Failed)
        val _ = scope.launch { askToStop(waiting.sessionId()) }
    }

    override fun cancel() {
        if (!isOpen) return
        work?.cancel()
        val asked = number
        val _ = scope.launch {
            // Asked for and without a number yet, it is stopped once it has one.
            if (session == null && asked != null) runCatching { asked.await() }.onSuccess(::take)
            val id = session
            // One finished unheard is over even if Play refuses: only the [work] ended above went on with it.
            if ((id == null || stop(id) || isUnheard()) && isOpen && session == id) tell(Step.Canceled)
        }
    }

    /** Whether the download [id] is over. Play only tries to stop one: it is not until Play says so, or has it no more. */
    private suspend fun stop(id: Int): Boolean {
        val isTaken = askToStop(id)
        return withTimeoutOrNull(LET_GO_MS) {
            while (goesOn(id)) if (isTaken) delay(ASK_AGAIN_MS) else return@withTimeoutOrNull false
            true
        } ?: false
    }

    private suspend fun goesOn(id: Int): Boolean {
        val listed = look()
        return id !in ends && listed?.none { it.sessionId() == id } != true
    }

    private suspend fun askToStop(id: Int): Boolean = try {
        manager.cancelInstall(id).await()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "download not stopped: ${e.logSummary()} ${(e as? SplitInstallException)?.errorCode ?: ""}")
        false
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

        /** How long Play may take to end a download it is to stop, and how often it is asked whether it did. */
        private const val LET_GO_MS = 10_000L
        private const val ASK_AGAIN_MS = 250L

        /** What Play gives in place of a number when there is nothing to download. */
        private const val ALREADY_INSTALLED = 0

        private const val KEY_AWAITED = "awaited"

        private fun stepOf(word: SplitInstallSessionState): Step = when (word.status()) {
            SplitInstallSessionStatus.REQUIRES_USER_CONFIRMATION -> Step.NeedsConsent
            SplitInstallSessionStatus.INSTALLED -> Step.Installed
            SplitInstallSessionStatus.CANCELED, SplitInstallSessionStatus.CANCELING -> Step.Canceled
            SplitInstallSessionStatus.FAILED -> Step.Failed
            else -> Step.Running(word.bytesDownloaded(), word.totalBytesToDownload().takeIf { it > 0 })
        }
    }
}
