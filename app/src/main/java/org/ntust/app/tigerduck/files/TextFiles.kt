package org.ntust.app.tigerduck.files

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** The start of a text file, as the viewer shows it. */
data class TextPreview(val text: String, val truncated: Boolean)

/** A text file read, split into rows and colored, ready to draw. */
class LoadedText(val rows: TextRows, val spans: CodeSpans, val truncated: Boolean)

/** Loads a file for the text viewer, by the iPhone's rules (tigerduck-app#1238). Slow: never on the main thread. */
object TextFiles {
    /** The most text that is colored, in UTF-8 bytes. */
    const val HIGHLIGHTED_BYTES = 100_000

    /** [input], named [name] and opened as [kind], ready to show; null when it is not text and [kind] minds. */
    fun load(input: InputStream, name: String, kind: ViewerKind, limitBytes: Int = TextPreviews.LIMIT_BYTES): LoadedText? {
        val preview = TextPreviews.read(input, limitBytes, kind) ?: return null
        val language = if (kind == ViewerKind.CODE && isShort(preview.text)) SourceLanguages.of(name, preview.text) else null
        val spans = language?.let { CodeHighlighter.highlight(preview.text, it) } ?: CodeSpans.NONE
        return LoadedText(TextRows.of(preview.text), spans, preview.truncated)
    }

    private fun isShort(text: String) =
        text.length <= HIGHLIGHTED_BYTES && text.toByteArray(Charsets.UTF_8).size <= HIGHLIGHTED_BYTES
}

/**
 * Reads the start of a file as text, by the iPhone's rules (tigerduck-app#1238): UTF-8, UTF-16 with
 * a byte order mark, then Big5, which older Traditional Chinese files use. Line breaks come out as
 * `\n`, whichever system wrote them.
 */
object TextPreviews {
    const val LIMIT_BYTES = 1_000_000

    /** How much of the start is looked over for control characters. */
    private const val SAMPLE = 8_192

    /**
     * Up to [limitBytes] of [input]. When it isn't clean text: null for a file only guessed to be
     * text, and for source code that is binary; otherwise the text with its bad bytes marked.
     */
    fun read(input: InputStream, limitBytes: Int = LIMIT_BYTES, kind: ViewerKind = ViewerKind.TEXT): TextPreview? {
        val buffer = input.readNBytesCompat(limitBytes + 1)
        val truncated = buffer.size > limitBytes
        val bytes = if (truncated) buffer.copyOf(limitBytes) else buffer
        val text = decoded(bytes, mayEndMidCharacter = truncated) ?: when (kind) {
            ViewerKind.TEXT_IF_READABLE -> null
            ViewerKind.CODE -> if (isBinary(bytes)) null else knownText(bytes, mayEndMidCharacter = truncated)
            // Known to be text, so a NUL or control characters in it don't matter.
            else -> knownText(bytes, mayEndMidCharacter = truncated)
        }
        return text?.let { TextPreview(it.replace("\r\n", "\n").replace('\r', '\n'), truncated) }
    }

    /** [bytes] as text, or null when they are none; the last character may be cut short when [mayEndMidCharacter]. */
    fun decoded(bytes: ByteArray, mayEndMidCharacter: Boolean = false): String? {
        if (utf16Of(bytes) == null) return if (isBinary(bytes)) null else characters(bytes, mayEndMidCharacter)
        return characters(bytes, mayEndMidCharacter)?.takeIf { text -> looksLikeText(minOf(text.length, SAMPLE)) { text[it].code } }
    }

    /** [bytes] of a file known to be text: any that fit Big5 are, rare characters too, before any is marked as bad. */
    private fun knownText(bytes: ByteArray, mayEndMidCharacter: Boolean): String =
        characters(bytes, mayEndMidCharacter, anyBig5 = true) ?: marked(bytes)

    /**
     * [bytes] in the encoding every one of them fits, control characters or not; null when none
     * does. Big5 only when they look like Chinese ([isLikelyBig5]), or whenever they fit with [anyBig5].
     */
    private fun characters(bytes: ByteArray, mayEndMidCharacter: Boolean, anyBig5: Boolean = false): String? {
        val cuts = if (mayEndMidCharacter) 0..3 else 0..0
        fun decode(from: Int, charset: Charset, unit: Int = 1): String? {
            val size = (bytes.size - from) / unit * unit
            return cuts.firstNotNullOfOrNull { cut -> strict(bytes, from, size - cut * unit, charset) }
        }
        utf16Of(bytes)?.let { return decode(2, it, unit = 2) }
        val start = if (bytes.startsWith(0xEF, 0xBB, 0xBF)) 3 else 0
        return decode(start, Charsets.UTF_8) ?: if (anyBig5 || isLikelyBig5(bytes, start)) decode(start, BIG5) else null
    }

    private fun utf16Of(bytes: ByteArray): Charset? = when {
        bytes.startsWith(0xFF, 0xFE) -> Charsets.UTF_16LE
        bytes.startsWith(0xFE, 0xFF) -> Charsets.UTF_16BE
        else -> null
    }

    /** [bytes] as text whatever they are, with a mark for each that is none. */
    private fun marked(bytes: ByteArray): String {
        utf16Of(bytes)?.let { return String(bytes, 2, (bytes.size - 2) and 1.inv(), it) }
        val start = if (bytes.startsWith(0xEF, 0xBB, 0xBF)) 3 else 0
        return String(bytes, start, bytes.size - start, Charsets.UTF_8)
    }

    /** A NUL anywhere, or many control characters at the start, in bytes that aren't UTF-16. */
    private fun isBinary(bytes: ByteArray): Boolean =
        !looksLikeText(minOf(bytes.size, SAMPLE)) { bytes[it].toInt() and 0xFF } || bytes.any { it == 0.toByte() }

    private inline fun looksLikeText(count: Int, unit: (Int) -> Int): Boolean {
        var controls = 0
        for (i in 0 until count) {
            when (unit(i)) {
                0 -> return false
                0x09, 0x0A, 0x0C, 0x0D, 0x1B -> Unit
                in 1..0x1F -> controls++
            }
        }
        return controls * 100 <= count
    }

    /**
     * Latin-1 and other single-byte text also decodes as Big5. Its accented letters lead with bytes
     * from 0xC7 up, which in Big5 start rare characters, while Chinese text leads mostly with 0xA1
     * to 0xC6: punctuation and the common characters.
     */
    private fun isLikelyBig5(bytes: ByteArray, start: Int): Boolean {
        var common = 0
        var rare = 0
        var at = start
        while (at < bytes.size) {
            val byte = bytes[at].toInt() and 0xFF
            if (byte < 0x81) {
                at++
                continue
            }
            if (byte in 0xA1..0xC6) common++ else rare++
            at += 2
        }
        return common > 0 && common >= rare
    }

    /** With Hong Kong's characters, as on the iPhone, where the system has them. */
    private val BIG5: Charset by lazy { runCatching { Charset.forName("Big5-HKSCS") }.getOrElse { Charset.forName("Big5") } }

    private fun strict(bytes: ByteArray, from: Int, size: Int, charset: Charset): String? {
        if (size < 0) return null
        return try {
            charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, from, size))
                .toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }

    private fun ByteArray.startsWith(vararg prefix: Int) =
        size >= prefix.size && prefix.indices.all { this[it].toInt() and 0xFF == prefix[it] }

    private fun InputStream.readNBytesCompat(count: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(minOf(count, 64 * 1024))
        val chunk = ByteArray(16 * 1024)
        var left = count
        while (left > 0) {
            val read = read(chunk, 0, minOf(chunk.size, left))
            if (read < 0) break
            out.write(chunk, 0, read)
            left -= read
        }
        return out.toByteArray()
    }
}
