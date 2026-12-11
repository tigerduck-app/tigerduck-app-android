// The 訂閱社團 sheet's search field, tapped with the sheet at half height and the keyboard brought up
// over the sheet's window as the system does: the sheet comes up in full, as the Add course sheet
// does, so the keyboard covers neither the field nor the top of its results.

package org.ntust.app.tigerduck.ui.screen.classtable.clubs

import android.app.Application
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.clubs.CountedClubStores
import org.ntust.app.tigerduck.clubs.FakeClubServer
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class, qualifiers = "en-w393dp-h851dp")
class ClubSubscribeSheetKeyboardTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private lateinit var counted: CountedClubStores
    private lateinit var clubs: ClassTableClubsViewModel

    @Before
    fun setUp() {
        // No directory queued: the sheet's fetch fails, and the list shows why under the field.
        counted = CountedClubStores(RuntimeEnvironment.getApplication(), FakeClubServer())
        clubs = testClubsViewModel(counted, scope)
    }

    @After
    fun tearDown() {
        clubs.viewModelScope.cancel()
        scope.cancel()
        counted.close()
    }

    @Test
    fun `the search field, tapped at half height, comes up above the keyboard`() {
        composeRule.setContent { TigerDuckAppTheme(darkTheme = false) { ClubSubscribeSheet(clubs, onDismiss = {}) } }
        composeRule.waitForIdle()
        val window = sheetWindow()
        assertTrue("the sheet didn't open at half height", field().top >= window.decorView.height / 2f)

        composeRule.onNode(hasSetTextAction()).performClick()
        val keyboardTop = showKeyboard(window, heightDp = 300f)

        val field = composeRule.onNode(hasSetTextAction()).fetchSemanticsNode()
        val shown = field.boundsInWindow
        // A field clipped out of sight has empty bounds, which sit above any keyboard.
        assertEquals("the search field is cut off", field.size.height.toFloat(), shown.height, 0.5f)
        assertTrue("the keyboard covers the search field: its bottom at ${shown.bottom}, the keyboard's top at $keyboardTop", shown.bottom <= keyboardTop + 0.5f)
    }

    private fun field(): Rect = composeRule.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInWindow

    private fun sheetWindow(): Window = checkNotNull(ShadowDialog.getLatestDialog()?.window) { "the sheet has no window" }

    /**
     * Opens a soft keyboard [heightDp] high over the sheet's [window], as the system would, and
     * returns where its top edge is in the window.
     */
    private fun showKeyboard(window: Window, heightDp: Float): Float {
        val height = (heightDp * RuntimeEnvironment.getApplication().resources.displayMetrics.density).toInt()
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, height))
            .setVisible(WindowInsetsCompat.Type.ime(), true)
            .build()
        composeRule.runOnUiThread { ViewCompat.dispatchApplyWindowInsets(window.decorView, insets) }
        composeRule.waitForIdle()
        return (window.decorView.height - height).toFloat()
    }
}
