package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.moodle.MoodleInlineImageResult
import org.ntust.app.tigerduck.network.model.moodle.MoodlePageMedia
import org.ntust.app.tigerduck.network.model.moodle.MoodlePageText
import org.ntust.app.tigerduck.network.moodle.MoodleHtmlText
import org.ntust.app.tigerduck.network.moodle.MoodlePageMarkdown
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A label's row and its page's images; iOS `MoodleTextRow` and `MoodleArticleView`. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MoodlePageTextUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() = scope.cancel()

    private fun text(value: String, rich: Boolean = false, media: List<MoodlePageMedia> = emptyList()) =
        MoodlePageText("<p>$value</p>", value, rich, media, null)

    private val opens = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)
    private val staysPut = SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick)

    @Test
    fun `a row of short plain text does not open, one that holds more than text does`() {
        var opened = 0
        composeRule.setContent {
            androidx.compose.foundation.layout.Column {
                MoodleTextRow(text("Bring a calculator")) { opened++ }
                MoodleTextRow(text("Slides are up", rich = true)) { opened++ }
            }
        }

        composeRule.onNodeWithContentDescription("Bring a calculator").assert(staysPut)
        composeRule.onNodeWithContentDescription("Slides are up").assert(opens).performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `a row whose two lines cut its text opens`() {
        val long = List(60) { "word$it" }.joinToString(" ")
        composeRule.setContent {
            androidx.compose.foundation.layout.Box(Modifier.width(240.dp)) { MoodleTextRow(text(long)) {} }
        }

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithContentDescription(long).fetchSemanticsNodes().any { opens.matches(it) }
        }
    }

    @Test
    fun `a row of media alone names each kind once in order`() {
        composeRule.setContent {
            MoodleTextRow(text("", rich = true, media = listOf(MoodlePageMedia.IMAGE, MoodlePageMedia.VIDEO))) {}
        }

        composeRule.onNodeWithContentDescription("Image, Video").assert(opens)
    }

    @Test
    fun `an image of the page shows once loaded, each asked for once, named by its alt text or else Image`() {
        val asked = mutableListOf<String>()
        val url = "https://moodle2.ntust.edu.tw/pluginfile.php/37/mod_label/intro/map.png"
        val other = "https://moodle2.ntust.edu.tw/pluginfile.php/37/mod_label/intro/b.png"
        val page = MoodlePageMarkdown.of("""<p>Before</p><p><img src="$url" alt="Map"></p><p><img src="$other"></p>""")
        composeRule.setContent {
            val images = androidx.compose.runtime.remember {
                MoodlePageImages(scope, { link, _, _ -> asked += link; MoodleInlineImageResult.Loaded(ImageBitmap(40, 20)) }, onOpen = {}, alts = page.alts)
            }
            MoodleMarkdown(page.markdown, browserPreference = "", images = images)
        }

        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithContentDescription("Map").fetchSemanticsNodes().isNotEmpty() }
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithContentDescription("Image").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf(url, other), asked)
    }

    @Test
    fun `an image that does not load is a link to it`() {
        val opened = mutableListOf<String>()
        val url = "https://moodle2.ntust.edu.tw/pluginfile.php/37/mod_label/intro/map.png"
        composeRule.setContent {
            val images = androidx.compose.runtime.remember {
                MoodlePageImages(scope, { _, _, _ -> MoodleInlineImageResult.Failed }, onOpen = { opened += it })
            }
            MoodleMarkdown("![Map]($url)", browserPreference = "", images = images)
        }

        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("Image").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Image").performClick()
        assertEquals(listOf(url), opened)
    }

    @Test
    fun `no image loads but the page's own, from the page's images`() {
        val asked = mutableListOf<String>()
        val site = "https://moodle2.ntust.edu.tw"
        composeRule.setContent {
            val images = androidx.compose.runtime.remember {
                MoodlePageImages(scope, { link, _, _ -> asked += link; MoodleInlineImageResult.Loaded(ImageBitmap(40, 20)) }, onOpen = {})
            }
            androidx.compose.foundation.layout.Column {
                // An announcement's image is a link, even beside the page's images.
                MoodleMarkdown(MoodleHtmlText.markdown("""<p><img src="$site/pluginfile.php/37/a.png" alt="Map"></p>"""), "", images = images)
                // Another site's image on the page is a link too.
                MoodleMarkdown(MoodlePageMarkdown.of("""<p><img src="https://images.example/t.png" alt="Tracker"></p>""").markdown, "", images = images)
                // Without the page's images, not even the page's Markdown loads one.
                MoodleMarkdown("![Plan]($site/pluginfile.php/37/b.png)", browserPreference = "")
            }
        }

        composeRule.waitForIdle()
        assertEquals(emptyList<String>(), asked)
        for (label in listOf("Map", "Tracker", "Plan", "Image")) {
            assertTrue(label, composeRule.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun `two images of one address are asked for once and each named by its own alt text`() {
        val asked = mutableListOf<String>()
        val url = "https://moodle2.ntust.edu.tw/pluginfile.php/37/mod_label/intro/map.png"
        val page = MoodlePageMarkdown.of("""<p><img src="$url" alt="Front"></p><p><img src="$url" alt="Back"></p>""")
        composeRule.setContent {
            val images = androidx.compose.runtime.remember {
                MoodlePageImages(scope, { link, _, _ -> asked += link; MoodleInlineImageResult.Loaded(ImageBitmap(40, 20)) }, onOpen = {}, alts = page.alts)
            }
            MoodleMarkdown(page.markdown, browserPreference = "", images = images)
        }

        composeRule.waitUntil(5_000) {
            listOf("Front", "Back").all { composeRule.onAllNodesWithContentDescription(it).fetchSemanticsNodes().isNotEmpty() }
        }
        assertEquals(listOf(url), asked)
    }

    @Test
    fun `a row of audio names it Audio, beside an image in their order`() {
        composeRule.setContent {
            androidx.compose.foundation.layout.Column {
                MoodleTextRow(text("", rich = true, media = listOf(MoodlePageMedia.AUDIO))) {}
                MoodleTextRow(text("", rich = true, media = listOf(MoodlePageMedia.IMAGE, MoodlePageMedia.AUDIO))) {}
            }
        }

        composeRule.onNodeWithContentDescription("Audio").assert(opens)
        composeRule.onNodeWithContentDescription("Image, Audio").assert(opens)
    }

    @Test
    fun `images past the page's pixel budget are links named by their alt text`() {
        val asked = mutableListOf<String>()
        val opened = mutableListOf<String>()
        val site = "https://moodle2.ntust.edu.tw"
        val page = MoodlePageMarkdown.of(
            """<p><img src="$site/pluginfile.php/37/a.png" alt="First"></p><p><img src="$site/pluginfile.php/37/b.png" alt="Second"></p>""",
        )
        composeRule.setContent {
            val images = androidx.compose.runtime.remember {
                MoodlePageImages(
                    scope,
                    { link, _, budget ->
                        asked += link
                        if (budget.reserve(10_000L)) MoodleInlineImageResult.Loaded(ImageBitmap(100, 100)) else MoodleInlineImageResult.OverBudget
                    },
                    alts = page.alts, pixelBudget = 15_000L,
                    onOpen = { opened += it },
                )
            }
            MoodleMarkdown(page.markdown, browserPreference = "", images = images)
        }

        composeRule.waitUntil(5_000) { asked.size == 2 }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithContentDescription("First").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithText("Second").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(composeRule.onAllNodesWithContentDescription("Second").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithText("Second").performClick()
        assertEquals(listOf("$site/pluginfile.php/37/b.png"), opened)
    }
}
