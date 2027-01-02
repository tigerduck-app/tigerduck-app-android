package org.ntust.app.tigerduck.ui.screen.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.model.AppFeature.CALENDAR
import org.ntust.app.tigerduck.data.model.AppFeature.CLASS_TABLE
import org.ntust.app.tigerduck.data.model.AppFeature.HOME
import org.ntust.app.tigerduck.data.model.AppFeature.LIBRARY
import org.ntust.app.tigerduck.data.model.AppFeature.SCHOOL_MAIL
import org.ntust.app.tigerduck.ui.screen.settings.tabeditor.BAR_TAG
import org.ntust.app.tigerduck.ui.screen.settings.tabeditor.TILE_TAG
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Customize bottom bar over the stored tabs, which another device may change while it is open. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp")
class TabEditorContentTest {

    @get:Rule
    val rule = createComposeRule()

    private var tabs by mutableStateOf(listOf(HOME, CLASS_TABLE, SCHOOL_MAIL))
    private val stored = mutableListOf<List<AppFeature>>()

    private fun show() = rule.setContent {
        MaterialTheme {
            TabEditorContent(tabs, onTabs = { tabs = it; stored += it }, onHaptic = {}, onBack = {}, showExample = false)
        }
    }

    private fun tap(tag: String) {
        rule.onNodeWithTag(tag).performClick()
        rule.waitForIdle()
    }

    @Test
    fun `tabs another device changed show in the open editor, and selecting a tile stores nothing over them`() {
        show()
        val synced = listOf(HOME, LIBRARY)
        rule.runOnIdle { tabs = synced }

        tap(TILE_TAG + CALENDAR.id)
        assertEquals("a selection is no change", emptyList<List<AppFeature>>(), stored)
        assertEquals(synced, tabs)

        tap(BAR_TAG + LIBRARY.id)
        assertEquals("the change is made on the tabs as they are now", listOf(listOf(HOME, CALENDAR)), stored)
    }

    @Test
    fun `a tab selected as the tabs change is put somewhere on the new ones`() {
        show()
        tap(TILE_TAG + CALENDAR.id)
        rule.runOnIdle { tabs = listOf(HOME, LIBRARY) }
        tap(BAR_TAG + HOME.id)
        assertEquals(listOf(listOf(CALENDAR, LIBRARY)), stored)
    }
}
