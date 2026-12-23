package org.ntust.app.tigerduck.ui.screen.coursemoodle

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.AppConstants
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.moodle.MoodleCacheContext
import org.ntust.app.tigerduck.data.moodle.MoodleCachePort
import org.ntust.app.tigerduck.data.moodle.MoodleCourseStore
import org.ntust.app.tigerduck.data.moodle.StubMoodleCourseApi
import org.ntust.app.tigerduck.data.moodle.testFile
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseMaterials
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseSummary
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterial
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterialSection
import org.ntust.app.tigerduck.network.model.moodle.MoodlePageText
import org.ntust.app.tigerduck.network.moodle.MoodleCourseApi
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Type

/**
 * The Materials page's search, as iOS's: a pull at the list's top reveals its field, which stays
 * while it has the focus or holds text and folds on a scroll otherwise; what it holds filters the
 * sections, and a query nothing holds says so. The pull still refreshes, and a search the reader
 * began keeps the list from moving to this week.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = MoodleListPullTest.App::class, qualifiers = "w400dp-h800dp-xxhdpi")
class MoodleMaterialsSearchUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() = scope.cancel()

    private val density get() = composeRule.activity.resources.displayMetrics.density

    private fun text(value: String) = MoodlePageText("<p>$value</p>", value, false, emptyList(), null)

    private fun link(id: Int, name: String) = MoodleMaterial(id, id, MoodleMaterial.URL, name, emptyList(), "https://www.example.com/$id")

    /** A short course of a few kinds of item, then a run of weeks of slides to scroll through. */
    private val course = MoodleCourseMaterials(
        listOf(
            MoodleMaterialSection(
                1, "General",
                listOf(MoodleMaterial(11, 11, MoodleMaterial.RESOURCE, "Syllabus", listOf(testFile("syllabus.pdf")), null)),
                0,
            ),
            MoodleMaterialSection(
                2, "Week 2",
                listOf(
                    MoodleMaterial(
                        31, 31, MoodleMaterial.FOLDER, "Lab files",
                        listOf(testFile("lab1.zip"), testFile("lab1-solution.pdf"), testFile("readme.txt")), null,
                    ),
                    MoodleMaterial(33, 33, MoodleMaterial.LABEL, "Quiz", emptyList(), null, text("Quiz moves to Friday")),
                ),
                2,
                summary = text("Bring a calculator"),
            ),
        ) + (3..40).map { week -> MoodleMaterialSection(100 + week, "Week $week", listOf(link(900 + week, "Slides $week")), week) },
    )

    private val today = AppClock.instant().atZone(AppConstants.TAIPEI_ZONE).toLocalDate()

    /** A weekly course started seven weeks ago, so today is in its eighth week. */
    private val weeklyCourse = MoodleCourseSummary(
        "", "", emptyList(), "weeks",
        today.minusWeeks(7).atStartOfDay(AppConstants.TAIPEI_ZONE).toEpochSecond(),
    )

    /** Seventeen weeks of slides, the first named General. */
    private val weeks = MoodleCourseMaterials(
        (0..16).map { week -> MoodleMaterialSection(100 + week, if (week == 0) "General" else "Week $week", listOf(link(9000 + week, "Slides $week")), week) },
    )

    /** A course whose [materials] are on the device; a summary fetch waits for [summaryGate]. */
    private fun store(
        materials: MoodleCourseMaterials,
        summary: MoodleCourseSummary = MoodleCourseSummary.EMPTY,
        summaryGate: CompletableDeferred<Unit>? = null,
    ): MoodleCourseStore {
        val api = object : StubMoodleCourseApi() {
            override suspend fun functions() = setOf(MoodleCourseApi.CONTENTS_FUNCTION, MoodleCourseApi.COURSES_FUNCTION)
            override suspend fun materials(courseId: Int, shown: MoodleCourseMaterials?) = materials
            override suspend fun summary(courseId: Int): MoodleCourseSummary {
                summaryGate?.await()
                return summary
            }
        }
        val cache = object : MoodleCachePort {
            @Suppress("UNCHECKED_CAST")
            override suspend fun <T> load(type: Type, name: String): Pair<T, Long>? =
                (if (name == "courses/5/materials") materials to System.currentTimeMillis() else null) as Pair<T, Long>?
            override suspend fun save(value: Any, fetchedAtMs: Long, name: String) = Unit
        }
        return MoodleCourseStore(5, emptyList(), emptyList(), api, MoodleCacheContext("B1", cache, { true }), scope)
    }

    private fun show(store: MoodleCourseStore) {
        composeRule.setContent { MaterialsList(store, rememberMoodleFileOpener(store, ""), browserPreference = "") }
        composeRule.waitUntil(5_000) { shows("General") }
        composeRule.waitForIdle()
    }

    private fun shows(label: String) = composeRule.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()

    private fun showsRow(label: String) = composeRule.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty()

    /** The search field, by its editable text, which it has whatever it holds. */
    private fun field(): SemanticsNodeInteraction = composeRule.onAllNodes(hasSetTextAction()).onFirst()

    private fun assertFieldHidden() {
        val fields = composeRule.onAllNodes(hasSetTextAction())
        if (fields.fetchSemanticsNodes().isNotEmpty()) fields.onFirst().assertIsNotDisplayed()
    }

    /** A finger drags the list [distanceDp] down from near its top and lets go. */
    private fun pull(distanceDp: Float = 120f) {
        composeRule.onRoot().performTouchInput {
            down(Offset(centerX, 200f * density))
            repeat(20) { moveBy(Offset(0f, distanceDp / 20 * density), delayMillis = 16) }
            up()
        }
        composeRule.waitForIdle()
    }

    private fun search(query: String) {
        pull()
        field().performTextInput(query)
        composeRule.waitForIdle()
    }

    /**
     * The header of the first section the list shows: of the section headers on screen, the
     * highest. Not merely one near the top, which a jump a section short would pass too.
     */
    private fun firstShownHeader(): String? {
        val listTop = composeRule.onNode(hasScrollToIndexAction()).fetchSemanticsNode().boundsInRoot.top
        return composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            .fetchSemanticsNodes()
            .filter { it.boundsInRoot.height > 0f && it.boundsInRoot.bottom > listTop }
            .minByOrNull { it.boundsInRoot.top }
            ?.config?.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
    }

    /** What of the nodes labelled [label], by text or description, shows inside the list. */
    private fun shownInList(label: String): Boolean {
        val listTop = composeRule.onNode(hasScrollToIndexAction()).fetchSemanticsNode().boundsInRoot.top
        return composeRule.onAllNodes(hasText(label) or hasContentDescription(label), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .any { it.boundsInRoot.height > 0f && it.boundsInRoot.bottom > listTop }
    }

    /**
     * The list opens at the section headed [label]: its header is the first on screen and sits at
     * the list's top padding, with nothing of [above], the section before it, showing. A jump that
     * landed part way through that section would leave its rows above the header.
     */
    private fun assertTopHeader(label: String, vararg above: String) {
        assertEquals("the first section shown", label, firstShownHeader())
        val listTop = composeRule.onNode(hasScrollToIndexAction()).fetchSemanticsNode().boundsInRoot.top
        val headerTop = composeRule.onNodeWithText(label).fetchSemanticsNode().boundsInRoot.top
        assertEquals("$label's header at the list's top padding", listTop + 12f * density, headerTop, 1f * density)
        above.forEach { assertTrue("$it shows above $label", !shownInList(it)) }
    }

    @Test
    fun `the field waits hidden until a pull at the list's top reveals it, without the keyboard`() {
        show(store(course))
        assertFieldHidden()

        pull()

        field().assertIsDisplayed()
        field().assertIsNotFocused()
    }

    @Test
    fun `what the field holds filters the sections and the items in them`() {
        show(store(course))

        search("solution")

        assertTrue(showsRow("lab1-solution.pdf"))
        assertTrue("its section's header", shows("Week 2"))
        composeRule.onNodeWithContentDescription("Lab files")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "1"))
        assertTrue("its other files go", !showsRow("readme.txt") && !showsRow("lab1.zip"))
        assertTrue("so do other sections", !shows("General") && !shows("Week 3"))
    }

    @Test
    fun `a label's text finds its row, case aside, and leaves the section's summary out`() {
        show(store(course))

        search("FRIDAY")

        assertTrue(showsRow("Quiz moves to Friday"))
        assertTrue(!showsRow("Bring a calculator") && !showsRow("Lab files"))
    }

    @Test
    fun `a query nothing holds says there are no matches, and clearing it brings the sections back`() {
        show(store(course))
        val none = composeRule.activity.getString(R.string.desktop_bulletins_no_matches)

        search("microscope")

        composeRule.onNodeWithText(none).assertIsDisplayed()
        assertTrue(!shows("General") && !shows("Week 2"))

        field().performTextClearance()
        composeRule.waitForIdle()

        assertTrue(!shows(none) && shows("General"))
    }

    @Test
    fun `a query of marks alone says there are no matches`() {
        show(store(course))

        search("\u0301")

        composeRule.onNodeWithText(composeRule.activity.getString(R.string.desktop_bulletins_no_matches)).assertIsDisplayed()
        assertTrue(!shows("General") && !shows("Week 2"))
    }

    @Test
    fun `a revealed field with nothing in it folds as the list scrolls`() {
        show(store(course))
        pull()
        field().assertIsDisplayed()

        composeRule.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() }
        composeRule.waitForIdle()

        assertFieldHidden()
    }

    @Test
    fun `a field holding text stays as the list scrolls, its keyboard put away`() {
        show(store(course))
        search("slides")
        field().performImeAction()
        composeRule.waitForIdle()
        field().assertIsNotFocused()

        composeRule.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() }
        composeRule.waitForIdle()

        field().assertIsDisplayed()
    }

    @Test
    fun `a changed query's sections start at the top, wherever the list was`() {
        show(store(course))
        search("slides")
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(20)
        composeRule.waitForIdle()

        field().performTextInput(" 1")
        composeRule.waitForIdle()

        assertTopHeader("Week 10")
    }

    private var refreshes = 0

    /** The list in its page, as the screen shows it, under the pull to refresh; a refresh counts in [refreshes]. */
    private fun showInPage() {
        val store = store(course)
        composeRule.setContent {
            MoodleListScaffold(title = "Materials", onBack = {}, moodlePath = null, refresh = { refreshes++ }) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) { MaterialsList(store, rememberMoodleFileOpener(store, ""), browserPreference = "") }
            }
        }
        composeRule.waitUntil(5_000) { shows("General") }
        composeRule.waitForIdle()
    }

    /** A finger comes down on the search field and drags [distanceDp] down, or up for a negative one, and lets go. */
    private fun dragFromField(distanceDp: Float) {
        field().performTouchInput {
            down(center)
            repeat(20) { moveBy(Offset(0f, distanceDp / 20 * density), delayMillis = 16) }
            up()
        }
        composeRule.waitForIdle()
    }

    /** The field pinned open by a query that leaves a long list, its keyboard put away. */
    private fun pinnedBySlides() {
        search("slides")
        field().performImeAction()
        composeRule.waitForIdle()
        field().assertIsNotFocused()
    }

    private fun headerTop(label: String) = composeRule.onNodeWithText(label).fetchSemanticsNode().boundsInRoot.top

    @Test
    fun `one long pull on the page reveals the field and still refreshes`() {
        showInPage()

        pull(distanceDp = 400f)

        assertEquals(1, refreshes)
        field().assertIsDisplayed()
    }

    @Test
    fun `a pull that starts on the field refreshes, as one on the list does`() {
        showInPage()
        pinnedBySlides()

        dragFromField(400f)

        assertEquals(1, refreshes)
        field().assertIsDisplayed()
    }

    @Test
    fun `a tap on the revealed field still takes the keyboard`() {
        show(store(course))
        pull()

        field().performClick()
        composeRule.waitForIdle()

        field().assertIsFocused()
    }

    @Test
    fun `a drag up that starts on the field scrolls the list under it`() {
        showInPage()
        pinnedBySlides()
        val before = headerTop("Week 3")

        dragFromField(-200f)

        assertTrue("the list moved up", !shows("Week 3") || headerTop("Week 3") < before - 100f * density)
        field().assertIsDisplayed()
        assertEquals(0, refreshes)
    }

    @Test
    fun `a pull that only reveals the field still lets the list open at this week`() {
        val gate = CompletableDeferred<Unit>()
        show(store(weeks, weeklyCourse, summaryGate = gate))
        pull()

        gate.complete(Unit)
        composeRule.waitUntil(5_000) { firstShownHeader() == "Week 8" }
        composeRule.waitForIdle()

        assertTopHeader("Week 8", "Week 7", "Slides 7")
        assertFieldHidden()
    }

    @Test
    fun `a search begun before this week is found keeps the list where the search left it`() {
        val gate = CompletableDeferred<Unit>()
        val store = store(weeks, weeklyCourse, summaryGate = gate)
        show(store)
        search("slides")

        gate.complete(Unit)
        composeRule.waitUntil(5_000) { store.summary.state.value.value != null }
        composeRule.waitForIdle()

        assertTopHeader("General")
        field().assertIsDisplayed()
    }
}
