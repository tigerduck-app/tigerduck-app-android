package org.ntust.app.tigerduck.data.preferences

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.util.JvmContext

/** How a text file is shown, as the iPhone keeps it (tigerduck-app#1238): on this device, under the iPhone's keys. */
class TextFilePreferencesTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = JvmContext()
        raw().edit().clear().commit()
    }

    private fun raw() = context.getSharedPreferences("tigerduck_prefs", Context.MODE_PRIVATE)

    @Test
    fun `lines wrap, with numbers, on the dark theme at 100 percent, until picked otherwise`() {
        assertEquals(TextFileOptions(wrapsLines = true, showsLineNumbers = true, darkTheme = true, textZoom = 100), AppPreferences(context).textFile.flow.value)
    }

    @Test
    fun `a pick reaches the flow, is kept under its own key and survives a restart`() {
        val prefs = AppPreferences(context)
        val picked = TextFileOptions(wrapsLines = false, showsLineNumbers = false, darkTheme = false, textZoom = 130)
        prefs.textFile.set(picked)

        assertEquals(picked, prefs.textFile.flow.value)
        assertEquals(picked, AppPreferences(context).textFile.flow.value)
        assertEquals(
            listOf(false, false, false, 130),
            listOf("textFileWrapsLines", "textFileShowsLineNumbers", "textFileDarkTheme", "textFileTextZoom").map(raw().all::get),
        )
    }

    @Test
    fun `a size past the ends is held to them, and a value of another type is the default`() {
        val prefs = AppPreferences(context)
        prefs.textFile.set(TextFileOptions(textZoom = 900))
        assertEquals(200, prefs.textFile.flow.value.textZoom)

        raw().edit().putString("textFileDarkTheme", "no").putString("textFileTextZoom", "large").commit()
        assertEquals(TextFileOptions(), AppPreferences(context).textFile.flow.value)
    }

    @Test
    fun `a full reset brings the defaults back`() {
        val prefs = AppPreferences(context)
        prefs.textFile.set(TextFileOptions(darkTheme = false, textZoom = 150))

        prefs.clearAllPrefs()

        assertEquals(TextFileOptions(), prefs.textFile.flow.value)
    }
}
