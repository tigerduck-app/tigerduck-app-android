package org.ntust.app.tigerduck.util

import java.text.Normalizer
import java.util.Locale

/**
 * Text as a search on the device compares it, as iOS's `localizedStandardContains` does: case and
 * accents aside, so `CAFE` finds `Café`, `résumé` finds `Resume` and `STRASSE` finds `Straße`,
 * while `か` does not find `が`. A text holds a query when its fold contains the query's.
 */
object SearchText {
    /**
     * The nonspacing marks a search sets aside: accents and the like, but not the kana's voiced and
     * semi-voiced sound marks (U+3099, U+309A), which NFD splits off `が` and `ぱ` and which make
     * them other letters, nor the ideographic and Hangul tone marks (U+302A to U+302F).
     */
    private val ACCENTS = Regex("[\\p{Mn}&&[^\\u3099\\u309A\\u302A-\\u302F]]+")

    /**
     * [text] uppercased (so `ß` turns into the `SS` it capitalizes to) and lowercased again a
     * character at a time (so `İ` reads as `i` and a final `ς` as `σ`), decomposed (NFD), its
     * accents dropped ([ACCENTS]), and composed again (NFC), so a Hangul syllable, which NFD takes
     * apart into its letters, does not match part of another, and a kana keeps its marks.
     */
    fun fold(text: String): String {
        val cased = buildString(text.length) { text.uppercase(Locale.ROOT).forEach { append(it.lowercaseChar()) } }
        val bare = ACCENTS.replace(Normalizer.normalize(cased, Normalizer.Form.NFD), "")
        return Normalizer.normalize(bare, Normalizer.Form.NFC)
    }
}
