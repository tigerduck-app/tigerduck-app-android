package org.ntust.app.tigerduck.ui.screen.files

import android.app.Application
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.TextFileOptions
import org.ntust.app.tigerduck.files.CodeToken
import org.ntust.app.tigerduck.files.TextFileSizes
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
            CompositionLocalProvider(LocalTextToolbar provides toolbar) { FileViewerScreen(
                file = ViewedFile(Uri.fromFile(file), "text/plain", name, kind),
                browserPreference = "in_app",
                onBack = {},
                onShare = {},
                onOpenElsewhere = {},
                textOptions = picked,
                onTextOptions = { picked = it },
                onUnreadable = { unreadable++ },
            ) }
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

        composeRule.onNodeWithText(composeRule.activity.getString(R.string.file_viewer_font_size, "12px")).performClick()
        composeRule.onNodeWithText("12px").assertIsSelected()
        composeRule.onNodeWithText("16px").performClick()
        assertEquals(16, picked().fontSize)
        assertEquals(16f, layoutOf(line).layoutInput.style.fontSize.value, 0.01f)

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
        show("a.js", ("課".repeat(10_000)).toByteArray(), ViewerKind.CODE, TextFileOptions(wrapsLines = false, fontSize = 24))
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("課".repeat(2_000)).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, layoutOf("課".repeat(2_000)).lineCount)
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
        show("a.tsv", "$line\nend".toByteArray(), ViewerKind.TEXT, TextFileOptions(wrapsLines = wraps, fontSize = 24))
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

    private fun clipboard(): String? = composeRule.runOnIdle {
        composeRule.activity.getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()
    }

    /** What the phone's toolbar would do, kept rather than shown, as Robolectric has no floating toolbar. */
    private class Toolbar : TextToolbar {
        var copy: (() -> Unit)? = null
        var all: (() -> Unit)? = null
        override val status get() = if (copy != null) TextToolbarStatus.Shown else TextToolbarStatus.Hidden

        override fun showMenu(rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?, onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?) {
            copy = onCopyRequested
            all = onSelectAllRequested
        }

        override fun hide() {
            copy = null
            all = null
        }
    }

    private val toolbar = Toolbar()

    private fun centerOf(text: String) = composeRule.onAllNodesWithText(text).onFirst().fetchSemanticsNode().boundsInRoot

    private fun press(from: Offset, to: List<Offset> = emptyList()) {
        composeRule.onRoot().performTouchInput {
            down(from)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            move()
            to.forEach { moveTo(it, 50) }
            up()
        }
        composeRule.waitForIdle()
    }

    private fun copied(): String? {
        composeRule.runOnIdle { toolbar.copy!!() }
        return clipboard()
    }

    @Test
    fun `a selection goes on over lines, and copies every line break, tab and blank line`() {
        show("a.c", "first line\n\n\tx = 1\nlast word".toByteArray(), ViewerKind.CODE)
        waitFor("last word")

        val last = centerOf("last word")
        press(
            centerOf("first line").let { Offset(it.left + 4, it.center.y) },
            listOf(Offset(last.left + 20, last.center.y), Offset(last.left + layoutOf("last word").getHorizontalPosition(4, true), last.center.y)),
        )

        assertEquals("first line\n\n\tx = 1\nlast", copied())
        assertNull("what was copied is let go", toolbar.copy)
    }

    @Test
    fun `a long press takes a word, a tap lets it go, and select all takes what is off the screen`() {
        val text = (1..3_000).joinToString("\n") { "line number $it" }
        show("a.txt", text.toByteArray(), ViewerKind.TEXT)
        waitFor("line number 2")

        val second = centerOf("line number 2")
        press(Offset(second.left + 4, second.center.y))
        assertEquals("line", copied())

        press(Offset(second.left + 4, second.center.y))
        composeRule.runOnIdle { toolbar.all!!() }
        composeRule.runOnIdle { assertNull("all of it is selected", toolbar.all) }
        assertEquals(text, copied())

        press(Offset(second.left + 4, second.center.y))
        composeRule.onRoot().performTouchInput { click(Offset(second.left + 4, second.center.y)) }
        composeRule.runOnIdle { assertNull(toolbar.copy) }
    }

    @Test
    fun `a screen reader copies the whole file, or what it selected, from a row's actions`() {
        show("a.txt", "first\nsecond".toByteArray(), ViewerKind.TEXT)
        waitFor("second")
        fun actions() = composeRule.onNodeWithText("second").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(2, actions().size)
        composeRule.runOnIdle { actions().last().action() }
        composeRule.waitForIdle()
        assertEquals("all of it is selected, which leaves copying", 1, actions().size)
        assertNotNull(toolbar.all ?: toolbar.copy)
        composeRule.runOnIdle { actions().single().action() }
        assertEquals("first\nsecond", clipboard())
        composeRule.waitForIdle()
        assertEquals("nothing is selected again", 2, actions().size)
    }

    @Test
    fun `a line cut into rows copies as the one line it is`() {
        val line = "a".repeat(1_500) + " " + "b".repeat(1_500)
        show("a.js", "$line\nend".toByteArray(), ViewerKind.CODE, TextFileOptions(wrapsLines = false))
        waitFor(line.take(2_000))
        press(centerOf(line.take(2_000)).let { Offset(it.left + 4, it.top + 4) })
        composeRule.runOnIdle { toolbar.all!!() }
        assertEquals("$line\nend", copied())

        // The second row's own word, which begins in the first.
        press(centerOf(line.drop(2_000)).let { Offset(it.left + 4, it.top + 4) })
        assertEquals(line.drop(2_000), copied())
    }

    @Test
    fun `a symbol is taken whole, and a drag past the end takes the last line break`() {
        show("a.txt", "𝄞\nlast\n".toByteArray(), ViewerKind.TEXT)
        waitFor("last")
        press(centerOf("𝄞").let { Offset(it.left + 2, it.center.y) })
        assertEquals("𝄞", copied())

        val last = centerOf("last")
        press(Offset(last.left + 4, last.center.y), listOf(Offset(last.left + 20, last.bottom + 60)))
        assertEquals("last\n", copied())
    }

    @Test
    fun `a blank line's start handle drags its start`() {
        show("a.txt", "first\n\nlast".toByteArray(), ViewerKind.TEXT)
        waitFor("last")
        val first = centerOf("first")
        val last = centerOf("last")
        val blank = (first.bottom + last.top) / 2
        press(Offset(first.left + 4, blank))
        composeRule.onRoot().performTouchInput {
            down(Offset(first.left - 10, last.top + 8))
            moveBy(Offset(1f, -1f))
            moveTo(Offset(first.left + layoutOf("first").getHorizontalPosition(2, true) - 10, first.bottom + 7))
            up()
        }
        composeRule.waitForIdle()
        assertEquals("rst\n\n", copied())
    }

    @Test
    fun `a handle drags its own end`() {
        show("a.txt", "one two three\nfour five".toByteArray(), ViewerKind.TEXT)
        waitFor("four five")
        val first = centerOf("one two three")
        val layout = layoutOf("one two three")
        press(Offset(first.left + layout.getHorizontalPosition(5, true), first.center.y))

        val second = centerOf("four five")
        composeRule.onRoot().performTouchInput {
            // The end of "two", by its handle under the line.
            down(Offset(first.left + layout.getHorizontalPosition(7, true) + 4, first.top + layout.getLineBottom(0) + 4))
            moveBy(Offset(1f, 1f))
            moveTo(Offset(second.left + layoutOf("four five").getHorizontalPosition(4, true) + 5, second.top + layoutOf("four five").getLineBottom(0) + 5))
            up()
        }
        composeRule.waitForIdle()
        assertEquals("two three\nfour", copied())
    }

    @Test
    fun `a size past the list's is the phone's own, and stays in it`() {
        assertEquals(12, TextFileSizes.nearest(12f))
        assertEquals(16, TextFileSizes.nearest(15.6f))
        assertEquals(27, TextFileSizes.nearest(27.4f))
        assertEquals(TextFileSizes.LISTED + 27, TextFileSizes.choices(start = 27, shown = 12))
    }
}
