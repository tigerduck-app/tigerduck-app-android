package org.ntust.app.tigerduck.update

/**
 * The oldest version our backend still serves this build's channel, judged against the build that
 * runs here (#611). `GET /v4/app-home` carries it as `minimum_versions`, one version name per
 * channel, `play`, `fdroid` and `apple`, each its own as F-Droid publishes days after Play. That
 * GET needs no account, so a signed-out student is told too; a signed-in one's requests answer
 * 410 besides ([org.ntust.app.tigerduck.network.ApiVersionGate]).
 *
 * Only [officialBase]'s answer counts: a self-hosted backend set in Settings says nothing of this build.
 * [channel] and [running] are this build's.
 */
internal class MinimumVersion(
    private val channel: String,
    private val running: String,
    private val officialBase: String,
) {
    /** Whether [minimums], answered by the backend at [base], leave the running version out. */
    fun refuses(minimums: Map<String, String>, base: String): Boolean {
        if (base != officialBase) return false
        val oldest = minimums[channel]?.let(::numbers) ?: return false
        val mine = numbers(running) ?: return false
        for (i in 0 until maxOf(oldest.size, mine.size)) {
            val order = mine.getOrElse(i) { 0 }.compareTo(oldest.getOrElse(i) { 0 })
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
