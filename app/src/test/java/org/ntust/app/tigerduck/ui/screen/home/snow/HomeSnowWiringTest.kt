package org.ntust.app.tigerduck.ui.screen.home.snow

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Home hands its shell whether it snows, read as its greeting is, at each of Home's minute ticks.
 * HomeScreen takes a view model of some twenty collaborators, so it is read from the source, as
 * HomeRefreshWiringTest does; HomeSnowLayersTest renders the shell itself.
 */
class HomeSnowWiringTest {

    private fun source(rel: String): String {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            File(dir, rel).let { if (it.isFile) return it.readText() }
            File(dir, "app/$rel").let { if (it.isFile) return it.readText() }
            dir = dir.parentFile
        }
        throw AssertionError("Could not locate $rel from ${File("").absolutePath}")
    }

    @Test
    fun `HomeScreen hands its shell the snow, on the greeting's clock`() {
        val text = source("src/main/java/org/ntust/app/tigerduck/ui/screen/home/HomeScreen.kt")
        val shell = text.substring(text.indexOf("HomeShell("))

        assertTrue("HomeShell no longer hears whether it snows", shell.contains("snowing = homeSnowing(termClockVersion, hiltViewModel()),"))
    }
}
