package org.ntust.app.tigerduck.crash

import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/** A native crash's type, its signal, and the crashed thread's frames. */
internal data class NativeCrash(val exceptionType: String, val frames: List<CrashFrame>)

/**
 * Reads a native crash's tombstone, as Android 12 and later hand it over in the exit info
 * (`ApplicationExitInfo.getTraceInputStream`, AOSP `system/core/debuggerd/proto/tombstone.proto`),
 * with no protobuf library: the crashed thread (`tid`, 6), its frames (`threads`, 16, each
 * `current_backtrace`, 4) and the signal (`signal_info`, 10). Every other field is skipped unread,
 * the abort message (14) and the logs (18) above all: they are text the crashing code or others
 * wrote, which a report never carries.
 */
internal object Tombstones {

    /** A field larger than this is skipped rather than read: no frame or signal is near it. */
    private const val MAX_READ = 4 shl 20

    /** The crash, or null when the tombstone holds no frame of the crashed thread, or is cut short. */
    fun read(input: InputStream): NativeCrash? = try {
        val reader = Wire(input)
        var crashedThread: Long? = null
        var signal: String? = null
        val threads = HashMap<Long, List<CrashFrame>>()
        while (true) {
            val (field, type) = reader.nextKey() ?: break
            when {
                field == 6 && type == VARINT -> crashedThread = reader.varint()
                field == 10 && type == LENGTH -> reader.message()?.let { signal = signalName(it) }
                field == 16 && type == LENGTH -> reader.message()?.let { entry -> threadEntry(entry)?.let { threads += it } }
                else -> reader.skip(type)
            }
        }
        crashedThread?.let { threads[it] }?.takeIf { it.isNotEmpty() }?.let { NativeCrash(signal ?: "unknown", it) }
    } catch (_: IOException) {
        null
    }

    /** One entry of the threads map: its key, the thread's id, and the thread's frames. */
    private fun threadEntry(entry: ByteArray): Pair<Long, List<CrashFrame>>? {
        val reader = Wire(ByteArrayInputStream(entry))
        var id: Long? = null
        var frames: List<CrashFrame> = emptyList()
        while (true) {
            val (field, type) = reader.nextKey() ?: break
            when {
                field == 1 && type == VARINT -> id = reader.varint()
                field == 2 && type == LENGTH -> reader.message()?.let { frames = threadFrames(it) }
                else -> reader.skip(type)
            }
        }
        return id?.let { it to frames }
    }

    private fun threadFrames(thread: ByteArray): List<CrashFrame> {
        val reader = Wire(ByteArrayInputStream(thread))
        val frames = mutableListOf<CrashFrame>()
        while (true) {
            val (field, type) = reader.nextKey() ?: break
            if (field == 4 && type == LENGTH && frames.size < CrashReport.MAX_FRAMES) {
                reader.message()?.let { frames += frame(it) }
            } else {
                reader.skip(type)
            }
        }
        return frames
    }

    /**
     * A `BacktraceFrame`: the library's file name alone, as its path holds the install's random
     * folder; the function; `rel_pc`, the offset in the library; and the library's build id. Never
     * marked in the app: whose native code a library holds cannot be told for certain here.
     */
    private fun frame(bytes: ByteArray): CrashFrame {
        val reader = Wire(ByteArrayInputStream(bytes))
        var relPc: Long? = null
        var function: String? = null
        var file: String? = null
        var buildId: String? = null
        while (true) {
            val (field, type) = reader.nextKey() ?: break
            when {
                field == 1 && type == VARINT -> relPc = reader.varint()
                field == 4 && type == LENGTH -> function = reader.string()
                field == 6 && type == LENGTH -> file = reader.string()
                field == 8 && type == LENGTH -> buildId = reader.string()
                else -> reader.skip(type)
            }
        }
        return CrashFrame(
            image = file?.substringAfterLast('/').orEmpty(),
            symbol = function,
            // An unsigned 64-bit offset past the backend's signed limit reads as negative, and is left out.
            offset = relPc,
            buildId = buildId,
        )
    }

    /** `SIGSEGV (SEGV_MAPERR)`: the signal's name and its code's, each a constant's name, never text. */
    private fun signalName(signal: ByteArray): String? {
        val reader = Wire(ByteArrayInputStream(signal))
        var name: String? = null
        var code: String? = null
        while (true) {
            val (field, type) = reader.nextKey() ?: break
            when {
                field == 2 && type == LENGTH -> name = reader.string()
                field == 4 && type == LENGTH -> code = reader.string()
                else -> reader.skip(type)
            }
        }
        val signalName = name?.takeIf(CONSTANT::matches) ?: return null
        return code?.takeIf(CONSTANT::matches)?.let { "$signalName ($it)" } ?: signalName
    }

    private val CONSTANT = Regex("[A-Z][A-Z0-9_]{0,31}")

    private const val VARINT = 0
    private const val FIXED64 = 1
    private const val LENGTH = 2
    private const val FIXED32 = 5

    /** Protocol buffers' wire format over [input]: keys, varints, and fields read or skipped. */
    private class Wire(private val input: InputStream) {

        /** The next field's number and wire type; null at the end of the message. */
        fun nextKey(): Pair<Int, Int>? {
            val key = varintOrEnd() ?: return null
            val field = (key ushr 3).toInt()
            if (field <= 0) throw IOException("no field")
            return field to (key and 7).toInt()
        }

        fun varint(): Long = varintOrEnd() ?: throw EOFException()

        /** A length-delimited field's bytes; null, and skipped, past [MAX_READ]. */
        fun message(): ByteArray? {
            val length = length()
            if (length > MAX_READ) {
                skipBytes(length)
                return null
            }
            val bytes = ByteArray(length.toInt())
            var read = 0
            while (read < bytes.size) {
                val count = input.read(bytes, read, bytes.size - read)
                if (count < 0) throw EOFException()
                read += count
            }
            return bytes
        }

        fun string(): String? = message()?.toString(Charsets.UTF_8)

        fun skip(type: Int) {
            when (type) {
                VARINT -> varint()
                FIXED64 -> skipBytes(8)
                LENGTH -> skipBytes(length())
                FIXED32 -> skipBytes(4)
                // Groups, long deprecated, and anything else: nothing a tombstone holds.
                else -> throw IOException("wire type $type")
            }
        }

        private fun length(): Long = varint().also { if (it < 0) throw IOException("length") }

        private fun skipBytes(count: Long) {
            var left = count
            while (left > 0) {
                val skipped = input.skip(left)
                if (skipped > 0) {
                    left -= skipped
                } else {
                    if (input.read() < 0) throw EOFException()
                    left--
                }
            }
        }

        private fun varintOrEnd(): Long? {
            var result = 0L
            var shift = 0
            while (shift < 64) {
                val byte = input.read()
                if (byte < 0) {
                    if (shift == 0) return null
                    throw EOFException()
                }
                result = result or ((byte and 0x7F).toLong() shl shift)
                if (byte and 0x80 == 0) return result
                shift += 7
            }
            throw IOException("varint too long")
        }
    }
}
