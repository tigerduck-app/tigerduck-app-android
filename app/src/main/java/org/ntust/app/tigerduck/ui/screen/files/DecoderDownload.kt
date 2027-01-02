package org.ntust.app.tigerduck.ui.screen.files

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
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
 * Brings libVLC in where the app came without it: looks whether it is [available], and else shows the
 * app's one download of it ([DecoderInstaller.download]) as it goes, whoever started it, offering it
 * where none does. Lives as long as its page; a download goes on without it.
 * Called on [scope]'s thread, the main one; loading and unpacking happen on [io].
 */
internal class DecoderDownload(
    private val installer: DecoderInstaller,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val available: () -> Boolean = { SoftwarePlayback.available },
    /** The libraries are not there, and may take any time to come. */
    private val onMissing: () -> Unit = {},
    /** They came by a download this page showed to its end: said just before [DecoderState.Ready]. */
    private val onFetched: () -> Unit = {},
) {
    private val _state = MutableStateFlow<DecoderState>(DecoderState.Looking)
    val state: StateFlow<DecoderState> = _state.asStateFlow()

    private var work: Job? = null
    private var size = ABOUT_BYTES

    /** Goes no further than the app's own files unless [inStore]. */
    fun look(inStore: Boolean = true) {
        work?.cancel()
        work = scope.launch {
            if (loads()) {
                _state.value = DecoderState.Ready
                return@launch
            }
            onMissing()
            if (!inStore) return@launch
            installer.find()
            val _ = installer.download.first {
                show(it)
                _state.value == DecoderState.Ready
            }
        }
    }

    /** The student's Download, or Retry. */
    fun download() = installer.install()

    fun cancel() = installer.cancel()

    /** Whether libVLC is there: what was fetched is for a running app once its files are added to it. */
    private suspend fun loads() = withContext(io) {
        available() || run {
            installer.makeLoadable()
            available()
        }
    }

    private suspend fun show(step: Step?) {
        val wasUnderWay = _state.value is DecoderState.Downloading || _state.value == DecoderState.Consent
        _state.value = when (step) {
            is Step.Running -> DecoderState.Downloading(step.bytes, step.total?.also { size = it })
            Step.NeedsConsent -> DecoderState.Consent
            Step.Installed -> if (!loads()) DecoderState.Failed else DecoderState.Ready.also { if (wasUnderWay) onFetched() }
            Step.Failed -> DecoderState.Failed
            // One may have come since this page looked for the libraries.
            Step.Canceled, null -> if (loads()) DecoderState.Ready else DecoderState.Asking(size)
        }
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
