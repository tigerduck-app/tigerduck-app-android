package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.sharing.ImportedClassTables
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.data.sharing.ImportedPerson.Placement
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalMark
import org.ntust.app.tigerduck.penpal.PenPalRecord
import org.ntust.app.tigerduck.ui.screen.classtable.spokenDay
import org.ntust.app.tigerduck.util.replaceIosArg
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/** The Class tables list and the switcher's Other submenu, as iOS `ClassTableListTests` and `ClassTableSwitcherTests`. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h2000dp")
class ClassTableListScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun string(id: Int) = composeRule.activity.getString(id)

    private fun person(name: String, placement: Placement = Placement.ROTATION) =
        ImportedPerson(name.lowercase(), null, name, Instant.EPOCH, null, emptyList(), placement)

    private val ming = person("Ming")
    private val wen = person("Wen")
    private val hua = person("Hua", Placement.OTHER)

    /** A pen pal the school names [name], with their live class table on unless [live] says otherwise. */
    private fun penPal(name: String, live: Boolean = true): ImportedPerson {
        val allows = PenPalAllows(liveClassTable = live, clubs = false, assignments = false)
        return person(name).copy(
            studentId = "B11300009",
            terms = listOf(ImportedPerson.Term("1151", listOf("CS1010001"), emptyList())),
            penPal = PenPalRecord(name, Instant.EPOCH, allowsMe = allows, iAllow = allows),
        )
    }

    private val lin = penPal("Lin")

    private val done = mutableListOf<String>()

    private fun showList(
        people: List<ImportedPerson> = listOf(ming, wen, hua),
        ownSyncPausesPenPals: Boolean = false,
        renamesOwn: Boolean = false,
    ) {
        val actions = ClassTableListActions(
            onRename = { done += "rename ${it.nickname}" },
            onRemove = { done += "delete ${it.nickname}" },
            onMove = { id, placement, before -> done += "move $id to ${placement.stored} before $before" },
            onOpenPenPal = { done += "open ${it.nickname}" },
            onRenameOwn = if (renamesOwn) ({ done += "rename own" }) else null,
        )
        composeRule.setContent { MaterialTheme { ClassTableList(people, "B11300000", actions, ownSyncPausesPenPals) } }
    }

    /** The custom actions TalkBack offers on [text]'s row, the node it focuses and clicks. */
    private fun talkBackActions(text: String): List<CustomAccessibilityAction> {
        val row = composeRule.onNodeWithText(text).fetchSemanticsNode().config
        assert(row.getOrNull(SemanticsActions.OnClick) != null) { "$text's node is no row TalkBack clicks" }
        return row.getOrNull(SemanticsActions.CustomActions).orEmpty()
    }

    private fun SemanticsNode.editableText(): String = config[SemanticsProperties.EditableText].text

    private fun top(text: String) = composeRule.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.top

    @Test
    fun `the list runs the rotation with the user first, the long-press menu, then Other`() {
        showList()
        val order = listOf(
            string(R.string.class_table_list_section_double_tap), "B11300000", "Ming", "Wen",
            string(R.string.class_table_list_section_long_press),
            string(R.string.class_table_list_section_other), "Hua",
        )
        val tops = order.map(::top)
        assertEquals(tops.sorted(), tops)
        // The user's own row has no handle.
        composeRule.onAllNodesWithTag(classTableListHandleTag("ming"), useUnmergedTree = true).assertCountEquals(1)
        composeRule.onAllNodesWithTag(classTableListHandleTag("user"), useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `a tap renames, a swipe to the start deletes, and the user's own row does neither`() {
        showList()
        composeRule.onNodeWithText("Ming").performClick()
        composeRule.onNodeWithText("B11300000").performClick()
        composeRule.onNodeWithText("Wen").performTouchInput {
            down(centerRight)
            repeat(10) { moveBy(Offset(-width / 10f, 0f)) }
            up()
        }
        composeRule.waitForIdle()

        assertEquals(listOf("rename Ming", "delete Wen"), done)
    }

    @Test
    fun `a handle drags a person into the empty section below, and the list saves it there`() {
        showList()
        val rowHeight = composeRule.onNodeWithText("Wen").fetchSemanticsNode().boundsInRoot.height
        composeRule.onNodeWithTag(classTableListHandleTag("wen"), useUnmergedTree = true).performTouchInput {
            down(center)
            // A row's height: past the long-press menu's header, short of Other's.
            repeat(2) { moveBy(Offset(0f, rowHeight / 2)) }
            up()
        }
        composeRule.waitForIdle()

        assertEquals(listOf("move wen to longPressMenu before null"), done)
    }

    @Test
    fun `a person deleted while dragged is not moved, and the list shows what the store holds`() {
        var people by mutableStateOf(listOf(ming, wen, hua))
        val actions = ClassTableListActions({}, {}, { id, _, _ -> done += "move $id" })
        composeRule.setContent { MaterialTheme { ClassTableList(people, "B11300000", actions) } }
        val rowHeight = composeRule.onNodeWithText("Wen").fetchSemanticsNode().boundsInRoot.height
        val handle = composeRule.onNodeWithTag(classTableListHandleTag("wen"), useUnmergedTree = true)
        handle.performTouchInput {
            down(center)
            repeat(2) { moveBy(Offset(0f, rowHeight / 2)) }
        }
        people = listOf(ming, hua)
        composeRule.waitForIdle()
        handle.performTouchInput { up() }
        composeRule.waitForIdle()

        assertEquals(emptyList<String>(), done)
        composeRule.onNodeWithText("Wen").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w400dp-h640dp")
    fun `a row held at the screen's bottom edge scrolls the list, down to a section that was off screen`() {
        val many = (0 until 12).map { person("P$it") } + hua
        showList(many)
        val root = composeRule.onRoot().fetchSemanticsNode().boundsInRoot
        composeRule.onNodeWithText(string(R.string.class_table_list_section_other)).assertIsNotDisplayed()
        val handle = composeRule.onNodeWithTag(classTableListHandleTag("p0"), useUnmergedTree = true)
        val top = handle.fetchSemanticsNode().boundsInRoot.top
        handle.performTouchInput {
            down(center)
            moveTo(Offset(center.x, root.bottom - 4f - top))
        }
        composeRule.mainClock.advanceTimeBy(6_000)
        handle.performTouchInput { up() }
        composeRule.waitForIdle()

        assertEquals(listOf("move p0 to other before null"), done)
    }

    @Test
    @Config(qualifiers = "w400dp-h640dp")
    fun `a row grabbed near the bottom edge does not scroll the list until it is dragged toward it`() {
        val many = (0 until 12).map { person("P$it") } + hua
        showList(many)
        val root = composeRule.onRoot().fetchSemanticsNode().boundsInRoot
        // The first row in the edge's reach whose handle is on screen to grab.
        val edge = with(composeRule.density) { 48.dp.toPx() }
        val low = many.first {
            val bounds = composeRule.onNodeWithText(it.nickname).fetchSemanticsNode().boundsInRoot
            bounds.bottom > root.bottom - edge && bounds.center.y < root.bottom - 4f
        }
        val handle = composeRule.onNodeWithTag(classTableListHandleTag(low.id), useUnmergedTree = true)
        handle.performTouchInput {
            down(center)
            // Past the touch slop, away from the edge, short of the row above's half.
            moveBy(Offset(0f, -with(composeRule.density) { 20.dp.toPx() }))
        }
        composeRule.mainClock.advanceTimeBy(3_000)
        handle.performTouchInput { up() }
        composeRule.waitForIdle()

        assertEquals(emptyList<String>(), done)
    }

    @Test
    @Config(qualifiers = "w400dp-h640dp")
    fun `a row dragged away from the bottom edge and back to it scrolls the list again`() {
        val many = (0 until 12).map { person("P$it") } + hua
        showList(many)
        val root = composeRule.onRoot().fetchSemanticsNode().boundsInRoot
        val edge = with(composeRule.density) { 48.dp.toPx() }
        val low = many.first {
            val bounds = composeRule.onNodeWithText(it.nickname).fetchSemanticsNode().boundsInRoot
            bounds.bottom > root.bottom - edge && bounds.center.y < root.bottom - 4f
        }
        val handle = composeRule.onNodeWithTag(classTableListHandleTag(low.id), useUnmergedTree = true)
        val away = with(composeRule.density) { 20.dp.toPx() }
        handle.performTouchInput {
            down(center)
            moveBy(Offset(0f, -away))
            moveBy(Offset(0f, away))
        }
        composeRule.mainClock.advanceTimeBy(6_000)
        handle.performTouchInput { up() }
        composeRule.waitForIdle()

        assertEquals(listOf("move ${low.id} to other before null"), done)
    }

    @Test
    fun `a drag that changes no order saves nothing, and shows the store's latest rows`() {
        var people by mutableStateOf(listOf(ming, wen, hua))
        val actions = ClassTableListActions({}, {}, { id, _, _ -> done += "move $id" })
        composeRule.setContent { MaterialTheme { ClassTableList(people, "B11300000", actions) } }
        val handle = composeRule.onNodeWithTag(classTableListHandleTag("wen"), useUnmergedTree = true)
        handle.performTouchInput {
            down(center)
            moveBy(Offset(0f, 20f))
        }
        people = listOf(ming.copy(nickname = "Xiao Ming"), wen, hua)
        composeRule.waitForIdle()
        handle.performTouchInput { up() }
        composeRule.waitForIdle()

        assertEquals(emptyList<String>(), done)
        composeRule.onNodeWithText("Xiao Ming").assertExists()
    }

    @Test
    fun `a drag the system cancels saves nothing, and puts the rows back as the store holds them`() {
        showList(listOf(ming, lin, hua))
        val rowHeight = composeRule.onNodeWithText("Ming").fetchSemanticsNode().boundsInRoot.height
        composeRule.onNodeWithTag(classTableListHandleTag("lin"), useUnmergedTree = true).performTouchInput {
            down(center)
            repeat(2) { moveBy(Offset(0f, rowHeight / 2)) }
            cancel()
        }
        composeRule.waitForIdle()

        assertEquals(emptyList<String>(), done)
        assert(top("Ming") < top("Lin") && top("Lin") < top(string(R.string.class_table_list_section_long_press)))
    }

    @Test
    fun `a drag that took no one past anyone keeps a move another device made meanwhile`() {
        var people by mutableStateOf(listOf(ming, lin, hua))
        val actions = ClassTableListActions({}, {}, { id, placement, _ -> done += "move $id to ${placement.stored}" })
        composeRule.setContent { MaterialTheme { ClassTableList(people, "B11300000", actions) } }
        val handle = composeRule.onNodeWithTag(classTableListHandleTag("lin"), useUnmergedTree = true)
        handle.performTouchInput {
            down(center)
            moveBy(Offset(0f, 20f))
        }
        people = listOf(ming, hua, lin.copy(placement = Placement.OTHER))
        composeRule.waitForIdle()
        handle.performTouchInput { up() }
        composeRule.waitForIdle()

        assertEquals(emptyList<String>(), done)
        assert(top(string(R.string.class_table_list_section_other)) < top("Lin"))
    }

    @Test
    fun `a drop whose order the store already holds, someone having left meanwhile, saves nothing and shows them gone`() {
        var people by mutableStateOf(listOf(ming, lin, wen))
        val actions = ClassTableListActions({}, {}, { id, _, before -> done += "move $id before $before" })
        composeRule.setContent { MaterialTheme { ClassTableList(people, "B11300000", actions) } }
        val rowHeight = composeRule.onNodeWithText("Ming").fetchSemanticsNode().boundsInRoot.height
        val handle = composeRule.onNodeWithTag(classTableListHandleTag("ming"), useUnmergedTree = true)
        handle.performTouchInput {
            down(center)
            repeat(2) { moveBy(Offset(0f, rowHeight / 2 + 2f)) }
        }
        people = listOf(ming, wen)
        composeRule.waitForIdle()
        handle.performTouchInput { up() }
        composeRule.waitForIdle()

        assertEquals(emptyList<String>(), done)
        composeRule.onNodeWithText("Lin").assertDoesNotExist()
    }

    @Test
    fun `a drop goes before the next person still in the section, past one another device moved away`() {
        val a = person("A")
        val b = person("B")
        val c = person("C")
        val d = person("D")
        var people by mutableStateOf(listOf(a, b, c, d))
        val actions = ClassTableListActions({}, {}, { id, placement, before -> done += "move $id to ${placement.stored} before $before" })
        composeRule.setContent { MaterialTheme { ClassTableList(people, "B11300000", actions) } }
        val rowHeight = composeRule.onNodeWithText("A").fetchSemanticsNode().boundsInRoot.height
        val handle = composeRule.onNodeWithTag(classTableListHandleTag("a"), useUnmergedTree = true)
        handle.performTouchInput {
            down(center)
            repeat(2) { moveBy(Offset(0f, rowHeight / 2 + 2f)) }
        }
        people = listOf(a, b, d, c.copy(placement = Placement.OTHER))
        composeRule.waitForIdle()
        handle.performTouchInput { up() }
        composeRule.waitForIdle()

        assertEquals(listOf("move a to rotation before d"), done)
    }

    /**
     * The store already holds the drop, another device having made the same move: nothing is
     * saved, so the store says nothing new, and the list shows the rest of that device's change.
     */
    @Test
    fun `a drop the store already holds, another device having made it meanwhile, saves nothing and shows the store's rows`() {
        val a = person("A")
        val b = person("B")
        val c = person("C")
        val d = person("D")
        var people by mutableStateOf(listOf(a, b, c, d))
        val actions = ClassTableListActions({}, {}, { id, placement, before -> done += "move $id to ${placement.stored} before $before" })
        composeRule.setContent { MaterialTheme { ClassTableList(people, "B11300000", actions) } }
        val rowHeight = composeRule.onNodeWithText("A").fetchSemanticsNode().boundsInRoot.height
        val handle = composeRule.onNodeWithTag(classTableListHandleTag("a"), useUnmergedTree = true)
        handle.performTouchInput {
            down(center)
            repeat(2) { moveBy(Offset(0f, rowHeight / 2 + 2f)) }
        }
        people = listOf(b, a, d, c.copy(placement = Placement.OTHER))
        composeRule.waitForIdle()
        handle.performTouchInput { up() }
        composeRule.waitForIdle()

        assertEquals(emptyList<String>(), done)
        assert(top(string(R.string.class_table_list_section_other)) < top("C")) { "C is still shown in the rotation" }
    }

    @Test
    fun `a handle can't take a person above the user`() {
        showList()
        val rowHeight = composeRule.onNodeWithText("Ming").fetchSemanticsNode().boundsInRoot.height
        composeRule.onNodeWithTag(classTableListHandleTag("ming"), useUnmergedTree = true).performTouchInput {
            down(center)
            repeat(6) { moveBy(Offset(0f, -rowHeight / 2)) }
            up()
        }
        composeRule.waitForIdle()

        assertEquals(emptyList<String>(), done)
        assert(top("B11300000") < top("Ming"))
    }

    @Test
    fun `TalkBack renames a person, moves them to the end of another section, or deletes them`() {
        showList()
        val actions = talkBackActions("Wen")
        assertEquals(
            listOf(
                string(R.string.class_table_rename_title),
                string(R.string.class_table_list_section_long_press),
                string(R.string.class_table_list_section_other),
                string(R.string.class_table_remove),
            ),
            actions.map { it.label },
        )
        val _ = actions[0].action()
        val _ = actions[2].action()
        val _ = actions[3].action()

        assertEquals(listOf("rename Wen", "move wen to other before null", "delete Wen"), done)
    }

    @Test
    fun `only a pen pal's row carries the settings button, which opens their page`() {
        showList(listOf(ming, lin, hua))

        composeRule.onAllNodesWithContentDescription(string(R.string.a11y_pen_pal_settings))
            .assertCountEquals(1)
            .onFirst()
            .performClick()

        assertEquals(listOf("open Lin"), done)
    }

    @Test
    fun `a tap on a pen pal's name renames them, beside it opens their page, and a swipe asks to remove them`() {
        showList(listOf(ming, lin, hua))
        val name = composeRule.onNodeWithText("Lin", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val row = composeRule.onNodeWithText("Lin")
        val rowLeft = row.fetchSemanticsNode().boundsInRoot.left

        row.performTouchInput { click(Offset(name.center.x - rowLeft, centerY)) }
        row.performTouchInput { click(Offset(name.right - rowLeft + 64.dp.toPx(), centerY)) }
        row.performTouchInput {
            down(centerRight)
            repeat(10) { moveBy(Offset(-width / 10f, 0f)) }
            up()
        }
        composeRule.waitForIdle()

        assertEquals(listOf("rename Lin", "open Lin", "delete Lin"), done)
        // Asked about, not gone: the row is back.
        composeRule.onNodeWithText("Lin").assertIsDisplayed()
    }

    @Test
    fun `a touch on a pen pal's name that never became a tap leaves TalkBack's click opening their page`() {
        showList(listOf(ming, lin, hua))
        val name = composeRule.onNodeWithText("Lin", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val row = composeRule.onNodeWithText("Lin")
        val rowLeft = row.fetchSemanticsNode().boundsInRoot.left

        row.performTouchInput {
            down(Offset(name.center.x - rowLeft, centerY))
            cancel()
        }
        composeRule.waitForIdle()
        val _ = row.fetchSemanticsNode().config[SemanticsActions.OnClick].action!!.invoke()

        assertEquals(listOf("open Lin"), done)
    }

    @Test
    fun `TalkBack opens a pen pal's page from the row, and offers a rename, the moves and the end of the pairing`() {
        showList(listOf(ming, lin, hua))
        val actions = talkBackActions("Lin")
        assertEquals(
            listOf(
                string(R.string.class_table_rename_title),
                string(R.string.class_table_list_section_long_press),
                string(R.string.class_table_list_section_other),
                string(R.string.pen_pal_end),
            ),
            actions.map { it.label },
        )
        val click = composeRule.onNodeWithText("Lin").fetchSemanticsNode().config[SemanticsActions.OnClick]
        assertEquals(string(R.string.a11y_pen_pal_settings), click.label)

        val _ = click.action!!.invoke()
        val _ = actions[0].action()
        val _ = actions[3].action()

        assertEquals(listOf("open Lin", "rename Lin", "delete Lin"), done)
    }

    @Test
    fun `a pen pal's mark is read with their name, and the device's own sync pauses every pen pal`() {
        val yun = penPal("Yun", live = false)
        var paused by mutableStateOf(false)
        composeRule.setContent { MaterialTheme { ClassTableList(listOf(lin, yun, ming), "B11300000", ClassTableListActions({}, {}, { _, _, _ -> }), paused) } }
        fun spoken(text: String) = composeRule.onNodeWithText(text).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        val day = PenPalMark.Frozen(yun.importedAt).spokenDay(composeRule.activity.resources.configuration.locales[0])!!

        assertEquals(emptyList<String>(), spoken("Lin"))
        assertEquals(listOf(string(R.string.a11y_pen_pal_frozen).replaceIosArg(1, day)), spoken("Yun"))

        paused = true
        composeRule.waitForIdle()

        assertEquals(listOf(string(R.string.a11y_pen_pal_paused)), spoken("Lin"))
        assertEquals(listOf(string(R.string.a11y_pen_pal_paused)), spoken("Yun"))
        assertEquals(emptyList<String>(), spoken("Ming"))
    }

    @Test
    fun `the user's own row renames the own nickname while signed in`() {
        showList(renamesOwn = true)
        composeRule.onNodeWithText("B11300000").performClick()

        assertEquals(listOf("rename own"), done)
    }

    @Test
    fun `the own nickname's dialog starts from the nickname, with the student ID as its placeholder, and saves it trimmed`() {
        val saved = mutableListOf<String>()
        composeRule.setContent { MaterialTheme { OwnNicknameDialog("小我", "B11300000", onSave = { saved += it }, onDismiss = {}) } }
        val field = composeRule.onNode(hasSetTextAction())
        assertEquals("小我", field.fetchSemanticsNode().editableText())

        field.performTextClearance()
        composeRule.onNodeWithText("B11300000", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(string(R.string.action_save)).assertIsEnabled().performClick()
        field.performTextInput(" 阿我 ")
        composeRule.onNodeWithText(string(R.string.action_save)).performClick()

        assertEquals(listOf("", "阿我"), saved)
    }

    @Test
    fun `a nickname that is the default starts blank with the default as its placeholder, and a blank one saves the default`() {
        val renamed = mutableListOf<String>()
        val atDefault = lin.copy(nickname = lin.defaultNickname)
        composeRule.setContent { MaterialTheme { ImportedPersonRenameDialog(atDefault, onRename = { renamed += it }, onDismiss = {}) } }
        val field = composeRule.onNode(hasSetTextAction())

        assertEquals("", field.fetchSemanticsNode().editableText())
        composeRule.onNodeWithText(lin.defaultNickname, useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(string(R.string.action_save)).assertIsEnabled().performClick()

        assertEquals(listOf("Lin"), renamed)
    }

    @Test
    fun `a class table with no student ID has no default, so a blank nickname can't be saved`() {
        composeRule.setContent { MaterialTheme { ImportedPersonRenameDialog(ming, onRename = {}, onDismiss = {}) } }
        val field = composeRule.onNode(hasSetTextAction())
        assertEquals("Ming", field.fetchSemanticsNode().editableText())

        field.performTextClearance()

        composeRule.onNodeWithText(string(R.string.action_save)).assertIsNotEnabled()
    }

    @Test
    fun `the switcher's first row is Scan, which picks the scanner`() {
        val picked = mutableListOf<ClassTableSwitcherEntry.Choice>()
        composeRule.setContent {
            MaterialTheme { Column { ClassTableSwitcherMenuItems(ClassTableSwitcherEntry.sections(ImportedClassTables(), "B11300000")) { picked += it } } }
        }
        composeRule.onNodeWithText(string(R.string.class_table_import)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.action_scan)).performClick()

        assertEquals(listOf<ClassTableSwitcherEntry.Choice>(ClassTableSwitcherEntry.ImportClassTable), picked)
    }

    @Test
    fun `the tab's switcher leads with Share class table, which picks the share`() {
        val picked = mutableListOf<ClassTableSwitcherEntry.Choice>()
        val sections = ClassTableSwitcherEntry.sections(ImportedClassTables(), "B11300000", first = ClassTableSwitcherEntry.ShareClassTable)
        composeRule.setContent { MaterialTheme { Column { ClassTableSwitcherMenuItems(sections) { picked += it } } } }
        composeRule.onNodeWithText(string(R.string.action_scan)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.class_table_share)).performClick()

        assertEquals(listOf<ClassTableSwitcherEntry.Choice>(ClassTableSwitcherEntry.ShareClassTable), picked)
    }

    @Test
    fun `the switcher's Other opens a menu of its own, whose people are picked from there`() {
        val picked = mutableListOf<ClassTableSwitcherEntry.Choice>()
        val tables = ImportedClassTables(listOf(ming, hua), shownPersonId = "hua")
        composeRule.setContent {
            MaterialTheme { Column { ClassTableSwitcherMenuItems(ClassTableSwitcherEntry.sections(tables, "B11300000")) { picked += it } } }
        }
        composeRule.onNodeWithText("Hua").assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.class_table_list_section_other)).performClick()
        composeRule.onNodeWithText("Hua").performClick()

        assertEquals(listOf(ClassTableSwitcherEntry.Person("hua", "Hua", isShown = true)), picked)
    }
}
