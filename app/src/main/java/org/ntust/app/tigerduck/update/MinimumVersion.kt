package org.ntust.app.tigerduck.update

import org.ntust.app.tigerduck.network.backend.ApiBase

/**
 * The oldest version our backend still serves this build's channel, judged against the build that
 * runs here (#611). `GET /v4/app-home` carries it as `minimum_versions`, one version name per
 * channel, `play`, `fdroid` and `apple`, each its own as F-Droid publishes days after Play. That
 * GET needs no account, so a signed-out student is told too; a signed-in one's requests answer
 * 410 besides ([org.ntust.app.tigerduck.network.ApiVersionGate]).
 *
 * Only the backend at [officialBase] counts: a self-hosted one set in Settings says nothing of this
 * build. [channel] and [running] are this build's.
 */
internal class MinimumVersion(
    private val channel: String,
    private val running: String,
    private val officialBase: String,
) {
    /** Whether [base] is the official backend, whichever API version it names. */
    fun isOfficial(base: String): Boolean = ApiBase.sameBackend(base, officialBase)

    /** This build's channel's minimum among [minimums]; null for none. */
    fun of(minimums: Map<String, String>): String? = minimums[channel]

    /** Whether the minimum [oldest] leaves the running version out; none, or one that is no version, does not. */
    fun refuses(oldest: String?): Boolean {
        val least = oldest?.let(::numbers) ?: return false
        val mine = numbers(running) ?: return false
        for (i in 0 until maxOf(least.size, mine.size)) {
            val order = mine.getOrElse(i) { 0 }.compareTo(least.getOrElse(i) { 0 })
            if (order != 0) return order < 0
        }
        return false
    }

    /**
     * The dotted numbers [version] starts with, as the backend reads one (`parse_app_version`):
     * F-Droid's `-fdroid` is left out. Null when it starts with none, or one is too long to be real.
     */
    private fun numbers(version: String): List<Int>? =
        LEADING_NUMBERS.find(version)?.value?.split('.')?.map { it.toIntOrNull() ?: return null }

    private companion object {
        val LEADING_NUMBERS = Regex("""^\d+(?:\.\d+)*""")
    }
}
