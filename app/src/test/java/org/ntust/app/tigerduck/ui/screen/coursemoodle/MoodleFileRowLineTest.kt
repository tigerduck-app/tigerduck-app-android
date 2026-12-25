package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.app.Application
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.moodle.MoodleDownloadState
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * A Moodle file row's text and its long-press menu. Its second line ends with the file's type, and TalkBack hears the type before
 * the download's progress, as VoiceOver does (tigerduck-app#1005).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MoodleFileRowLineTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var deleted = 0

    private val slides = MoodleFile(
        name = "Week 3 slides.pdf",
        size = 646_000,
        url = "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/31/mod_resource/content/1/slides.pdf",
        mimeType = "application/pdf",
        modified = null,
        path = "/",
    )

    private fun show(file: MoodleFile, state: MoodleDownloadState = MoodleDownloadState.NotDownloaded) {
        composeRule.setContent {
            MoodleFileRow(title = file.name, file = file, state = state, onTap = {}, onShare = {}, onOpenInMoodle = {}, onDelete = { deleted++ })
        }
    }

    private val size get() = Formatter.formatShortFileSize(composeRule.activity, 646_000)

    @Test
    fun `a file row's line ends with its type`() {
        show(slides)

        composeRule.onNodeWithText("$size · PDF", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `TalkBack hears the type before the download's progress`() {
        show(slides, MoodleDownloadState.Downloading(0.5f))

        assertEquals(
            "$size · PDF, 50%",
            composeRule.onNodeWithContentDescription("Week 3 slides.pdf").fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.StateDescription),
        )
    }

    @Test
    fun `a file with no type to show ends its line with its size`() {
        show(slides.copy(name = "Makefile", mimeType = null))

        composeRule.onNodeWithText(size, useUnmergedTree = true).assertExists()
    }

    private val deleteLabel get() = composeRule.activity.getString(R.string.moodle_downloaded_file_delete)

    private fun row() = composeRule.onNodeWithContentDescription("Week 3 slides.pdf")

    private fun actions() = row().fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }

    @Test
    fun `a downloaded file's menu ends with deleting the copy, and TalkBack has it too`() {
        show(slides, MoodleDownloadState.Downloaded(File("slides.pdf")))
        assertEquals(deleteLabel, actions().last())

        row().performTouchInput { longClick() }
        composeRule.onNodeWithText(deleteLabel).performClick()

        assertEquals(1, deleted)
        composeRule.onNodeWithText(deleteLabel).assertDoesNotExist()
    }

    @Test
    fun `a file with no copy has nothing to delete`() {
        show(slides, MoodleDownloadState.NotDownloaded)
        assertFalse(deleteLabel in actions())

        row().performTouchInput { longClick() }

        composeRule.onNodeWithText(composeRule.activity.getString(R.string.action_open_in_moodle)).assertExists()
        composeRule.onNodeWithText(deleteLabel).assertDoesNotExist()
    }

    @Test
    fun `a downloaded file's name takes the room its missing mark leaves`() {
        var state by mutableStateOf<MoodleDownloadState>(MoodleDownloadState.NotDownloaded)
        val long = "Week 3 slides ".repeat(20)
        composeRule.setContent {
            MoodleFileRow(title = long, file = slides, state = state, onTap = {}, onShare = {}, onOpenInMoodle = {}, onDelete = {})
        }
        fun width() = composeRule.onNodeWithText(long, useUnmergedTree = true).fetchSemanticsNode().size.width
        val marked = width()

        state = MoodleDownloadState.Downloaded(File("slides.pdf"))
        composeRule.waitForIdle()

        assertTrue("${width()} is no wider than $marked", width() > marked)
    }
}
