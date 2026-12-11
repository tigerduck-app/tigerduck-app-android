package org.ntust.app.tigerduck.crash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The reports kept on the phone until the backend takes or refuses them: at most 20, as iOS's
 * `pendingCrashReports`, none older than the backend's year, and all of them dropped at a sign-out.
 */
class PendingCrashReportsTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val dir: File by lazy { File(folder.root, "crash_reports") }
    private var now = 1_796_169_600_000L
    private fun store() = PendingCrashReports(dir) { now }

    private val facts = DeviceFacts(appVersion = "4.1.1", appBuild = "32", osVersion = "14", model = "Google Pixel 8")

    private fun report(id: Int, at: Long = now) = CrashReport.of(
        id = "report-%04d".format(id),
        userId = null,
        source = CrashReport.Source.EXIT_INFO,
        facts = facts,
        exceptionType = "ANR",
        occurredAtMs = at,
        frames = listOf(CrashFrame("a.B", "c")),
    )!!

    @Test
    fun `reports wait on disk, in the order they came, until they are removed`() {
        store().add(listOf(report(1), report(2)))
        store().add(listOf(report(3)))

        assertEquals(listOf(report(1), report(2), report(3)), store().pending())
        store().remove(setOf(report(2).id))
        assertEquals(listOf(report(1), report(3)), store().pending())
    }

    @Test
    fun `at most 20 wait, the oldest going first`() {
        store().add((1..15).map(::report))
        store().add((16..25).map(::report))

        assertEquals((6..25).map { report(it).id }, store().pending().map { it.id })
    }

    @Test
    fun `a report added again is kept once`() {
        store().add(listOf(report(1)))
        store().add(listOf(report(1), report(2)))

        assertEquals(listOf(report(1), report(2)), store().pending())
    }

    @Test
    fun `a report older than the backend's year is dropped, not sent`() {
        val day = 24 * 60 * 60 * 1000L
        store().add(listOf(report(1, at = now - 366 * day), report(2, at = now - 364 * day)))

        assertEquals(listOf(report(2, at = now - 364 * day)), store().pending())
        now += 2 * day
        assertTrue(store().pending().isEmpty())
    }

    @Test
    fun `crashes the handler wrote are taken up once, after those waiting`() {
        store().add(listOf(report(1)))
        store().writeUncaught(report(2))
        store().writeUncaught(report(3))

        store().takeUpUncaught()
        store().takeUpUncaught()

        assertEquals(listOf(1, 2, 3).map { report(it).id }, store().pending().map { it.id })
        assertEquals(listOf("pending.count", "pending.json"), dir.list()!!.sorted())
    }

    @Test
    fun `clearing drops every report, waiting or written by the handler`() {
        store().add(listOf(report(1)))
        store().writeUncaught(report(2))

        store().clear()

        assertTrue(store().pending().isEmpty())
        store().takeUpUncaught()
        assertTrue(store().pending().isEmpty())
    }

    @Test
    fun `a file this build cannot read is skipped, and a write cut short is cleared`() {
        dir.mkdirs()
        File(dir, "pending.json").writeText("[{\"client_report_id\":\"x\"}, 3, \"no\"]")
        File(dir, "uncaught-broken.json").writeText("{")
        File(dir, "uncaught-cut.json.tmp").apply { writeText("{\"client") }.setLastModified(now - 10 * 60_000)
        File(dir, "pending.json.tmp").writeText("[")
        store().writeUncaught(report(1))

        store().takeUpUncaught()

        assertEquals(listOf(report(1)), store().pending())
        assertEquals(listOf("pending.count", "pending.json"), dir.list()!!.sorted())
    }

    @Test
    fun `a crash another thread is still writing is left alone, and taken up once it is written`() {
        // A crash loop: another thread's crash is being written as the launch takes up the others.
        dir.mkdirs()
        val writing = File(dir, "uncaught-${report(2).id}.json.tmp")
        writing.writeText(report(2).toJson().toString())
        writing.setLastModified(now - 5_000)
        store().writeUncaught(report(1))

        store().takeUpUncaught()

        assertTrue("the write under way is not cut", writing.exists())
        assertEquals(listOf(report(1)), store().pending())
        // Its writer renames it once synced.
        writing.renameTo(File(dir, "uncaught-${report(2).id}.json"))
        store().takeUpUncaught()
        assertEquals(listOf(report(1), report(2)), store().pending())
    }

    @Test
    fun `the list and the handler's crashes together are never more than 20 on disk`() {
        store().add((1..15).map(::report))

        repeat(10) { store().writeUncaught(report(100 + it)) }
        assertEquals("room for 5 beside the 15 waiting", 5, uncaughtOnDisk())

        // A launch's exit infos while those 5 wait for the take-up: the list keeps room for them.
        store().add((200..203).map(::report))
        assertEquals(15, store().pending().size)
        assertEquals(20, store().pending().size + uncaughtOnDisk())

        store().takeUpUncaught()
        assertEquals(20, store().pending().size)
        assertEquals(0, uncaughtOnDisk())
        assertEquals("the newest are kept", report(203).id, store().pending().last { it.id.startsWith("report-02") }.id)

        store().writeUncaught(report(300))
        assertEquals("none past 20, waiting or written", 0, uncaughtOnDisk())
    }

    @Test
    fun `a count left ahead of its list by a process death is set right at the next launch`() {
        // The list grew to 3, and the process died between counting a larger list and writing it.
        store().add((1..3).map(::report))
        File(dir, "pending.count").writeText("20")
        store().takeUpUncaught()
        store().writeUncaught(report(100))
        assertEquals("the handler is not held back by the stale count", 1, uncaughtOnDisk())

        // The same with no list written at all.
        store().clear()
        dir.mkdirs()
        File(dir, "pending.count").writeText("20")
        store().takeUpUncaught()
        store().writeUncaught(report(101))
        assertEquals(1, uncaughtOnDisk())
    }

    private fun uncaughtOnDisk() = dir.list()!!.count { it.startsWith("uncaught-") && it.endsWith(".json") }

    @Test
    fun `nothing on disk is nothing waiting`() {
        assertTrue(store().pending().isEmpty())
        store().takeUpUncaught()
        store().remove(setOf("report-0001"))
        store().clear()
        assertTrue(store().pending().isEmpty())
    }
}
