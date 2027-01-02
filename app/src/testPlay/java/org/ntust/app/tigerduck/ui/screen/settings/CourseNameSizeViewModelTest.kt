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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.accountWorld
import org.ntust.app.tigerduck.data.MoodleColorBook
import org.ntust.app.tigerduck.data.MoodleColorStore
import org.ntust.app.tigerduck.shared.Course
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

        val viewModel = CourseNameSizeViewModel(w.dataCache, store, w.appPrefs, w.semesterCatalog)
        val table = withTimeout(10_000) { viewModel.table.first { it != null } }!!

        assertEquals(mapOf("CS1" to 0x222222), table.colors)
        assertEquals(Color(0xFF111111), TigerDuckTheme.courseColorVibrant("CS1"))
    }

    private companion object {
        const val PAST = "1101"
    }
}
