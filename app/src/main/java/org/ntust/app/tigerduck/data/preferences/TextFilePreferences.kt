package org.ntust.app.tigerduck.data.preferences

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.ntust.app.tigerduck.util.PageZoom

/** How the file viewer shows a text file, as its ⋮ sets it. The defaults are source code's, the iPhone's. */
data class TextFileOptions(
    val wrapsLines: Boolean = true,
    val showsLineNumbers: Boolean = true,
    val darkTheme: Boolean = true,
    /** The text size in percent, in [PageZoom]'s steps. */
    val textZoom: Int = PageZoom.DEFAULT,
)

/** What was picked in the ⋮; null for what never was, which the file's own kind then decides. */
data class TextFileChoices(
    val wrapsLines: Boolean? = null,
    val showsLineNumbers: Boolean? = null,
    val darkTheme: Boolean? = null,
    val textZoom: Int? = null,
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
            textZoom = textZoom ?: default.textZoom,
        )
    }
}

/**
 * The [TextFileChoices], one set for plain text and source code alike: a switch once turned holds
 * for both. Device-local and kept at a sign-out, in [AppPreferences]' file, whose full reset
 * forgets them ([reload]).
 */
class TextFilePreferences internal constructor(private val prefs: SharedPreferences) {
    private val state = MutableStateFlow(read())

    val flow: StateFlow<TextFileChoices> = state.asStateFlow()

    /** Keeps what [to] changes in [from], how the file was shown, and nothing else: the rest stays the kind's to decide. */
    fun change(from: TextFileOptions, to: TextFileOptions) {
        prefs.edit().apply {
            if (to.wrapsLines != from.wrapsLines) putBoolean(WRAPS_LINES_KEY, to.wrapsLines)
            if (to.showsLineNumbers != from.showsLineNumbers) putBoolean(LINE_NUMBERS_KEY, to.showsLineNumbers)
            if (to.darkTheme != from.darkTheme) putBoolean(DARK_THEME_KEY, to.darkTheme)
            if (to.textZoom != from.textZoom) putInt(TEXT_ZOOM_KEY, PageZoom.clamp(to.textZoom))
        }.apply()
        state.value = read()
    }

    /** Reads the file again, once [AppPreferences.clearAllPrefs] has emptied it. */
    internal fun reload() {
        state.value = read()
    }

    /** What is stored; null for nothing, or for what is of another type. */
    private fun read() = TextFileChoices(
        wrapsLines = stored(WRAPS_LINES_KEY) { prefs.getBoolean(WRAPS_LINES_KEY, true) },
        showsLineNumbers = stored(LINE_NUMBERS_KEY) { prefs.getBoolean(LINE_NUMBERS_KEY, true) },
        darkTheme = stored(DARK_THEME_KEY) { prefs.getBoolean(DARK_THEME_KEY, true) },
        textZoom = stored(TEXT_ZOOM_KEY) { PageZoom.clamp(prefs.getInt(TEXT_ZOOM_KEY, PageZoom.DEFAULT)) },
    )

    private fun <T : Any> stored(storedKey: String, value: () -> T): T? =
        if (prefs.contains(storedKey)) runCatching(value).getOrNull() else null

    /** The iPhone's names for them. */
    private companion object {
        const val WRAPS_LINES_KEY = "textFileWrapsLines"
        const val LINE_NUMBERS_KEY = "textFileShowsLineNumbers"
        const val DARK_THEME_KEY = "textFileDarkTheme"
        const val TEXT_ZOOM_KEY = "textFileTextZoom"
    }
}
