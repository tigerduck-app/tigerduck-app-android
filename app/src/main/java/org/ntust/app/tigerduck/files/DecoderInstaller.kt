package org.ntust.app.tigerduck.files

import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * Fetches the file viewer's own decoder, libVLC's native libraries, for an app that came without
 * them. Google Play's bundle does; every other build has them inside, which the caller checks first
 * (SoftwarePlayback). Each flavor has its own, `DecoderModule`, as with `UpdateChecker`.
 */
interface DecoderInstaller {
    /** Whether this build has a store to ask at all. */
    val canInstall: Boolean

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

    /** Whether a download is under way, from this page or an earlier one: it goes on without the app. */
    suspend fun isRunning(): Boolean

    /** Starts the download, or follows the one under way, to its end. Leaving the flow stops nothing. */
    fun install(): Flow<Step>

    /** Shows the store's own question after [Step.NeedsConsent]; false when it could not be shown. */
    fun askConsent(launcher: ActivityResultLauncher<IntentSenderRequest>): Boolean

    /** Stops the download. */
    fun cancel()

    sealed interface Step {
        /** [total] is null until the store says how much there is. */
        data class Running(val bytes: Long = 0, val total: Long? = null) : Step
        data object NeedsConsent : Step

        // The ends.
        data object Installed : Step
        data object Canceled : Step
        data object Failed : Step
    }

    /** Where there is no store to ask. */
    object None : DecoderInstaller {
        override val canInstall = false
        override fun makeLoadable() = Unit
        override fun resume() = Unit
        override suspend fun isRunning() = false
        override fun install(): Flow<Step> = flowOf(Step.Failed)
        override fun askConsent(launcher: ActivityResultLauncher<IntentSenderRequest>) = false
        override fun cancel() = Unit
    }
}
