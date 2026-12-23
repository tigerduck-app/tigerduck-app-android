package org.ntust.app.tigerduck.util

import android.icu.lang.UCharacter
import java.text.Normalizer

/**
 * Text as a search on the device compares it, as iOS's `localizedStandardContains` does: case and
 * accents aside, so `CAFE` finds `Café`, `résumé` finds `Resume` and `STRASSE` finds `Straße`,
 * while `か` does not find `が`, nor `करम` find `कर्म`. A text holds a query when its fold
 * contains the query's, the query [trimmed].
 */
object SearchText {
    /**
     * The marks a search sets aside: the combining diacritics of the Latin family alone (U+0300 to
     * U+036F, their extended and supplement blocks, and the half marks), and the text and emoji
     * variation selectors (U+FE0E, U+FE0F), so the two forms of one symbol match. Every script's own
     * marks stay, as they tell its words apart: the kana's voiced and semi-voiced sound marks, which
     * NFD splits off `が` and `ぱ`, a Devanagari virama, the tone marks; and so do the marks for
     * symbols, a keycap's among them, so `1⃣` is not a plain `1`.
     */
    private val ACCENTS = Regex("[\\u0300-\\u036F\\u1AB0-\\u1AFF\\u1DC0-\\u1DFF\\uFE20-\\uFE2F\\uFE0E\\uFE0F]+")

    /**
     * [query] without the whitespace around it, as iOS trims `.whitespacesAndNewlines`: every space
     * separator, tab to carriage return, next line (U+0085), and the line and paragraph separators.
     */
    fun trimmed(query: String): String = query.trim { c ->
        c.category == CharCategory.SPACE_SEPARATOR || c in '\u0009'..'\u000D' || c == '\u0085' || c == '\u2028' || c == '\u2029'
    }

    /**
     * [text] case-folded by Unicode's full folding (ICU's, `FOLD_CASE_DEFAULT`): `ß` and `ẞ` read as
     * `ss`, a final `ς` as `σ`, and `İ` as `i` with a dot the accents take away, while a dotless `ı`
     * stays apart from `i`, as iOS keeps it outside Turkish. Then decomposed (NFD), its accents
     * dropped ([ACCENTS]), and composed again (NFC), so a Hangul syllable, which NFD takes apart
     * into its letters, does not match part of another, and a kana keeps its marks.
     */
    fun fold(text: String): String {
        val cased = UCharacter.foldCase(text, UCharacter.FOLD_CASE_DEFAULT)
        val bare = ACCENTS.replace(Normalizer.normalize(cased, Normalizer.Form.NFD), "")
        return Normalizer.normalize(bare, Normalizer.Form.NFC)
    }
}
