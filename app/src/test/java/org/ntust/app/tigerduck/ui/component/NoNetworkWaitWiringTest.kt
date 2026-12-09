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

    @Test
    fun `Home's pull waits for the network`() = assertWaitsForTheNetwork("home/HomeViewModel.kt", "requestRefresh")

    @Test
    fun `the class table's pull waits for the network`() = assertWaitsForTheNetwork("classtable/ClassTableViewModel.kt", "requestRefresh")

    @Test
    fun `the score page's refresh waits for the network`() = assertWaitsForTheNetwork("score/ScoreViewModel.kt", "refresh")

    @Test
    fun `the calendar's pull waits for the network`() = assertWaitsForTheNetwork("calendar/CalendarViewModel.kt", "refresh")
}
