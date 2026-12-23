package org.ntust.app.tigerduck.network

import android.app.Application
import android.content.Context
import java.io.IOException
import java.util.Date
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.PersistedStoredPasswordLatch
import org.ntust.app.tigerduck.auth.accountWorld
import org.ntust.app.tigerduck.data.CourseRosterMerge
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.debug.DemoModeInterceptor
import org.ntust.app.tigerduck.network.model.MoodleEnrolledCourse
import org.ntust.app.tigerduck.network.moodle.MoodleWebservice
import org.ntust.app.tigerduck.util.testSignIn
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The homework of the term's only course, withdrawn from (二次退選), through the real [MoodleService]:
 * the fetch asks Moodle nothing, and what it answers takes the course's assignments off the cache the
 * Live Update and the reminders read. Every request is refused here. Made-up course.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WithdrawnAssignmentsTest {

    private val context = RuntimeEnvironment.getApplication()
    private val appJob = SupervisorJob()
    private val idleScope = CoroutineScope(Job().apply { cancel() })
    private val w = accountWorld(
        context, context.getSharedPreferences("credentials-withdrawn-test", Context.MODE_PRIVATE),
        CoroutineScope(appJob + Dispatchers.IO), idleScope,
    )

    private val moodle: MoodleService = run {
        val sessionManager = NtustSessionManager(w.appPrefs, DemoModeInterceptor(w.fixtures), session = w.sessions.school)
        val refusing = OkHttpClient.Builder().addInterceptor { throw IOException("no network in this test") }.build()
        val tokens = MoodleTokenService(
            clientFor = { refusing },
            tokenStore = object : MoodleTokenPairStore {
                override var token: String? = null
                override var privateToken: String? = null
                override val studentId: String? = null
                override val password: String? = null
                override fun storeIfSignedIn(studentId: String, token: String, privateToken: String?) = false
            },
            passwordLatch = PersistedStoredPasswordLatch(context, w.credentials),
            scope = idleScope,
            now = System::currentTimeMillis,
        )
        MoodleService(
            sessionManager, tokens, w.courseService, w.dataCache, w.appPrefs, MoodleWebservice(sessionManager, tokens),
            w.sessions, idleScope,
        )
    }

    @After
    fun tearDown() = runBlocking { appJob.cancelAndJoin() }

    @Test
    fun `the last course's homework goes once it is withdrawn from, whoever asks`() = runBlocking {
        val term = w.courseService.currentSemesterCode()
        val signIn = testSignIn()
        val enrolled = listOf(MoodleEnrolledCourse(7, "$term $NO Course", NO, "$term$NO", 0, 0))
        val homework = Assignment(assignmentId = "701", courseNo = NO, courseName = NO, title = "HW", dueDate = Date(1_790_600_000_000L))
        w.dataCache.saveSelectionDroppedNos(mapOf(term to listOf(NO)), signIn)

        // Home and the class table name no course; the worker and the calendar go by the cached ones.
        for (roster in listOf(emptySet<String>(), null)) {
            w.dataCache.saveAssignments(listOf(homework), signIn)

            val answer = moodle.fetchAssignments(enrolled, roster)!!
            val merged = CourseRosterMerge.assignmentsToStore(answer.assignments, w.dataCache.loadAssignments())!!
            moodle.storeAssignments(merged, answer)

            assertEquals("$roster", emptyList<Assignment>(), w.dataCache.loadAssignments())
        }
        // No course on Moodle at all still says nothing.
        assertNull(moodle.fetchAssignments(emptyList(), emptySet()))
    }

    private companion object {
        const val NO = "CS1010001"
    }
}
