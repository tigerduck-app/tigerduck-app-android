package org.ntust.app.tigerduck.ui.screen.penpals

import android.app.Application
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.network.backend.BackendError
import org.ntust.app.tigerduck.network.backend.BackendException
import org.ntust.app.tigerduck.penpal.FakePenPalBackend
import org.ntust.app.tigerduck.penpal.PenPalChanges
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.penPal
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.replaceIosArg
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.UnknownHostException

/** Ending a pairing from the class table's menu, as iOS's ClassTablePersonDialogs. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PersonRemovalPromptsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = JvmContext()
    private val file get() = File(context.noBackupFilesDir, "imported_class_tables.json")
    private val list = ImportedClassTableStore({ file }, { "B11300000" }, Dispatchers.Unconfined)
    private val backend = FakePenPalBackend()
    private val signIn = SignInSeries().current
    private val viewModel = PenPalEndViewModel(
        PenPalChanges(backend, covers = { it.isDemo }, store = list, readListAgain = {}),
        { signIn }, { true }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
    )
    private var asking by mutableStateOf<ImportedPerson?>(penPal(MING, nickname = "阿明"))

    private val deleted = mutableListOf<String>()

    private fun string(id: Int) = composeRule.activity.getString(id)

    private fun show() {
        runBlocking { list.update(signIn) { listOf(penPal(MING, nickname = "阿明")) } }
        composeRule.setContent { MaterialTheme { PersonRemovalPrompts(asking, onDelete = { deleted += it.id }, onDone = { asking = null }, viewModel = viewModel) } }
        composeRule.onNodeWithText(string(R.string.pen_pal_end_confirm).replaceIosArg(1, "阿明")).assertExists()
    }

    private fun assertHeld(vararg ids: String) = composeRule.runOnIdle { assertEquals(ids.toList(), list.tables.value.people.map { it.id }) }

    @Test
    fun `Cancel keeps the pen pal and sends nothing`() {
        backend.answer("end $MING") { error("sent") }
        show()
        composeRule.onNodeWithText(string(R.string.action_cancel)).performClick()

        assertHeld(MING)
        composeRule.runOnIdle {
            assertNull(asking)
            assertNull(viewModel.failure.value)
        }
    }

    @Test
    fun `Remove ends the pairing, and the pen pal leaves the list`() {
        backend.answer("end $MING") { }
        show()
        composeRule.onNodeWithText(string(R.string.action_remove)).performClick()

        assertHeld()
        composeRule.runOnIdle { assertNull(asking) }
    }

    @Test
    fun `Remove and block blocks the student too`() {
        backend.answer("end $MING blocking") { }
        backend.answer("refuse B11300009 blocking") { }
        show()
        composeRule.onNodeWithText(string(R.string.pen_pal_end_and_block)).performClick()

        assertHeld()
        composeRule.runOnIdle { assertEquals(listOf("end $MING blocking", "refuse B11300009 blocking"), backend.requests) }
    }

    @Test
    fun `an end that did not go through keeps the pen pal and says why`() {
        backend.answer("end $MING") { throw UnknownHostException("Unable to resolve host") }
        show()
        composeRule.onNodeWithText(string(R.string.action_remove)).performClick()

        assertHeld(MING)
        composeRule.onNodeWithText(string(R.string.error_network_unavailable)).assertExists()
        composeRule.onNodeWithText(string(R.string.action_got_it)).performClick()
        composeRule.onNodeWithText(string(R.string.error_network_unavailable)).assertDoesNotExist()

        backend.answer("end $MING") { throw BackendException(BackendError(503, null), "pen pal request failed: HTTP 503") }
        asking = penPal(MING, nickname = "阿明")
        composeRule.onNodeWithText(string(R.string.action_remove)).performClick()
        composeRule.onNodeWithText(string(R.string.pen_pal_end_failed)).assertExists()
        assertHeld(MING)
    }

    @Test
    fun `someone who is no pen pal is only deleted here`() {
        backend.answer("end $MING") { error("sent") }
        asking = penPal(MING, nickname = "阿明").copy(penPal = null)
        composeRule.setContent {
            MaterialTheme { PersonRemovalPrompts(asking, onDelete = { deleted += it.id }, onDone = { asking = null }, viewModel = viewModel) }
        }
        composeRule.onNodeWithText(string(R.string.class_table_remove_confirm).replaceIosArg(1, "阿明")).assertExists()
        composeRule.onNodeWithText(string(R.string.action_remove)).performClick()

        composeRule.runOnIdle {
            assertEquals(listOf(MING), deleted)
            assertNull(asking)
            assertNull(viewModel.failure.value)
        }
    }

    @Test
    fun `a pen pal's end goes once, and another's asked meanwhile goes after it`() {
        val answer = CompletableDeferred<Unit>()
        backend.answer("end $MING") { answer.await() }
        backend.answer("end other") { }
        show()
        runBlocking { list.update(signIn) { listOf(penPal(MING), penPal("other")) } }
        composeRule.runOnIdle {
            assertNotNull(viewModel.end(penPal(MING), blocking = false))
            assertNull(viewModel.end(penPal(MING), blocking = false))
        }
        asking = penPal("other", nickname = "小華")
        composeRule.onNodeWithText(string(R.string.action_remove)).performClick()
        assertHeld(MING, "other")

        composeRule.runOnIdle { answer.complete(Unit) }
        assertHeld()
    }
}
