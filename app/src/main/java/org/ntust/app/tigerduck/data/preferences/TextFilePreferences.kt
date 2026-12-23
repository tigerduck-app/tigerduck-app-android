package org.ntust.app.tigerduck.data.preferences

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.ntust.app.tigerduck.util.PageZoom

/** How the file viewer shows a text file, as its ⋮ sets it. */
data class TextFileOptions(
    val wrapsLines: Boolean = true,
    val showsLineNumbers: Boolean = true,
    val darkTheme: Boolean = true,
    /** The text size in percent, in [PageZoom]'s steps. */
    val textZoom: Int = PageZoom.DEFAULT,
)

/**
 * The [TextFileOptions] picked, for every text file, as on the iPhone (tigerduck-app#1238).
 * Device-local and kept at a sign-out, in [AppPreferences]' file, whose full reset brings the
 * defaults back ([reload]).
 */
class TextFilePreferences internal constructor(private val prefs: SharedPreferences) {
    private val state = MutableStateFlow(read())

    val flow: StateFlow<TextFileOptions> = state.asStateFlow()

    fun set(options: TextFileOptions) {
        val kept = options.copy(textZoom = PageZoom.clamp(options.textZoom))
        prefs.edit()
            .putBoolean(WRAPS_LINES_KEY, kept.wrapsLines)
            .putBoolean(LINE_NUMBERS_KEY, kept.showsLineNumbers)
            .putBoolean(DARK_THEME_KEY, kept.darkTheme)
            .putInt(TEXT_ZOOM_KEY, kept.textZoom)
            .apply()
        state.value = kept
    }

    /** Reads the file again, once [AppPreferences.clearAllPrefs] has emptied it. */
    internal fun reload() {
        state.value = read()
    }

    /** What is stored, each a default for nothing, or for what is of another type. */
    private fun read(): TextFileOptions {
        val default = TextFileOptions()
        return TextFileOptions(
            wrapsLines = runCatching { prefs.getBoolean(WRAPS_LINES_KEY, default.wrapsLines) }.getOrDefault(default.wrapsLines),
            showsLineNumbers = runCatching { prefs.getBoolean(LINE_NUMBERS_KEY, default.showsLineNumbers) }.getOrDefault(default.showsLineNumbers),
            darkTheme = runCatching { prefs.getBoolean(DARK_THEME_KEY, default.darkTheme) }.getOrDefault(default.darkTheme),
            textZoom = PageZoom.clamp(runCatching { prefs.getInt(TEXT_ZOOM_KEY, default.textZoom) }.getOrDefault(default.textZoom)),
        )
    }

    /** The iPhone's names for them. */
    private companion object {
        const val WRAPS_LINES_KEY = "textFileWrapsLines"
        const val LINE_NUMBERS_KEY = "textFileShowsLineNumbers"
        const val DARK_THEME_KEY = "textFileDarkTheme"
        const val TEXT_ZOOM_KEY = "textFileTextZoom"
    }
}
