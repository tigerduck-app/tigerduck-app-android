package org.ntust.app.tigerduck.demo

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.moodle.MoodleCacheContext
import org.ntust.app.tigerduck.data.moodle.MoodleCachePort
import org.ntust.app.tigerduck.data.moodle.MoodleCourseStore
import org.ntust.app.tigerduck.data.moodle.MoodleImageBudget
import org.ntust.app.tigerduck.data.moodle.MoodleInlineImageDecoder
import org.ntust.app.tigerduck.data.moodle.MoodleInlineImageResult
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MaterialsList
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodlePageTextContent
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleRoutes
import org.ntust.app.tigerduck.ui.screen.coursemoodle.rememberMoodleFileOpener
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.lang.reflect.Type

/**
 * The demo course's labels and section summary on its Materials page, each opening the page of its
 * text, the image of one drawn from the bundled file: the demo's Moodle answers everything, so
 * nothing goes to the network. iOS's `DemoAccountTests.demoPageText` and its screen checks 218, 219.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DemoMaterialsPageTextTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() = scope.cancel()

    private val moodle = DemoFixture.parse(File("src/main/assets/demo.json").readText(), DemoFixture.LANG_EN).moodle!!
    private val course = moodle.courses.first { it.forums.isNotEmpty() }

    /** Nothing kept on the device, so the store asks the demo's Moodle. */
    private val nothingKept = object : MoodleCachePort {
        override suspend fun <T> load(type: Type, name: String): Pair<T, Long>? = null
        override suspend fun save(value: Any, fetchedAtMs: Long, name: String) = Unit
    }

    private val store = MoodleCourseStore(
        course.moodleId, emptyList(), emptyList(),
        DemoMoodleCourseApi(moodle, readIds = { emptySet() }, markRead = {}),
        MoodleCacheContext("B1", nothingKept, { true }),
        scope,
        inlineImageDecoding = MoodleInlineImageDecoder,
    )

    private val opens = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)

    private fun hasRow(text: String) = composeRule.onAllNodesWithContentDescription(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun shows(text: String) = composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `the Materials page shows the summary, the note and the image label, and the note and the image open their pages`() {
        val routes = mutableListOf<String>()
        composeRule.setContent {
            MaterialsList(store, rememberMoodleFileOpener(store, ""), browserPreference = "", onOpenRoute = { routes += it })
        }
        composeRule.waitUntil(5_000) { hasRow("Syllabus") }

        val list = composeRule.onNode(hasScrollToNodeAction())
        list.performScrollToNode(hasContentDescription("Chapters 1 and 2.", substring = true))
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithContentDescription("Chapters 1 and 2.", substring = true).fetchSemanticsNodes().any { opens.matches(it) }
        }
        composeRule.onNodeWithContentDescription("Chapters 1 and 2.", substring = true).performClick()

        // The image label: media alone, named as its kind.
        list.performScrollToNode(hasContentDescription("Image"))
        composeRule.onNodeWithContentDescription("Image").performClick()

        assertEquals(listOf(MoodleRoutes.pageText(course.moodleId, 102002, 103003), MoodleRoutes.pageText(course.moodleId, 102003, 103011)), routes)
    }

    @Test
    fun `the note's page shows its whole text under its section's name`() {
        composeRule.setContent { MoodlePageTextContent(store, 102002, 103003, browserPreference = "", onBack = {}) }

        composeRule.waitUntil(5_000) { shows("save the sample data to your own drive first") }
        assertTrue(shows("Cleaning and exploring data"))
        assertTrue(shows("Chapters 1 and 2."))
    }

    @Test
    fun `the image label's page draws its picture from the bundled file`() {
        composeRule.setContent { MoodlePageTextContent(store, 102003, 103011, browserPreference = "", onBack = {}) }

        // Drawn, named Image for want of alt text; one that failed would be a link that reads Image instead.
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithContentDescription("Image").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(!shows("Image"))

        val url = "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/0/mod_label/intro/103011/clusters.png"
        val image = runBlocking { store.inlineImage(url, 200, MoodleImageBudget(Long.MAX_VALUE)) }
        assertEquals(200, (image as MoodleInlineImageResult.Loaded).image.width)
    }
}
