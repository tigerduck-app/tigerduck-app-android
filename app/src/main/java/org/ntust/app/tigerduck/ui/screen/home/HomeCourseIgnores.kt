package org.ntust.app.tigerduck.ui.screen.home

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.data.CourseIgnoreSync
import org.ntust.app.tigerduck.data.CourseIgnores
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
     * the ignored courses Home shows, hold the course; [keys] shows the change at once, and the
     * cache's reload after the write keeps it. [course] is the course as Home holds it, for its
     * Moodle ids.
     */
    fun toggle(semester: String, courseNo: String, course: Course?, keys: MutableStateFlow<Set<String>>, signIn: SignIn) {
        val key = CourseIgnores.key(semester, courseNo)
        val ignore = key !in keys.value
        keys.update { if (ignore) it + key else it - key }
        val moodleId = CourseIgnores.moodleIdOf(semester, courseNo, course)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            sync.setIgnored(semester, courseNo, moodleId, course?.moodleNumericCourseId, ignore, signIn)
        }
        localEdits.noteEdit()
    }
}
