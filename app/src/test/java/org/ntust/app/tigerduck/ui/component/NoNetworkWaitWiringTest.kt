package org.ntust.app.tigerduck.ui.component

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every refresh that says "no network" before it asks anything looks again after the retries'
 * waits first ([NetworkWait], #882), read from each view model's source: they take too many
 * collaborators to build in a JVM test, as ClassTableWiringTest says. A network back a moment
 * later is then no error.
 */
class NoNetworkWaitWiringTest {

    private fun source(path: String): List<String> {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            File(dir, path).let { if (it.isFile) return it.readLines() }
            File(dir, "app/$path").let { if (it.isFile) return it.readLines() }
            dir = dir.parentFile
        }
        throw AssertionError("Could not locate $path from ${File("").absolutePath}")
    }

    /** Member function [name] of [path], up to the next member or doc comment. */
    private fun body(path: String, name: String): String {
        val lines = source(path)
        val start = lines.indexOfFirst {
            Regex("""^ {4}(?:(?:private|internal|override|suspend) )*fun $name\(""").containsMatchIn(it)
        }
        if (start < 0) throw AssertionError("$path has no fun $name")
        val next = Regex("""^ {4}(?:(?:private|internal|override|suspend) )*(?:fun|val|var) |^ {4}/\*\*|^}""")
        val end = (start + 1 until lines.size).firstOrNull { next.containsMatchIn(lines[it]) } ?: lines.size
        return lines.subList(start, end).joinToString("\n")
    }

    private fun assertWaitsForTheNetwork(file: String, function: String) {
        val body = body("src/main/java/org/ntust/app/tigerduck/ui/screen/$file", function)
        assertTrue("$file's $function no longer says no network", "_noNetworkEvent.tryEmit(Unit)" in body)
        assertTrue("$file's $function says no network without the waits", ".online(" in body)
        assertFalse("$file's $function says no network at the first look", Regex("""if \(!\w+(\.isAvailable)?\(\)\)""").containsMatchIn(body))
    }

    /**
     * A sign-out during the waits ends the page's fetch flight but not the wait, so what comes
     * after the wait asks again whether anyone is signed in before it fetches anything.
     */
    private fun assertSignedInAfterTheWait(file: String, function: String, fetch: String) {
        val body = body("src/main/java/org/ntust/app/tigerduck/ui/screen/$file", function)
        val waited = body.indexOf(".online(")
        val checked = body.indexOf("authService.authState.value", waited)
        val fetched = body.indexOf(fetch, waited)
        assertTrue("$file's $function no longer fetches with $fetch", fetched > waited)
        assertTrue("$file's $function fetches after the wait without asking who is signed in", checked in waited until fetched)
    }

    @Test
    fun `a sign-out during the wait fetches nothing`() {
        assertSignedInAfterTheWait("home/HomeViewModel.kt", "requestRefresh", "refetchRemote()")
        assertSignedInAfterTheWait("classtable/ClassTableViewModel.kt", "requestRefresh", "refetch()")
        assertSignedInAfterTheWait("calendar/CalendarViewModel.kt", "refresh", "refetch()")
    }

    /** A language change's rerun during a pull's wait starts no second wait beside it. */
    @Test
    fun `Home and the class table wait for the network once at a time`() {
        for (file in listOf("home/HomeViewModel.kt", "classtable/ClassTableViewModel.kt")) {
            val body = body("src/main/java/org/ntust/app/tigerduck/ui/screen/$file", "requestRefresh")
            assertTrue("$file makes a wait of its own for each refresh", "networkWait.online(" in body && "NetworkWait(" !in body)
        }
    }

    /** Its loading flag is the initial load's too, which can clear it: the sources spin regardless. */
    @Test
    fun `the class table's sources spin while it waits for the network`() {
        val body = body("src/main/java/org/ntust/app/tigerduck/ui/screen/classtable/ClassTableViewModel.kt", "requestRefresh")
        assertTrue("networkWait.online(ServerKind.classTableSources)" in body)
    }

    @Test
    fun `Home's pull waits for the network`() = assertWaitsForTheNetwork("home/HomeViewModel.kt", "requestRefresh")

    @Test
    fun `the class table's pull waits for the network`() = assertWaitsForTheNetwork("classtable/ClassTableViewModel.kt", "requestRefresh")

    @Test
    fun `the score page's refresh waits for the network`() = assertWaitsForTheNetwork("score/ScoreViewModel.kt", "refresh")

    @Test
    fun `the calendar's pull waits for the network`() = assertWaitsForTheNetwork("calendar/CalendarViewModel.kt", "refresh")

    /** A pull made offline asks Moodle about the confirmed submissions too once it is made again, by a retry or a return. */
    @Test
    fun `what makes up for an offline pull is made as a pull`() {
        fun screen(file: String) = "src/main/java/org/ntust/app/tigerduck/ui/screen/$file"
        val recheck = "offlineRetry.fetch(moodleService::recheckingSubmissions)"
        assertTrue(recheck in body(screen("home/HomeViewModel.kt"), "refetchRemote"))
        assertTrue("refetchRemote()" in body(screen("home/HomeViewModel.kt"), "fetchOnReturn"))
        assertTrue("offlineRetry.pull()" in body(screen("home/HomeViewModel.kt"), "requestRefresh"))
        assertTrue(recheck in body(screen("calendar/CalendarViewModel.kt"), "refetch"))
        assertTrue("refetch()" in body(screen("calendar/CalendarViewModel.kt"), "fetchOnReturn"))
        assertTrue("offlineRetry.pull()" in body(screen("calendar/CalendarViewModel.kt"), "refresh"))
        assertTrue(recheck in body(screen("classtable/ClassTableViewModel.kt"), "refetch"))
        assertTrue("offlineRetry.pull()" in body(screen("classtable/ClassTableViewModel.kt"), "requestRefresh"))
        val classTable = source(screen("classtable/ClassTableViewModel.kt"))
        val retry = classTable.indexOfFirst { "val offlineRetry = OfflineRetry(" in it }
        assertTrue("refetch()" in classTable[retry + 1])
    }

    /**
     * What found no network is made again once there is one (OfflineRetry, tigerduck-app#1249): each
     * page's waits go by it, and so does its launch, which says nothing and used to stay as it was.
     */
    @Test
    fun `a page's refresh that found no network is due again`() {
        fun screen(file: String) = "src/main/java/org/ntust/app/tigerduck/ui/screen/$file"
        for (file in listOf("home/HomeViewModel.kt", "classtable/ClassTableViewModel.kt", "calendar/CalendarViewModel.kt", "score/ScoreViewModel.kt")) {
            assertTrue(file, source(screen(file)).any { "NetworkWait(isOnline = offlineRetry::online)" in it })
        }
        assertTrue("offlineRetry.watch {" in body(screen("home/HomeViewModel.kt"), "fetchRemote"))
        assertTrue("offlineRetry.watch {" in body(screen("calendar/CalendarViewModel.kt"), "loadNow"))
        assertTrue("!offlineRetry.online()" in body(screen("classtable/ClassTableViewModel.kt"), "fetchData"))
    }
}
