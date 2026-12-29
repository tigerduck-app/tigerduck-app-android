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
     */
    fun listTokens(raw: String): List<String> =
        splitTopLevel(ungrouped(FOLD.replace(raw, " "))).map { it.trim() }.filter { it.isNotEmpty() }

    /** [s] with the names of its groups gone and their members listed beside the rest. */
    private fun ungrouped(s: String): String {
        if (':' !in s) return s
        val out = StringBuilder(s.length)
        var entryStart = 0
        var inGroup = false
        scanTopLevel(s) { i, c, topLevel ->
            when {
                topLevel && c == ':' && !inGroup && s.indexOf(';', i) > i -> { out.setLength(entryStart); inGroup = true }
                topLevel && (c == ',' || c == ';') -> {
                    out.append(',')
                    entryStart = out.length
                    if (c == ';') inGroup = false
                }
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    /** Hands [visit] each character of [s] with whether it stands outside quotes and angle brackets. */
    private inline fun scanTopLevel(s: String, visit: (index: Int, c: Char, topLevel: Boolean) -> Unit) {
        var inQuote = false
        var depth = 0
        var escaped = false
        s.forEachIndexed { i, c ->
            val topLevel = !escaped && !inQuote && depth == 0
            when {
                escaped -> escaped = false
                c == '\\' && inQuote -> escaped = true
                c == '"' -> inQuote = !inQuote
                c == '<' && !inQuote -> depth++
                c == '>' && !inQuote -> depth = maxOf(0, depth - 1)
            }
            visit(i, c, topLevel)
        }
    }

    fun parseOne(raw: String): MailAddress? {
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
