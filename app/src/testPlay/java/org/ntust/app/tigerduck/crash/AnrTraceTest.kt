package org.ntust.app.tigerduck.crash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InputStream

/**
 * An ANR's frames, from the main thread of the trace its exit info holds: the Java and Kotlin
 * frames alone, top first. Nothing else of the trace, which names every thread, the command line
 * and the locks, is read into the report.
 */
class AnrTraceTest {

    private val trace = """
        ----- pid 4321 at 2026-12-01 10:00:00.000000000+0800 -----
        Cmd line: org.ntust.app.tigerduck
        Build fingerprint: 'google/oriole/oriole:14/AP2A/1:user/release-keys'

        DALVIK THREADS (3):
        "Signal Catcher" daemon prio=10 tid=2 Runnable
          | group="system" sCount=0 ucsCount=0 flags=0 obj=0x12c40000 self=0xb400
          at com.example.Other.notMain(Other.java:1)

        "main" prio=5 tid=1 Blocked
          | group="main" sCount=1 ucsCount=0 flags=1 obj=0x72c4a0b8 self=0xb400007
          | sysTid=4321 nice=-10 cgrp=top-app sched=0/0 handle=0x7a
          native: #00 pc 000000000009b4c8  /apex/com.android.runtime/lib64/bionic/libc.so (__futex+8) (BuildId: a87908b4)
          at org.ntust.app.tigerduck.mail.MailRepository.load(MailRepository.kt:120)
          - waiting to lock <0x0f3a> (a java.lang.Object) held by thread 12 for B11000000
          at a.b.c(Unknown Source:4)
          at android.os.MessageQueue.nativePollOnce(Native method)
          at android.os.Looper.loop(Looper.java:288)
          at android.app.ActivityThread.main(ActivityThread.java:8177)

        "Binder:4321_1" prio=5 tid=3 Native
          at com.example.Binder.run(Binder.java:2)

        ----- end 4321 -----
    """.trimIndent()

    @Test
    fun `the main thread's Java frames, top first, with file and line`() {
        val frames = AnrTraces.mainThreadFrames(trace.byteInputStream())

        assertEquals(
            listOf(
                CrashFrame("org.ntust.app.tigerduck.mail.MailRepository", "load", location = "MailRepository.kt:120", inApp = true),
                CrashFrame("a.b", "c", location = "Unknown Source:4"),
                CrashFrame("android.os.MessageQueue", "nativePollOnce"),
                CrashFrame("android.os.Looper", "loop", location = "Looper.java:288"),
                CrashFrame("android.app.ActivityThread", "main", location = "ActivityThread.java:8177"),
            ),
            frames,
        )
    }

    @Test
    fun `nothing but frames is read`() {
        val text = AnrTraces.mainThreadFrames(trace.byteInputStream()).toString()

        listOf("B11000000", "Cmd line", "lock", "Other", "Binder", "libc").forEach { assertFalse(it, text.contains(it)) }
    }

    @Test
    fun `at most 64 frames`() {
        val deep = "\"main\" prio=5 tid=1 Runnable\n" + (0 until 100).joinToString("\n") { "  at a.B.m$it(B.java:$it)" }

        val frames = AnrTraces.mainThreadFrames(deep.byteInputStream())
        assertEquals(64, frames.size)
        assertEquals("m0", frames.first().symbol)
    }

    @Test
    fun `a trace with no main thread has no frames`() {
        assertTrue(AnrTraces.mainThreadFrames("\"Signal Catcher\" daemon\n  at a.B.c(B.java:1)\n".byteInputStream()).isEmpty())
        assertTrue(AnrTraces.mainThreadFrames("".byteInputStream()).isEmpty())
    }

    @Test
    fun `a line past the cap is skipped, not kept, and the frames after it are read`() {
        val long = "\"main\" prio=5 tid=1 Runnable\n  at a.B.c(" + "x".repeat(100_000) + ")\n  at a.B.d(B.java:2)\n"

        assertEquals(listOf(CrashFrame("a.B", "d", location = "B.java:2")), AnrTraces.mainThreadFrames(long.byteInputStream()))
    }

    @Test
    fun `a trace is read no further than its cap, a line with no end included`() {
        var read = 0L
        // Endless, as a broken trace could be; reading 64 MB of it is reading too far.
        val endless = object : InputStream() {
            override fun read(): Int = read(ByteArray(1), 0, 1).let { if (it < 0) it else 'x'.code }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (read > 64L shl 20) throw IOException("read too far")
                b.fill('x'.code.toByte(), off, off + len)
                read += len
                return len
            }
        }

        assertTrue(AnrTraces.mainThreadFrames(endless).isEmpty())
        assertTrue("read $read bytes", read <= AnrTraces.MAX_BYTES + 64 * 1024)
    }

    @Test
    fun `a frame line this cannot read is skipped`() {
        val odd = "\"main\" prio=5 tid=1 Runnable\n  at nodot(B.java:1)\n  at a.B.c(B.java:x)\n"

        val frames = AnrTraces.mainThreadFrames(odd.byteInputStream())
        assertEquals(1, frames.size)
        assertNull(frames.single().location)
    }
}
