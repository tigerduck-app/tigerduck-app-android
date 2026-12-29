package org.ntust.app.tigerduck.mail.mime

import org.ntust.app.tigerduck.mail.model.MailAddress

/** Address lists from headers or from the compose fields. Names are decoded and cleaned. */
object AddressParser {
    private val FOLD = Regex("\r?\n[ \t]")
    private val ADDRESS = Regex("^[^\\s@<>()\",;:]+@[^\\s@<>()\",;:]+\\.[^\\s@<>()\",;:]+$")

    fun parseList(raw: String?): List<MailAddress> {
        if (raw.isNullOrBlank()) return emptyList()
        return listTokens(raw).mapNotNull(::parseOne)
    }

    /**
     * Each recipient a header names, as written. Those of a group (`Team: a@x.tw, b@x.tw;`, RFC
     * 5322 section 3.4) come without the group's name, which would make its first one unreadable.
     * Nothing else is left out: a colon with an address before it, or with no `;` after, names no
     * group, and its entry stays whole, readable or not.
     */
    fun listTokens(raw: String): List<String> {
        val s = FOLD.replace(raw, " ")
        val marks = mutableListOf<Int>()
        eachPlace(s) { i, place -> if (place == Place.TOP && s[i] in SEPARATORS) marks += i }
        val lastGroupEnd = marks.lastOrNull { s[it] == ';' } ?: -1
        val tokens = mutableListOf<String>()
        var start = 0
        var inGroup = false
        for (i in marks) {
            if (s[i] != ':') {
                tokens += s.substring(start, i)
                start = i + 1
                if (s[i] == ';') inGroup = false
            } else if (!inGroup && i < lastGroupEnd && s.substring(start, i).none { it == '@' || it == '<' }) {
                start = i + 1
                inGroup = true
            }
        }
        tokens += s.substring(start)
        return tokens.map { it.trim() }.filter { it.isNotEmpty() }
    }

    private const val SEPARATORS = ",;:"

    /** Where a character of an address list stands; [TOP] is outside quotes, angle brackets and comments. */
    private enum class Place { TOP, ENCLOSED, COMMENT }

    /** Hands [visit] each character of [s] with its place. A `(` that nothing closes is plain text, as is every one after it. */
    private inline fun eachPlace(s: String, visit: (index: Int, place: Place) -> Unit) {
        var inQuote = false
        var depth = 0
        var escaped = false
        var commentEnd = -1
        var unclosed = false
        s.forEachIndexed { i, c ->
            if (c == '(' && i > commentEnd && !inQuote && !unclosed) {
                commentEnd = maxOf(commentEnd, closeOfComment(s, i))
                unclosed = commentEnd < i
            }
            if (i <= commentEnd) {
                visit(i, Place.COMMENT)
            } else {
                visit(i, if (!escaped && !inQuote && depth == 0) Place.TOP else Place.ENCLOSED)
                when {
                    escaped -> escaped = false
                    c == '\\' && inQuote -> escaped = true
                    c == '"' -> inQuote = !inQuote
                    c == '<' && !inQuote -> depth++
                    c == '>' && !inQuote -> depth = maxOf(0, depth - 1)
                }
            }
        }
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
     * One recipient, read past its comments: `a@x.tw (Amy)`, or an old address noted after the
     * one in use. A comment stays in a name that has one, `Amy (TA) <a@x.tw>`.
     */
    fun parseOne(raw: String): MailAddress? {
        val whole = parseUncommented(raw)
        if ('(' !in raw) return whole
        val bare = parseUncommented(buildString { eachPlace(raw) { i, place -> if (place != Place.COMMENT) append(raw[i]) } })
        return if (bare == null || bare.address == whole?.address) whole else bare
    }

    private fun parseUncommented(raw: String): MailAddress? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        val lt = s.lastIndexOf('<')
        val gt = s.lastIndexOf('>')
        if (lt >= 0 && gt > lt) {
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
        return if (looksLikeAddress(s)) MailAddress(null, s) else null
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
