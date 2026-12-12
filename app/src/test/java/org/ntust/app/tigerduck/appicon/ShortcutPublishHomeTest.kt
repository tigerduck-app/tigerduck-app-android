package org.ntust.app.tigerduck.appicon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every publication of the library QR shortcut goes through [ShortcutRepublisher], off the main
 * thread and one at a time: the shortcut service pushes under a lock of its own, so a publication
 * on the main thread could wait there behind a stalled one, and two from different threads could
 * end on different launcher entries. A source check, as AllHttpsClientsPinnedTest's.
 */
class ShortcutPublishHomeTest {

    private val roots = listOf("src/main/java", "src/play/java", "src/fdroid/java", "src/debug/java")
        .map(::File).filter { it.isDirectory }

    private val sources: Map<String, String> = roots
        .flatMap { root -> root.walkTopDown().filter { it.extension == "kt" }.toList() }
        .associate { it.invariantSeparatorsPath to it.readText() }

    /** The publication itself, and its one caller. */
    private val homes = setOf(
        "org/ntust/app/tigerduck/library/LibraryQrShortcut.kt",
        "org/ntust/app/tigerduck/appicon/ShortcutRepublisher.kt",
    )

    private val publication = Regex("""LibraryQrShortcut\.publish\(|pushDynamicShortcut|setDynamicShortcuts|addDynamicShortcuts|updateShortcuts""")

    @Test
    fun `no shortcut is published but through the one background publisher`() {
        assertTrue("no sources found from ${File("").absolutePath}", sources.isNotEmpty())

        val elsewhere = sources
            .filterKeys { path -> homes.none { path.endsWith(it) } }
            .filterValues { publication.containsMatchIn(it) }
            .keys.map { it.substringAfter("/java/") }

        assertEquals(emptyList<String>(), elsewhere)
    }

    /**
     * A change of the app's language relabels the shortcut, wherever it comes from: the phone's
     * language, or the app's own, which below API 33 reaches the Activities alone
     * ([org.ntust.app.tigerduck.data.preferences.UiLanguageMonitor]).
     */
    @Test
    fun `a change of the app's language asks for the shortcut again`() {
        val app = sources.entries.single { it.key.endsWith("org/ntust/app/tigerduck/TigerDuckApp.kt") }.value
        val start = app.indexOf("private fun relocalizeSystemSurfaces(")
        assertTrue("TigerDuckApp has no relocalizeSystemSurfaces", start >= 0)
        val body = app.substring(start, app.indexOf("\n    }\n", start))

        assertTrue(body.contains("shortcutRepublisher.request()"))
    }
}
