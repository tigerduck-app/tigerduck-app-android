package org.ntust.app.tigerduck.ui.screen.score

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.model.GpaTrendPoint
import org.ntust.app.tigerduck.data.model.RankingStats
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What TalkBack reads for the GPA trend chart on the score screen. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en-rUS")
class RankingsTrendA11yTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun point(term: String, gpa: Double, isProvisional: Boolean = false) = GpaTrendPoint(
        term = term,
        semester = RankingStats(gpa = gpa),
        cumulative = RankingStats(gpa = gpa),
        semesterIsEstimate = isProvisional,
    )

    private val threeTerms = listOf(point("1131", 3.5), point("1132", 3.8), point("1141", 4.0, isProvisional = true))

    private fun show(points: List<GpaTrendPoint> = threeTerms, width: Dp = 400.dp) {
        composeRule.setContent {
            Box(Modifier.requiredWidth(width)) {
                RankingsTrendCard(points = points, scope = ScoreViewModel.RankingScope.SEMESTER, onScopeChange = {})
            }
        }
    }

    private fun stateOf(label: String) =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, label)

    @Test
    fun `the chart is named and reads out the latest term until one is picked`() {
        show()

        composeRule.onNodeWithContentDescription("GPA trend by semester")
            .assert(stateOf("114-1 GPA 4.00 · Provisional"))
    }

    @Test
    fun `the latest GPA's estimate is read in words`() {
        show()

        composeRule.onNodeWithContentDescription("Latest GPA, 4.00, Provisional").assertExists()
    }

    @Test
    fun `the trend is dashed on both sides of an estimate, in the series that is one`() {
        val points = listOf(point("1131", 3.5), point("1132", 3.8, isProvisional = true), point("1141", 4.0), point("1142", 4.0))

        assertEquals(listOf(1, 2), dashedStretches(points, ScoreViewModel.RankingScope.SEMESTER))
        assertEquals(emptyList<Int>(), dashedStretches(points, ScoreViewModel.RankingScope.CUMULATIVE))
        assertEquals(emptyList<Int>(), dashedStretches(emptyList(), ScoreViewModel.RankingScope.SEMESTER))
    }

    @Test
    fun `an estimated GPA ends with an asterisk`() {
        assertEquals(GpaText("3.65*", "3.65, Provisional"), gpaText(3.654, isEstimate = true, "Provisional"))
        assertEquals(GpaText("4.00", "4.00"), gpaText(4.0, isEstimate = false, "Provisional"))
        assertEquals("—", gpaText(null, isEstimate = false, "Provisional").shown)
    }

    @Test
    fun `each term is read with its GPA and can be picked`() {
        show()

        composeRule.onNodeWithContentDescription("113-1 GPA 3.50")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
            .performClick()

        composeRule.onNodeWithContentDescription("113-1 GPA 3.50").assertIsSelected()
        composeRule.onNodeWithContentDescription("GPA trend by semester").assert(stateOf("113-1 GPA 3.50"))
    }

    @Test
    fun `each rank is one stop, its title with its number`() {
        show(listOf(point("1141", 4.0).let { it.copy(semester = it.semester.copy(classRank = 12, deptRank = 34)) }))

        composeRule.onNodeWithContentDescription("Class rank, 12").assertExists()
        composeRule.onNodeWithContentDescription("Department rank, 34").assertExists()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a title too long for its column takes a second line, its number still beside the others`() {
        show(width = 280.dp)

        val short = composeRule.onNodeWithContentDescription("Class rank, —").fetchSemanticsNode().boundsInRoot
        val long = composeRule.onNodeWithContentDescription("Department rank, —").fetchSemanticsNode().boundsInRoot
        assertTrue("$long is no taller than $short", long.height > short.height + 1f)
        assertEquals(short.bottom, long.bottom, 1f)
    }
}
