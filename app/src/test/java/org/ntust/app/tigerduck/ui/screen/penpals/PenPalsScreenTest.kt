package org.ntust.app.tigerduck.ui.screen.penpals

import android.app.Application
import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.academic.AcademicCalendar
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.penpal.DemoPenPalBlocks
import org.ntust.app.tigerduck.penpal.FakePenPalBackend
import org.ntust.app.tigerduck.penpal.OwnPenPalLink
import org.ntust.app.tigerduck.penpal.PenPalChanges
import org.ntust.app.tigerduck.penpal.PenPalClasses
import org.ntust.app.tigerduck.penpal.PenPalLinkModel
import org.ntust.app.tigerduck.penpal.PenPalLinkStore
import org.ntust.app.tigerduck.penpal.PenPalRefusal
import org.ntust.app.tigerduck.penpal.PenPalRefusedException
import org.ntust.app.tigerduck.penpal.PenPalRequestLists
import org.ntust.app.tigerduck.penpal.PenPalRequestStore
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.HUA
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.PAIRED
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.imported
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.penPal
import org.ntust.app.tigerduck.penpal.PenPalsPageOrder
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.ntust.app.tigerduck.ui.component.PAST_HALF_WAY
import org.ntust.app.tigerduck.ui.component.TO_THE_EDGE
import org.ntust.app.tigerduck.ui.component.swipeAcross
import org.ntust.app.tigerduck.util.replaceIosArg
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant

/** The pen pals page, as iOS's PenPalsView: the cards in the page's order, and the ways to a new pen pal. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h1200dp")
class PenPalsScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val backend = FakePenPalBackend()
    private val signIn = SignInSeries().current
    private val list = ImportedClassTableStore({ File(context.filesDir, "people.json") }, { "B11300000" }, Dispatchers.Unconfined)
    private val order = PenPalsPageOrder(context.getSharedPreferences("pen_pals_page", 0), { false })
    private val requests =
        PenPalRequestStore(context.getSharedPreferences("pen_pal_requests", 0), backend, DemoPenPalBlocks(), { false }, { null }, {})
    private val links = PenPalLinkStore(context.getSharedPreferences("pen_pal_link", 0), backend, scope)
    private val signedIn = MutableStateFlow(true)
    private val synced = mutableListOf<SignIn>()
    private val reads = mutableListOf<SignIn>()
    private val done = mutableListOf<String>()

    private fun string(id: Int) = composeRule.activity.getString(id)

    private val ming = penPal(MING, nickname = "阿明", pairedAt = PAIRED)
    private val hua = penPal(HUA, nickname = "小華", pairedAt = PAIRED.plusSeconds(60))

    private fun showPage(vararg people: ImportedPerson = arrayOf(hua, ming, imported("Lin")), paused: Boolean = false) {
        runBlocking { list.update(signIn) { people.toList() } }
        val viewModel = PenPalsViewModel(
            list, order, { synced += it }, MutableStateFlow(paused),
            PenPalClasses({ "1151" }, { AcademicCalendar.EMPTY }, { CourseChanges.EMPTY }), requests,
            link = { PenPalLinkModel(it, "B11300000", links, { false }, { null }) },
            read = { reads += it }, signedIn = signedIn, signIn = { signIn }, scope = scope,
        )
        val removal = PenPalEndViewModel(PenPalChanges(backend, { false }, list, {}), { signIn }, { true }, scope)
        val navigation = PenPalsNavigation(
            openPenPal = { done += "open $it" }, openRequests = { done += "requests" }, openBlocked = { done += "blocked" },
            showCode = { done += "code" }, scan = { done += "scan" }, openSignIn = { done += "sign in" },
        )
        composeRule.setContent { MaterialTheme { PenPalsScreen(navigation, viewModel, removal, noPictures()) } }
        composeRule.waitForIdle()
    }

    private fun tap(id: Int) {
        composeRule.onNodeWithText(string(id)).performClick()
        composeRule.waitForIdle()
    }

    private fun tapIcon(id: Int) {
        composeRule.onNodeWithContentDescription(string(id)).performClick()
        composeRule.waitForIdle()
    }

    private fun card(name: String) = composeRule.onNode(hasDescription { it.startsWith(name) })

    private fun hasDescription(matches: (String) -> Boolean) = SemanticsMatcher("content description") { node ->
        node.config.getOrElseNullable(SemanticsProperties.ContentDescription) { null }.orEmpty().any(matches)
    }

    private fun top(name: String) = card(name).fetchSemanticsNode().boundsInRoot.top

    /** TalkBack's action [id] on [name]'s card. */
    private fun act(name: String, id: Int) {
        val action = card(name).fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == string(id) }
        composeRule.runOnUiThread { action.action() }
        composeRule.waitForIdle()
    }

    @Test
    fun `the cards are the pen pals alone, oldest pairing first, and a tap opens one`() {
        showPage()

        assertEquals(true, top("阿明") < top("小華"))
        composeRule.onNode(hasDescription { it.startsWith("Lin") }).assertDoesNotExist()
        card("小華").performClick()

        assertEquals(listOf("open $HUA"), done)
        assertEquals("read as the page comes on screen", listOf(signIn), reads)
    }

    @Test
    fun `a card moved stays there, and the order is sent`() {
        showPage()

        act("小華", R.string.desktop_settings_sidebar_move_up)

        assertEquals(true, top("小華") < top("阿明"))
        assertEquals(listOf(HUA, MING), order.stored.value.order?.value)
        assertEquals(listOf(signIn), synced)
        val first = card("小華").fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }
        assertEquals(listOf(string(R.string.pen_pal_end), string(R.string.desktop_settings_sidebar_move_down)), first)
    }

    @Test
    fun `a card dragged past another stays there, and one held still leaves an order synced meanwhile`() {
        showPage()
        card("阿明").performTouchInput { down(center); advanceEventTime(1_000); moveBy(Offset(0f, height * 1.2f)); up() }
        composeRule.waitForIdle()
        assertEquals(listOf(HUA, MING), order.stored.value.order?.value)
        assertEquals(1, synced.size)

        card("小華").performTouchInput { down(center); advanceEventTime(1_000); moveBy(Offset(0f, 1f)) }
        composeRule.runOnIdle { order.set(listOf(MING, HUA), list.tables.value.people, signIn) }
        card("小華").performTouchInput { up() }
        composeRule.waitForIdle()

        assertEquals(listOf(MING, HUA), order.stored.value.order?.value)
        assertEquals(1, synced.size)
        assertEquals("the hold opens no page", emptyList<String>(), done)
    }

    @Test
    fun `a paused pen pal says so`() {
        showPage(paused = true)

        composeRule.onNode(hasDescription { it == "阿明, " + string(R.string.a11y_pen_pal_paused) }).assertExists()
    }

    @Test
    fun `removing a pen pal is asked first`() {
        backend.answer("end $MING") { }
        showPage()

        act("阿明", R.string.pen_pal_end)
        composeRule.onNodeWithText(string(R.string.pen_pal_end_confirm).replaceIosArg(1, "阿明")).assertExists()
        assertEquals(emptyList<String>(), backend.requests)
        tap(R.string.action_remove)

        composeRule.onNode(hasDescription { it.startsWith("阿明") }).assertDoesNotExist()
    }

    @Test
    fun `a card swiped to the edge asks to remove the pen pal, and half way asks nothing`() {
        showPage()
        val question = string(R.string.pen_pal_end_confirm).replaceIosArg(1, "阿明")

        card("阿明").swipeAcross(-PAST_HALF_WAY)
        composeRule.waitForIdle()
        composeRule.onNodeWithText(question).assertDoesNotExist()
        card("阿明").swipeAcross(-TO_THE_EDGE)
        composeRule.waitForIdle()

        composeRule.onNodeWithText(question).assertExists()
        assertEquals(emptyList<String>(), backend.requests)
    }

    @Test
    fun `the requests button is there while one waits, with their number`() {
        showPage()
        composeRule.onNodeWithContentDescription(string(R.string.pen_pal_requests_title)).assertDoesNotExist()

        backend.answer("requests") {
            PenPalRequestLists(listOf(PenPalRequestLists.Received("r", PenPalStudent("B11300001", null), Instant.EPOCH, false)), emptyList())
        }
        runBlocking { requests.load(signIn) }
        composeRule.waitForIdle()

        val button = composeRule.onNodeWithContentDescription(string(R.string.pen_pal_requests_title))
        assertEquals("1", button.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        button.performClick()
        assertEquals(listOf("requests"), done)
    }

    @Test
    fun `the add menu shows the code, scans, and copies the link`() {
        showPage()
        tapIcon(R.string.pen_pal_add_title)
        tap(R.string.pen_pal_my_code)
        tapIcon(R.string.pen_pal_add_title)
        tap(R.string.action_scan)
        assertEquals(listOf("code", "scan"), done)

        backend.answer("link") { OwnPenPalLink("HTTPS://SHARE.TIGERDUCK.APP/PENPAL/$CODE", PenPalStudent("B11300000", null)) }
        tapIcon(R.string.pen_pal_add_title)
        tap(R.string.pen_pal_link_copy)

        val copied = context.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        assertEquals("https://share.tigerduck.app/PENPAL/$CODE", copied)
    }

    private fun send(typed: String) {
        tapIcon(R.string.pen_pal_add_title)
        tap(R.string.pen_pal_add_by_student_id)
        composeRule.onNodeWithText(string(R.string.action_send)).assertIsNotEnabled()
        composeRule.onNode(hasSetTextAction()).performTextInput(typed)
        tap(R.string.action_send)
    }

    @Test
    fun `a request by student ID goes in capitals, and the requests page opens`() {
        backend.answer("request B11300009") { null }
        backend.answer("requests") { PenPalRequestLists(emptyList(), emptyList()) }
        showPage()

        send(" b11300009 ")

        assertEquals(listOf("request B11300009", "requests"), backend.requests)
        assertEquals(listOf("requests"), done)
    }

    @Test
    fun `what is no student ID, the student's own and a refusal are told apart`() {
        showPage()
        send("1234")
        composeRule.onNodeWithText(string(R.string.pen_pal_student_id_invalid)).assertExists()
        tap(R.string.action_got_it)

        backend.answer("request B11300000") { throw PenPalRefusedException(PenPalRefusal.OWN_CODE, 409) }
        send("B11300000")
        composeRule.onNodeWithText(string(R.string.pen_pal_student_id_own)).assertExists()
        tap(R.string.action_got_it)

        backend.answer("request B11300009") { throw PenPalRefusedException(PenPalRefusal.BLOCKED_BY_ME, 409) }
        send("B11300009")
        composeRule.onNodeWithText(string(R.string.pen_pal_blocked_by_me)).assertExists()
        assertEquals(emptyList<String>(), done)
    }

    @Test
    fun `the menu opens the requests and the blocked students, and resets the link once confirmed`() {
        backend.answer("reset-link") { OwnPenPalLink("L", PenPalStudent("B11300000", null)) }
        showPage()
        tapIcon(R.string.action_more_actions)
        tap(R.string.pen_pal_requests_title)
        tapIcon(R.string.action_more_actions)
        tap(R.string.pen_pal_blocked_title)
        assertEquals(listOf("requests", "blocked"), done)

        tapIcon(R.string.action_more_actions)
        tap(R.string.pen_pal_link_reset)
        assertEquals(0, backend.count("reset-link"))
        tap(R.string.pen_pal_link_reset_confirm)

        assertEquals(1, backend.count("reset-link"))
        assertEquals("L", links.own.value?.link)
    }

    @Test
    fun `with no pen pal the page says so, and signed out it offers the sign-in alone`() {
        showPage(imported("Lin"))
        composeRule.onNodeWithText(string(R.string.pen_pal_list_empty)).assertExists()

        signedIn.value = false
        composeRule.waitForIdle()

        composeRule.onNodeWithText(string(R.string.pen_pal_list_empty)).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(string(R.string.pen_pal_add_title)).assertDoesNotExist()
        tap(R.string.onboarding_sign_in_button)
        assertEquals(listOf("sign in"), done)
    }

    private companion object {
        const val CODE = "0123456789ABCDEFGHJKMNPQRS"
    }
}
