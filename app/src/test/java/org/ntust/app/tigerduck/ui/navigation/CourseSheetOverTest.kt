package org.ntust.app.tigerduck.ui.navigation

import android.app.Application
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.ui.component.DetentSheetValue
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt

class CourseDetailSheetRulesTest {

    @Test
    fun `the sheet is cut off where the opened page begins, and drifts a quarter as far`() {
        assertEquals("beside a 50px bar", 450f, CourseDetailSheetRules.cutAt(pagesStart = 50f, pagesWidth = 1000f, covered = 0.6f), 0.01f)
        assertEquals("gone, under the bar too", 0f, CourseDetailSheetRules.cutAt(pagesStart = 50f, pagesWidth = 1000f, covered = 1f))
        assertEquals(150f, CourseDetailSheetRules.drift(1000f, covered = 0.6f), 0.01f)
    }

    @Test
    fun `a covered sheet comes back where it was going, and not at all if that was out of sight`() {
        assertEquals(DetentSheetValue.Full, CourseDetailSheetRules.leftAt(hasShown = true, goingTo = DetentSheetValue.Full))
        assertEquals(DetentSheetValue.Hidden, CourseDetailSheetRules.leftAt(hasShown = true, goingTo = DetentSheetValue.Hidden))
        assertNull("one that hasn't opened has yet to rise", CourseDetailSheetRules.leftAt(hasShown = false, goingTo = DetentSheetValue.Hidden))
    }
}

/**
 * The course sheet over a real NavHost with the app's own slides: opened pages come in as if over
 * it, and leave it as it was. The page under the sheet is red, the opened one green, the bottom bar
 * under both yellow and the sheet blue, so a screenshot tells which one shows where.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CourseSheetOverTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var navController: NavHostController
    private lateinit var focusManager: FocusManager
    private lateinit var scope: CoroutineScope
    private lateinit var shownSheet: CourseSheet
    private var place: CourseSheetPlace? = null
    private var course by mutableStateOf<String?>(null)
    private var direction = LayoutDirection.Ltr

    /** What the side bars and cutouts take of the window beside the pages, in px: at mdpi, dp. */
    private var insets by mutableStateOf(0 to 0)

    /** The window's width, for a fold; null for the whole screen's. */
    private var windowWidth by mutableStateOf<Int?>(null)
    private var openedTaps = 0
    private var homeTaps = 0
    private var homeFocused = false

    @Composable
    private fun App() {
        navController = rememberNavController()
        focusManager = LocalFocusManager.current
        scope = rememberCoroutineScope()
        MaterialTheme(colorScheme = lightColorScheme(background = Color.Blue)) {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                Box(windowWidth?.let { Modifier.width(it.dp) } ?: Modifier) {
                    CourseSheetOver(
                        navController = navController,
                        course = course,
                        onClosed = { course = null },
                        sheetContent = { place, openPage -> Sheet(place, openPage) },
                    ) { sheet -> Pages(sheet) }
                }
            }
        }
    }

    @Composable
    private fun Sheet(place: CourseSheetPlace, openPage: (String) -> Unit) {
        this.place = place
        Column(Modifier.told(SHEET).fillMaxSize().verticalScroll(place.scroll)) {
            Text("Row", Modifier.clickable { openPage(OPENED) })
            Box(Modifier.fillMaxWidth().height(2000.dp))
        }
    }

    @Composable
    private fun Pages(sheet: CourseSheet) {
        shownSheet = sheet
        val tap = remember { TabTap() }
        Column {
            NavHost(
                navController, startDestination = HOME,
                modifier = Modifier.weight(1f).absolutePadding(left = insets.first.dp, right = insets.second.dp).pagesUnder(sheet),
                enterTransition = { pushEnter(emptySet(), tap) },
                exitTransition = { pushExit(emptySet(), tap) },
                popEnterTransition = { popEnter(emptySet(), tap) },
                popExitTransition = { popExit(emptySet(), tap) },
                predictivePopEnterTransition = { popEnter(emptySet(), tap) },
                predictivePopExitTransition = { popExit(emptySet(), tap) },
            ) {
                page(HOME) { entry ->
                    Box(
                        Modifier.fillMaxSize().background(Color.Red).told(HOME)
                            .onFocusChanged { homeFocused = it.hasFocus }.clickable { homeTaps++ },
                    )
                    CourseSheetPage(sheet, entry, picked = course != null)
                }
                page(OPENED) {
                    Box(Modifier.fillMaxSize().background(Color.Green).told(OPENED).clickable { openedTaps++ })
                }
            }
            Box(Modifier.fillMaxWidth().height(BAR.dp).background(Color.Yellow))
        }
    }

    private fun show() {
        composeRule.setContent { App() }
        composeRule.waitForIdle()
    }

    private fun showWithSheet(at: DetentSheetValue = DetentSheetValue.Half) {
        show()
        course = COURSE
        composeRule.waitForIdle()
        if (at == DetentSheetValue.Full) {
            composeRule.onRoot().performTouchInput { swipeBy(from = 450f, by = -350f) }
            composeRule.waitForIdle()
        }
        assertEquals(at, place!!.sheet.currentValue)
    }

    private fun TouchInjectionScope.swipeBy(from: Float, by: Float) {
        down(Offset(200f, from))
        repeat(10) { moveBy(Offset(0f, by / 10), delayMillis = 16) }
        up()
    }

    private fun open() {
        composeRule.runOnUiThread { navController.navigate(OPENED) }
        composeRule.waitForIdle()
    }

    /** Runs [check] on each frame of the move [start] sets off, for as long as it can take. */
    private fun eachFrame(start: () -> Unit, check: (frame: Int) -> Unit) {
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnUiThread { start(); Snapshot.sendApplyNotifications() }
        repeat(FRAMES) {
            composeRule.mainClock.advanceTimeByFrame()
            check(it)
        }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
    }

    /** Where each part is, in px from the window's left; none while it isn't there. */
    private val lefts = mutableMapOf<String, Float>()
    private var pageWidth = 0

    @Composable
    private fun Modifier.told(tag: String): Modifier {
        DisposableEffect(Unit) { onDispose { lefts -= tag } }
        return testTag(tag).onGloballyPositioned { lefts[tag] = it.positionInRoot().x; if (tag == HOME) pageWidth = it.size.width }
    }

    /** Told by the parts themselves: the pages are out of the semantics while the sheet is up. */
    private fun leftOf(tag: String): Float? = lefts[tag]

    /**
     * That the sheet, over whatever is under it, ends where the opened page begins, at the height of
     * the page and at the bottom bar's, and that page and bar show from there. Returns that edge.
     * Before the page has moved the sheet is whole, and once it is in whole the sheet is gone: under
     * a side bar too, where the page, already or still, is not.
     */
    private fun assertOpenedPageOverSheet(frame: Int): Float? {
        val edge = leftOf(OPENED) ?: return null
        val pixels = composeRule.onRoot().captureToImage().toPixelMap()
        val ltr = direction == LayoutDirection.Ltr
        val way = abs(edge - insets.first)
        if (way < 0.5f || way > pageWidth - 0.5f) return edge
        val under = if (ltr) edge.roundToInt() - 3 else (edge + pageWidth).roundToInt() + 2
        val over = if (ltr) edge.roundToInt() + 3 else (edge + pageWidth).roundToInt() - 4
        val onPage = pixels.height - BAR - 40
        val onBar = pixels.height - BAR / 2
        if (under in 0 until pixels.width) {
            assertEquals("the sheet beside the page, frame $frame at $edge", Color.Blue, pixels[under, onPage])
            assertEquals("the sheet beside the bar, frame $frame at $edge", Color.Blue, pixels[under, onBar])
        }
        if (over in 0 until pixels.width) {
            assertEquals("the page, frame $frame at $edge", Color.Green, pixels[over, onPage])
            assertEquals("the bar, frame $frame at $edge", Color.Yellow, pixels[over, onBar])
        }
        return edge
    }

    @Test
    fun `the first opening rises`() {
        show()
        val heights = mutableListOf<Float>()
        eachFrame({ course = COURSE }) { place?.sheet?.offset?.takeUnless(Float::isNaN)?.let(heights::add) }

        assertTrue("from below: $heights", heights.first() > 700f)
        assertEquals(400f, heights.last(), 0.5f)
    }

    @Test
    fun `an opened page comes in over the sheet, which stays at its height`() {
        showWithSheet()
        val edges = mutableListOf<Float>()
        eachFrame({ navController.navigate(OPENED) }) { frame ->
            assertOpenedPageOverSheet(frame)?.let(edges::add)
            assertEquals(400f, place!!.sheet.offset, 0.5f)
        }

        assertTrue("seen on the way: $edges", edges.count { it in 20f..380f } > 5)
        assertNull("covered whole, it is gone", leftOf(SHEET))
    }

    @Test
    fun `closing it from elsewhere lets go of the course, under an opened page too`() {
        showWithSheet()
        composeRule.runOnIdle { navController.navigate(OPENED) }
        composeRule.runOnIdle { shownSheet.close() }
        composeRule.runOnIdle { assertNull(course) }
    }

    @Test
    fun `the sheet moves as far as the page it is on`() {
        showWithSheet()
        var moved = 0
        eachFrame({ navController.navigate(OPENED) }) {
            val home = leftOf(HOME)
            val sheet = leftOf(SHEET)
            if (home != null && sheet != null) {
                assertEquals(home, sheet, 1f)
                if (home < -5f) moved++
            }
        }
        assertTrue(moved > 5)
    }

    @Test
    fun `beside a bar on the left, the sheet is cut and moved as the pages are`() = moveBesideBars(60 to 0, LayoutDirection.Ltr)

    @Test
    fun `beside a bar on the right, the sheet is cut and moved as the pages are`() = moveBesideBars(0 to 60, LayoutDirection.Ltr)

    @Test
    fun `right to left beside a bar on the left, the sheet is cut and moved as the pages are`() = moveBesideBars(60 to 0, LayoutDirection.Rtl)

    @Test
    fun `right to left beside a bar on the right, the sheet is cut and moved as the pages are`() = moveBesideBars(0 to 60, LayoutDirection.Rtl)

    /** Opens the page and goes back, the pages [beside] bars, with the sheet whole before and after, and gone between. */
    private fun moveBesideBars(beside: Pair<Int, Int>, direction: LayoutDirection) {
        this.direction = direction
        insets = beside
        showWithSheet(DetentSheetValue.Full)
        assertSheetAcross(shows = true)

        var seen = 0
        val check = { frame: Int ->
            if (assertOpenedPageOverSheet(frame) != null) seen++
            val home = leftOf(HOME)
            val sheet = leftOf(SHEET)
            if (home != null && sheet != null) assertEquals("moved as the page, frame $frame", home - insets.first, sheet, 1f)
        }
        eachFrame({ navController.navigate(OPENED) }, check)
        assertTrue(seen > 10)
        assertSheetAcross(shows = false)

        eachFrame({ navController.popBackStack() }, check)
        assertSheetAcross(shows = true)
    }

    /** Whether the sheet shows at both edges of the window and in its middle, under the side bars too, or at none of them. */
    private fun assertSheetAcross(shows: Boolean) {
        val pixels = composeRule.onRoot().captureToImage().toPixelMap()
        listOf(2, 30, pixels.width / 2, pixels.width - 31, pixels.width - 3).forEach {
            assertEquals("at $it", shows, pixels[it, pixels.height - BAR - 40] == Color.Blue)
        }
    }

    @Test
    fun `bars that change sides during the move leave the sheet cut where the page is`() =
        changedMidMove(before = { insets = 60 to 0 }) { insets = 0 to 60 }

    @Test
    fun `a window folded during the move leaves the sheet gone once covered, and cut where the page is on the way back`() =
        // Compose moves the opened page on by the old width for the rest of the move, so not checked there.
        changedMidMove(before = { insets = 0 to 40 }, checkedOnTheWay = false) { windowWidth = 300 }

    private fun changedMidMove(before: () -> Unit, checkedOnTheWay: Boolean = true, change: () -> Unit) {
        before()
        showWithSheet(DetentSheetValue.Full)
        var seen = 0
        eachFrame({ navController.navigate(OPENED) }) { frame ->
            if (frame == CHANGED_AT) composeRule.runOnUiThread { change(); Snapshot.sendApplyNotifications() }
            // The frame that lays the pages out anew may still draw the old cut; the next may not.
            if (checkedOnTheWay && frame > CHANGED_AT + 1 && (assertOpenedPageOverSheet(frame) ?: -1f) in 20f..380f) seen++
        }
        if (checkedOnTheWay) assertTrue("still on its way after the change: $seen", seen > 2)
        assertNull(leftOf(SHEET))
        assertSheetAcross(shows = false)

        eachFrame({ navController.popBackStack() }) { assertOpenedPageOverSheet(it) }
        assertSheetAcross(shows = true)
        assertEquals(DetentSheetValue.Full, place!!.sheet.currentValue)
        assertEquals(0f, leftOf(SHEET))
    }

    @Test
    fun `right to left, the page comes in from the left all the same`() {
        direction = LayoutDirection.Rtl
        showWithSheet()
        var seen = 0
        eachFrame({ navController.navigate(OPENED) }) { if ((assertOpenedPageOverSheet(it) ?: -400f) in -380f..-20f) seen++ }
        assertTrue(seen > 5)
    }

    @Test
    fun `going back uncovers the sheet as it was left, at half height`() = comesBack(DetentSheetValue.Half, top = 400f)

    @Test
    fun `going back uncovers the sheet as it was left, at full height`() = comesBack(DetentSheetValue.Full, top = 0f)

    private fun comesBack(at: DetentSheetValue, top: Float) {
        showWithSheet(at)
        composeRule.runOnUiThread { place!!.scroll.dispatchRawDelta(300f) }
        composeRule.waitForIdle()
        open()

        val edges = mutableListOf<Float>()
        eachFrame({ navController.popBackStack() }) { frame ->
            assertOpenedPageOverSheet(frame)?.let(edges::add)
            assertEquals("no rise, frame $frame", top, place!!.sheet.offset, 0.5f)
            assertEquals(300, place!!.scroll.value)
        }

        assertTrue("seen on the way: $edges", edges.count { it in 20f..380f } > 5)
        assertEquals(COURSE, course)
        assertEquals(at, place!!.sheet.currentValue)
    }

    private fun back(progress: Float) = BackEventCompat(0f, 400f, progress, BackEventCompat.EDGE_LEFT)

    @Test
    fun `a back gesture uncovers the sheet as far as it is held, and covers it again when called off`() {
        showWithSheet(DetentSheetValue.Full)
        open()
        val dispatcher = composeRule.activity.onBackPressedDispatcher

        composeRule.runOnUiThread { dispatcher.dispatchOnBackStarted(back(0f)) }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { dispatcher.dispatchOnBackProgressed(back(0.5f)) }
        composeRule.waitForIdle()
        val held = assertOpenedPageOverSheet(frame = -1)!!
        assertTrue("held partway: $held", held in 20f..380f)
        assertEquals(0f, place!!.sheet.offset, 0.5f)

        composeRule.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
        composeRule.waitForIdle()
        assertEquals(0f, leftOf(OPENED))
        assertNull(leftOf(SHEET))
        assertEquals(COURSE, course)

        composeRule.runOnUiThread { dispatcher.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(DetentSheetValue.Full, place!!.sheet.currentValue)
        assertEquals(0f, place!!.sheet.offset, 0.5f)
    }

    @Test
    fun `a sheet already closing as the page opens stays closed`() {
        showWithSheet()
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnUiThread {
            val _ = scope.launch { place!!.sheet.hide() }
            navController.navigate(OPENED)
        }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        assertNull(course)
        composeRule.runOnUiThread { navController.popBackStack() }
        composeRule.waitForIdle()
        assertNull(leftOf(SHEET))
    }

    @Test
    fun `a sheet swiped away while the page comes in stays closed`() {
        showWithSheet()
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnUiThread { navController.navigate(OPENED) }
        repeat(3) { composeRule.mainClock.advanceTimeByFrame() }
        composeRule.onRoot().performTouchInput {
            down(Offset(30f, 420f))
            repeat(4) { moveBy(Offset(0f, 60f), delayMillis = 16) }
            up()
        }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        assertNull(course)
    }

    @Test
    fun `a sheet still held on its way out as the page covers it stays closed`() {
        showWithSheet()
        composeRule.onRoot().performTouchInput {
            down(Offset(30f, 420f))
            repeat(10) { moveBy(Offset(0f, 30f), delayMillis = 16) }
        }
        open()

        assertNull(course)
    }

    @Test
    fun `a covered sheet leaves touches and Back to the page`() {
        showWithSheet()
        open()

        composeRule.onRoot().performTouchInput { down(Offset(200f, 600f)); up() }
        composeRule.waitForIdle()
        assertEquals(1, openedTaps)

        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(HOME, navController.currentDestination?.route)
        assertEquals("the sheet is still up", COURSE, course)
    }

    @Test
    fun `Back takes the sheet from full to half and then away, and nothing of the page`() {
        showWithSheet(DetentSheetValue.Full)
        val dispatcher = composeRule.activity.onBackPressedDispatcher
        composeRule.runOnUiThread { dispatcher.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(DetentSheetValue.Half, place!!.sheet.currentValue)

        composeRule.runOnUiThread { dispatcher.onBackPressed() }
        composeRule.waitForIdle()
        assertNull(course)
        assertFalse(composeRule.activity.isFinishing)
    }

    @Test
    fun `no touch gets through to the page behind, one on the scrim closing the sheet`() {
        showWithSheet()
        composeRule.mainClock.autoAdvance = false
        composeRule.onRoot().performTouchInput { down(Offset(200f, 100f)); up() }
        repeat(4) { composeRule.mainClock.advanceTimeByFrame() }
        composeRule.onRoot().performTouchInput { down(Offset(200f, 100f)); up() }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        assertNull(course)
        assertEquals(0, homeTaps)
    }

    @Test
    fun `a second tap on the sheet as the page comes in opens no second page`() {
        showWithSheet()
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithText("Row").performClick()
        repeat(2) { composeRule.mainClock.advanceTimeByFrame() }
        composeRule.onNodeWithTag(HOME, useUnmergedTree = true).assertExists()
        composeRule.onRoot().performTouchInput { down(Offset(8f, 435f)); up() }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        assertEquals(OPENED, navController.currentDestination?.route)
        assertEquals(HOME, navController.previousBackStackEntry?.destination?.route)
    }

    @Test
    fun `the page behind is out of TalkBack's reach while the sheet is up, and the sheet is announced`() {
        show()
        assertEquals(1, composeRule.onAllNodes(hasTestTag(HOME)).fetchSemanticsNodes().size)
        course = COURSE
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(HOME).assertDoesNotExist()
        composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).assertExists()

        open()
        composeRule.onNodeWithTag(OPENED).assertExists()
        composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).assertDoesNotExist()
    }

    @Test
    fun `the keyboard's focus stays in the sheet`() {
        showWithSheet()
        composeRule.runOnUiThread {
            repeat(6) { val _ = focusManager.moveFocus(FocusDirection.Next); assertFalse("next $it", homeFocused) }
            repeat(12) { val _ = focusManager.moveFocus(FocusDirection.Previous); assertFalse("previous $it", homeFocused) }
        }
    }

    @Test
    fun `the sheet counts as up only over its own page`() {
        show()
        assertFalse(CourseSheetPresence.isUp)
        course = COURSE
        composeRule.waitForIdle()
        assertTrue(CourseSheetPresence.isUp)
        open()
        assertFalse(CourseSheetPresence.isUp)
    }

    @Test
    fun `an activity made anew under an opened page still comes back to the sheet as left`() {
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { App() }
        course = COURSE
        composeRule.waitForIdle()
        composeRule.onRoot().performTouchInput { swipeBy(from = 450f, by = -350f) }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { place!!.scroll.dispatchRawDelta(300f) }
        open()

        restoration.emulateSavedInstanceStateRestore()
        eachFrame({ navController.popBackStack() }) {
            val top = place!!.sheet.offset
            assertTrue("no rise: $top", top.isNaN() || abs(top) < 0.5f)
        }

        assertEquals(DetentSheetValue.Full, place!!.sheet.currentValue)
        assertEquals(300, place!!.scroll.value)
    }

    @Test
    fun `another course starts at the top and half height`() {
        showWithSheet(DetentSheetValue.Full)
        composeRule.runOnUiThread { place!!.scroll.dispatchRawDelta(300f) }
        course = null
        composeRule.waitForIdle()
        course = "CS2012701"
        composeRule.waitForIdle()

        assertEquals(DetentSheetValue.Half, place!!.sheet.currentValue)
        assertEquals(0, place!!.scroll.value)
    }

    private companion object {
        const val HOME = "home"
        const val OPENED = "opened"
        const val SHEET = "sheet"
        const val COURSE = "CS1001301"
        const val BAR = 80
        const val FRAMES = 40
        const val CHANGED_AT = 6
    }
}
