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
        if (isPlain) {
            write(from, to, PLAIN_WRAPS_LINES_KEY, PLAIN_LINE_NUMBERS_KEY, PLAIN_DARK_THEME_KEY, PLAIN_WHITESPACE_KEY, PLAIN_FONT_SIZE_KEY)
        } else {
            write(from, to, WRAPS_LINES_KEY, LINE_NUMBERS_KEY, DARK_THEME_KEY, WHITESPACE_KEY, FONT_SIZE_KEY)
        }
        reload()
    }

    /** Reads the file again, once [AppPreferences.clearAllPrefs] has emptied it. */
    internal fun reload() {
        source.value = readSource()
        plain.value = readPlain()
    }

    private fun readSource() = read(WRAPS_LINES_KEY, LINE_NUMBERS_KEY, DARK_THEME_KEY, WHITESPACE_KEY, FONT_SIZE_KEY)
    private fun readPlain() = read(PLAIN_WRAPS_LINES_KEY, PLAIN_LINE_NUMBERS_KEY, PLAIN_DARK_THEME_KEY, PLAIN_WHITESPACE_KEY, PLAIN_FONT_SIZE_KEY)

    private fun write(
        from: TextFileOptions, to: TextFileOptions, wrapsKey: String, numbersKey: String, darkKey: String, whitespaceKey: String, sizeKey: String,
    ) = prefs.edit().apply {
        if (to.wrapsLines != from.wrapsLines) putBoolean(wrapsKey, to.wrapsLines)
        if (to.showsLineNumbers != from.showsLineNumbers) putBoolean(numbersKey, to.showsLineNumbers)
        if (to.darkTheme != from.darkTheme) putBoolean(darkKey, to.darkTheme)
        if (to.showsWhitespace != from.showsWhitespace) putBoolean(whitespaceKey, to.showsWhitespace)
        if (to.fontSize != from.fontSize) if (to.fontSize == null) remove(sizeKey) else putInt(sizeKey, to.fontSize)
    }.apply()

    /** What is stored; null for nothing, or for what is of another type. */
    private fun read(wrapsKey: String, numbersKey: String, darkKey: String, whitespaceKey: String, sizeKey: String) = TextFileChoices(
        wrapsLines = stored(wrapsKey) { prefs.getBoolean(wrapsKey, true) },
        showsLineNumbers = stored(numbersKey) { prefs.getBoolean(numbersKey, true) },
        darkTheme = stored(darkKey) { prefs.getBoolean(darkKey, true) },
        showsWhitespace = stored(whitespaceKey) { prefs.getBoolean(whitespaceKey, false) },
        fontSize = stored(sizeKey) { prefs.getInt(sizeKey, TextFileSizes.USUAL).coerceIn(SIZES) },
    )

    private fun <T : Any> stored(storedKey: String, value: () -> T): T? =
        if (prefs.contains(storedKey)) runCatching(value).getOrNull() else null

    private companion object {
        const val WRAPS_LINES_KEY = "textFileWrapsLines"
        const val LINE_NUMBERS_KEY = "textFileShowsLineNumbers"
        const val DARK_THEME_KEY = "textFileDarkTheme"
        const val WHITESPACE_KEY = "textFileShowsWhitespace"
        const val FONT_SIZE_KEY = "textFileFontSize"
        const val PLAIN_WRAPS_LINES_KEY = "plainTextFileWrapsLines"
        const val PLAIN_LINE_NUMBERS_KEY = "plainTextFileShowsLineNumbers"
        const val PLAIN_DARK_THEME_KEY = "plainTextFileDarkTheme"
        const val PLAIN_WHITESPACE_KEY = "plainTextFileShowsWhitespace"
        const val PLAIN_FONT_SIZE_KEY = "plainTextFileFontSize"

        /** Any size a phone's own text can have put in the list. */
        val SIZES = TextFileSizes.LISTED.first()..96
    }
}
