package org.ntust.app.tigerduck.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.ntust.app.tigerduck.network.backend.BackendError

/**
 * Latches when our backend retires this app ([BackendError.retiresApp]): a
 * `410 Gone` that says `api_retired` or `app_version_retired`, or one that
 * names no code at all.
 *
 * The server retires an API version by answering every request to it with
 * 410 rather than 404, precisely so a build talking to a version that no
 * longer exists gets an unambiguous "this app is too old" instead of a
 * shapeless network failure. Nothing the app can do fixes it — the only
 * remedy is a newer build — so it is worth telling the user plainly rather
 * than letting every screen fail on its own. A 410 with another code is not
 * that answer.
 *
 * Only responses from our own backend reach here; [ApiVersionInterceptor]
 * does the filtering. A 410 from NTUST or Moodle means one of *their* pages
 * moved, which says nothing about the app's version.
 *
 * One-way but for [versionServed]. Once the server has said a version is gone,
 * no amount of retrying brings it back, and a banner that came and went as
 * unrelated requests happened to succeed would read as a glitch rather than as
 * the permanent state it is.
 *
 * A plain object rather than an injected singleton so the interceptor — which
 * is built inside the OkHttp provider, before most of the graph exists — can
 * reach it without threading a dependency through the client.
 */
object ApiVersionGate {

    private val _isRetired = MutableStateFlow(false)

    /**
     * True once a backend call has come back retiring the app without blocking it: from a self-hosted
     * backend, or naming no code. The student is told, and can go on
     * ([org.ntust.app.tigerduck.ui.screen.update.UpdatePrompts]).
     */
    val isRetired: StateFlow<Boolean> = _isRetired.asStateFlow()

    private val _retirement = MutableStateFlow<Retirement?>(null)

    /** What the official backend retired by name, which blocks the app until it is updated ([org.ntust.app.tigerduck.update.RequiredUpdate]). */
    val retirement: StateFlow<Retirement?> = _retirement.asStateFlow()

    /** The API outlasts the version: only a newer build speaks another one. */
    enum class Retirement { VERSION, API }

    /**
     * Asked before an `app_version_retired` latches, with when the refused request went out
     * ([System.nanoTime]); true holds it back. The backend judges the version it holds for this
     * device, which after an update is the build that ran before until this one has told it
     * ([org.ntust.app.tigerduck.push.VersionReport]), set at app start. A retired API, or a 410
     * naming no code, is not about the device's version and never asks.
     */
    @Volatile
    var holdsVersionRetirement: ((sentAt: Long) -> Boolean)? = null

    /**
     * Report the status and code of a response from our own backend, to a request sent at [sentAt].
     * [official] is whether the official backend answered it, whatever the endpoint setting names by now.
     */
    fun note(error: BackendError, sentAt: Long = System.nanoTime(), official: Boolean = false) {
        if (!error.retiresApp) return
        if (error.retiresAppVersion && holdsVersionRetirement?.invoke(sentAt) == true) return
        when {
            !official || error.code == null -> _isRetired.value = true
            error.retiresAppVersion -> _retirement.update { it ?: Retirement.VERSION }
            else -> _retirement.value = Retirement.API
        }
    }

    /**
     * The backend's setting says this version is served after all: an `app_version_retired` goes by
     * the same one, and is taken back. A retired API is not.
     */
    fun versionServed() = _retirement.update { it.takeIf { it == Retirement.API } }

    /** Test seam. The latch is process-wide by design. */
    fun resetForTesting() {
        _isRetired.value = false
        _retirement.value = null
        holdsVersionRetirement = null
    }
}
