package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalRecord
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/** The pen pal list, as iOS's `PenPalListTests`. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp")
class PenPalListScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun string(id: Int) = composeRule.activity.getString(id)

    private fun penPal(name: String, allows: PenPalAllows = SOME) = person(name).copy(
        studentId = "B11300009",
        terms = listOf(ImportedPerson.Term("1151", listOf("CS1010001"), emptyList())),
        penPal = PenPalRecord(name, Instant.EPOCH, allowsMe = SOME, iAllow = allows),
    )

    private fun person(name: String) = ImportedPerson(name.lowercase(), null, name, Instant.EPOCH, null, emptyList())

    private val done = mutableListOf<String>()

    private fun showList(people: List<ImportedPerson>, paused: Boolean = false) = composeRule.setContent {
        MaterialTheme {
            PenPalList(
                people, paused, onRename = { done += "rename ${it.nickname}" }, onOpen = { done += "open ${it.nickname}" },
                onRemove = { done += "remove ${it.nickname}" },
            )
        }
    }

    @Test
    fun `the list holds the pen pals alone, by nickname, a number by its value`() {
        val people = listOf(penPal("Ming 10"), person("copy"), penPal("amy"), penPal("Ming 2"), penPal("Bob"))

        assertEquals(listOf("amy", "Bob", "Ming 2", "Ming 10"), penPalsByNickname(people).map { it.nickname })
    }

    @Test
    fun `a tap on the name renames, one beside it opens their page, and a swipe asks to remove them and leaves the row`() {
        showList(listOf(penPal("Lin")))
        val row = composeRule.onNodeWithContentDescription("Lin")
        row.performTouchInput { click(Offset(20.dp.toPx(), centerY)) }
        row.performTouchInput { click(Offset(200.dp.toPx(), centerY)) }
        row.performTouchInput {
            down(centerRight)
            repeat(10) { moveBy(Offset(-width / 10f, 0f)) }
            up()
        }
        composeRule.waitForIdle()

        assertEquals(listOf("rename Lin", "open Lin", "remove Lin"), done)
        row.assertExists()
    }

    @Test
    fun `a tap on an icon says what it stands for`() {
        showList(listOf(penPal("Lin")))

        composeRule.onNodeWithContentDescription("Lin").performTouchInput { click(Offset(width - 28.dp.toPx(), centerY)) }

        composeRule.onNodeWithText(string(R.string.pen_pal_switch_assignments)).assertExists()
        assertEquals(emptyList<String>(), done)
    }

    @Test
    fun `TalkBack reads what each may see, opens their page, renames and removes`() {
        showList(listOf(penPal("Lin"), penPal("Bob", NONE)))
        val row = composeRule.onNodeWithContentDescription("Lin").fetchSemanticsNode().config
        assertEquals(
            listOf(R.string.pen_pal_allow_section, R.string.pen_pal_switch_live, R.string.pen_pal_switch_assignments).joinToString(", ", transform = ::string),
            row[SemanticsProperties.StateDescription],
        )
        assertEquals(
            null,
            composeRule.onNodeWithContentDescription("Bob").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        val _ = row[SemanticsActions.OnClick].action!!.invoke()
        val actions = row[SemanticsActions.CustomActions]
        assertEquals(listOf(string(R.string.class_table_rename_title), string(R.string.pen_pal_end)), actions.map { it.label })
        actions.forEach { val _ = it.action() }
        assertEquals(listOf("open Lin", "rename Lin", "remove Lin"), done)
    }

    @Test
    fun `a paused pen pal is read as paused`() {
        showList(listOf(penPal("Lin")), paused = true)

        composeRule.onNodeWithContentDescription("Lin, " + string(R.string.a11y_pen_pal_paused)).assertExists()
    }

    @Test
    fun `with no pen pal the page says so`() {
        showList(listOf(person("copy")))

        composeRule.onNodeWithText(string(R.string.pen_pal_list_empty)).assertExists()
    }

    private companion object {
        val SOME = PenPalAllows(liveClassTable = true, clubs = false, assignments = true)
        val NONE = PenPalAllows(liveClassTable = false, clubs = false, assignments = false)
    }
}
