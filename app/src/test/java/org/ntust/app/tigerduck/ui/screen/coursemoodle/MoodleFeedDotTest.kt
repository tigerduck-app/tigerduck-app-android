package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.moodle.MoodleCacheContext
import org.ntust.app.tigerduck.data.moodle.MoodleCachePort
import org.ntust.app.tigerduck.data.moodle.MoodleCourseStore
import org.ntust.app.tigerduck.data.moodle.MoodleFeed
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseSummary
import org.ntust.app.tigerduck.network.model.moodle.MoodleDiscussion
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import org.ntust.app.tigerduck.network.model.moodle.MoodleForum
import org.ntust.app.tigerduck.network.model.moodle.MoodleGradeItem
import org.ntust.app.tigerduck.network.model.moodle.MoodleMemberList
import org.ntust.app.tigerduck.network.moodle.MoodleCourseApi
import org.ntust.app.tigerduck.ui.component.SYNC_STATUS_DOT_TAG
import org.ntust.app.tigerduck.ui.component.ServerKind
import org.ntust.app.tigerduck.ui.component.ServerStatus
import org.ntust.app.tigerduck.ui.component.ServerStatusTracker
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.lang.reflect.Type

/**
 * A Moodle page's status dot tells of that page's own feed (tigerduck-app d50feeee): its automatic
 * refresh spins the dot and its failure turns it red, while Moodle's shared status, which another
 * page's error sets, stays off it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MoodleFeedDotTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() {
        scope.cancel()
        ServerStatusTracker.reset()
    }

    private fun text(id: Int) = composeRule.activity.getString(id)

    private fun slot() = composeRule.onNodeWithTag(SYNC_STATUS_DOT_TAG)

    private val saysNothing = SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription)

    // --- The feed's state, as the dot reads it ---

    @Test
    fun `a feed's refresh and its outcome are what its page's dot tells`() {
        assertEquals(MoodleLoad(), MoodleFeed.State<Unit>().load)
        assertEquals(true, MoodleFeed.State<Unit>(isRefreshing = true).load.isRefreshing)
        assertEquals(ServerStatus.FAILED, MoodleFeed.State<Unit>(failure = RuntimeException(), fetchesEnded = 1).load.status)
        assertEquals(ServerStatus.OK, MoodleFeed.State(value = Unit, fetchedAtMs = 1L, fetchesEnded = 1).load.status)
        assertEquals("a copy no fetch has answered for yet", ServerStatus.UNKNOWN, MoodleFeed.State(value = Unit, fetchedAtMs = 1L).load.status)
    }

    // --- A page, its feed and its dot ---

    private val answer = CompletableDeferred<List<MoodleGradeItem>>()
    private var failing = false

    private val api = object : MoodleCourseApi {
        override suspend fun functions() = setOf(MoodleCourseApi.GRADE_ITEMS_FUNCTION)
        override suspend fun gradeItems(courseId: Int): List<MoodleGradeItem> {
            if (failing) throw MoodleWebserviceError.SiteMaintenance()
            return answer.await()
        }
        override suspend fun forums(courseIds: List<Int>) = emptyList<MoodleForum>()
        override suspend fun discussions(forumId: Int, page: Int) = emptyList<MoodleDiscussion>()
        override suspend fun markViewed(discussionId: Int, isCurrent: () -> Boolean) = Unit
        override suspend fun members(courseId: Int) = MoodleMemberList(null, emptyList())
        override suspend fun picture(url: String) = ByteArray(0)
        override suspend fun summary(courseId: Int) = MoodleCourseSummary.EMPTY
        override suspend fun download(file: MoodleFile, target: File, maxBytes: Long, progress: (Float) -> Unit) = Unit
    }

    private val noCache = object : MoodleCachePort {
        override suspend fun <T> load(type: Type, name: String): Pair<T, Long>? = null
        override suspend fun save(value: Any, fetchedAtMs: Long, name: String) = Unit
    }

    private fun showGrades() {
        val store = MoodleCourseStore(5, emptyList(), emptyList(), api, MoodleCacheContext("B1", noCache, { true }), scope)
        composeRule.setContent { MoodleGradesPage(store = store, browserPreference = "", onBack = {}) }
    }

    @Test
    fun `the page's own refresh, which nobody pulled, spins its dot`() {
        showGrades()

        composeRule.waitUntil(5_000) { runCatching { slot().assertContentDescriptionEquals(text(R.string.sync_status_syncing)) }.isSuccess }

        answer.complete(emptyList())
        composeRule.waitUntil(5_000) { runCatching { slot().assert(saysNothing) }.isSuccess }
    }

    @Test
    fun `the page's own failure turns its dot red`() {
        failing = true
        showGrades()

        composeRule.waitUntil(5_000) { runCatching { slot().assertContentDescriptionEquals(text(R.string.sync_status_failed)) }.isSuccess }
    }

    @Test
    fun `another page's Moodle error stays off this page's dot`() {
        ServerStatusTracker.setSignedIn(true)
        ServerStatusTracker.set(ServerStatus.FAILED, ServerKind.MOODLE)
        answer.complete(emptyList())
        showGrades()

        composeRule.waitUntil(5_000) { runCatching { slot().assert(saysNothing) }.isSuccess }
        composeRule.waitForIdle()
        slot().assert(saysNothing)
    }
}
