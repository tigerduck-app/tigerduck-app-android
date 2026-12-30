package org.ntust.app.tigerduck.debug

import android.content.Context
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.browser.BrowserAllowlistStore
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.mail.SharedPrefsMailDevServerStore
import org.ntust.app.tigerduck.network.moodle.LocalMoodleStore

/**
 * What only Settings › Developer, or its adb commands, can set, cleared as a build without that
 * page starts: a release build installed over a debug one reads none of it, but nobody could
 * see or take back what was left.
 *
 * Accounts stay signed in: whoever is signed in by now may have done so since, on the school's
 * servers. Kept too: the API endpoint, which every build's Settings has, and the demo account's
 * own file ([DebugFixtureStore]), which a release build signs in to as well.
 */
internal object DeveloperValues {
    /** The preferences files that hold nothing else. */
    private val FILES = listOf(
        LocalMoodleStore.FILE,
        SharedPrefsMailDevServerStore.FILE,
        DebugClockPrefsStore.PREFS_FILE,
        HomeSnowOverride.FILE,
        PretendMissingApps.FILE,
        BrowserAllowlistStore.PREFS_FILE,
    )

    /** Called as the app starts, before anything could read them. */
    fun clearOnRelease(context: Context, prefs: AppPreferences, debug: Boolean = BuildConfig.DEBUG) {
        if (debug) return
        FILES.forEach(context::deleteSharedPreferences)
        if (prefs.disableScreenCaptureProtection) prefs.disableScreenCaptureProtection = false
    }
}
