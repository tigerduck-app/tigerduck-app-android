package org.ntust.app.tigerduck.crash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * A native crash's tombstone, as Android 12 and later hand it over in its exit info (AOSP
 * `system/core/debuggerd/proto/tombstone.proto`): the crashed thread's frames and the signal,
 * never the abort message, which is text the crashing code wrote.
 */
class TombstoneTest {

    /** Protocol buffers' wire format, as much of it as a tombstone takes. */
    private class Proto {
        private val out = ByteArrayOutputStream()

        fun varint(field: Int, value: Long) = apply {
            key(field, 0)
            write(value)
        }

        fun fixed64(field: Int) = apply {
            key(field, 1)
            out.write(ByteArray(8))
        }

        fun fixed32(field: Int) = apply {
            key(field, 5)
            out.write(ByteArray(4))
        }

        fun string(field: Int, value: String) = bytes(field, value.toByteArray())

        fun bytes(field: Int, value: ByteArray) = apply {
            key(field, 2)
            write(value.size.toLong())
            out.write(value)
        }

        fun message(field: Int, build: Proto.() -> Unit) = bytes(field, Proto().apply(build).toByteArray())

        fun toByteArray(): ByteArray = out.toByteArray()

        private fun key(field: Int, wireType: Int) = write(((field shl 3) or wireType).toLong())

        private fun write(value: Long) {
            var rest = value
            while (rest and 0x7FL.inv() != 0L) {
                out.write(((rest and 0x7F) or 0x80).toInt())
                rest = rest ushr 7
            }
            out.write(rest.toInt())
        }
    }

    private fun Proto.frame(relPc: Long, function: String, file: String, buildId: String) = message(4) {
        varint(1, relPc)
        varint(2, 0x7000000000L + relPc)
        string(4, function)
        varint(5, 8)
        string(6, file)
        string(8, buildId)
    }

    private fun Proto.thread(id: Int, frames: Proto.() -> Unit) = message(16) {
        varint(1, id.toLong())
        message(2) {
            varint(1, id.toLong())
            string(2, "thread $id")
            message(3) { string(1, "x0"); varint(2, 1) }
            frames()
        }
    }

    private fun tombstone(withSignal: Boolean = true, crashedThread: Int = 7, frames: Int = 3) = Proto().apply {
        varint(1, 3)
        string(2, "google/oriole/oriole:14/AP2A/1:user/release-keys")
        varint(5, 1234)
        varint(6, crashedThread.toLong())
        string(9, "org.ntust.app.tigerduck")
        if (withSignal) message(10) {
            varint(1, 11)
            string(2, "SIGSEGV")
            varint(3, 1)
            string(4, "SEGV_MAPERR")
            varint(8, 1)
            varint(9, 0)
        }
        string(14, "Abort message: 'B11000000 course 1234 secret'")
        thread(3) { frame(1, "other", "/system/lib64/libother.so", "00ff") }
        thread(7) {
            repeat(frames) { index ->
                frame(
                    0x4b2a8L + index,
                    "_ZN3art6Thread4DumpEv",
                    "/data/app/~~aa==/org.ntust.app.tigerduck-bb==/lib/arm64/libfoo.so",
                    "a87908b48b368e6282bcc9f34bcfc28c",
                )
            }
        }
        message(17) { string(1, "/system/lib64/libc.so") }
        fixed64(200)
        fixed32(201)
        message(18) { string(1, "main"); message(2) { string(4, "log line with B11000000") } }
    }.toByteArray()

    @Test
    fun `the crashed thread's frames, top first, with the library, offset and build id`() {
        val crash = Tombstones.read(tombstone().inputStream())!!

        assertEquals("SIGSEGV (SEGV_MAPERR)", crash.exceptionType)
        assertEquals(3, crash.frames.size)
        val top = crash.frames.first()
        assertEquals("libfoo.so", top.image)
        assertEquals("_ZN3art6Thread4DumpEv", top.symbol)
        assertEquals(0x4b2a8L, top.offset)
        assertEquals("a87908b48b368e6282bcc9f34bcfc28c", top.buildId)
        assertFalse("never guessed for native code", top.inApp)
    }

    @Test
    fun `the abort message and the logs are never read into the report`() {
        val crash = Tombstones.read(tombstone().inputStream())!!
        val text = crash.toString()

        listOf("B11000000", "1234", "secret", "Abort").forEach { assertFalse(it, text.contains(it)) }
    }

    @Test
    fun `at most 64 frames`() {
        assertEquals(64, Tombstones.read(tombstone(frames = 100).inputStream())!!.frames.size)
    }

    @Test
    fun `no signal is an unknown type`() {
        assertEquals("unknown", Tombstones.read(tombstone(withSignal = false).inputStream())!!.exceptionType)
    }

    @Test
    fun `a tombstone with no frames for the crashed thread, or one cut short, is none`() {
        assertNull(Tombstones.read(tombstone(crashedThread = 99).inputStream()))
        val whole = tombstone()
        assertNull(Tombstones.read(whole.copyOf(whole.size / 2).inputStream()))
        assertNull(Tombstones.read(ByteArray(0).inputStream()))
        assertNull(Tombstones.read(byteArrayOf(0x0b, 0x01).inputStream()))
    }
}
