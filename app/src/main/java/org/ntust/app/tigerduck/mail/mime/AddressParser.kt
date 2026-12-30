package org.ntust.app.tigerduck.mail.mime

import org.ntust.app.tigerduck.mail.model.MailAddress

/** Address lists from headers or from the compose fields. Names are decoded and cleaned. */
object AddressParser {
    private val WHITESPACE = Regex("\\s+")
    private val FOLD = Regex("\r?\n[ \t]")
    private val ADDRESS = Regex("^[^\\s@<>()\",;:]+@[^\\s@<>()\",;:]+\\.[^\\s@<>()\",;:]+$")

    fun parseList(raw: String?): List<MailAddress> {
        if (raw.isNullOrBlank()) return emptyList()
        return listTokens(raw).mapNotNull(::parseOne)
    }

    /**
     * Each recipient a header names, as written. Those of a group (`Team: a@x.tw, b@x.tw;`, RFC
     * 5322 section 3.4) come without the group's name, which would make its first one unreadable.
     * Nothing else is left out: a colon with an address before it, one in a comment or in quotes
     * aside, or with no `;` after, names no group, and its entry stays whole, readable or not.
     */
    fun listTokens(raw: String): List<String> {
        val s = FOLD.replace(raw, " ")
        val places = placesOf(s)
        val marks = s.indices.filter { places[it] == Place.TOP && s[it] in SEPARATORS }
        val lastGroupEnd = marks.lastOrNull { s[it] == ';' } ?: -1
        val tokens = mutableListOf<String>()
        var start = 0
        var inGroup = false
        for (i in marks) {
            if (s[i] != ':') {
                tokens += s.substring(start, i)
                start = i + 1
                if (s[i] == ';') inGroup = false
            } else if (!inGroup && i < lastGroupEnd && (start until i).none { places[it] == Place.ANGLE || places[it] == Place.TOP && s[it] == '@' }) {
                start = i + 1
                inGroup = true
            }
        }
        tokens += s.substring(start)
        return tokens.map { it.trim() }.filter { it.isNotEmpty() }
    }

    private const val SEPARATORS = ",;:"

    /** Where a character of an address list stands, the marks around each included; [TOP] is outside them all. */
    private enum class Place { TOP, QUOTE, ANGLE, COMMENT }

    /**
     * The place of each character of [s]. A mark that opens something nothing closes is plain text,
     * or it would take every recipient after it along: so is a quote or a parenthesis from then on,
     * a quote inside a word (`O"Brien`), and a `<` with another before its `>`.
     */
    private fun placesOf(s: String): Array<Place> {
        val places = Array(s.length) { Place.TOP }
        var quotesClose = true
        var commentsClose = true
        var i = 0
        while (i < s.length) {
            val (place, end) = when {
                s[i] == '"' && quotesClose && (i == 0 || !s[i - 1].isLetterOrDigit()) -> Place.QUOTE to closeOfQuote(s, i).also { quotesClose = it > 0 }
                s[i] == '(' && commentsClose -> Place.COMMENT to closeOfComment(s, i).also { commentsClose = it > 0 }
                s[i] == '<' -> Place.ANGLE to s.indexOfAny(charArrayOf('<', '>'), i + 1).let { if (it > 0 && s[it] == '>') it else -1 }
                else -> Place.TOP to -1
            }
            if (end > 0) places.fill(place, i, end + 1)
            i = maxOf(i, end) + 1
        }
        return places
    }

    /** The quote that ends the one opened at [open], past an escaped one; -1 when none does. */
    private fun closeOfQuote(s: String, open: Int): Int {
        var i = open + 1
        while (i < s.length && s[i] != '"') i += if (s[i] == '\\') 2 else 1
        return if (i < s.length) i else -1
    }

    /** The `)` of the comment opened at [open], past those nested in it and any escaped one; -1 when nothing closes it. */
    private fun closeOfComment(s: String, open: Int): Int {
        var depth = 0
        var i = open
        while (i < s.length) {
            when (s[i]) {
                '\\' -> i++
                '(' -> depth++
                ')' -> if (--depth == 0) return i
            }
            i++
        }
        return -1
    }

    /**
     * [parseOne], but null for an entry that may stand for more than the one recipient, such as two
     * with the comma between them missing: read as one, the other would be written to no longer, unsaid.
     */
    fun parseOnly(raw: String): MailAddress? {
        val places = placesOf(raw)
        if (raw.indices.count { places[it] == Place.ANGLE && raw[it] == '<' } > 1) return null
        val outside = String(CharArray(raw.length) { if (places[it] == Place.TOP) raw[it] else ' ' })
        if (outside.any { it in ",;" }) return null
        val only = parseOne(raw) ?: return null
        // Its own address may stand as its name: `a@x.tw <a@x.tw>`.
        return only.takeIf { outside.split(WHITESPACE).none { word -> looksLikeAddress(word) && !word.equals(only.address, ignoreCase = true) } }
    }

    /**
     * One recipient, by the last address in angle brackets, or by the whole text where it has none.
     * Never by one in a comment or in quotes: an old address noted there, or a name's own text.
     */
    fun parseOne(raw: String): MailAddress? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        val places = placesOf(s)
        val lt = s.indices.lastOrNull { places[it] == Place.ANGLE && s[it] == '<' }
        if (lt != null) {
            val gt = s.indexOf('>', lt)
            val address = s.substring(lt + 1, gt).trim()
            val rawName = unescapeQuoted(s.substring(0, lt).trim().removeSurrounding("\""))
            val name = TextCleaning.clean(EncodedWords.decode(rawName)).ifBlank { null }
            // A token inside <> that is not a deliverable address -- Mail2000 bounces arrive as
            // `"Mail Deliver System" <MAILER-DAEMON>`, a bare local part -- keeps its display
            // name so the mail shows a sender instead of "(no sender)", but the token itself is
            // dropped rather than passed through: it must never reach a reply's To field or be
            // compared as if it were a real address. With no name to keep either there is
            // nothing to show, so the whole entry is skipped, as before.
            if (!looksLikeAddress(address)) return name?.let { MailAddress(it, "") }
            return MailAddress(name, address)
        }
        val bare = s.filterIndexed { i, _ -> places[i] != Place.COMMENT }.trim()
        return if (looksLikeAddress(bare)) MailAddress(null, bare) else null
    }

    fun looksLikeAddress(s: String): Boolean = ADDRESS.matches(s)

    /**
     * RFC 5322 quoted-pairs (`\"` and `\\`) in a display name, undone in one
     * left-to-right pass: a backslash consumes exactly the next character, so
     * the `\` an escaped backslash produces can never act as an escape itself.
     * Chained `replace` calls get that wrong -- `\\"` would unescape to `\"`
     * and then to `"`, losing the quote the sender actually wrote. This is the
     * inverse of `ComposeRules.formatOne`'s quoting, so a name round-trips.
     */
    internal fun unescapeQuoted(s: String): String {
        if ('\\' !in s) return s
        val out = StringBuilder(s.length)
        var escaped = false
        for (c in s) {
            when {
                escaped -> { out.append(c); escaped = false }
                c == '\\' -> escaped = true
                else -> out.append(c)
            }
        }
        // A trailing lone backslash escapes nothing; keep it rather than drop it.
        if (escaped) out.append('\\')
        return out.toString()
    }

    /**
     * Splits on `,` or `;` that are outside quotes and angle brackets.
     *
     * With [spaceEndsAddress], whitespace there splits too, once the part holds an `@` outside
     * quotes -- the compose screen's rule for turning typing into recipient bubbles, kept here so
     * that a bubble follows quotes and brackets exactly as sending does. An `@` inside quotes is
     * part of a name (`"john@gmail.com" <john@gmail.com>`), so the space after that name does not
     * end the recipient.
     */
    internal fun splitTopLevel(s: String, spaceEndsAddress: Boolean = false): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var inQuote = false
        var depth = 0
        var escaped = false
        var hasAddress = false
        for (c in s) {
            when {
                escaped -> { current.append(c); escaped = false }
                c == '\\' && inQuote -> { current.append(c); escaped = true }
                c == '"' -> { inQuote = !inQuote; current.append(c) }
                c == '<' && !inQuote -> { depth++; current.append(c) }
                c == '>' && !inQuote -> { depth = maxOf(0, depth - 1); current.append(c) }
                !inQuote && depth == 0 && (c == ',' || c == ';' || (spaceEndsAddress && hasAddress && c.isWhitespace())) -> {
                    parts += current.toString()
                    current.clear()
                    hasAddress = false
                }
                else -> {
                    if (c == '@' && !inQuote) hasAddress = true
                    current.append(c)
                }
            }
        }
        parts += current.toString()
        return parts
    }
}
