package org.ntust.app.tigerduck.crash

import org.json.JSONObject
import java.util.Base64

/**
 * The account a crash of this launch names: the internal user id the backend's access token is
 * for (its `sub`), as iOS's `CrashReport.userId(fromAccessToken:)`, noted as each token is stored
 * or dropped ([note]). The uncaught handler reads [userId] as the crash happens. The same id is
 * kept with the process ([keepWithProcess], `ActivityManager.setProcessStateSummary`), so a native
 * crash or an ANR read from a later launch's exit info names the account its own launch had last
 * ([userIdOfSummary]), where iOS keeps a table of launches by process id (`LaunchAccounts`).
 *
 * Only the id is kept: the token is read here and goes no further.
 */
internal class CrashAccount(private val keepWithProcess: (ByteArray?) -> Unit) {

    @Volatile
    var userId: String? = null
        private set

    /** The account of [accessToken], or none when it is null or has no account this can read. */
    fun note(accessToken: String?) {
        val id = userIdOf(accessToken)
        userId = id
        try {
            keepWithProcess(id?.toByteArray(Charsets.US_ASCII))
        } catch (_: Exception) {
            // A process that cannot keep it leaves its exit info naming no account.
        }
    }

    companion object {
        private val USER_ID = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

        /** The account [accessToken] is for: its `sub` claim when that is a UUID, the backend's user id. */
        internal fun userIdOf(accessToken: String?): String? {
            val parts = accessToken?.split('.') ?: return null
            if (parts.size != 3) return null
            val claims = runCatching { JSONObject(String(Base64.getUrlDecoder().decode(parts[1]), Charsets.UTF_8)) }.getOrNull()
            return (claims?.opt("sub") as? String)?.takeIf(USER_ID::matches)
        }

        /** The account a past process kept with itself, as its exit info hands it back; null for none. */
        fun userIdOfSummary(summary: ByteArray?): String? =
            summary?.toString(Charsets.US_ASCII)?.takeIf(USER_ID::matches)
    }
}
