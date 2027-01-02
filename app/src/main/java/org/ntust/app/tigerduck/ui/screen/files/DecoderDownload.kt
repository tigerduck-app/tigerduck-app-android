package org.ntust.app.tigerduck.ui.screen.files

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.files.DecoderInstaller
import org.ntust.app.tigerduck.files.DecoderInstaller.Step

/** What stands between a file that needs libVLC and its playing. */
internal sealed interface DecoderState {
    /** Not known yet: shown as a file being read. */
    data object Looking : DecoderState

    /** Not there, and its download, of about [bytes], is the student's to start. */
    data class Asking(val bytes: Long) : DecoderState

    /** [total] is null until it is known. */
    data class Downloading(val bytes: Long = 0, val total: Long? = null) : DecoderState

    /** Play has a question of its own to ask first: a download this large on mobile data. */
    data object Consent : DecoderState
    data object Failed : DecoderState
    data object Ready : DecoderState
}

/**
 * Brings libVLC in where the app came without it: looks whether it is [available], else for a
 * download already under way, else asks. Lives as long as its page; a download goes on without it.
 * Called on [scope]'s thread, the main one; loading and unpacking happen on [io].
 */
internal class DecoderDownload(
    private val installer: DecoderInstaller,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val available: () -> Boolean = { SoftwarePlayback.available },
    /** The libraries are not there, and may take any time to come. */
    private val onMissing: () -> Unit = {},
    /** They came by a download this page followed to its end: said just before [DecoderState.Ready]. */
    private val onFetched: () -> Unit = {},
) {
    private val _state = MutableStateFlow<DecoderState>(DecoderState.Looking)
    val state: StateFlow<DecoderState> = _state.asStateFlow()

    private var work: Job? = null
    private var size = ABOUT_BYTES

    /** Goes no further than the app's own files unless [inStore]. */
    fun look(inStore: Boolean = true) = work {
        if (withContext(io) { available() || loadsNow() }) {
            _state.value = DecoderState.Ready
        } else {
            onMissing()
            if (inStore) findOrAsk()
        }
    }

    /** As [look], but for a developer to see the page also where libVLC is there already. */
    fun lookForDownload() = work { findOrAsk() }

    private suspend fun findOrAsk() {
        if (installer.isRunning()) follow() else _state.value = DecoderState.Asking(size)
    }

    /** The student's Download, or Retry. */
    fun download() {
        // At once, so a second tap finds no button left to start it again.
        if (_state.value is DecoderState.Downloading) return
        _state.value = DecoderState.Downloading()
        work { follow() }
    }

    fun cancel() = stop(DecoderState.Asking(size))

    /** Play's question could not be shown, and nothing comes without its answer. */
    fun giveUp() = stop(DecoderState.Failed)

    private fun stop(at: DecoderState) {
        work?.cancel()
        installer.cancel()
        _state.value = at
    }

    private fun work(block: suspend () -> Unit) {
        work?.cancel()
        work = scope.launch { block() }
    }

    /** What was fetched is there for a running app once its files are added to it. */
    private fun loadsNow(): Boolean {
        installer.makeLoadable()
        return available()
    }

    private suspend fun follow() {
        var ended = false
        installer.install().collect { step ->
            ended = step !is Step.Running && step != Step.NeedsConsent
            _state.value = when (step) {
                is Step.Running -> DecoderState.Downloading(step.bytes, step.total?.also { size = it })
                Step.NeedsConsent -> DecoderState.Consent
                Step.Installed -> if (withContext(io) { loadsNow() }) DecoderState.Ready.also { onFetched() } else DecoderState.Failed
                Step.Canceled -> DecoderState.Asking(size)
                Step.Failed -> DecoderState.Failed
            }
        }
        if (!ended) _state.value = DecoderState.Failed
    }

    companion object {
        /**
         * What the page says before Play tells the true size, which it does only once the download
         * is asked for. libVLC 3.7.8's three libraries for 64-bit ARM, without their debug
         * information and each through gzip -9, as Play compresses a download: 22.2 MB (20.4 MB for
         * 32-bit ARM). To be measured again when libVLC changes version.
         */
        const val ABOUT_BYTES = 22_000_000L
    }
}
