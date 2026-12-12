package org.ntust.app.tigerduck.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.mail.model.MailFlags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Read-your-writes' marks (#840), kept only while a read that began before them is under way. */
class MarkLedgerTest {
    private val me = "b10000001@mail.ntust.edu.tw"

    @Test
    fun `a mark stands over a read begun before it, and is let go once no such read is under way`() {
        val before = MarkLedger.begin()
        MarkLedger.record(me, "INBOX", 7, listOf(1L), on = true)
        val after = MarkLedger.begin()

        assertEquals(mapOf(1L to FlagMarks(seen = true)), MarkLedger.markedSince(before.since, me, "INBOX", 7))
        assertEquals("another version names another mail", emptyMap<Long, FlagMarks>(), MarkLedger.markedSince(before.since, me, "INBOX", 8))
        assertEquals(emptyMap<Long, FlagMarks>(), MarkLedger.markedSince(after.since, me, "INBOX", 7))

        MarkLedger.end(before)
        assertEquals("only a read begun after it is left", 0, MarkLedger.size)
        MarkLedger.end(after)
        // With no read under way, a mark is not kept at all.
        MarkLedger.record(me, "INBOX", 7, listOf(2L), on = true)
        assertEquals(0, MarkLedger.size)
    }

    @Test
    fun `a sign-out forgets every mark`() {
        MarkLedger.reading { since ->
            MarkLedger.record(me, "INBOX", 7, listOf(1L), on = false)
            MarkLedger.clear()
            assertEquals(emptyMap<Long, FlagMarks>(), MarkLedger.markedSince(since, me, "INBOX", 7))
        }
    }

    /**
     * A read's write to the index can wait a long time on the index's own lock (a VACUUM, a clear):
     * the ledger is not held through it, so a sign-out's clear on the main thread, and a mark,
     * never wait for it.
     */
    @Test
    fun `a clear and a mark go through at once while a read's write waits`() {
        val writing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val read = thread {
            MarkLedger.reading { since ->
                MarkLedger.withMarked(since, me, "INBOX", 7, rewrite = {}) {
                    writing.countDown()
                    release.await(10, TimeUnit.SECONDS)
                }
            }
        }
        writing.await(10, TimeUnit.SECONDS)

        val other = thread {
            MarkLedger.clear()
            MarkLedger.record(me, "INBOX", 7, listOf(1L), on = true)
        }
        other.join(1_000)
        val waited = other.isAlive
        release.countDown()
        read.join(10_000)
        other.join(10_000)

        assertFalse("the clear and the mark waited for the read's write", waited)
    }

    @Test
    fun `a read that throws or is cancelled lets go all the same, and later marks are not kept`() {
        val _ = runCatching { MarkLedger.reading { throw IllegalStateException("the read failed") } }
        assertEquals(0, MarkLedger.readsUnderWay)

        runBlocking {
            val started = CountDownLatch(1)
            val read = launch(Dispatchers.Default) { MarkLedger.reading { started.countDown(); delay(10_000) } }
            started.await(10, TimeUnit.SECONDS)
            assertEquals(1, MarkLedger.readsUnderWay)
            read.cancelAndJoin()
        }
        assertEquals(0, MarkLedger.readsUnderWay)

        MarkLedger.record(me, "INBOX", 7, listOf(1L), on = true)
        assertEquals(0, MarkLedger.size)
    }

    @Test
    fun `another student's mark never stands over this one's mail`() {
        MarkLedger.reading { since ->
            MarkLedger.record("b10000002@mail.ntust.edu.tw", "INBOX", 7, listOf(1L), on = true)

            assertEquals(emptyMap<Long, FlagMarks>(), MarkLedger.markedSince(since, me, "INBOX", 7))
            assertFalse(MarkLedger.overlay(since, me, "INBOX", 7, listOf(mailSummary(1))).single().flags.seen)
        }
    }

    @Test
    fun `marks of one mail made one after another end on the latest`() {
        MarkLedger.reading { since ->
            MarkLedger.record(me, "INBOX", 7, listOf(1L), on = true)
            MarkLedger.record(me, "INBOX", 7, listOf(1L), on = false)

            assertEquals(mapOf(1L to FlagMarks(seen = false)), MarkLedger.markedSince(since, me, "INBOX", 7))
        }
    }

    /**
     * A mark recorded after a read's look, whose own write lands before the read's: the read's
     * write would leave the older flag, so it writes the mark's value again.
     */
    @Test
    fun `a mark that lands between a read's look and its write is written again after it`() {
        val index = HashMap<Long, Boolean>()
        MarkLedger.reading { since ->
            MarkLedger.withMarked(since, me, "INBOX", 7, rewrite = { newer -> newer.forEach { (uid, m) -> m.seen?.let { index[uid] = it } } }) { marked ->
                // The mark, and its own write, while the read's write is on its way.
                MarkLedger.record(me, "INBOX", 7, listOf(1L), on = true)
                index[1L] = true
                index[1L] = marked[1L]?.seen ?: MailFlags.NONE.seen
            }
        }

        assertTrue(index.getValue(1L))
    }

    /** #860: a mail's flag and its read state are marked apart, and each stands over the server's alone. */
    @Test
    fun `a flag and a read mark of one mail are kept apart`() {
        MarkLedger.reading { since ->
            MarkLedger.record(me, "INBOX", 7, listOf(1L), on = true, flag = MarkFlag.FLAGGED)
            MarkLedger.record(me, "INBOX", 7, listOf(1L), on = false)
            MarkLedger.record(me, "INBOX", 7, listOf(2L), on = true, flag = MarkFlag.FLAGGED)

            assertEquals(
                mapOf(1L to FlagMarks(seen = false, flagged = true), 2L to FlagMarks(flagged = true)),
                MarkLedger.markedSince(since, me, "INBOX", 7),
            )
            val read = MailFlags.NONE.copy(seen = true)
            val shown = MarkLedger.overlay(since, me, "INBOX", 7, listOf(mailSummary(1).copy(flags = read), mailSummary(2).copy(flags = read)))
            assertEquals(listOf(false to true, true to true), shown.map { it.flags.seen to it.flags.flagged })
        }
    }

    /**
     * Codex round 1 on #860: a read's write took a flag mark made before its look, and a read mark
     * made during the write is written again after it. That second write is of the server's answer
     * with marks over it, so it has to carry the flag mark too, or it puts the server's older flag back.
     */
    @Test
    fun `a write again after a read's write keeps the other flag's mark made before it`() {
        val index = HashMap<Long, FlagMarks>()
        MarkLedger.reading { since ->
            MarkLedger.record(me, "INBOX", 7, listOf(1L), on = true, flag = MarkFlag.FLAGGED)
            MarkLedger.withMarked(since, me, "INBOX", 7, rewrite = { newer -> index.putAll(newer) }) { marked ->
                MarkLedger.record(me, "INBOX", 7, listOf(1L), on = true)
                index.putAll(marked)
            }
        }

        assertEquals(FlagMarks(seen = true, flagged = true), index.getValue(1L))
    }
}
