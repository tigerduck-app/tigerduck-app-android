package org.ntust.app.tigerduck.debug

import android.content.Context
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.auth.session.SignOutPlans
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.browser.BrowserAllowlistStore
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.mail.MailDevServerSettings
import org.ntust.app.tigerduck.mail.MailServerConfig
import org.ntust.app.tigerduck.mail.SharedPrefsMailDevServerStore
import org.ntust.app.tigerduck.network.moodle.LocalMoodleStore

/**
 * What only Settings › Developer, or its adb commands, can set, cleared as a build without that
 * page starts: a release build installed over a debug one reads none of it, but nobody could
 * see or take back what was left.
 *
 * An account that was signed in to a developer's own Moodle or mail server signs out first, as
 * changing that server on its page does: its records, and its password, are not NTUST's.
 *
 * Kept: the API endpoint, which every build's Settings has, and the demo account's own file
 * ([DebugFixtureStore]), which a release build signs in to as well.
 */
internal object DeveloperValues {
    /** The preferences files that hold nothing else. */
    val FILES = listOf(
        LocalMoodleStore.FILE,
        SharedPrefsMailDevServerStore.FILE,
        DebugClockPrefsStore.PREFS_FILE,
        HomeSnowOverride.FILE,
        PretendMissingApps.FILE,
        BrowserAllowlistStore.PREFS_FILE,
    )

    /** Called as the app starts, once a sign-out can run. */
    fun clearOnRelease(context: Context, prefs: AppPreferences, plans: SignOutPlans) {
        if (!BuildConfig.DEBUG) clear(context, prefs, plans::signOut)
    }

    /** The accounts first: a process that dies in between finds the server still named at its next start. */
    fun clear(context: Context, prefs: AppPreferences, signOut: (SignOutReason) -> Unit) {
        val kept = FILES.filter { context.getSharedPreferences(it, Context.MODE_PRIVATE).all.isNotEmpty() }
        if (LocalMoodleStore.FILE in kept && LocalMoodleStore.load(context) != null) signOut(SignOutReason.SCHOOL)
        if (SharedPrefsMailDevServerStore.FILE in kept && SharedPrefsMailDevServerStore(context).settings.isAnotherServer) signOut(SignOutReason.MAIL)
        // At once, and the file with it: a local Moodle's token is in one.
        kept.forEach(context::deleteSharedPreferences)
        if (prefs.disableScreenCaptureProtection) prefs.disableScreenCaptureProtection = false
    }

    private val MailDevServerSettings.isAnotherServer: Boolean get() = enabled && isComplete && toConfig() != MailServerConfig.NTUST
}
