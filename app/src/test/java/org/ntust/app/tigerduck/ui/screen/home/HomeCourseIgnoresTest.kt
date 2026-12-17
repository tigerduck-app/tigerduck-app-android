@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.ui.screen.home

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.data.CourseIgnoreEffects
import org.ntust.app.tigerduck.data.CourseIgnoreSync
import org.ntust.app.tigerduck.data.CourseIgnoreWriter
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.push.WriteAnswer
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext

/**
 * A course ignored from a Home row's menu (tigerduck-app-android#930) goes the class table's way:
 * shown at once, kept on this phone, and sent to the backend, with the course's Moodle ids.
 */
class HomeCourseIgnoresTest {

    private val context = JvmContext()
    private val cache = DataCache(context, AcademicCalendarStore(context, OkHttpClient(), AppPreferences(context)))
    private val series = SignInSeries()

    private data class Sent(val courseKey: String, val ignore: Boolean?, val moodleCourseId: Int?)

    private val sent = mutableListOf<Sent>()
    private val sync = CourseIgnoreSync(
        dataCache = cache,
        writer = CourseIgnoreWriter { target, ignore, moodleCourseId, _, _, _ ->
            sent += Sent(target.courseKey.orEmpty(), ignore, moodleCourseId)
            WriteAnswer(sent = true, serverClockUs = null, applied = null, values = mapOf("ignore_assignments" to ignore))
        },
        effects = CourseIgnoreEffects {},
        sends = { true },
        clock = { 1_000L },
    )
    private val edits = LocalEdits()
    private val keys = MutableStateFlow<Set<String>>(emptySet())

    /** The writes [HomeCourseIgnores] launched on the test's scope, done: the cache's reads and writes take real time. */
    private suspend fun TestScope.settle() = coroutineContext.job.children.toList().forEach { it.join() }

    private val calculus = Course(courseNo = "AAA", courseName = "Calculus", moodleIdNumber = "1141AAA01", moodleNumericCourseId = 42)

    @Test
    fun `a row's menu ignores its course at once, here and on the backend`() = runTest {
        val home = HomeCourseIgnores(sync, edits, this)

        home.toggle("1141", "AAA", calculus, keys, series.current)

        assertEquals("shown at once", setOf("1141:AAA"), keys.value)
        settle()
        assertEquals(setOf("1141:AAA"), cache.loadIgnoredCourses())
        assertEquals(listOf(Sent("client:1141:AAA", true, 42)), sent)
    }

    @Test
    fun `a second pick stops ignoring it`() = runTest {
        val home = HomeCourseIgnores(sync, edits, this)

        home.toggle("1141", "AAA", calculus, keys, series.current)
        settle()
        home.toggle("1141", "AAA", calculus, keys, series.current)
        settle()

        assertEquals(emptySet<String>(), keys.value)
        assertEquals(emptySet<String>(), cache.loadIgnoredCourses())
        assertEquals(listOf(Sent("client:1141:AAA", true, 42), Sent("client:1141:AAA", false, 42)), sent)
    }

    @Test
    fun `a course Home does not hold goes by its term and number`() = runTest {
        val home = HomeCourseIgnores(sync, edits, this)

        home.toggle("1141", "BBB", null, keys, series.current)
        settle()

        assertEquals(setOf("1141:BBB"), cache.loadIgnoredCourses())
        assertEquals(listOf(Sent("client:1141:BBB", true, null)), sent)
    }

    @Test
    fun `the change counts as an edit, so Home polls for what follows`() = runTest {
        var noted = false
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { edits.edits.first(); noted = true }

        HomeCourseIgnores(sync, edits, this).toggle("1141", "AAA", calculus, keys, series.current)

        assertTrue(noted)
    }
}
