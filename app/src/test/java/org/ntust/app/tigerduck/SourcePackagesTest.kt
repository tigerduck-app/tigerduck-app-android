package org.ntust.app.tigerduck

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every Kotlin and Java source declares the package its folder names. Kotlin compiles a file with no
 * package line, or the wrong one, all the same, and code elsewhere still reaches what it declares,
 * so nothing else notices one dropped in an edit.
 */
class SourcePackagesTest {

    @Test
    fun `every source declares the package of its folder`() {
        val sources = ROOTS.map(::File).filter(File::isDirectory).flatMap { root ->
            root.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.map { root to it }.toList()
        }
        assertTrue("found the sources", sources.size > 100)
        val wrong = sources.mapNotNull { (root, file) ->
            val expected = file.parentFile!!.relativeTo(root).path.replace(File.separatorChar, '.')
            val declared = file.useLines { lines -> lines.firstNotNullOfOrNull { PACKAGE.find(it)?.groupValues?.get(1) } }
            "${file.relativeTo(File("."))}: ${declared ?: "no package"}, not $expected".takeIf { declared != expected }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    private companion object {
        /** The app's own source sets, the shared module's and the watch's, from the app module's folder. */
        val ROOTS = listOf(
            "src/main/java", "src/play/java", "src/fdroid/java", "src/debug/java",
            "src/test/java", "src/testPlay/java", "src/testFdroid/java", "src/testDebug/java", "src/androidTest/java",
            "../shared/src/main/java", "../shared/src/test/java", "../shared/src/testFixtures/java",
            "../wear/src/main/java", "../wear/src/test/java",
        )
        val PACKAGE = Regex("""^package\s+([\w.]+)""")
    }
}
