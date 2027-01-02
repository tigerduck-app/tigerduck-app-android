package org.ntust.app.tigerduck.mail.mime

import java.io.ByteArrayOutputStream
import java.util.Base64

/**
 * RFC 2047 decoding through [MailCharsets], so a `big5` word gets the
 * Big5-HKSCS treatment the spec requires (Angus' own decoder would map it
 * to plain Big5).
 *
 * Adjacent words of one charset are decoded as one: a sender that cuts its words by length alone, as
 * the school's sign-in notices do, leaves half a character at the end of one and half in the next.
 */
object EncodedWords {
    private val FOLD = Regex("\r?\n[ \t]")
    private val WORD = Regex("=\\?([^?\\s]+)\\?([BbQq])\\?([^?\\s]*)\\?=")

    // Whitespace between two adjacent encoded words is not displayed (RFC 2047 §6.2).
    private val BETWEEN_WORDS = Regex("(\\?=)\\s+(=\\?)")

    /** The bytes of the words read last, which more of the same [label] may follow. */
    private class Run(val label: String) {
        val bytes = ByteArrayOutputStream()
    }

    fun decode(raw: String?): String {
        if (raw.isNullOrEmpty()) return raw.orEmpty()
        val joined = BETWEEN_WORDS.replace(FOLD.replace(raw, " "), "$1$2")
        val out = StringBuilder()
        var run: Run? = null
        var read = 0

        fun endRun() {
            run?.let { out.append(MailCharsets.decode(it.bytes.toByteArray(), it.label)) }
            run = null
        }
        for (word in WORD.findAll(joined)) {
            val label = word.groupValues[1].substringBefore('*') // RFC 2231 language suffix
            val bytes = bytes(word)
            if (word.range.first > read || bytes == null || run?.label.equals(label, ignoreCase = true).not()) endRun()
            out.append(joined, read, word.range.first)
            read = word.range.last + 1
            if (bytes == null) out.append(word.value) else (run ?: Run(label).also { run = it }).bytes.write(bytes)
        }
        endRun()
        return out.append(joined, read, joined.length).toString()
    }

    /** What [word] holds, or null for a broken one, which is shown as it was written. */
    private fun bytes(word: MatchResult): ByteArray? {
        val (_, encoding, text) = word.destructured
        val bytes = if (encoding.equals("B", ignoreCase = true)) {
            runCatching { Base64.getMimeDecoder().decode(text) }.getOrNull()
        } else {
            decodeQ(text)
        }
        return bytes?.takeUnless { it.isEmpty() && text.isNotEmpty() }
    }

    private fun decodeQ(s: String): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '_') {
                out.write(0x20); i++; continue
            }
            if (c == '=' && i + 2 < s.length) {
                val hex = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null) {
                    out.write(hex); i += 3; continue
                }
            }
            out.write(c.code and 0xFF); i++
        }
        return out.toByteArray()
    }
}
