package org.ntust.app.tigerduck.mail.imap

import jakarta.mail.Part
import jakarta.mail.internet.MimeBodyPart
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimePart
import org.eclipse.angus.mail.util.DecodingException
import org.ntust.app.tigerduck.shared.RequestStop
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.UnsupportedEncodingException
import java.util.Locale

/**
 * Reads a part through its transfer encoding, telling one whose own bytes are at fault from one the
 * connection failed: Angus throws an IOException for both. Base64 and uuencode refuse what is cut
 * short or malformed; quoted-printable passes what it cannot read through as it stands.
 */
internal object PartDecoding {
    /** [more]: the part holds more than was asked for. [damaged]: [bytes] is what came before it would not decode. */
    class Read(val bytes: ByteArray, val more: Boolean, val damaged: Boolean) {
        val whole: Boolean get() = !more && !damaged
    }

    private val ENCODINGS = setOf("7bit", "8bit", "binary", "base64", "quoted-printable", "uuencode", "x-uuencode", "x-uue")

    /** [part]'s decoded bytes; [UnsupportedEncodingException] under a transfer encoding Angus does not know, which it reports as any other IOException. */
    fun open(part: Part): InputStream = try {
        part.inputStream
    } catch (e: IOException) {
        // One the connection failed has that as its cause.
        val encoding = runCatching { (part as? MimePart)?.encoding }.getOrNull()
        throw if (e.cause == null && encoding != null && encoding.lowercase(Locale.ROOT) !in ENCODINGS) UnsupportedEncodingException(encoding) else e
    }

    /**
     * At most [limit] bytes of [part], as far as they decode. With [asSent], one under an unknown
     * transfer encoding is read as it was sent: a misspelled "8-bit" hides nothing. Throws what the
     * connection did. Each part is a FETCH, so a stop is asked about first.
     */
    fun read(part: Part, limit: Int, asSent: Boolean = false): Read {
        RequestStop.check()
        val out = ByteArrayOutputStream()
        return try {
            val more = fill(open(part), out, limit)
            Read(out.toByteArray(), more, damaged = false)
        } catch (_: UnsupportedEncodingException) {
            val more = if (asSent) sent(part)?.let { fill(it, out, limit) } else null
            Read(out.toByteArray(), more == true, damaged = true)
        } catch (e: Exception) {
            // Angus reads past the end of a uuencoded "begin" line that lacks its mode.
            if (e !is DecodingException && e !is IndexOutOfBoundsException) throw e
            Read(out.toByteArray(), more = false, damaged = true)
        }
    }

    /** [input] into [out] up to [limit], and whether it holds more. By the byte: a decoder that throws loses the block it was filling. */
    private fun fill(input: InputStream, out: ByteArrayOutputStream, limit: Int): Boolean = input.use {
        while (out.size() < limit) {
            val byte = it.read()
            if (byte < 0) return false
            out.write(byte)
        }
        it.read() >= 0
    }

    private fun sent(part: Part): InputStream? = when (part) {
        is MimeBodyPart -> part.rawInputStream
        is MimeMessage -> part.rawInputStream
        else -> null
    }
}
