package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.moodle.testMaterials
import org.ntust.app.tigerduck.ui.component.SearchRevealState
import org.ntust.app.tigerduck.util.SearchText
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Materials page's search keeps a course's folded text while the reader types: a keystroke folds only the query. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MoodleMaterialsSearchStateTest {

    @Test
    fun `the page folds a course's text once per copy of it, not per keystroke`() {
        var folds = 0
        val search = MaterialsSearch(mutableStateOf(""), SearchRevealState(), CoroutineScope(Job())) { folds++; SearchText.fold(it) }
        val materials = testMaterials()
        search.query = "s"
        search.sections(materials)
        val first = folds

        search.query = "sl"
        search.sections(materials)
        search.query = "syl"
        search.sections(materials)

        assertEquals("each keystroke folds only the query", first + 2, folds)

        search.sections(materials.copy())

        assertTrue("a refresh's new copy is folded anew", folds > first + 3)
    }
}
