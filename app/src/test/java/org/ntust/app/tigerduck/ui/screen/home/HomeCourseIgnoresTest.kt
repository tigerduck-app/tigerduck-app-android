@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.ui.screen.home

import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import org.ntust.app.tigerduck.data.IgnoredCourseEdits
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
    private val keys = IgnoredCourseEdits(cache.assignmentMarksVersion)
    private var reloads = 0

    /** What Home does once a tap's write is done: the file decides again. */
    private fun reload() {
        reloads++
    }

    /** The writes [HomeCourseIgnores] launched on the test's scope, done: the cache's reads and writes take real time. */
    private suspend fun TestScope.settle() = coroutineContext.job.children.toList().forEach { it.join() }

    private val calculus = Course(courseNo = "AAA", courseName = "Calculus", moodleIdNumber = "1141AAA01", moodleNumericCourseId = 42)

    @Test
    fun `a row's menu ignores its course at once, here and on the backend`() = runTest {
        val home = HomeCourseIgnores(sync, edits, this)

        home.toggle("1141", "AAA", calculus, keys, series.current, ::reload)

        assertEquals("shown at once", setOf("1141:AAA"), keys.keys.value)
        settle()
        assertEquals(setOf("1141:AAA"), cache.loadIgnoredCourses())
        assertEquals(listOf(Sent("client:1141:AAA", true, 42)), sent)
    }

    @Test
    fun `a second pick stops ignoring it`() = runTest {
        val home = HomeCourseIgnores(sync, edits, this)

        home.toggle("1141", "AAA", calculus, keys, series.current, ::reload)
        settle()
        home.toggle("1141", "AAA", calculus, keys, series.current, ::reload)
        settle()

        assertEquals(emptySet<String>(), keys.keys.value)
        assertEquals(emptySet<String>(), cache.loadIgnoredCourses())
        assertEquals(listOf(Sent("client:1141:AAA", true, 42), Sent("client:1141:AAA", false, 42)), sent)
    }

    @Test
    fun `a read of the file from before the tap's write keeps the tap, and a second tap undoes it`() = runTest {
        val home = HomeCourseIgnores(sync, edits, this)
        val readAt = cache.assignmentMarksVersion.value

        home.toggle("1141", "AAA", calculus, keys, series.current, ::reload)
        // A reload that read the file before the tap was written lands now.
        keys.reloaded(emptySet(), readAt)
        assertEquals(setOf("1141:AAA"), keys.keys.value)

        home.toggle("1141", "AAA", calculus, keys, series.current, ::reload)
        settle()

        assertEquals(emptySet<String>(), keys.keys.value)
        assertEquals(emptySet<String>(), cache.loadIgnoredCourses())
        assertEquals("the second tap stops ignoring the course", false, sent.last().ignore)
    }

    @Test
    fun `once its write is done the file decides again`() = runTest {
        HomeCourseIgnores(sync, edits, this).toggle("1141", "AAA", calculus, keys, series.current, ::reload)
        settle()

        assertEquals(1, reloads)
        // Use Server, say, took the backend's set since.
        keys.reloaded(setOf("1141:BBB"), cache.assignmentMarksVersion.value)
        assertEquals(setOf("1141:BBB"), keys.keys.value)
    }

    @Test
    fun `a course Home does not hold goes by its term and number`() = runTest {
        val home = HomeCourseIgnores(sync, edits, this)

        home.toggle("1141", "BBB", null, keys, series.current, ::reload)
        settle()

        assertEquals(setOf("1141:BBB"), cache.loadIgnoredCourses())
        assertEquals(listOf(Sent("client:1141:BBB", true, null)), sent)
    }

    @Test
    fun `the change counts as an edit, so Home polls for what follows`() = runTest {
        var noted = false
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { edits.edits.first(); noted = true }

        HomeCourseIgnores(sync, edits, this).toggle("1141", "AAA", calculus, keys, series.current, ::reload)

        assertTrue(noted)
    }
}
