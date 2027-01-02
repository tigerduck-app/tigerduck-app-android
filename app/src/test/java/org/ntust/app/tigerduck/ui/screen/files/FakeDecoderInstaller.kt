package org.ntust.app.tigerduck.ui.screen.files

import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.consumeAsFlow
import org.ntust.app.tigerduck.files.DecoderInstaller
import org.ntust.app.tigerduck.files.DecoderInstaller.Step

/** A store that says what the test has it [say], and notes what it is told. */
internal class FakeDecoderInstaller(var running: Boolean = false) : DecoderInstaller {
    val told = mutableListOf<String>()

    /** How often it was asked whether a download runs. */
    var looked = 0

    /** The libraries, which load once [makeLoadable] ran on what was fetched. */
    var fetched = false
    var loadable = false
    private var steps = Channel<Step>(Channel.UNLIMITED)

    /** Where the download stands, which one who follows it later is told first. */
    private var last: Step? = null

    fun say(step: Step) {
        last = step
        if (step == Step.Installed) fetched = true
        steps.trySend(step)
    }

    override val canInstall = true
    override fun makeLoadable() { loadable = fetched }
    override fun resume() = Unit
    override suspend fun isRunning(): Boolean { looked++; return running }
    override fun install(): Flow<Step> {
        told += "install"
        steps = Channel(Channel.UNLIMITED)
        if (running) last?.let(steps::trySend)
        return steps.consumeAsFlow().transformWhile {
            emit(it)
            it is Step.Running || it == Step.NeedsConsent
        }
    }
    override fun askConsent(launcher: ActivityResultLauncher<IntentSenderRequest>): Boolean { told += "consent"; return true }
    override fun cancel() { told += "cancel" }
}
