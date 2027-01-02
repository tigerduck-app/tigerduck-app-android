package org.ntust.app.tigerduck.ui.screen.files

import androidx.compose.foundation.clickable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.performClick
import androidx.compose.ui.geometry.Offset
import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.core.net.toUri
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.files.FileToOpen
import org.ntust.app.tigerduck.files.FileViewer
import org.ntust.app.tigerduck.files.ViewerKind
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The viewer swipes between the files it was opened with. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class FilePagerTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val app: Application = RuntimeEnvironment.getApplication()

    private fun uri(name: String): Uri = "content://files/$name".toUri()
    private fun viewed(name: String, kind: ViewerKind = ViewerKind.PDF) = ViewedFile(uri(name), "application/pdf", name, kind)

    private val files = listOf("a.pdf", "b.pdf", "c.pdf").map { viewed(it) }
    private val shown = mutableSetOf<String>()

    private fun show(holds: () -> Boolean = { false }) {
        composeRule.setContent {
            FilePager(files, opened = files[1]) { file, isShown ->
                if (isShown) shown += file.name
                HoldFileSwipe(holds() && file.name == "b.pdf")
                Box(Modifier.fillMaxSize()) { Text(file.name) }
            }
        }
        composeRule.onNodeWithText("b.pdf").assertIsDisplayed()
    }

    private fun swipe(left: Boolean) {
        composeRule.onNodeWithTag(FILE_PAGER_TAG).performTouchInput { if (left) swipeLeft() else swipeRight() }
        composeRule.waitForIdle()
    }

    @Test
    fun `it opens at the file tapped, and a swipe goes to the one before or after`() {
        show()
        swipe(left = true)
        composeRule.onNodeWithText("c.pdf").assertIsDisplayed()
        assertEquals(setOf("b.pdf", "c.pdf"), shown)
        swipe(left = false)
        swipe(left = false)
        composeRule.onNodeWithText("a.pdf").assertIsDisplayed()
    }

    @Test
    fun `a file zoomed in keeps the swipe to itself`() {
        var zoomed by mutableStateOf(true)
        show { zoomed }
        swipe(left = true)
        composeRule.onNodeWithText("b.pdf").assertIsDisplayed()

        zoomed = false
        composeRule.waitForIdle()
        swipe(left = true)
        composeRule.onNodeWithText("c.pdf").assertIsDisplayed()
    }

    /** The intent a file opens the viewer with, [names] beside it. */
    private fun opening(name: String, vararg names: String): Intent {
        val type = "application/octet-stream"
        FileViewer.open(app, uri(name), type, name, names.map { FileToOpen(uri(it), type, it) }) { error("not in the viewer") }
        return shadowOf(app).nextStartedActivity
    }

    @Test
    fun `it is handed the files beside it that it can show`() {
        val intent = opening("b.pdf", "a.png", "b.pdf", "page.html", "old.doc", "output", "main.c")

        val read = FilesBeside.read(intent, viewed("b.pdf"))
        assertEquals(listOf("a.png", "b.pdf", "main.c"), read.map { it.name })
        assertEquals(listOf(ViewerKind.IMAGE, ViewerKind.PDF, ViewerKind.CODE), read.map { it.kind })
        assertEquals(listOf(uri("a.png"), uri("b.pdf"), uri("main.c")), read.map { it.uri })
    }

    @Test
    fun `a file with none beside it opens alone`() {
        assertEquals(listOf(viewed("b.pdf")), FilesBeside.read(opening("b.pdf"), viewed("b.pdf")))
        assertEquals(listOf(viewed("b.pdf")), FilesBeside.read(opening("b.pdf", "b.pdf"), viewed("b.pdf")))
    }

    @Test
    fun `a neighbor that comes in and goes again leaves the zoomed file its swipe`() {
        var zoomed by mutableStateOf(false)
        show { zoomed }
        val pager = composeRule.onNodeWithTag(FILE_PAGER_TAG)
        // A little of the next file comes in, and goes again once the finger is up.
        pager.performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(-width * 0.02f, 0f), delayMillis = 50) }
        }
        composeRule.onNodeWithText("c.pdf").assertExists()
        zoomed = true
        composeRule.waitForIdle()
        pager.performTouchInput { advanceEventTime(500); up() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("c.pdf").assertDoesNotExist()

        swipe(left = true)
        composeRule.onNodeWithText("b.pdf").assertIsDisplayed()
    }

    @Test
    fun `a file swiped away from keeps its state as the app's is saved on another one`() {
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            FilePager(files, opened = files[0]) { file, _ ->
                var count by rememberSaveable { mutableIntStateOf(0) }
                Box(Modifier.fillMaxSize().clickable { count++ }) { Text("${file.name} $count") }
            }
        }
        composeRule.onNodeWithText("a.pdf 0").performClick()
        swipe(left = true)
        swipe(left = true)
        composeRule.onNodeWithText("c.pdf 0").assertIsDisplayed()

        restoration.emulateSavedInstanceStateRestore()

        swipe(left = false)
        swipe(left = false)
        composeRule.onNodeWithText("a.pdf 1").assertIsDisplayed()
    }
}
