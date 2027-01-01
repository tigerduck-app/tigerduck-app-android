package org.ntust.app.tigerduck.data.preferences

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.ntust.app.tigerduck.files.TextFileSizes

/** How the file viewer shows a text file, as its ⋮ sets it. The defaults are source code's, the iPhone's. */
data class TextFileOptions(
    val wrapsLines: Boolean = true,
    val showsLineNumbers: Boolean = true,
    val darkTheme: Boolean = true,
    /** Whether each space and tab has a mark (tigerduck-app#1350). */
    val showsWhitespace: Boolean = false,
    /** The text size in dp, one of [TextFileSizes]; null for the phone's own until one is picked. */
    val fontSize: Int? = null,
)

/** What was picked in the ⋮; null for what never was, which the file's own kind then decides. */
data class TextFileChoices(
    val wrapsLines: Boolean? = null,
    val showsLineNumbers: Boolean? = null,
    val darkTheme: Boolean? = null,
    val showsWhitespace: Boolean? = null,
    val fontSize: Int? = null,
) {
    /**
     * How a file is shown. The iPhone's own viewer has source code and unknown files, on a dark page
     * with line numbers; [plain] text it leaves to Quick Look, which follows the system and numbers
     * nothing, so here it follows the app's theme, [appIsDark], with no numbers.
     */
    fun options(plain: Boolean, appIsDark: Boolean): TextFileOptions {
        val default = if (plain) TextFileOptions(showsLineNumbers = false, darkTheme = appIsDark) else TextFileOptions()
        return TextFileOptions(
            wrapsLines = wrapsLines ?: default.wrapsLines,
            showsLineNumbers = showsLineNumbers ?: default.showsLineNumbers,
            darkTheme = darkTheme ?: default.darkTheme,
            showsWhitespace = showsWhitespace ?: default.showsWhitespace,
            fontSize = fontSize,
        )
    }
}

/**
 * The [TextFileChoices] for source code, under the iPhone's names for them, and for plain text, which
 * the iPhone leaves to Quick Look: a pick for one never touches the other. Device-local and kept at a
 * sign-out, in [AppPreferences]' file, whose full reset forgets them ([reload]).
 */
class TextFilePreferences internal constructor(private val prefs: SharedPreferences) {
    private val source = MutableStateFlow(readSource())
    private val plain = MutableStateFlow(readPlain())

    /** What was picked for [plain][isPlain] text, or for source code. */
    fun flow(isPlain: Boolean): StateFlow<TextFileChoices> = if (isPlain) plain else source

    /** Keeps what [to] changes in [from], how the file was shown, and nothing else: the rest stays the kind's to decide. */
    fun change(isPlain: Boolean, from: TextFileOptions, to: TextFileOptions) {
        val keys = if (isPlain) PLAIN_KEYS else SOURCE_KEYS
        prefs.edit().apply {
            if (to.wrapsLines != from.wrapsLines) putBoolean(keys.wrapsLines, to.wrapsLines)
            if (to.showsLineNumbers != from.showsLineNumbers) putBoolean(keys.lineNumbers, to.showsLineNumbers)
            if (to.darkTheme != from.darkTheme) putBoolean(keys.darkTheme, to.darkTheme)
            if (to.showsWhitespace != from.showsWhitespace) putBoolean(keys.whitespace, to.showsWhitespace)
            if (to.fontSize != from.fontSize) if (to.fontSize == null) remove(keys.fontSize) else putInt(keys.fontSize, to.fontSize)
        }.apply()
        reload()
    }

    /** Reads the file again, once [AppPreferences.clearAllPrefs] has emptied it. */
    internal fun reload() {
        source.value = readSource()
        plain.value = readPlain()
    }

    private fun readSource() = read(SOURCE_KEYS)
    private fun readPlain() = read(PLAIN_KEYS)

    /** What is stored; null for nothing, or for what is of another type. */
    private fun read(keys: Keys) = TextFileChoices(
        wrapsLines = stored(keys.wrapsLines) { prefs.getBoolean(it, true) },
        showsLineNumbers = stored(keys.lineNumbers) { prefs.getBoolean(it, true) },
        darkTheme = stored(keys.darkTheme) { prefs.getBoolean(it, true) },
        showsWhitespace = stored(keys.whitespace) { prefs.getBoolean(it, false) },
        fontSize = stored(keys.fontSize) { prefs.getInt(it, TextFileSizes.USUAL).coerceIn(SIZES) },
    )

    private fun <T : Any> stored(key: String, value: (String) -> T): T? =
        if (prefs.contains(key)) runCatching { value(key) }.getOrNull() else null

    private class Keys(val wrapsLines: String, val lineNumbers: String, val darkTheme: String, val whitespace: String, val fontSize: String)

    private companion object {
        val SOURCE_KEYS = Keys("textFileWrapsLines", "textFileShowsLineNumbers", "textFileDarkTheme", "textFileShowsWhitespace", "textFileFontSize")
        val PLAIN_KEYS = Keys(
            "plainTextFileWrapsLines", "plainTextFileShowsLineNumbers", "plainTextFileDarkTheme", "plainTextFileShowsWhitespace", "plainTextFileFontSize",
        )

        /** Any size a phone's own text can have put in the list. */
        val SIZES = TextFileSizes.LISTED.first()..96
    }
}
