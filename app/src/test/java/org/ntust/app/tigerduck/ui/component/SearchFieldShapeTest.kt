package org.ntust.app.tigerduck.ui.component

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Every search field in the app is a pill, the one shape [SearchFieldShape], and so are the What's New demos' mock ones. */
class SearchFieldShapeTest {

    @Test
    fun `the shape is a pill, its ends as round as the field is tall`() {
        for (height in listOf(40f, 56f)) {
            val outline = SearchFieldShape.createOutline(Size(300f, height), LayoutDirection.Ltr, Density(1f))
            val rect = (outline as Outline.Rounded).roundRect
            assertEquals(height / 2, rect.topLeftCornerRadius.x, 0.01f)
            assertEquals(height / 2, rect.bottomRightCornerRadius.y, 0.01f)
        }
    }

    /** A file with a search field: its search icon, its search prompt, or a keyboard that searches. */
    private val searchField = Regex("""SearchFieldIcon\(|ImeAction\.Search\b|R\.string\.\w*search_prompt|placeholder = \{? ?\w*\(?stringResource\(R\.string\.action_search\)|MockText\(stringResource\(R\.string\.action_search\)""")

    @Test
    fun `every file with a search field draws it with the shape`() {
        val root = File("src/main/java/org/ntust/app/tigerduck")
        val files = root.walk().filter { it.extension == "kt" && it.parentFile.name != "component" }
            .filter { searchField.containsMatchIn(it.readText()) }
            .toList()
        val names = files.map { it.name }.toSet()
        // The ones this test was written against, so it cannot pass by finding none.
        for (known in listOf(
            "SettingsSearchBar.kt", "LanguagePickerScreen.kt", "InformationSystemScreen.kt", "AnnouncementsScreen.kt",
            "SchoolMailScreen.kt", "InAppBrowserScreen.kt", "MoodleMembersScreen.kt", "CourseSearchFilterPage.kt",
            "AddCourseSheet.kt", "ClubSubscribeSheet.kt", "SettingsSearchPages.kt", "InformationSystemPages.kt", "ClubPages.kt",
        )) assertTrue("$known has no search field this test sees", known in names)
        // The demos' mock fields draw it through DemoKit's searchFieldOutline.
        val shaped = Regex("""\bSearchFieldShape\b|\bsearchFieldOutline\(""")
        files.forEach { assertTrue("${it.name} draws a search field without SearchFieldShape", shaped.containsMatchIn(it.readText())) }
    }
}
