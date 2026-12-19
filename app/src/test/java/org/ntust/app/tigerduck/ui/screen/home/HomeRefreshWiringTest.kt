package org.ntust.app.tigerduck.ui.screen.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Home's pull and its status dot follow [HomeViewModel.isRefreshing], which holds through a
 * refresh's wait for the network, rather than [HomeViewModel.isLoading], which starts only with the
 * fetch: else a second pull during the wait fills its ring again and shows no refreshing line.
 * HomeViewModelTest pins the state; this pins that the page hands it on. HomeScreen takes a view
 * model of some twenty collaborators, so it is read from the source, as ReviewPromptWiringTest does.
 */
class HomeRefreshWiringTest {

    private val homeScreen = "src/main/java/org/ntust/app/tigerduck/ui/screen/home/HomeScreen.kt"

    private fun source(rel: String): String {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            File(dir, rel).let { if (it.isFile) return it.readText() }
            File(dir, "app/$rel").let { if (it.isFile) return it.readText() }
            dir = dir.parentFile
        }
        throw AssertionError("Could not locate $rel from ${File("").absolutePath}")
    }

    /** The arguments of the first call of [name] in [text], up to its closing parenthesis. */
    private fun arguments(text: String, name: String): String {
        val start = text.indexOf("$name(").takeIf { it >= 0 } ?: throw AssertionError("HomeScreen calls no $name")
        var depth = 0
        for (i in start + name.length until text.length) {
            when (text[i]) {
                '(' -> depth++
                ')' -> if (--depth == 0) return text.substring(start, i)
            }
        }
        throw AssertionError("$name's call does not close")
    }

    @Test
    fun `the pull and the dot follow the refresh, its wait for the network included`() {
        val text = source(homeScreen)
        assertTrue(
            "HomeScreen no longer reads the view model's isRefreshing",
            text.contains("val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()"),
        )
        assertTrue("the dot no longer follows the refresh", arguments(text, "HomeShell").contains("isLoading = isRefreshing,"))
        assertTrue("the pull no longer follows the refresh", arguments(text, "HomePage").contains("isRefreshing = isRefreshing,"))
    }

    /**
     * Home draws its assignment tabs from one snapshot (HomeAssignmentListing): the chosen tab, its
     * list, whether 已忽略 is on screen and the rows ignored with their course. A pin or a filter
     * read on its own could hide 已忽略 while it is still chosen for a frame, as at a pause.
     */
    @Test
    fun `the assignment tabs are drawn from one snapshot`() {
        val text = source(homeScreen)
        val section = arguments(text, "HomeSectionContent")
        listOf(
            "upcomingAssignments = shown.list,",
            "assignmentFilter = shown.filter,",
            "showIgnoredTab = shown.ignoredTabShown,",
            "courseIgnoredIds = shown.courseIgnoredIds,",
        ).forEach { assertTrue("HomeSectionContent no longer takes $it", section.contains(it)) }
        assertFalse("HomeScreen reads the 已忽略 pin on its own again", text.contains("ignoredTabPinned"))
    }
}
