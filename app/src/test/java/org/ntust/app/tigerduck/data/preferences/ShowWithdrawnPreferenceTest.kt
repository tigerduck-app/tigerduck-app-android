package org.ntust.app.tigerduck.data.preferences

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.util.JvmContext

/** "Show withdrawn courses": off until the user turns it on, and off again after a full reset. */
class ShowWithdrawnPreferenceTest {

    private val context = JvmContext()
    private val prefs = AppPreferences(context)

    @Test
    fun `withdrawn courses are not shown by default`() {
        assertFalse(prefs.showWithdrawnCourses.value)
        assertFalse(prefs.showWithdrawnCourses.flow.value)
    }

    @Test
    fun `the choice reaches the flow, is kept under its own key and goes with a full reset`() {
        prefs.showWithdrawnCourses.value = true

        assertTrue(prefs.showWithdrawnCourses.flow.value)
        assertEquals(true, context.getSharedPreferences("tigerduck_prefs", Context.MODE_PRIVATE).all["showWithdrawnCourses"])
        assertTrue(AppPreferences(context).showWithdrawnCourses.value)

        prefs.clearAllPrefs()
        assertFalse(prefs.showWithdrawnCourses.flow.value)
    }
}
