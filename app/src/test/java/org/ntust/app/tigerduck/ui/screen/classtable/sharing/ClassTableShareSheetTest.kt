package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import android.app.Application
import android.content.ClipboardManager
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.sharing.ClassTableShare
import org.ntust.app.tigerduck.data.sharing.ClassTableShareCode
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.component.RestoreMidAnimation
import org.ntust.app.tigerduck.ui.navigation.ShownClassTableShare
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import androidx.compose.material3.R as M3R

/** The share sheet's Copy link, and its way to the import scanner (#490), as the iOS sheet has them. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ClassTableShareSheetTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val app: Application get() = RuntimeEnvironment.getApplication()

    /** A fake student, of year 000. */
    private val share = ClassTableShare(
        "b00015999",
        listOf(
            ClassTableShare.Term(
                "1151",
                listOf(Course.fromSchedule(courseNo = "CS1010001", courseName = "A", schedule = mapOf(1 to listOf("3")))),
            ),
        ),
    )

    private val shared by lazy { SharedClassTable(share) }

    private val copyLink: String get() = app.getString(R.string.class_table_share_copy_link)

    @Test
    fun `Copy link puts the code shown on the clipboard as a link, and shows it copied for a moment`() {
        composeRule.setContent { ClassTableShareSheet(shared, labelFor = { it }, onDismiss = {}, onScan = {}) }
        composeRule.mainClock.autoAdvance = false
        val copy = composeRule.onNodeWithContentDescription(copyLink)
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        copy.performClick()
        composeRule.mainClock.advanceTimeBy(100)

        val clip = app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        assertTrue(clip, clip.startsWith("https://share.tigerduck.app/CLASSTABLE/"))
        val read = ClassTableShareCode.decode(clip)
        assertEquals("B00015999", read.studentId)
        assertEquals(listOf(ClassTableShareCode.Term("1151", listOf("CS1010001"))), read.terms)
        val copied = app.getString(R.string.class_table_share_link_copied)
        copy.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, copied))

        composeRule.mainClock.advanceTimeBy(1_500)
        copy.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    }

    @Test
    fun `the scanner button closes the sheet, then opens the scanner`() {
        val calls = mutableListOf<String>()
        composeRule.setContent {
            ClassTableShareSheet(shared, labelFor = { it }, onDismiss = { calls += "dismiss" }, onScan = { calls += "scan" })
        }
        // Read as Scan, the page it opens, as iOS labels the button.
        composeRule.onNodeWithContentDescription(app.getString(R.string.action_scan))
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("dismiss", "scan"), calls)
    }

    @Test
    fun `a scan whose close was caught and pulled back doesn't open the scanner at a later Done`() {
        val calls = mutableListOf<String>()
        var shown by mutableStateOf(true)
        composeRule.setContent {
            if (shown) {
                ClassTableShareSheet(
                    shared,
                    labelFor = { it },
                    onDismiss = { calls += "dismiss"; shown = false },
                    onScan = { calls += "scan" },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithContentDescription(app.getString(R.string.action_scan)).performClick()
        composeRule.mainClock.advanceTimeBy(96)
        // A finger catches the sheet by its handle on the way down and pulls it back up.
        composeRule.onNodeWithContentDescription(app.getString(M3R.string.m3c_bottom_sheet_drag_handle_description)).performTouchInput {
            down(center)
            repeat(12) { moveBy(Offset(0f, -100f), delayMillis = 16) }
            // Held still before the lift: no fling, only where it was let go.
            repeat(8) { moveBy(Offset(0f, 0f), delayMillis = 16) }
            up()
        }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        assertEquals("it closed anyway", emptyList<String>(), calls)

        composeRule.onNodeWithText(app.getString(R.string.action_done)).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("dismiss"), calls)
    }

    @Test
    fun `the scanner button twice before the sheet has closed still opens the scanner once`() {
        val calls = mutableListOf<String>()
        composeRule.setContent {
            ClassTableShareSheet(shared, labelFor = { it }, onDismiss = { calls += "dismiss" }, onScan = { calls += "scan" })
        }
        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false
        val scanner = composeRule.onNodeWithContentDescription(app.getString(R.string.action_scan))
        scanner.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.mainClock.advanceTimeBy(48)
        scanner.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        assertEquals(listOf("dismiss", "scan"), calls)
    }

    @Test
    fun `a close to the scanner under way when the activity is made again still finishes, then opens it`() {
        val calls = mutableListOf<String>()
        val restoration = RestoreMidAnimation(composeRule)
        restoration.setContent {
            ClassTableShareSheet(shared, labelFor = { it }, onDismiss = { calls += "dismiss" }, onScan = { calls += "scan" })
        }
        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithContentDescription(app.getString(R.string.action_scan)).performClick()
        composeRule.mainClock.advanceTimeByFrame()
        assertEquals("the sheet is on its way down", emptyList<String>(), calls)

        restoration.restore()
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        assertEquals(listOf("dismiss", "scan"), calls)
    }

    /** With the code where the navigation holds it, in an activity really made again, as a change of font size does. */
    @Test
    fun `the sheet stays as the activity is made again, on the term picked, and its scanner still opens`() {
        val calls = mutableListOf<String>()
        val model = viewModelFactory { initializer { ShownClassTableShare(emptyFlow()) } }
        val content = @Composable {
            val shown: ShownClassTableShare = viewModel(factory = model)
            ScannerShareSheet(
                shown.share, importOpen = false, signedIn = true, labelFor = { it },
                onDismiss = { calls += "dismiss"; shown.share = null }, onScan = { calls += "scan" },
            )
        }
        fun makeAgain() {
            composeRule.activityRule.scenario.recreate()
            composeRule.runOnUiThread { composeRule.activity.setContent(content = content) }
        }
        val all = "B00015999 · ${app.getString(R.string.class_table_share_all_semesters)}"
        ViewModelProvider(composeRule.activity, model)[ShownClassTableShare::class.java].share = shared
        composeRule.setContent(content)
        composeRule.onNodeWithText("B00015999 · 1151").assertExists()
        pickAllSemesters()
        composeRule.onNodeWithText(all).assertExists()

        makeAgain()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(all).assertExists()

        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithContentDescription(app.getString(R.string.action_scan)).performClick()
        composeRule.mainClock.advanceTimeByFrame()
        makeAgain()
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        assertEquals(listOf("dismiss", "scan"), calls)
    }

    /** What was saved comes back after a process death, and the share does not. */
    @Test
    fun `a share opened after a process death has a sheet of its own, whatever the one before it was at`() {
        val calls = mutableListOf<String>()
        var shown by mutableStateOf(ShownClassTableShare(emptyFlow()))
        val restoration = RestoreMidAnimation(composeRule)
        restoration.setContent {
            ScannerShareSheet(
                shown.share, importOpen = false, signedIn = true, labelFor = { it },
                onDismiss = { calls += "dismiss"; shown.share = null }, onScan = { calls += "scan" },
            )
        }
        composeRule.runOnIdle { shown.share = shared }
        pickAllSemesters()
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithContentDescription(app.getString(R.string.action_scan)).performClick()
        composeRule.mainClock.advanceTimeByFrame()

        restoration.restore { shown = ShownClassTableShare(emptyFlow()) }
        composeRule.mainClock.autoAdvance = true
        composeRule.runOnIdle { shown.share = SharedClassTable(ClassTableShare("b00015998", share.terms)) }
        composeRule.waitForIdle()

        assertEquals(emptyList<String>(), calls)
        composeRule.onNodeWithText("B00015998 · 1151").assertExists()
    }

    private fun pickAllSemesters() {
        composeRule.onNodeWithText("1151").performClick()
        composeRule.onNodeWithText(app.getString(R.string.class_table_share_all_semesters)).performClick()
    }

    /** The two land together when the account changes while no page is drawn, and the state reads signed in after them. */
    @Test
    fun `a sign-out closes the share, a sign-in right after it included`() {
        val school = MutableSharedFlow<Boolean>(extraBufferCapacity = 8)
        val shown = ShownClassTableShare(school)
        shown.share = shared
        school.tryEmit(false)
        school.tryEmit(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(shown.share)
    }

    @Test
    fun `a sheet gone before it finished closing opens no scanner`() {
        var shown by mutableStateOf(true)
        var scans = 0
        composeRule.setContent {
            if (shown) ClassTableShareSheet(shared, labelFor = { it }, onDismiss = { shown = false }, onScan = { scans++ })
        }
        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithContentDescription(app.getString(R.string.action_scan)).performClick()
        composeRule.mainClock.advanceTimeByFrame()

        // A link closed it meanwhile.
        composeRule.runOnIdle { shown = false }
        composeRule.mainClock.advanceTimeBy(2_000)

        assertEquals(0, scans)
    }

    @Test
    fun `the scanner's share sheet closes for an import opened over it, and at a sign-out`() {
        var importOpen by mutableStateOf(false)
        var signedIn by mutableStateOf(true)
        var onScreen by mutableStateOf<SharedClassTable?>(shared)
        composeRule.setContent {
            ScannerShareSheet(
                shared = onScreen, importOpen = importOpen, signedIn = signedIn,
                labelFor = { it }, onDismiss = { onScreen = null }, onScan = {},
            )
        }
        val copy = composeRule.onNodeWithContentDescription(copyLink)
        copy.assertExists()

        // A share link opened its import.
        composeRule.runOnIdle { importOpen = true }
        composeRule.waitForIdle()
        copy.assertDoesNotExist()
        assertEquals(null, onScreen)

        composeRule.runOnIdle {
            importOpen = false
            onScreen = shared
        }
        composeRule.waitForIdle()
        copy.assertExists()
        composeRule.runOnIdle { signedIn = false }
        composeRule.waitForIdle()
        copy.assertDoesNotExist()
        assertEquals(null, onScreen)
    }

    @Test
    fun `the scanner button sits at the top start, and Copy link beside Done at the top end`() {
        composeRule.setContent { ClassTableShareSheet(shared, labelFor = { it }, onDismiss = {}, onScan = {}) }
        val scan = composeRule.onNodeWithContentDescription(app.getString(R.string.action_scan)).getUnclippedBoundsInRoot()
        val title = composeRule.onNodeWithText(app.getString(R.string.class_table_share)).getUnclippedBoundsInRoot()
        val copy = composeRule.onNodeWithContentDescription(copyLink).getUnclippedBoundsInRoot()
        val done = composeRule.onNodeWithText(app.getString(R.string.action_done)).getUnclippedBoundsInRoot()
        assertTrue(scan.right <= title.left)
        assertTrue(title.right <= copy.left)
        assertTrue(copy.right <= done.left)
    }

    /** As iOS's inline title: in the middle of the sheet, whatever the buttons at either side take. */
    @Test
    @Config(qualifiers = "zh-rTW-w411dp-h900dp")
    fun `the title of Share and of Export stands in the middle of the sheet`() {
        var exported by mutableStateOf(false)
        composeRule.setContent {
            ClassTableShareSheet(remember(exported) { SharedClassTable(ClassTableShare(share.studentId, share.terms, exported)) }, labelFor = { it }, onDismiss = {}, onScan = {})
        }
        for (title in listOf(R.string.class_table_share, R.string.class_table_export)) {
            exported = title == R.string.class_table_export
            composeRule.waitForIdle()
            val at = composeRule.onNodeWithText(app.getString(title)).getUnclippedBoundsInRoot()
            assertEquals(411f / 2, (at.left + at.right).value / 2, 1f)
        }
    }

    @Test
    fun `the sheet Export opens is titled Export class table, as iOS's export page is`() {
        val export = SharedClassTable(ClassTableShare(share.studentId, share.terms, exported = true))
        composeRule.setContent { ClassTableShareSheet(export, labelFor = { it }, onDismiss = {}, onScan = {}) }

        composeRule.onNodeWithText(app.getString(R.string.class_table_export)).assertExists()
        composeRule.onNodeWithText(app.getString(R.string.class_table_share)).assertDoesNotExist()
    }
}
