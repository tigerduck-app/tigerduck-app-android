package org.ntust.app.tigerduck.auth

import android.util.Log
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.ntust.app.tigerduck.network.moodle.MoodleSite

/**
 * A Moodle token the app would not send. While a debug build uses a local Moodle ([MoodleSite.local])
 * no Moodle token, the local one or NTUST's, goes to TigerDuck's production backend, which would
 * check it against NTUST's Moodle and keep the account by it. A backend of the developer's own (the
 * debug build's default local one, or one the API endpoint setting names) gets the local token as
 * before. With NTUST's Moodle, as in every release build, nothing is withheld.
 *
 * Every send of a Moodle token to the backend asks [check] first: the sign-in
 * ([AuthTokenManager.login]) and the credentials update (`PushApiClient.updateCredentials`).
 */
class MoodleTokenWithheldException : AuthTokenManager.AuthException(MESSAGE) {
    companion object {
        /** TigerDuck's production backend, what a release build's base URL names. */
        const val PRODUCTION_HOST = "api.tigerduck.app"

        private const val TAG = "LocalMoodle"
        private const val MESSAGE = "a local Moodle is in use, so no Moodle token goes to the production backend ($PRODUCTION_HOST)"

        /** Whether [backend], a base URL, is TigerDuck's production backend, by its host. */
        fun isProduction(backend: String): Boolean = backend.toHttpUrlOrNull()?.host.equals(PRODUCTION_HOST, ignoreCase = true)

        /** Throws, and logs why, when a Moodle token may not go to [backend] now. */
        fun check(backend: String) {
            if (MoodleSite.local == null || !isProduction(backend)) return
            Log.w(TAG, "$MESSAGE; point Settings › Other settings › API endpoint at a backend of your own")
            throw MoodleTokenWithheldException()
        }
    }
}
