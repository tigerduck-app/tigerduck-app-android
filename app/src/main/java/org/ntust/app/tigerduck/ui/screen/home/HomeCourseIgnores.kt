package org.ntust.app.tigerduck.ui.screen.home

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.data.CourseIgnoreSync
import org.ntust.app.tigerduck.data.CourseIgnores
import org.ntust.app.tigerduck.data.IgnoredCourseEdits
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject

/**
 * A course's ignore set from a Home assignment row's menu (tigerduck-app-android#930), through
 * the class table's own path ([CourseIgnoreSync]): kept here at once, then sent to the backend,
 * so the class table, the reminders and the Live Update follow it as they follow the class
 * table's. A course's ignore asks for no confirmation.
 *
 * On the application scope, and started at once, as the class table's: leaving Home must not cut
 * the write or the PATCH short, and two taps in a row must reach [CourseIgnoreSync] in the order
 * they were made. A course whose numeric Moodle id Home does not hold goes without it, which the
 * next sync fills in from this phone's Moodle ids ([CourseIgnoreSync]'s fill-in).
 */
class HomeCourseIgnores @Inject constructor(
    private val sync: CourseIgnoreSync,
    private val localEdits: LocalEdits,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    /**
     * Ignores [courseNo]'s assignments in [semester], or stops ignoring them, by whether [keys],
     * the ignored courses Home shows, hold the course. [keys] shows the change at once and keeps it
     * over the cache's reloads until its write is done, as the class table keeps its own; then
     * [onSaved] reads the file again, which decides from there. [course] is the course as Home
     * holds it, for its Moodle ids.
     */
    internal fun toggle(semester: String, courseNo: String, course: Course?, keys: IgnoredCourseEdits, signIn: SignIn, onSaved: () -> Unit) {
        val key = CourseIgnores.key(semester, courseNo)
        val ignore = key !in keys.keys.value
        val edit = keys.edit { if (ignore) it + key else it - key }
        val moodleId = CourseIgnores.moodleIdOf(semester, courseNo, course)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                // Done with the write, not the PATCH: a slow request must not hold the tap over a change made meanwhile.
                sync.setIgnored(semester, courseNo, moodleId, course?.moodleNumericCourseId, ignore, signIn) {
                    if (keys.saved(edit)) onSaved()
                }
            } finally {
                if (keys.saved(edit)) onSaved()
            }
        }
        localEdits.noteEdit()
    }
}

/**
 * The ignored courses Home shows: the cache's, with Home's own taps on top until their write is
 * done ([IgnoredCourseEdits], as the class table keeps its own), so a read of the file from before
 * a tap's write does not take the tap back, and a second tap undoes it.
 */
internal class HomeCourseKeys(private val dataCache: DataCache) {
    val edits = IgnoredCourseEdits(dataCache.assignmentMarksVersion)

    /** The file read again, shown while [signIn] stands; dropped when a write landed during the read, whose own reload follows. */
    suspend fun reload(signIn: SignIn) {
        val readAt = dataCache.assignmentMarksVersion.value
        val stored = dataCache.loadIgnoredCourses()
        signIn.ifCurrent { edits.reloaded(stored, readAt) }
    }
}
