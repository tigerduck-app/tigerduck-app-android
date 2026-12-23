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

    private fun AppPreferences.shown(plain: Boolean = false, appIsDark: Boolean = false) =
        textFile.flow.value.options(plain, appIsDark)

    @Test
    fun `source code is on the dark theme with line numbers until picked otherwise, whatever the app's theme`() {
        val code = TextFileOptions(wrapsLines = true, showsLineNumbers = true, darkTheme = true, textZoom = 100)
        for (appIsDark in listOf(true, false)) assertEquals(code, AppPreferences(context).shown(appIsDark = appIsDark))
    }

    @Test
    fun `plain text follows the app's theme with no line numbers until picked otherwise`() {
        val prefs = AppPreferences(context)
        for (appIsDark in listOf(true, false)) {
            assertEquals(
                TextFileOptions(wrapsLines = true, showsLineNumbers = false, darkTheme = appIsDark, textZoom = 100),
                prefs.shown(plain = true, appIsDark = appIsDark),
            )
        }
    }

    @Test
    fun `turning one switch leaves the others to the file's kind`() {
        val prefs = AppPreferences(context)
        val plain = prefs.shown(plain = true)
        prefs.textFile.change(from = plain, to = plain.copy(wrapsLines = false))

        assertEquals(setOf("textFileWrapsLines"), raw().all.keys)
        assertEquals(plain.copy(wrapsLines = false), prefs.shown(plain = true))
        assertEquals(TextFileOptions(wrapsLines = false), prefs.shown())
    }

    @Test
    fun `a pick reaches the flow, is kept under its own key and survives a restart`() {
        val prefs = AppPreferences(context)
        val picked = TextFileOptions(wrapsLines = false, showsLineNumbers = false, darkTheme = false, textZoom = 130)
        prefs.textFile.change(from = prefs.shown(), to = picked)

        assertEquals(picked, prefs.shown())
        assertEquals(picked, AppPreferences(context).shown(plain = true, appIsDark = true))
        assertEquals(
            listOf(false, false, false, 130),
            listOf("textFileWrapsLines", "textFileShowsLineNumbers", "textFileDarkTheme", "textFileTextZoom").map(raw().all::get),
        )
    }

    @Test
    fun `a size past the ends is held to them, and a value of another type is none`() {
        val prefs = AppPreferences(context)
        prefs.textFile.change(from = TextFileOptions(), to = TextFileOptions(textZoom = 900))
        assertEquals(200, prefs.shown().textZoom)

        raw().edit().putString("textFileDarkTheme", "no").putString("textFileTextZoom", "large").commit()
        assertEquals(TextFileChoices(), AppPreferences(context).textFile.flow.value)
    }

    @Test
    fun `a full reset forgets them`() {
        val prefs = AppPreferences(context)
        prefs.textFile.change(from = TextFileOptions(), to = TextFileOptions(darkTheme = false, textZoom = 150))

        prefs.clearAllPrefs()

        assertEquals(TextFileChoices(), prefs.textFile.flow.value)
    }
}
