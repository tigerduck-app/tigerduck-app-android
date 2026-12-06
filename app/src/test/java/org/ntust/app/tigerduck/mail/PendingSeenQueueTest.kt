package org.ntust.app.tigerduck.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.mail.model.MailFlags
import org.ntust.app.tigerduck.mail.store.PendingSeenWrite
import kotlin.concurrent.thread

/**
 * The read and unread changes made on the phone that the server has yet to take (#840), as
 * Thunderbird keeps its pending set-flag commands: one per mail and folder version, the latest
 * winning, the student's own, sent one flush at a time and before anything reads the server's flags.
 */
class PendingSeenQueueTest {
    private val state = InMemoryMailStateStore()
    private val queue = PendingSeenQueue(state)
    private val server = FakeMailServer()
    private val me = "b10000001@mail.ntust.edu.tw"
    private val them = "b10000002@mail.ntust.edu.tw"

    private fun session() = server.factory().open(MailCredentials("B10000001", "pw"))

    @Test
    fun `a change round trips through its stored form, a folder name with the separator included`() {
        val change = PendingSeenQueue.Queued(PendingSeen(me, "A${'\u001f'}B 課程", 42, 7, seen = true), revision = 3)
        assertEquals(change, PendingSeenCodec.decode(PendingSeenCodec.encode(change)))
        assertNull(PendingSeenCodec.decode("garbage"))
    }

    /** No change goes out without the folder version its UID was read under: one stored without is dropped. */
    @Test
    fun `a change stored with no folder version is dropped as it is read`() {
        val versionless = PendingSeenCodec.encode(PendingSeenQueue.Queued(PendingSeen(me, "INBOX", 0, 7, seen = true), revision = 1))
        state.updatePendingSeenIf(state.clears) { it + versionless }

        assertTrue(queue.of(me).isEmpty())
        assertEquals(listOf(false), queue.overlay({ me }, "INBOX", 1, listOf(mailSummary(7))).map { it.flags.seen })
    }

    @Test
    fun `what the queue cannot read is dropped as it is read and with the next change, never thrown`() {
        val legacy = listOf(me, "INBOX", "1", "7", "1").joinToString("\u001f")
        state.updatePendingSeenIf(state.clears) { it + "garbage" + legacy + "" }

        assertTrue(queue.of(me).isEmpty())
        queue.sendOn(session(), me, state.clears, PendingSeenDrops())
        assertTrue(server.seenStores.isEmpty())
        queue.add(me, state.clears, "INBOX", 1, listOf(8L), seen = true)
        assertEquals(1, state.pendingSeen().size)
    }

    /** A removal not stored is kept for the process: a change that went out never comes back. */
    @Test
    fun `a change sent while the queue cannot store stays gone from it, and a restart finds what was stored`() {
        val a = server.deliver("a")
        queue.add(me, state.clears, "INBOX", server.uidValidity, listOf(a), seen = true)
        state.failPendingWrites = true

        queue.sendOn(session(), me, state.clears, PendingSeenDrops())

        assertTrue(queue.of(me).isEmpty())
        assertTrue(queue.overlay({ me }, "INBOX", server.uidValidity, listOf(mailSummary(a))).none { it.flags.seen })
        state.restart()
        assertEquals("never stored", 1, queue.of(me).size)
    }

    /**
     * A mark sent at once outranks what was queued before it, and is outranked by what was made
     * after it: queued still, or [outranked] -- gone out already -- which it leaves out of its STORE.
     */
    @Test
    fun `a mark sent at once takes off what was queued before it, and leaves out what was made after`() {
        val a = server.deliver("a")
        val b = server.deliver("b")
        val c = server.deliver("c")
        queue.add(me, state.clears, "INBOX", server.uidValidity, listOf(a, b), seen = true)
        val made = queue.nextRevision()
        queue.add(me, state.clears, "INBOX", server.uidValidity, listOf(b), seen = false)

        val sent = queue.storeDirect(session(), me, state.clears, "INBOX", server.uidValidity, listOf(a, b, c), seen = true, revision = made) { it == c }

        assertEquals(listOf(a), sent)
        assertEquals(listOf(PendingSeen(me, "INBOX", server.uidValidity, b, false)), queue.of(me))
        assertEquals(listOf(FakeMailServer.SeenStore("B10000001", "INBOX", listOf(a), true)), server.seenStores.toList())
    }

    @Test
    fun `a change queued late does not replace one made after it`() {
        val older = queue.nextRevision()
        queue.add(me, state.clears, "INBOX", 1, listOf(1L), seen = false)

        queue.add(me, state.clears, "INBOX", 1, listOf(1L, 2L), seen = true, revision = older)
        queue.add(me, state.clears, "INBOX", 1, listOf(3L), seen = true, revision = older) { it == 3L }

        assertEquals(setOf(PendingSeen(me, "INBOX", 1, 1, false), PendingSeen(me, "INBOX", 1, 2, true)), queue.of(me).toSet())
    }

    @Test
    fun `one change per mail, the latest winning, and each student's own`() {
        assertEquals(PendingSeenQueue.Added.QUEUED, queue.add(me, state.clears, "INBOX", 1, listOf(1L, 2L), seen = true))
        assertEquals(PendingSeenQueue.Added.QUEUED, queue.add(me, state.clears, "INBOX", 1, listOf(2L), seen = false))
        assertEquals(PendingSeenQueue.Added.QUEUED, queue.add(them, state.clears, "INBOX", 1, listOf(1L), seen = false))

        assertEquals(
            setOf(PendingSeen(me, "INBOX", 1, 1, true), PendingSeen(me, "INBOX", 1, 2, false)),
            queue.of(me).toSet(),
        )
        assertEquals(listOf(PendingSeen(them, "INBOX", 1, 1, false)), queue.of(them))
    }

    @Test
    fun `a change for a newer version of a folder drops what was queued for the older one`() {
        queue.add(me, state.clears, "INBOX", 1, listOf(1L, 5L), seen = true)
        queue.add(me, state.clears, "Sent", 1, listOf(1L), seen = true)

        assertEquals(PendingSeenQueue.Added.QUEUED, queue.add(me, state.clears, "INBOX", 2, listOf(5L), seen = false))

        assertEquals(setOf(PendingSeen(me, "INBOX", 2, 5, false), PendingSeen(me, "Sent", 1, 1, true)), queue.of(me).toSet())
    }

    @Test
    fun `a change under an older version than the folder's newest known replaces nothing`() {
        queue.add(me, state.clears, "INBOX", 2, listOf(5L), seen = true)

        assertEquals(PendingSeenQueue.Added.STALE, queue.add(me, state.clears, "INBOX", 1, listOf(5L), seen = false))
        // Nor on an empty queue, once the caller knows a newer version of the folder.
        assertEquals(PendingSeenQueue.Added.STALE, queue.add(me, state.clears, "Sent", 1, listOf(1L), seen = true, newestKnown = 2))

        assertEquals(listOf(PendingSeen(me, "INBOX", 2, 5, true)), queue.of(me))
    }

    @Test
    fun `nothing is queued once the state has been cleared for whoever came next`() {
        val clears = state.clears
        state.clear()

        assertEquals(PendingSeenQueue.Added.LEFT, queue.add(me, clears, "INBOX", 1, listOf(1L), seen = true))
        assertTrue(queue.of(me).isEmpty())
    }

    @Test
    fun `a queue that could not be stored says so, and holds nothing of the change`() {
        state.failPendingWrites = true

        assertEquals(PendingSeenQueue.Added.NOT_STORED, queue.add(me, state.clears, "INBOX", 1, listOf(1L), seen = true))
        assertTrue(queue.of(me).isEmpty())
    }

    @Test
    fun `a page read from the server shows what is queued for its mail, under its own version only`() {
        queue.add(me, state.clears, "INBOX", 1, listOf(1L), seen = true)
        queue.add(me, state.clears, "INBOX", 1, listOf(3L), seen = false)
        val page = listOf(mailSummary(1), mailSummary(2), mailSummary(3, seen = true), mailSummary(4))

        assertEquals(listOf(true, false, false, false), queue.overlay({ me }, "INBOX", 1, page).map { it.flags.seen })
        // Under another version the UIDs name other mail.
        assertSame(page, queue.overlay({ me }, "INBOX", 2, page))
        // Another student's page shows none of it, and nothing queued reads nobody's address.
        assertSame(page, queue.overlay({ them }, "INBOX", 1, page))
        assertSame(page, PendingSeenQueue(InMemoryMailStateStore()).overlay({ error("no address read") }, "INBOX", 1, page))
    }

    @Test
    fun `flags read from the server show what is queued too`() {
        queue.add(me, state.clears, "INBOX", 1, listOf(1L), seen = true)
        val flags = mapOf(1L to MailFlags.NONE, 2L to MailFlags.NONE)

        assertEquals(mapOf(1L to MailFlags.NONE.copy(seen = true), 2L to MailFlags.NONE), queue.overlayFlags({ me }, "INBOX", 1, flags))
        assertEquals(flags, queue.overlayFlags({ me }, "INBOX", 2, flags))
    }

    @Test
    fun `the queue goes out one STORE per folder version and flag, and leaves the queue`() {
        val a = server.deliver("a")
        val b = server.deliver("b")
        val c = server.deliver("c", seen = true)
        queue.add(me, state.clears, "INBOX", server.uidValidity, listOf(a, b), seen = true)
        queue.add(me, state.clears, "INBOX", server.uidValidity, listOf(c), seen = false)
        val sent = mutableListOf<List<PendingSeen>>()

        val drops = PendingSeenDrops()
        queue.sendOn(session(), me, state.clears, drops) { sent += it }

        assertEquals(
            setOf(FakeMailServer.SeenStore("B10000001", "INBOX", listOf(a, b), true), FakeMailServer.SeenStore("B10000001", "INBOX", listOf(c), false)),
            server.seenStores.toSet(),
        )
        assertEquals(setOf(listOf(a, b), listOf(c)), sent.map { part -> part.map { it.uid } }.toSet())
        assertTrue(queue.of(me).isEmpty())
        assertTrue(drops.isEmpty)
    }

    @Test
    fun `a change made while its STORE was out stays for the next one`() {
        val a = server.deliver("a")
        queue.add(me, state.clears, "INBOX", server.uidValidity, listOf(a), seen = true)
        server.onSetSeen = {
            server.onSetSeen = null
            queue.add(me, state.clears, "INBOX", server.uidValidity, listOf(a), seen = false)
        }

        queue.sendOn(session(), me, state.clears, PendingSeenDrops())

        assertEquals(listOf(PendingSeen(me, "INBOX", server.uidValidity, a, false)), queue.of(me))
    }

    /** By its revision, not by what it says: one made again the same while out is a change of its own. */
    @Test
    fun `a change made away and back while its STORE was out stays too`() {
        val a = server.deliver("a")
        queue.add(me, state.clears, "INBOX", server.uidValidity, listOf(a), seen = true)
        server.onSetSeen = {
            server.onSetSeen = null
            queue.add(me, state.clears, "INBOX", server.uidValidity, listOf(a), seen = false)
            queue.add(me, state.clears, "INBOX", server.uidValidity, listOf(a), seen = true)
        }

        queue.sendOn(session(), me, state.clears, PendingSeenDrops())

        assertEquals(listOf(PendingSeen(me, "INBOX", server.uidValidity, a, true)), queue.of(me))
    }

    /**
     * Two senders on connections of their own -- the background check's and the mail screens' --
     * one at a time: one that read the queue before a newer change can never send its older one
     * after the newer one went out.
     */
    @Test
    fun `two senders racing leave the server with the latest change, or the queue still holding it`() {
        val a = server.deliver("a")
        queue.add(me, state.clears, "INBOX", server.uidValidity, listOf(a), seen = true)
        var second: Thread? = null
        server.onSetSeen = {
            server.onSetSeen = null
            // While the first sender's "read" is out: marked unread, and a second sender starts.
            queue.add(me, state.clears, "INBOX", server.uidValidity, listOf(a), seen = false)
            second = thread { PendingSeenQueue(state).sendOn(session(), me, state.clears, PendingSeenDrops()) }
            // Time for a second sender that does not wait for the first to send everything.
            second!!.join(500)
        }

        queue.sendOn(session(), me, state.clears, PendingSeenDrops())
        second!!.join(10_000)

        val serverSeen = server.folders.getValue("INBOX").single().summary.flags.seen
        val left = queue.of(me)
        assertTrue("the server or the queue has the latest change", !serverSeen || left == listOf(PendingSeen(me, "INBOX", server.uidValidity, a, false)))
        assertFalse(serverSeen)
        assertTrue(left.isEmpty())
    }

    @Test
    fun `a batch larger than one STORE names goes in parts`() {
        val uids = (1..MailRepository.SEEN_STORE_UIDS + 1).map { server.deliver("m$it") }
        queue.add(me, state.clears, "INBOX", server.uidValidity, uids, seen = true)

        queue.sendOn(session(), me, state.clears, PendingSeenDrops())

        assertEquals(listOf(MailRepository.SEEN_STORE_UIDS, 1), server.seenStores.map { it.uids.size })
        assertTrue(queue.of(me).isEmpty())
    }

    @Test
    fun `a change for a folder recreated since is dropped, and the folder named`() {
        val a = server.deliver("a")
        val readUnder = server.uidValidity
        queue.add(me, state.clears, "INBOX", readUnder, listOf(a), seen = true)
        server.uidValidity = readUnder + 1

        val drops = PendingSeenDrops()
        queue.sendOn(session(), me, state.clears, drops)

        assertTrue(server.seenStores.isEmpty())
        assertTrue(queue.of(me).isEmpty())
        assertEquals(setOf("INBOX"), drops.recreated)
        assertFalse(server.folders.getValue("INBOX").single().summary.flags.seen)
    }

    @Test
    fun `a change the server refuses is dropped, and its mail named for a read-back`() {
        val uids = listOf(server.deliver("a"), server.deliver("b"))
        queue.add(me, state.clears, "INBOX", server.uidValidity, uids, seen = true)
        server.refuseSeenAfter = 1

        val drops = PendingSeenDrops()
        queue.sendOn(session(), me, state.clears, drops)

        assertTrue(queue.of(me).isEmpty())
        assertEquals(listOf(uids), drops.refused.map { part -> part.map { it.uid } })
    }

    @Test
    fun `a change cut off by the network stays queued, and the failure is thrown`() {
        val a = server.deliver("a")
        queue.add(me, state.clears, "INBOX", server.uidValidity, listOf(a), seen = true)
        val session = session()
        server.nextCallError = MailError.Network()

        val thrown = runCatching { queue.sendOn(session, me, state.clears, PendingSeenDrops()) }.exceptionOrNull()

        assertTrue(thrown is MailError.Network)
        assertEquals(listOf(PendingSeen(me, "INBOX", server.uidValidity, a, true)), queue.of(me))
    }

    @Test
    fun `only the sender's own changes go out on their session`() {
        val a = server.deliver("a")
        queue.add(them, state.clears, "INBOX", server.uidValidity, listOf(a), seen = true)

        queue.sendOn(session(), me, state.clears, PendingSeenDrops())

        assertTrue(server.seenStores.isEmpty())
        assertEquals(1, queue.of(them).size)
    }

    @Test
    fun `the state's write says when it was refused or not stored`() {
        val clears = state.clears
        assertEquals(PendingSeenWrite.WRITTEN, state.updatePendingSeenIf(clears) { it + "x" })
        state.failPendingWrites = true
        assertEquals(PendingSeenWrite.NOT_STORED, state.updatePendingSeenIf(clears) { it + "y" })
        state.clear()
        assertEquals(PendingSeenWrite.CLEARED, state.updatePendingSeenIf(clears) { it + "z" })
    }
}
