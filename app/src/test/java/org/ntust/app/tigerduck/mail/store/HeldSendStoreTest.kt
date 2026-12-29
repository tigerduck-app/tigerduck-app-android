package org.ntust.app.tigerduck.mail.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.mail.store.HeldSendStore.Fields
import org.ntust.app.tigerduck.mail.store.HeldSendStore.Keep
import java.io.File
import org.ntust.app.tigerduck.mail.openSignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries

class HeldSendStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val me = "b00015999@mail.ntust.edu.tw"
    private val root by lazy { File(tmp.root, "held") }

    /** The store as a process sees it; a new one on the same directory is the app after a restart. */
    private fun store() = HeldSendStore(root, clock = { 1_000L })

    private val fields = Fields(
        mode = "REPLY", sourceFolder = "INBOX", sourceUid = 42, sourceLoaded = true,
        inReplyTo = "<a@x>", references = "<r@x> <a@x>",
        to = listOf("\"Chen, Bob\" <bob@x.tw>"), cc = listOf("amy@x.tw"), bcc = emptyList(),
        subject = "Re: Lab", body = "See attached.",
    )

    private val picked = Keep("p1", "report.pdf", "application/pdf", 5, open = { "%PDF-".byteInputStream() })
    private val carried = Keep("orig-2", "slides.pdf", "application/pdf", 900, original = HeldSendStore.Original("INBOX", 42, "2", 7))

    @Test
    fun `a held mail comes back after the app restarts, with copies of the files picked`() {
        assertTrue(store().keep("m1", me, fields, listOf(picked, carried), openSignIn()))

        val back = store().orphan(me)!!

        assertEquals("m1", back.id)
        assertEquals(fields, back.fields)
        assertNull("held, its send not started", back.sendingSinceMs)
        assertEquals("%PDF-", back.attachments[0].copy!!.readText())
        assertEquals(listOf("report.pdf", "slides.pdf"), back.attachments.map { it.fileName })
        assertEquals(HeldSendStore.Original("INBOX", 42, "2", 7), back.attachments[1].original)
    }

    @Test
    fun `a kept draft keeps what its UID was read under, not known in a record of an older build`() {
        val draft = fields.copy(mode = "DRAFT", sourceUidValidity = 7, fromList = true)
        assertTrue(store().keep("m1", me, draft, emptyList(), openSignIn()))
        assertEquals(draft, store().orphan(me)!!.fields)

        val record = root.walk().single { it.isFile }
        val older = record.readText().replace(",\"sourceUidValidity\":7,\"fromList\":true", "")
        assertTrue(older != record.readText())
        record.writeText(older)
        assertEquals(draft.copy(sourceUidValidity = null, fromList = false), store().orphan(me)!!.fields)
    }

    @Test
    fun `a carried-over file an older build kept, read under no one knows what, is named as missing`() {
        assertTrue(store().keep("m1", me, fields, listOf(carried), openSignIn()))
        val record = root.walk().single { it.isFile }
        val older = record.readText().replace(",\"uidValidity\":7", "")
        assertTrue(older != record.readText())
        record.writeText(older)

        val back = store().orphan(me)!!

        assertEquals(listOf("slides.pdf"), back.missing)
        assertTrue(back.attachments.isEmpty())
    }

    @Test
    fun `a picked file whose copy is gone comes back named as missing, the rest as they were`() {
        assertTrue(store().keep("m1", me, fields, listOf(picked, carried), openSignIn()))
        val copy = store().orphan(me)!!.attachments[0].copy!!
        copy.delete()

        val back = store().orphan(me)!!

        assertEquals(listOf("slides.pdf"), back.attachments.map { it.fileName })
        assertEquals(listOf("report.pdf"), back.missing)
    }

    @Test
    fun `one whose send had started comes back saying since when`() {
        val store = store()
        store.keep("m1", me, fields, emptyList(), openSignIn())

        store.markSending("m1")

        assertEquals(1_000L, store().orphan(me)?.sendingSinceMs)
    }

    @Test
    fun `a mail a composer of this process holds is not an orphan, until the process is gone`() {
        val store = store()
        store.keep("m1", me, fields, emptyList(), openSignIn())

        assertNull(store.orphan(me))
        assertNotNull(store().orphan(me))
    }

    @Test
    fun `a composer adopting a mail holds it for this process`() {
        store().keep("m1", me, fields, emptyList(), openSignIn())
        val store = store()

        assertEquals(fields, store.adopt("m1", me)?.fields)
        assertNull(store.orphan(me))
        assertNull("one composer at a time", store.adopt("m1", me))
        assertNull("not another student's to adopt", store().adopt("m1", "b00015998@mail.ntust.edu.tw"))
    }

    @Test
    fun `a sign-out empties only the departing student's held mail`() {
        val next = "b00015998@mail.ntust.edu.tw"
        val store = store()
        store.keep("mine", me, fields, emptyList(), openSignIn())
        store.keep("next", next, fields, emptyList(), openSignIn())

        store.clear(me)

        assertFalse(File(root, "mine").exists())
        assertEquals("next", store().orphan(next)?.id)
    }

    @Test
    fun `a sign-out's late cleanup leaves a mail a sign-in since has kept`() {
        val store = store()
        val left = openSignIn()
        store.keep("before", me, fields, emptyList(), left)
        // The same student signed in again, and kept a mail, before the cleanup ran.
        store.keep("since", me, fields, emptyList(), openSignIn())
        // And one this process did not keep: from before a restart.
        File(root, "earlier").mkdirs()
        HeldSendStore(root).keep("earlier", me, fields, emptyList(), openSignIn())

        store.clear(me) { it == left }

        assertFalse(File(root, "before").exists())
        assertFalse(File(root, "earlier").exists())
        assertEquals("since", store().orphan(me)?.id)
    }

    @Test
    fun `a sign-in that has ended keeps nothing, not even over what it kept`() {
        val store = store()
        val signIns = SignInSeries()
        val ending = signIns.current
        assertTrue(store.keep("m1", me, fields, emptyList(), ending))

        signIns.end()

        assertFalse(store.keep("m2", me, fields, emptyList(), ending))
        assertFalse(File(root, "m2").exists())
        assertFalse(store.keep("m1", me, fields.copy(subject = "changed"), emptyList(), ending))
        assertEquals(fields, store().orphan(me)?.fields)
    }

    @Test
    fun `marking a mail as sending says whether it was marked`() {
        val store = store()
        store.keep("m1", me, fields, emptyList(), openSignIn())

        assertNotNull(store.markSending("m1"))
        File(root, "m1").deleteRecursively()
        assertNull(store.markSending("m1"))
    }

    @Test
    fun `a mark taken back puts the marker before it back, and only on the record it marked`() {
        var now = 1_000L
        val store = HeldSendStore(root, clock = { now })
        store.keep("m1", me, fields, emptyList(), openSignIn())
        // An earlier attempt that may have gone out.
        now = 2_000L
        store.markSending("m1")
        now = 3_000L
        val retry = checkNotNull(store.markSending("m1"))

        assertTrue(store.unmarkSending("m1", retry))
        assertEquals("still says it may have gone out", 2_000L, HeldSendStore(root).orphan(me)?.sendingSinceMs)
        // Marked again since: a stale mark puts nothing back.
        now = 4_000L
        store.markSending("m1")
        assertFalse(store.unmarkSending("m1", retry))
        assertEquals(4_000L, HeldSendStore(root).orphan(me)?.sendingSinceMs)
    }

    @Test
    fun `another student's held mail is never handed out, and goes when looked for`() {
        store().keep("m1", me, fields, listOf(picked), openSignIn())

        assertNull(store().orphan("b00015998@mail.ntust.edu.tw"))
        assertNull(store().orphan(me))
        assertFalse(File(root, "m1").exists())
    }

    @Test
    fun `an unreadable or half-written mail is dropped, not handed out`() {
        File(root, "garbage").apply { mkdirs() }.resolve("record.json").writeText("{ not json")
        File(root, "partial").apply { mkdirs() }.resolve("a0").writeText("half a file")
        File(root, "old").apply { mkdirs() }.resolve("record.json").writeText("""{"version":99,"owner":"$me"}""")
        File(root, "empty").apply { mkdirs() }.resolve("record.json").writeText("""{"version":1}""")

        assertNull(store().orphan(me))
        assertEquals(emptyList<String>(), root.list().orEmpty().toList())
    }

    @Test
    fun `a sign-out empties it, and a save for an account that left is refused`() {
        val store = store()
        store.keep("m1", me, fields, listOf(picked), openSignIn())

        store.clear(null)

        assertFalse(store.keep("m2", me, fields, emptyList(), SignInSeries().apply { end() }.current))
        assertNull(store().orphan(me))
        assertEquals(emptyList<String>(), root.list().orEmpty().toList())
    }

    @Test
    fun `a forgotten mail is no longer handed out, its copies kept for the composer until it lets go`() {
        val store = store()
        store.keep("m1", me, fields, listOf(picked), openSignIn())
        val copy = store().orphan(me)!!.attachments[0].copy!!

        store.forget("m1")

        assertTrue("the composer still reads it", copy.exists())
        store.release("m1")
        assertFalse(copy.exists())
        assertNull(store().orphan(me))
    }

    @Test
    fun `a composer letting go of a mail still to resolve leaves it for after a restart`() {
        val store = store()
        store.keep("m1", me, fields, emptyList(), openSignIn())

        store.release("m1")

        assertEquals("m1", store().orphan(me)?.id)
    }

    @Test
    fun `saving again keeps the copies it still names and drops the others`() {
        val store = store()
        val other = Keep("p2", "draft.txt", "text/plain", 3, open = { "abc".byteInputStream() })
        store.keep("m1", me, fields, listOf(picked, other), openSignIn())
        val kept = store().orphan(me)!!.attachments
        val stays = kept[0].copy!!

        // Saved again from the composer, whose first attachment reads the copy, the second removed.
        store.keep("m1", me, fields.copy(subject = "Re: Lab (2)"), listOf(Keep.of(kept[0])), openSignIn())

        val back = store().orphan(me)!!
        assertEquals("Re: Lab (2)", back.fields.subject)
        assertEquals(listOf(stays), back.attachments.map { it.copy })
        assertEquals("%PDF-", stays.readText())
        assertFalse(kept[1].copy!!.exists())
    }

    @Test
    fun `the oldest of two comes back first`() {
        var now = 1L
        val store = HeldSendStore(root, clock = { now })
        store.keep("new", me, fields, emptyList(), openSignIn())
        now = 0L
        store.keep("old", me, fields, emptyList(), openSignIn())

        assertEquals("old", HeldSendStore(root).orphan(me)?.id)
    }
}
