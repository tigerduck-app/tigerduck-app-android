package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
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

/** A section's summary and a label on the Materials page, each opening its own page. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MoodleMaterialsTextPageTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() = scope.cancel()

    private fun file(name: String) = MoodleFile(
        name = name, size = 9, url = "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/1/mod_resource/content/1/$name",
        mimeType = "application/pdf", modified = 1L, path = "/",
    )

    private fun text(value: String) = MoodlePageText("""<p><a href="https://example.com">$value</a></p>""", value, true, emptyList(), null)

    private val materials = MoodleCourseMaterials(
        listOf(
            MoodleMaterialSection(
                200, "Week 1",
                listOf(
                    MoodleMaterial(9601, 801, MoodleMaterial.RESOURCE, "Week 1 slides", listOf(file("w1.pdf")), null),
                    MoodleMaterial(9602, 802, MoodleMaterial.LABEL, "Quiz moved", emptyList(), null, text("Quiz moves to Friday")),
                    MoodleMaterial(9603, 803, MoodleMaterial.RESOURCE, "Quiz rules", listOf(file("rules.pdf")), null),
                ),
                3,
                summary = text("Read chapter 1 before class."),
            ),
        ),
    )

    private val api = object : MoodleCourseApi {
        override suspend fun functions() = setOf(MoodleCourseApi.CONTENTS_FUNCTION)
        override suspend fun forums(courseIds: List<Int>) = emptyList<org.ntust.app.tigerduck.network.model.moodle.MoodleForum>()
        override suspend fun discussions(forumId: Int, page: Int) = emptyList<org.ntust.app.tigerduck.network.model.moodle.MoodleDiscussion>()
        override suspend fun markViewed(discussionId: Int, isCurrent: () -> Boolean) = Unit
        override suspend fun members(courseId: Int) = MoodleMemberList(null, emptyList())
        override suspend fun picture(url: String) = ByteArray(0)
        override suspend fun gradeItems(courseId: Int) = emptyList<org.ntust.app.tigerduck.network.model.moodle.MoodleGradeItem>()
        override suspend fun summary(courseId: Int) = MoodleCourseSummary.EMPTY
        override suspend fun download(file: MoodleFile, target: java.io.File, maxBytes: Long, progress: (Float) -> Unit) = Unit
        override suspend fun materials(courseId: Int, shown: MoodleCourseMaterials?) = materials
    }

    private val cache = object : MoodleCachePort {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <T> load(type: Type, name: String): Pair<T, Long>? =
            (if (name == "courses/5/materials") materials to System.currentTimeMillis() else null) as Pair<T, Long>?
        override suspend fun save(value: Any, fetchedAtMs: Long, name: String) = Unit
    }

    @Test
    fun `the summary leads its section and a label sits among its files, each opening its page`() {
        val store = MoodleCourseStore(5, emptyList(), emptyList(), api, MoodleCacheContext("B1", cache, { true }), scope)
        val routes = mutableListOf<String>()
        composeRule.setContent {
            MaterialsList(store, rememberMoodleFileOpener(store, ""), browserPreference = "", onOpenRoute = { routes += it })
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithContentDescription("Quiz moves to Friday").fetchSemanticsNodes().isNotEmpty()
        }

        // Top to bottom: the summary, then the label between the two files it sits between on Moodle.
        val order = listOf("Read chapter 1 before class.", "Week 1 slides", "Quiz moves to Friday", "Quiz rules")
        val tops = order.map { composeRule.onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals("rows in Moodle's order: $tops", tops.sorted(), tops)
        assertEquals("one row each", order.size, tops.toSet().size)

        composeRule.onNodeWithContentDescription("Quiz moves to Friday").performClick()
        composeRule.onNodeWithContentDescription("Read chapter 1 before class.").performClick()

        assertEquals(listOf(MoodleRoutes.pageText(5, 200, 9602), MoodleRoutes.pageText(5, 200, 0)), routes)
        assertEquals("courseMoodle/5/materials/200/text/0", routes.last())
    }
}
