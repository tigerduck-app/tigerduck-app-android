package org.ntust.app.tigerduck.util

import java.text.Normalizer

/**
 * Text as a search on the device compares it, as iOS's `localizedStandardContains` does: case and
 * diacritics aside, so `CAFE` finds `Café` and `résumé` finds `Resume`. A text holds a query when
 * its fold contains the query's.
 */
object SearchText {
    private val MARKS = Regex("\\p{Mn}+")

    /**
     * [text] decomposed (NFD), its nonspacing marks dropped, each character lowercased through its
     * uppercase (so `İ` reads as `i` and a final `ς` as `σ`), then composed again (NFC), so a
     * Hangul syllable, which NFD takes apart into its letters, does not match part of another.
     */
    fun fold(text: String): String {
        val bare = MARKS.replace(Normalizer.normalize(text, Normalizer.Form.NFD), "")
        val lowered = buildString(bare.length) { bare.forEach { append(it.uppercaseChar().lowercaseChar()) } }
        return Normalizer.normalize(lowered, Normalizer.Form.NFC)
    }
}
