package org.ntust.app.tigerduck.files

import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Fetches the file viewer's own decoder, libVLC's native libraries, for an app that came without
 * them. Google Play's bundle does; every other build has them inside, which the caller checks first
 * (SoftwarePlayback). Each flavor has its own, `DecoderModule`, as with `UpdateChecker`.
 *
 * There is one [download] for the whole app, which goes on without a page, and without the app. Only
 * [install] starts one; every page just watches it.
 */
interface DecoderInstaller {
    /** Whether this build has a store to ask at all. */
    val canInstall: Boolean

    /** Where the download stands; null where none is known. */
    val download: StateFlow<Step?>

    /**
     * Lets this process load a decoder fetched earlier, which Play hands the app as files until it
     * installs them for good. Reads and may unpack files, so not for the main thread.
     */
    fun makeLoadable()

    /**
     * At the process's start: hears out a download an earlier process started, which Play hands over
     * to a running app once, page or no page. Touches nothing where none was left.
     */
    fun resume()

    /** Has [download] tell of one an earlier process left under way, and no more of one that ended. Starts none. */
    suspend fun find()

    /** The student's Download: starts one unless one is under way. */
    fun install()

    /** Shows the store's own question at [Step.NeedsConsent]; the download fails where it cannot be shown. */
    fun askConsent(launcher: ActivityResultLauncher<IntentSenderRequest>)

    /** Asks the store to stop the download. It may refuse: [download] tells when it did stop. */
    fun cancel()

    sealed interface Step {
        /** [total] is null until the store says how much there is. */
        data class Running(val bytes: Long = 0, val total: Long? = null) : Step
        data object NeedsConsent : Step

        sealed interface End : Step
        data object Installed : End
        data object Canceled : End
        data object Failed : End
    }

    /** Where there is no store to ask. */
    object None : DecoderInstaller {
        override val canInstall = false
        override val download = MutableStateFlow(Step.Failed).asStateFlow()
        override fun makeLoadable() = Unit
        override fun resume() = Unit
        override suspend fun find() = Unit
        override fun install() = Unit
        override fun askConsent(launcher: ActivityResultLauncher<IntentSenderRequest>) = Unit
        override fun cancel() = Unit
    }
}
