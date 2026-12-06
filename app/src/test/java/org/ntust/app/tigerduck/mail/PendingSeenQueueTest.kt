package org.ntust.app.tigerduck.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.mail.model.MailFlags

/**
 * The read and unread changes made on the phone that the server has yet to take (#840), as
 * Thunderbird keeps its pending set-flag commands: one per mail, the latest winning, the student's
 * own, and sent before anything reads the server's flags.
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
        val change = PendingSeen(me, "A${'\u001f'}B 課程", 42, 7, seen = true)
        assertEquals(change, PendingSeenCodec.decode(PendingSeenCodec.encode(change)))
        assertEquals(change.copy(seen = false), PendingSeenCodec.decode(PendingSeenCodec.encode(change.copy(seen = false))))
        assertNull(PendingSeenCodec.decode("garbage"))
    }

    @Test
    fun `one change per mail, the latest winning, and each student's own`() {
        assertTrue(queue.add(me, state.clears, "INBOX", 1, listOf(1L, 2L), seen = true))
        assertTrue(queue.add(me, state.clears, "INBOX", 1, listOf(2L), seen = false))
        assertTrue(queue.add(them, state.clears, "INBOX", 1, listOf(1L), seen = false))

        assertEquals(
            setOf(PendingSeen(me, "INBOX", 1, 1, true), PendingSeen(me, "INBOX", 1, 2, false)),
            queue.of(me).toSet(),
        )
        assertEquals(listOf(PendingSeen(them, "INBOX", 1, 1, false)), queue.of(them))
    }

    @Test
    fun `nothing is queued once the state has been cleared for whoever came next`() {
        val clears = state.clears
        state.clear()

        assertFalse(queue.add(me, clears, "INBOX", 1, listOf(1L), seen = true))
        assertTrue(queue.of(me).isEmpty())
    }

    @Test
    fun `a page read from the server shows what is queued for its mail, under its own version only`() {
        queue.add(me, state.clears, "INBOX", 1, listOf(1L), seen = true)
        queue.add(me, state.clears, "INBOX", 0, listOf(2L), seen = true)
        queue.add(me, state.clears, "INBOX", 1, listOf(3L), seen = false)
        val page = listOf(mailSummary(1), mailSummary(2), mailSummary(3, seen = true), mailSummary(4))

        val shown = queue.overlay({ me }, "INBOX", 1, page)
        assertEquals(listOf(true, true, false, false), shown.map { it.flags.seen })

        // Under another version the UIDs name other mail, but one queued with none known still counts.
        assertEquals(listOf(false, true, true, false), queue.overlay({ me }, "INBOX", 2, page).map { it.flags.seen })
        // Another student's page shows none of it, and nothing queued reads nobody's address.
        assertSame(page, queue.overlay({ them }, "INBOX", 1, page))
        assertSame(page, PendingSeenQueue(InMemoryMailStateStore()).overlay({ error("no address read") }, "INBOX", 1, page))
    }

    @Test
    fun `flags read from the server show what is queued too`() {
        queue.add(me, state.clears, "INBOX", 1, listOf(1L), seen = true)
        val flags = mapOf(1L to MailFlags.NONE, 2L to MailFlags.NONE)

        assertEquals(mapOf(1L to MailFlags.NONE.copy(seen = true), 2L to MailFlags.NONE), queue.overlayFlags({ me }, "INBOX", null, flags))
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
}
