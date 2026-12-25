package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.moodle.MoodleCacheContext
import org.ntust.app.tigerduck.data.moodle.MoodleCachePort
import org.ntust.app.tigerduck.data.moodle.MoodleCourseStore
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseSummary
import org.ntust.app.tigerduck.network.model.moodle.MoodleDiscussion
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import org.ntust.app.tigerduck.network.model.moodle.MoodleForum
import org.ntust.app.tigerduck.network.model.moodle.MoodleGradeItem
import org.ntust.app.tigerduck.network.model.moodle.MoodleMemberList
import org.ntust.app.tigerduck.network.moodle.MoodleCourseApi
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.lang.reflect.Type

/** A course's forums or grades with nothing in them say so, once Moodle has answered and not before. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MoodleEmptyPagesTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val answered = CompletableDeferred<Unit>()

    @After
    fun tearDown() = scope.cancel()

    private val api = object : MoodleCourseApi {
        override suspend fun functions() = setOf(
            MoodleCourseApi.GRADE_ITEMS_FUNCTION, MoodleCourseApi.FORUMS_FUNCTION,
            MoodleCourseApi.DISCUSSIONS_FUNCTION, MoodleCourseApi.DISCUSSION_POSTS_FUNCTION,
        )
        override suspend fun gradeItems(courseId: Int): List<MoodleGradeItem> {
            answered.await()
            return emptyList()
        }
        override suspend fun forums(courseIds: List<Int>): List<MoodleForum> {
            answered.await()
            return emptyList()
        }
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

    private val store = MoodleCourseStore(5, listOf(5), emptyList(), api, MoodleCacheContext("B1", noCache, { true }), scope)

    private fun saysOnlyOnceAnswered(id: Int) {
        val empty = composeRule.activity.getString(id)
        composeRule.waitForIdle()
        composeRule.onNodeWithText(empty).assertDoesNotExist()
        answered.complete(Unit)
        composeRule.waitUntil(5_000) { runCatching { composeRule.onNodeWithText(empty).assertExists() }.isSuccess }
    }

    @Test
    fun `a course with no forums`() {
        composeRule.setContent { ForumsList(store) {} }
        saysOnlyOnceAnswered(R.string.course_moodle_forums_empty)
    }

    @Test
    fun `a course with no grades`() {
        composeRule.setContent { GradesList(store, browserPreference = "") }
        saysOnlyOnceAnswered(R.string.course_moodle_grades_empty)
    }
}
