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
        textFile.flow(plain).value.options(plain, appIsDark)

    @Test
    fun `source code is on the dark theme with line numbers until picked otherwise, whatever the app's theme`() {
        val code = TextFileOptions(wrapsLines = true, showsLineNumbers = true, darkTheme = true)
        for (appIsDark in listOf(true, false)) assertEquals(code, AppPreferences(context).shown(appIsDark = appIsDark))
    }

    @Test
    fun `plain text follows the app's theme with no line numbers until picked otherwise`() {
        val prefs = AppPreferences(context)
        for (appIsDark in listOf(true, false)) {
            assertEquals(
                TextFileOptions(wrapsLines = true, showsLineNumbers = false, darkTheme = appIsDark),
                prefs.shown(plain = true, appIsDark = appIsDark),
            )
        }
    }

    @Test
    fun `turning one switch leaves the others to the file's kind`() {
        val prefs = AppPreferences(context)
        val plain = prefs.shown(plain = true)
        prefs.textFile.change(isPlain = true, from = plain, to = plain.copy(wrapsLines = false))

        assertEquals(setOf("plainTextFileWrapsLines"), raw().all.keys)
        assertEquals(plain.copy(wrapsLines = false), prefs.shown(plain = true))
        assertEquals(true, prefs.shown(plain = true, appIsDark = true).darkTheme)
    }

    @Test
    fun `a switch turned on and off again in one kind never touches the other`() {
        for (isPlain in listOf(true, false)) {
            val prefs = AppPreferences(context)
            val other = prefs.shown(plain = !isPlain)
            val before = prefs.shown(plain = isPlain)
            val turned = TextFileOptions(!before.wrapsLines, !before.showsLineNumbers, !before.darkTheme, !before.showsWhitespace, 16)
            prefs.textFile.change(isPlain, from = before, to = turned)
            assertEquals(turned, prefs.shown(plain = isPlain))
            prefs.textFile.change(isPlain, from = turned, to = before)

            assertEquals(before, prefs.shown(plain = isPlain))
            assertEquals(other, prefs.shown(plain = !isPlain))
            assertEquals(TextFileChoices(), prefs.textFile.flow(!isPlain).value)
            prefs.clearAllPrefs()
        }
    }

    @Test
    fun `a pick reaches the flow, is kept under its own key and survives a restart`() {
        val prefs = AppPreferences(context)
        val picked = TextFileOptions(wrapsLines = false, showsLineNumbers = false, darkTheme = false, showsWhitespace = true, fontSize = 18)
        prefs.textFile.change(isPlain = false, from = prefs.shown(), to = picked)

        assertEquals(picked, prefs.shown())
        assertEquals(picked, AppPreferences(context).shown())
        assertEquals(
            listOf(false, false, false, true, 18),
            listOf("textFileWrapsLines", "textFileShowsLineNumbers", "textFileDarkTheme", "textFileShowsWhitespace", "textFileFontSize").map(raw().all::get),
        )
    }

    @Test
    fun `a size past the ends is held to them, and a value of another type is none`() {
        val prefs = AppPreferences(context)
        prefs.textFile.change(isPlain = false, from = TextFileOptions(), to = TextFileOptions(fontSize = 900))
        assertEquals(96, prefs.shown().fontSize)

        raw().edit().putString("textFileDarkTheme", "no").putString("textFileFontSize", "large").commit()
        assertEquals(TextFileChoices(), AppPreferences(context).textFile.flow(false).value)
    }

    @Test
    fun `a full reset forgets them`() {
        val prefs = AppPreferences(context)
        prefs.textFile.change(isPlain = false, from = TextFileOptions(), to = TextFileOptions(darkTheme = false, fontSize = 16))

        prefs.clearAllPrefs()

        assertEquals(TextFileChoices(), prefs.textFile.flow(false).value)
    }
}
