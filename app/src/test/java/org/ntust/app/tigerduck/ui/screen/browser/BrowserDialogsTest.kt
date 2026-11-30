package org.ntust.app.tigerduck.ui.screen.browser

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.browser.BrowserDownloads
import org.ntust.app.tigerduck.browser.DownloadPlan

/** A page's dialogs, one at a time and each answered once, as iOS's `BrowserDialogsTests`; and the downloads it starts. */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowserDialogsTest {

    private var clock = 0L

    /** What [BrowserDialogs] put up, in order; null where it took the last one down. */
    private val shown = mutableListOf<PageDialog?>()
    private val dialogs = BrowserDialogs(show = { shown += it }, now = { clock })

    /** Each dialog's answers, by name: true with the prompt's text for OK, false for Cancel. */
    private val answers = linkedMapOf<String, MutableList<Pair<Boolean, String?>>>()

    private fun dialog(name: String, kind: PageDialog.Kind = PageDialog.Kind.ALERT, defaultValue: String? = null) =
        PageDialog(kind, "dialog-test.ntust.edu.tw", name, defaultValue) { confirmed, value ->
            answers.getOrPut(name) { mutableListOf() } += confirmed to value
        }

    private val limit = BrowserDialogs.IN_A_ROW

    @Test
    fun `dialogs show one at a time in the order the page asked, and each is answered once`() {
        val first = dialog("Submit the form?", PageDialog.Kind.CONFIRM)
        val second = dialog("Which week?", PageDialog.Kind.PROMPT, defaultValue = "Week 1")
        dialogs.ask(first)
        dialogs.ask(second)
        assertEquals(listOf(first), shown)
        assertSame(first, dialogs.shown)

        dialogs.answer(second, confirmed = true, value = "Week 2")
        assertEquals(emptyMap<String, Any>(), answers)
        dialogs.answer(first, confirmed = true, value = null)
        dialogs.answer(first, confirmed = false, value = null)
        assertEquals(mapOf("Submit the form?" to listOf(true to null)), answers)
        assertEquals(listOf(first, second), shown)

        dialogs.answer(second, confirmed = true, value = "Week 2")
        dialogs.cancelAll()
        assertEquals(mapOf("Submit the form?" to listOf(true to null), "Which week?" to listOf(true to "Week 2")), answers)
        assertNull(dialogs.shown)
        assertEquals(listOf(first, second, null), shown)
    }

    @Test
    fun `once a page asked a few dialogs each right after the last was answered, the rest are cancelled unseen until its next page`() {
        val asked = (0..limit).map { dialog("Notice $it") }
        asked.forEach {
            dialogs.ask(it)
            dialogs.answer(it, confirmed = true, value = null)
        }
        assertEquals(asked.take(limit), shown.filterNotNull())
        assertEquals(asked.take(limit).map { it.message to listOf(true to null) } + ("Notice $limit" to listOf(false to null)), answers.toList())

        // Still muted, a while later too.
        clock += BrowserDialogs.IN_A_ROW_GAP_MS * 5
        val later = dialog("Later")
        dialogs.ask(later)
        assertEquals(listOf(false to null), answers["Later"])

        dialogs.pageChanged()
        val next = dialog("Submit the form?", PageDialog.Kind.CONFIRM)
        dialogs.ask(next)
        assertSame(next, shown.last())
    }

    @Test
    fun `dialogs asked while another waits count as asked one right after another`() {
        val together = (0..limit).map { dialog("Frame $it") }
        together.forEach(dialogs::ask)
        assertEquals(mapOf("Frame $limit" to listOf(false to null)), answers)
        together.forEach { dialogs.answer(it, confirmed = true, value = null) }
        assertEquals(together.take(limit), shown.filterNotNull())
        assertEquals(limit + 1, answers.size)
        assertNull(shown.last())
    }

    @Test
    fun `a dialog asked a while after the last answer starts the count again`() {
        val asked = (0 until limit * 2).map { dialog("Step $it", PageDialog.Kind.CONFIRM) }
        asked.forEachIndexed { index, it ->
            if (index == limit) clock += BrowserDialogs.IN_A_ROW_GAP_MS
            dialogs.ask(it)
            dialogs.answer(it, confirmed = true, value = null)
        }
        assertEquals(asked, shown.filterNotNull())
        assertEquals(List(limit * 2) { listOf(true to null) }, answers.values.toList())
    }

    @Test
    fun `a dialog asked just inside the gap is still in a row`() {
        val asked = (0..limit).map { dialog("Notice $it") }
        asked.forEach {
            dialogs.ask(it)
            clock += BrowserDialogs.IN_A_ROW_GAP_MS - 1
            dialogs.answer(it, confirmed = true, value = null)
            clock += BrowserDialogs.IN_A_ROW_GAP_MS - 1
        }
        assertEquals(listOf(false to null), answers["Notice $limit"])
    }

    @Test
    fun `every dialog still waiting is answered as cancelled as the screen goes, and only once`() {
        val asked = (0 until 3).map { dialog("Notice $it") }
        asked.forEach(dialogs::ask)
        dialogs.answer(asked[0], confirmed = true, value = null)

        dialogs.cancelAll()
        dialogs.answer(asked[1], confirmed = true, value = null)
        dialogs.cancelAll()
        assertEquals(
            mapOf("Notice 0" to listOf(true to null), "Notice 1" to listOf(false to null), "Notice 2" to listOf(false to null)),
            answers,
        )
        assertNull(dialogs.shown)
        assertNull(shown.last())
    }

    @Test
    fun `a dialog the screen cannot put up is answered as cancelled, and so is each one after it`() {
        var canShow = true
        lateinit var screen: BrowserDialogs
        screen = BrowserDialogs(show = { if (it != null && !canShow) screen.answer(it, confirmed = false, value = null) }, now = { clock })
        val asked = (0 until 3).map { dialog("Notice $it") }
        asked.forEach(screen::ask)
        canShow = false
        screen.answer(asked[0], confirmed = true, value = null)
        assertEquals(
            listOf("Notice 0" to listOf(true to null), "Notice 1" to listOf(false to null), "Notice 2" to listOf(false to null)),
            answers.toList(),
        )
        assertNull(screen.shown)
    }

    @Test
    fun `the title names the frame that asked, or the page's host for a frame with none`() {
        val page = "https://moodle2.ntust.edu.tw/course/view.php?id=1"
        assertEquals("embedded.ntust.edu.tw", BrowserDialogs.host(frame = "https://embedded.ntust.edu.tw/form", page = page))
        listOf(null, "", "about:srcdoc", "about:blank", "data:text/html,hi").forEach {
            assertEquals(it, "moodle2.ntust.edu.tw", BrowserDialogs.host(frame = it, page = page))
        }
        assertNull(BrowserDialogs.host(frame = "about:srcdoc", page = "about:blank"))
        assertNull(BrowserDialogs.host(frame = null, page = null))
    }

    // ── A download a page starts ──────────────────────────────────────────

    private val file = DownloadPlan.Save("https://files.example.com/f/1", "invoice.pdf.apk", "application/vnd.android.package-archive")

    /** The browser's downloads, each file's fetch recorded in [fetched] and never ending. */
    private fun TestScope.downloads(fetched: MutableList<DownloadPlan.Save>) = BrowserDownloads(backgroundScope) { plan, _ ->
        fetched += plan
        awaitCancellation()
    }

    @Test
    fun `a download a page starts where the browser asks is saved only once the student says Save`() = runTest {
        val fetched = mutableListOf<DownloadPlan.Save>()
        val downloads = downloads(fetched)

        dialogs.offerDownload(file, asks = true) { downloads.start(it) }
        runCurrent()

        assertEquals("nothing fetched or listed while it waits", emptyList<DownloadPlan.Save>(), fetched)
        assertTrue(downloads.items.value.isEmpty())
        val ask = shown.single()!!
        assertEquals(PageDialog.Kind.DOWNLOAD, ask.kind)
        assertEquals("files.example.com", ask.host)
        assertEquals("invoice.pdf.apk", ask.message)

        dialogs.answer(ask, confirmed = true, value = null)
        runCurrent()

        assertEquals(listOf(file), fetched)
        assertEquals(listOf("invoice.pdf.apk"), downloads.items.value.map { it.fileName })
        assertNull(shown.last())
    }

    @Test
    fun `a download the student cancels, or leaves unanswered as the screen goes, is not saved`() = runTest {
        val fetched = mutableListOf<DownloadPlan.Save>()
        val downloads = downloads(fetched)

        dialogs.offerDownload(file, asks = true) { downloads.start(it) }
        dialogs.answer(shown.single()!!, confirmed = false, value = null)
        clock += BrowserDialogs.IN_A_ROW_GAP_MS
        dialogs.offerDownload(file.copy(fileName = "notes.pdf"), asks = true) { downloads.start(it) }
        dialogs.cancelAll()
        runCurrent()

        assertEquals(listOf("invoice.pdf.apk", "notes.pdf"), shown.filterNotNull().map { it.message })
        assertEquals(emptyList<DownloadPlan.Save>(), fetched)
        assertTrue(downloads.items.value.isEmpty())
        assertNull(shown.last())
    }

    @Test
    fun `where the browser does not ask, a download starts at once`() = runTest {
        val fetched = mutableListOf<DownloadPlan.Save>()
        val downloads = downloads(fetched)

        dialogs.offerDownload(file, asks = false) { downloads.start(it) }
        runCurrent()

        assertEquals(listOf(file), fetched)
        assertTrue(shown.isEmpty())
    }

    @Test
    fun `while a download waits on the student, another the page starts is dropped, neither queued nor put in its place`() = runTest {
        val fetched = mutableListOf<DownloadPlan.Save>()
        val downloads = downloads(fetched)
        val notes = file.copy(fileName = "notes.pdf")

        dialogs.offerDownload(notes, asks = true) { downloads.start(it) }
        dialogs.offerDownload(file, asks = true) { downloads.start(it) }
        assertEquals("the file asked about stays the one on screen", listOf("notes.pdf"), shown.map { it?.message })

        dialogs.answer(shown.single()!!, confirmed = true, value = null)
        runCurrent()

        assertEquals(listOf(notes), fetched)
        assertEquals(listOf("notes.pdf", null), shown.map { it?.message })
    }

    @Test
    fun `a page that starts a download again each time one is cancelled is muted, as for its dialogs, till its next page`() = runTest {
        val fetched = mutableListOf<DownloadPlan.Save>()
        val downloads = downloads(fetched)

        repeat(limit + 2) {
            dialogs.offerDownload(file, asks = true) { downloads.start(it) }
            dialogs.shown?.let { dialogs.answer(it, confirmed = false, value = null) }
        }
        assertEquals(limit, shown.filterNotNull().size)

        dialogs.pageChanged()
        dialogs.offerDownload(file, asks = true) { downloads.start(it) }
        dialogs.answer(dialogs.shown!!, confirmed = true, value = null)
        runCurrent()

        assertEquals(limit + 1, shown.filterNotNull().size)
        assertEquals(listOf(file), fetched)
    }
}
