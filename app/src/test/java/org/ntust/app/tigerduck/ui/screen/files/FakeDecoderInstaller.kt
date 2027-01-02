package org.ntust.app.tigerduck.ui.screen.files

import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import kotlinx.coroutines.flow.MutableStateFlow
import org.ntust.app.tigerduck.files.DecoderInstaller
import org.ntust.app.tigerduck.files.DecoderInstaller.Step

/** A store that says what the test has it [say], and notes what it is told. */
internal class FakeDecoderInstaller : DecoderInstaller {
    val told = mutableListOf<String>()

    /** How often it was asked whether a download runs. */
    var looked = 0

    /** What happens in the store as it is asked. */
    var onLook: () -> Unit = {}

    /** Whether it ends the download as it is told to. */
    var cancels = true

    /** The libraries, which load once [makeLoadable] ran on what was fetched. */
    var fetched = false
    var loadable = false

    override val download = MutableStateFlow<Step?>(null)

    fun say(step: Step) {
        if (step == Step.Installed) fetched = true
        download.value = step
    }

    override val canInstall = true
    override fun makeLoadable() { loadable = fetched }
    override fun resume() = Unit
    override suspend fun find() {
        looked++
        onLook()
        if (download.value is Step.End) download.value = null
    }
    override fun install() {
        if (download.value.let { it != null && it !is Step.End }) return
        told += "install"
        download.value = Step.Running()
    }
    override fun askConsent(launcher: ActivityResultLauncher<IntentSenderRequest>) { told += "consent" }
    override fun cancel() {
        told += "cancel"
        if (cancels) download.value = Step.Canceled
    }
}
