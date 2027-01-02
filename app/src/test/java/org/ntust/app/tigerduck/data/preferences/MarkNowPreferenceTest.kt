package org.ntust.app.tigerduck.data.preferences

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.util.JvmContext

/** The class table's "Mark current time" switch: on until turned off, kept, and back on at a full reset. */
class MarkNowPreferenceTest {
    private val context: Context = JvmContext()

    @Test
    fun `it is on by default, and off once turned off, also after a restart`() {
        val prefs = AppPreferences(context)
        assertTrue(prefs.marksNowOnClassTable.flow.value)

        prefs.marksNowOnClassTable.value = false

        assertFalse(prefs.marksNowOnClassTable.flow.value)
        assertEquals(false, context.getSharedPreferences("tigerduck_prefs", Context.MODE_PRIVATE).all["marksNowOnClassTable"])
        assertFalse(AppPreferences(context).marksNowOnClassTable.value)
    }

    @Test
    fun `a full reset turns it back on`() {
        val prefs = AppPreferences(context)
        prefs.marksNowOnClassTable.value = false
        prefs.clearAllPrefs()
        assertTrue(prefs.marksNowOnClassTable.flow.value)
    }
}
