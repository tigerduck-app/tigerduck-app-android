package org.ntust.app.tigerduck.ui.screen.files

import android.app.Application
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.TextFileOptions
import org.ntust.app.tigerduck.files.CodeToken
import org.ntust.app.tigerduck.files.TextRows
import org.ntust.app.tigerduck.files.ViewerKind
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
// Real text layout, which the wrapping is about.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextViewerTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val temp = TemporaryFolder()

    private var options = TextFileOptions()
    private var unreadable = 0

    private fun picked(): TextFileOptions = composeRule.runOnIdle { options }

    private fun string(id: Int) = composeRule.activity.getString(id)

    private fun show(name: String, bytes: ByteArray, kind: ViewerKind, start: TextFileOptions = TextFileOptions()) {
        val file = File(temp.root, name).apply { writeBytes(bytes) }
        composeRule.setContent {
            var picked by remember { mutableStateOf(start) }
            options = picked
            FileViewerScreen(
                file = ViewedFile(Uri.fromFile(file), "text/plain", name, kind),
                browserPreference = "in_app",
                onBack = {},
                onShare = {},
                onOpenElsewhere = {},
                textOptions = picked,
                onTextOptions = { picked = it },
                onUnreadable = { unreadable++ },
            )
        }
    }

    private fun waitFor(text: String) = composeRule.waitUntil(5_000) {
        composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun layoutOf(text: String): TextLayoutResult {
        val found = mutableListOf<TextLayoutResult>()
        composeRule.runOnIdle {}
        val _ = composeRule.onAllNodesWithText(text).onFirst().fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)!!.action!!(found)
        return found.single()
    }

    @Test
    fun `source code shows in color, a script in it as the text it is`() {
        show("a.xml", "<script>alert(1)</script>\n<b>".toByteArray(), ViewerKind.CODE)
        waitFor("<script>alert(1)</script>")

        val text = layoutOf("<script>alert(1)</script>").layoutInput
        assertEquals(CodeColors.Dark.of(CodeToken.KEYWORD), text.text.spanStyles.first().item.color)
        assertEquals(CodeColors.Dark.text, text.style.color)
    }

    @Test
    fun `the menu's switches and size change how the text is drawn`() {
        val line = "int x = 1; " + "a ".repeat(300)
        show("a.c", line.toByteArray(), ViewerKind.CODE)
        waitFor(line)
        assertTrue("a long line wraps", layoutOf(line).lineCount > 1)

        composeRule.onNodeWithContentDescription(string(R.string.action_more_actions)).performClick()
        composeRule.onNodeWithText(string(R.string.file_viewer_wrap_lines)).performClick()
        assertFalse(picked().wrapsLines)
        assertEquals(1, layoutOf(line).lineCount)

        composeRule.onNodeWithText(string(R.string.file_viewer_dark_theme)).performClick()
        assertEquals(CodeColors.Light.text, layoutOf(line).layoutInput.style.color)

        val before = layoutOf(line).layoutInput.style.fontSize.value
        composeRule.onNodeWithContentDescription(string(R.string.text_size_larger)).performClick()
        assertEquals(110, picked().textZoom)
        assertEquals(before * 1.1f, layoutOf(line).layoutInput.style.fontSize.value, 0.01f)

        composeRule.onNodeWithText(string(R.string.file_viewer_line_numbers)).performClick()
        assertFalse(picked().showsLineNumbers)
        // Every one of them left the menu open.
        composeRule.onNodeWithText(string(R.string.file_viewer_line_numbers)).assertIsDisplayed()
    }

    @Test
    fun `line numbers make room beside the text, unread by a screen reader`() {
        show("a.txt", "first\nsecond".toByteArray(), ViewerKind.TEXT)
        waitFor("first")
        val numbered = composeRule.onNodeWithText("first").fetchSemanticsNode().boundsInRoot.left

        assertTrue(composeRule.onAllNodesWithText("1").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithContentDescription(string(R.string.action_more_actions)).performClick()
        composeRule.onNodeWithText(string(R.string.file_viewer_line_numbers)).performClick()
        composeRule.runOnIdle {}
        assertTrue(composeRule.onNodeWithText("first").fetchSemanticsNode().boundsInRoot.left < numbered)
    }

    @Test
    fun `a line of ten thousand characters is drawn without wrapping, at the largest size`() {
        show("a.js", ("課".repeat(10_000)).toByteArray(), ViewerKind.CODE, TextFileOptions(wrapsLines = false, textZoom = 200))
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("課".repeat(2_000)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `no row is cut off with wrapping off, whatever it is made of`() {
        val lines = listOf("a".repeat(170), "期".repeat(100), "—".repeat(150), "…".repeat(150), "─".repeat(150), "\tx".repeat(40), "🦆".repeat(60))
        show("a.c", lines.joinToString("\n").toByteArray(), ViewerKind.CODE, TextFileOptions(wrapsLines = false))
        waitFor(lines[0])
        for (line in lines) {
            val layout = layoutOf(line)
            assertEquals(1, layout.lineCount)
            assertTrue("${line.take(2)}: ${layout.multiParagraph.maxIntrinsicWidth} in ${layout.size.width}", layout.multiParagraph.maxIntrinsicWidth <= layout.size.width)
        }
    }

    @Test
    fun `a tab reaches the next stop of four letters, and stays a tab in the text`() {
        show("a.c", "\t\tx\nabcdefghx\nab\t\tx".toByteArray(), ViewerKind.CODE)
        waitFor("abcdefghx")

        val letters = layoutOf("abcdefghx").getHorizontalPosition(8, true)
        assertEquals(letters, layoutOf("\t\tx").getHorizontalPosition(2, true), 2f)
        assertEquals(letters, layoutOf("ab\t\tx").getHorizontalPosition(4, true), 2f)
    }

    /** The heaviest rows there are, at the largest sizes, on a dense screen. */
    private fun showHeaviest(line: String, wraps: Boolean, row: String = line) {
        RuntimeEnvironment.setFontScale(2f)
        show("a.tsv", "$line\nend".toByteArray(), ViewerKind.TEXT, TextFileOptions(wrapsLines = wraps, textZoom = 200))
        waitFor(row)
        assertTrue("on a screen of density 4", composeRule.density.density == 4f)
        val layout = layoutOf(row)
        if (wraps) assertTrue("a long row breaks", layout.lineCount > 1)
        for (i in 0 until layout.lineCount) assertTrue("line $i: ${layout.getLineRight(i)} in ${layout.size.width}", layout.getLineRight(i) <= layout.size.width + 1f)
    }

    @Test
    @Config(qualifiers = "xxxhdpi")
    fun `two thousand tabs in a row are drawn with wrapping on`() =
        showHeaviest("\t".repeat(2_000), wraps = true, row = "\t".repeat(TextRows.MAX_TABS))

    @Test
    @Config(qualifiers = "xxxhdpi")
    fun `two thousand tabs in a row are drawn with wrapping off`() =
        showHeaviest("\t".repeat(2_000), wraps = false, row = "\t".repeat(TextRows.MAX_TABS))

    @Test
    @Config(qualifiers = "xxxhdpi")
    fun `two thousand chinese characters are drawn with wrapping on`() = showHeaviest("期".repeat(2_000), wraps = true)

    @Test
    @Config(qualifiers = "xxxhdpi")
    fun `two thousand chinese characters are drawn with wrapping off, broken where the page can go no wider`() =
        showHeaviest("期".repeat(2_000), wraps = false)

    @Test
    fun `columns after chinese line up with columns after letters`() {
        show("a.tsv", "期中考試\tx\nabcdef\tx".toByteArray(), ViewerKind.TEXT)
        waitFor("abcdef\tx")

        // Four characters are six letters and two thirds, so both rows go on at the second stop.
        assertEquals(layoutOf("abcdef\tx").getHorizontalPosition(7, true), layoutOf("期中考試\tx").getHorizontalPosition(5, true), 2f)
    }

    @Test
    fun `a binary file guessed to be text goes to another app, once`() {
        show("output", byteArrayOf(0x7F, 0x45, 0x4C, 0x46, 0, 0), ViewerKind.TEXT_IF_READABLE)
        composeRule.waitUntil(5_000) { unreadable > 0 }

        composeRule.runOnIdle {}
        assertEquals(1, unreadable)
        assertTrue(composeRule.onAllNodesWithText(string(R.string.file_viewer_cannot_show)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `a file past a megabyte says only its start is shown`() {
        show("a.txt", ByteArray(1_000_001) { if (it % 80 == 79) '\n'.code.toByte() else 'a'.code.toByte() }, ViewerKind.TEXT)
        val size = android.text.format.Formatter.formatShortFileSize(composeRule.activity, 1_000_000)
        waitFor(composeRule.activity.getString(R.string.file_viewer_text_truncated, size))
    }
}
