package org.ntust.app.tigerduck.crash

import org.json.JSONObject
import java.util.Base64

/**
 * The account a crash of this launch names: the internal user id the backend's access token is
 * for (its `sub`), as iOS's `CrashReport.userId(fromAccessToken:)`, noted as each token is stored
 * or dropped ([note]). The uncaught handler reads [userId] as the crash happens.
 *
 * The same id is kept with the process beside the build that runs and its Android release
 * ([keepWithProcess], `ActivityManager.setProcessStateSummary`), so a native crash or an ANR read
 * from a later launch's exit info names the account its own launch had last and the build that
 * crashed, not the one reading it after an update ([pastProcessOf]). iOS keeps a table of launches
 * by process id instead (`LaunchAccounts`), and MetricKit hands it the build.
 *
 * Only the id is kept: the token is read here and goes no further.
 */
internal class CrashAccount(private val facts: DeviceFacts, private val keepWithProcess: (ByteArray?) -> Unit) {

    /** What a past process kept with itself: the build that ran, its Android release, and its account. */
    data class PastProcess(val appVersion: String, val appBuild: String?, val osVersion: String, val userId: String?)

    @Volatile
    var userId: String? = null
        private set

    /** The account of [accessToken], or none when it is null or has no account this can read. */
    fun note(accessToken: String?) {
        val id = userIdOf(accessToken)
        userId = id
        try {
            keepWithProcess(summaryOf(facts, id))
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

        /** The first line of a summary, which a later change of its lines changes. */
        private const val FORMAT = "1"

        /** The most the system keeps with a process. */
        private const val MAX_SUMMARY = 128

        /**
         * What a process keeps with itself, one field a line: [FORMAT], the version name and code,
         * the Android release, and the account's id or nothing. Within the system's 128 bytes: the
         * version takes at most 32, the build 16, the id 36, and the release what is left.
         */
        fun summaryOf(facts: DeviceFacts, userId: String?): ByteArray {
            val head = listOf(FORMAT, field(facts.appVersion, 32), field(facts.appBuild.orEmpty(), 16))
            val tail = userId.orEmpty()
            val room = MAX_SUMMARY - (head.sumOf { it.length + 1 } + tail.length + 1)
            return (head + field(facts.osVersion, room) + tail).joinToString("\n").toByteArray(Charsets.US_ASCII)
        }

        /**
         * What a past process kept with itself, as its exit info hands it back; null when it kept
         * nothing, as a build before this one, or something this build did not write.
         */
        fun pastProcessOf(summary: ByteArray?): PastProcess? {
            val lines = summary?.toString(Charsets.US_ASCII)?.split('\n') ?: return null
            if (lines.size != 5 || lines[0] != FORMAT || lines[1].isEmpty()) return null
            val userId = lines[4].takeIf { it.isNotEmpty() }
            if (userId != null && !USER_ID.matches(userId)) return null
            return PastProcess(appVersion = lines[1], appBuild = lines[2].ifEmpty { null }, osVersion = lines[3], userId = userId)
        }

        /** [text] in printable ASCII, cut to [max]: no line break, which separates the fields. */
        private fun field(text: String, max: Int): String = text.filter { it in ' '..'~' }.take(max.coerceAtLeast(0))
    }
}
