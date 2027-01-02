package org.ntust.app.tigerduck.ui.screen.settings

import android.app.Application
import android.content.Context
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.accountWorld
import org.ntust.app.tigerduck.data.MoodleColorBook
import org.ntust.app.tigerduck.data.MoodleColorStore
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.clock.ClockOverride
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** The course name size page's class table: the picked term's, in colors no other screen sees. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CourseNameSizeViewModelTest {

    private val context = RuntimeEnvironment.getApplication()
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val idleScope = CoroutineScope(Job().apply { cancel() })

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        MoodleColorBook.shared.clear()
        TigerDuckTheme.clearCourseColorMap()
    }

    @After
    fun tearDown() {
        AppClock.setOverride(null)
        appScope.cancel()
        MoodleColorBook.shared.clear()
        TigerDuckTheme.clearCourseColorMap()
        Dispatchers.resetMain()
    }

    @Test
    fun `a past term's table shows in its own colors and leaves Home's as they were`() = runBlocking {
        val w = accountWorld(context, context.getSharedPreferences("tigerduck_credentials", Context.MODE_PRIVATE), appScope, idleScope)
        val signIn = w.sessions.school.signIns.current
        val now = w.dataCache.currentSemesterCode()
        w.appPrefs.semesterCatalogTerms = listOf(now, PAST)
        fun course(hex: String) = Course(courseNo = "CS1", courseName = "CS1", customColorHex = hex)
        w.dataCache.saveCourses(listOf(course("#111111")), now, signIn)
        w.dataCache.saveCourses(listOf(course("#222222")), PAST, signIn)
        w.appPrefs.school.classTableSelectedSemester.set(PAST, signIn)
        TigerDuckTheme.buildCourseColorMap(w.dataCache.loadCourses(now), now)
        val store = MoodleColorStore(File(context.noBackupFilesDir, "t.json"), w.dataCache, MoodleColorBook()) { null }

        val viewModel = CourseNameSizeViewModel(w.dataCache, store, w.appPrefs, w.semesterCatalog, w.auth, w.academicCalendar, w.demoShows.courseChanges)
        val table = withTimeout(10_000) { viewModel.table.first { it != null } }!!

        assertEquals(mapOf("CS1" to 0x222222), table.colors)
        assertEquals(Color(0xFF111111), TigerDuckTheme.courseColorVibrant("CS1"))
    }

    @Test
    fun `the courses withdrawn from show as the class table shows them, with the setting on alone`() = runBlocking {
        val w = accountWorld(context, context.getSharedPreferences("tigerduck_credentials", Context.MODE_PRIVATE), appScope, idleScope)
        assertTrue(w.auth.login("B11000001", "made-up-password"))
        val signIn = w.sessions.school.signIns.current
        w.appPrefs.semesterCatalogTerms = listOf(w.dataCache.currentSemesterCode(), PAST)
        w.appPrefs.school.classTableSelectedSemester.set(PAST, signIn)
        // Nothing but courses withdrawn from: one this phone knows, one by its number alone, which no table shows.
        w.dataCache.withdrawnRows.update(PAST, signIn) { listOf(Course(courseNo = "CW5", courseName = "Left"), Course(courseNo = "CW6", courseName = "")) }
        w.dataCache.updateCourseCustomNames(signIn) { it + ("CW5" to mapOf("en" to "Gone")) }
        suspend fun table(): OwnClassTable {
            val store = MoodleColorStore(File(context.noBackupFilesDir, "t.json"), w.dataCache, MoodleColorBook()) { null }
            val viewModel = CourseNameSizeViewModel(w.dataCache, store, w.appPrefs, w.semesterCatalog, w.auth, w.academicCalendar, w.demoShows.courseChanges)
            return withTimeout(10_000) { viewModel.table.first { it != null } }!!
        }

        assertEquals(emptyList<Course>(), table().withdrawn)
        w.appPrefs.showWithdrawnCourses.value = true
        val shown = table()

        assertEquals(listOf("Gone"), shown.withdrawn.map { it.displayName })
        assertEquals("apart from the term's own", emptyList<Course>(), shown.courses)
    }

    @Test
    fun `opening the page moves no color, which Home and the widgets would still show as it was`() = runBlocking {
        val w = accountWorld(context, context.getSharedPreferences("tigerduck_credentials", Context.MODE_PRIVATE), appScope, idleScope)
        val now = w.dataCache.currentSemesterCode()
        val course = Course(courseNo = "CS1", courseName = "CS1", moodleIdNumber = "${now}CS1")
        w.dataCache.saveCourses(listOf(course), now, w.sessions.school.signIns.current)
        TigerDuckTheme.buildCourseColorMap(listOf(course), now)
        MoodleColorBook.shared.setIds(mapOf("${now}CS1" to 4127))
        val store = MoodleColorStore(File(context.noBackupFilesDir, "t.json"), w.dataCache, MoodleColorBook()) { null }

        val table = withTimeout(10_000) { CourseNameSizeViewModel(w.dataCache, store, w.appPrefs, w.semesterCatalog, w.auth, w.academicCalendar, w.demoShows.courseChanges).table.first { it != null } }!!

        assertEquals("as Home has it", mapOf("CS1" to 0x8F88E0), table.colors)
        assertEquals(mapOf("CS1" to 0x8F88E0), MoodleColorBook.shared.colorsFor(listOf(course)))
        assertEquals(emptyMap<String, String>(), MoodleColorBook.shared.late())
    }

    @Test
    fun `the current term's table marks today and the current time, by their switch, and another term's neither`() = runBlocking {
        // A Thursday, 10:00 in Taipei.
        AppClock.setOverride(ClockOverride(CourseChangeFixture.at("10:00").toEpochMilli(), frozen = true, savedAtRealMillis = 0L))
        val w = accountWorld(context, context.getSharedPreferences("tigerduck_credentials", Context.MODE_PRIVATE), appScope, idleScope)
        val now = w.dataCache.currentSemesterCode()
        w.demoShows.courseChanges.replaceFeed("""{"term":"$now","changes":[]}""")
        w.appPrefs.semesterCatalogTerms = listOf(now, PAST)
        fun viewModel(): CourseNameSizeViewModel {
            val store = MoodleColorStore(File(context.noBackupFilesDir, "t.json"), w.dataCache, MoodleColorBook()) { null }
            return CourseNameSizeViewModel(w.dataCache, store, w.appPrefs, w.semesterCatalog, w.auth, w.academicCalendar, w.demoShows.courseChanges)
        }

        val current = viewModel()
        assertEquals(4, withTimeout(10_000) { current.thisWeek.first { it != null } }!!.todayWeekday)
        assertEquals(600, withTimeout(10_000) { current.nowMinute.first { it != null } })
        w.appPrefs.marksNowOnClassTable.value = false
        assertNull(withTimeout(10_000) { current.nowMinute.first { it == null } })

        w.appPrefs.school.classTableSelectedSemester.set(PAST, w.sessions.school.signIns.current)
        val past = viewModel()
        withTimeout(10_000) { past.table.first { it != null } }
        assertNull(withTimeoutOrNull(500) { past.thisWeek.first { it != null } })
    }

    private companion object {
        const val PAST = "1101"
    }
}
