package org.ntust.app.tigerduck.coursechanges

import android.content.SharedPreferences
import android.util.Log
import org.ntust.app.tigerduck.coursechanges.CourseChangeStore.Companion.ACCOUNT
import org.ntust.app.tigerduck.coursechanges.CourseChangeStore.Companion.KEY_ACCOUNT
import org.ntust.app.tigerduck.coursechanges.CourseChangeStore.Companion.KEY_ENDPOINT
import org.ntust.app.tigerduck.coursechanges.CourseChangeStore.Companion.KEY_ETAG
import org.ntust.app.tigerduck.coursechanges.CourseChangeStore.Companion.KEY_PAYLOAD
import org.ntust.app.tigerduck.coursechanges.CourseChangeStore.Companion.TAG
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.ntust.app.tigerduck.util.logSummary

/**
 * The copy [CourseChangeStore] kept here, as a process first reads it for [endpoint]: another
 * endpoint's is dropped, not shown, and so is one this build cannot read.
 *
 * A copy with no account is a build before 4.2.0's: the public feed of the whole term, which that
 * build showed whoever was signed in and dropped at no sign-out. While the school account signed in
 * as the app started is still ([signedIn]), which that build last showed it to, it becomes that
 * account's, so its sign-out drops it, and stays until the first answer replaces it; its ETag
 * goes, so that answer is the whole term. An update starts the app in the background, and nothing
 * asks until it is opened: meanwhile the widgets, the watch, the Live Update and the alarms read
 * it. Otherwise it is dropped: nothing shows signed out, and whoever signs in next may be another
 * student.
 */
internal fun SharedPreferences.readCourseChanges(endpoint: String, signedIn: () -> Boolean): CourseChanges {
    val raw = getString(KEY_PAYLOAD, null) ?: return CourseChanges.EMPTY
    val account = getString(KEY_ACCOUNT, null)
    val kept = account == ACCOUNT || account == null && signedIn()
    if (!kept || getString(KEY_ENDPOINT, null) != endpoint) {
        edit().clear().apply()
        return CourseChanges.EMPTY
    }
    if (account == null) edit().putString(KEY_ACCOUNT, ACCOUNT).remove(KEY_ETAG).apply()
    return runCatching { CourseChanges.decode(raw) }.getOrElse {
        // A feed this build cannot read would stay forever behind its ETag or version: dropped,
        // the next refresh asks for it whole.
        Log.w(TAG, "stored course changes unreadable; discarding: ${it.logSummary()}")
        edit().clear().apply()
        CourseChanges.EMPTY
    }
}
