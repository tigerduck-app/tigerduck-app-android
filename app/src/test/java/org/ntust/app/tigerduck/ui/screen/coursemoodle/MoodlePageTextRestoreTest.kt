package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.moodle.MoodleCacheContext
import org.ntust.app.tigerduck.data.moodle.MoodleCachePort
import org.ntust.app.tigerduck.data.moodle.MoodleCourseStore
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseMaterials
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseSummary
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterial
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterialSection
import org.ntust.app.tigerduck.network.model.moodle.MoodleMemberList
import org.ntust.app.tigerduck.network.model.moodle.MoodlePageText
import org.ntust.app.tigerduck.network.moodle.MoodleCourseApi
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Type

/**
 * A label's page restored after the system ended the app, from a cached copy that lacks the label,
 * as one kept without unchecked page text does: it fetches, and closes only once a fetch says the
 * label is gone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MoodlePageTextRestoreTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() = scope.cancel()

    private val label = MoodleMaterial(
        9602, 802, MoodleMaterial.LABEL, "Quiz moved", emptyList(), null,
        MoodlePageText("<p>Quiz moves to Friday</p>", "Quiz moves to Friday", false, emptyList(), null),
    )
    private val slides = MoodleMaterial(9601, 801, MoodleMaterial.URL, "Slides", emptyList(), "https://example.com/s")

    private fun materials(vararg modules: MoodleMaterial) =
        MoodleCourseMaterials(listOf(MoodleMaterialSection(200, "Week 1", modules.toList(), 1)))

    private inner class Api(private val answer: () -> MoodleCourseMaterials) : MoodleCourseApi {
        var fetches = 0
        override suspend fun functions() = setOf(MoodleCourseApi.CONTENTS_FUNCTION)
        override suspend fun forums(courseIds: List<Int>) = emptyList<org.ntust.app.tigerduck.network.model.moodle.MoodleForum>()
        override suspend fun discussions(forumId: Int, page: Int) = emptyList<org.ntust.app.tigerduck.network.model.moodle.MoodleDiscussion>()
        override suspend fun markViewed(discussionId: Int, isCurrent: () -> Boolean) = Unit
        override suspend fun members(courseId: Int) = MoodleMemberList(null, emptyList())
        override suspend fun picture(url: String) = ByteArray(0)
        override suspend fun gradeItems(courseId: Int) = emptyList<org.ntust.app.tigerduck.network.model.moodle.MoodleGradeItem>()
        override suspend fun summary(courseId: Int) = MoodleCourseSummary.EMPTY
        override suspend fun download(file: MoodleFile, target: java.io.File, maxBytes: Long, progress: (Float) -> Unit) = Unit
        override suspend fun materials(courseId: Int): MoodleCourseMaterials {
            fetches++
            return answer()
        }
    }

    /** A copy kept with the slides alone, as one kept without unchecked page text is. */
    private val cache = object : MoodleCachePort {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <T> load(type: Type, name: String): Pair<T, Long>? =
            (if (name == "courses/5/materials") materials(slides) to System.currentTimeMillis() else null) as Pair<T, Long>?
        override suspend fun save(value: Any, fetchedAtMs: Long, name: String) = Unit
    }

    private var backs = 0

    private fun show(api: Api) {
        val store = MoodleCourseStore(5, emptyList(), emptyList(), api, MoodleCacheContext("B1", cache, { true }), scope)
        composeRule.setContent { MoodlePageTextContent(store, 200, 9602, browserPreference = "", onBack = { backs++ }) }
    }

    private fun shows(text: String) = composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `a label the cached copy lacks is fetched and shown, not closed`() {
        show(Api { materials(slides, label) })

        composeRule.waitUntil(5_000) { shows("Quiz moves to Friday") }
        assertEquals(0, backs)
    }

    @Test
    fun `the page closes once a fetch says the label is gone`() {
        val api = Api { materials(slides) }
        show(api)

        composeRule.waitUntil(5_000) { backs > 0 }
        assertEquals(1, api.fetches)
    }

    @Test
    fun `a fetch that fails leaves the page open to try again`() {
        val api = Api { throw MoodleWebserviceError.SiteMaintenance() }
        show(api)

        composeRule.waitUntil(5_000) { api.fetches > 0 }
        composeRule.waitForIdle()
        assertEquals(0, backs)
    }
}
