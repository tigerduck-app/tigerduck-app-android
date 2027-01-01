package org.ntust.app.tigerduck.penpal

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore.ETagChange
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.HUA
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.imported
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.penPal
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn
import java.io.File
import java.io.IOException
import java.time.Instant

/**
 * What the student changes of a pen pal on the backend, as iOS's PenPalChanges: a switch, the end
 * of the pairing, and whether turning a switch off here pauses every pen pal. The list takes a
 * change only after the backend did, then forgets its ETag and is read again; the demo's pen pal
 * changes on this device alone.
 */
class PenPalChangesTest {

    private val context: Context = JvmContext()
    private val file get() = File(context.noBackupFilesDir, "imported_class_tables.json")
    private val list = ImportedClassTableStore({ file }, { "B11300000" }, Dispatchers.Unconfined)
    private val backend = FakePenPalBackend()
    private val reads = mutableListOf<SignIn>()
    private val demoBlocks = DemoPenPalBlocks()
    private val changes = PenPalChanges(backend, covers = { it.isDemo }, store = list, readListAgain = { reads += it }, demoBlocks = demoBlocks)
    private val signIn = testSignIn()
    private val demo = SignInSeries(demo = true).current

    private val people get() = list.tables.value.people
    private fun iAllow(id: String) = people.first { it.id == id }.penPal!!.iAllow

    private fun holding(vararg people: ImportedPerson) = runBlocking { list.update(signIn, ETagChange.Set("\"v1\"")) { people.toList() } }

    private fun listing(lastSharingDevice: Boolean?) = backend.answer("list") {
        ETagged(PenPalList(emptyList(), lastSharingDevice, "1"), "\"etag-1\"")
    }

    /** The backend's answer to a switch: the pen pal with [iAllow] as it now holds them. */
    private fun answered(id: String, iAllow: PenPalAllows) = ListedPenPal(
        id, "B11300009", "王小明", Instant.EPOCH, iAllow, iAllow, paused = false, pausedBy = null, versions = null,
    )

    @Test
    fun `a switch sends itself alone, and the list keeps i_allow as the answer gives it, then is read again`() = runTest {
        holding(penPal(MING), penPal(HUA))
        val held = PenPalAllows(latestClassTable = true, pastClassTables = true, clubs = true, assignments = false)
        backend.answer("allow $MING") { answered(MING, held) }

        changes.allow(PenPalSwitch.CLUBS, true, MING, signIn)

        assertEquals(listOf(PenPalAllowChange(clubs = true)), backend.allowChanges)
        assertEquals(held, iAllow(MING))
        assertEquals("the other pen pal is left as it was", penPal(HUA).penPal!!.iAllow, iAllow(HUA))
        assertNull(list.tables.value.penPalsETag)
        assertEquals(listOf(signIn), reads)
    }

    @Test
    fun `a switch of a pairing the backend no longer has removes the pen pal`() = runTest {
        val lin = imported("Lin")
        holding(lin, penPal(MING))
        backend.answer("allow $MING") { throw PenPalRefusedException(PenPalRefusal.PEN_PAL_NOT_FOUND, 404) }

        changes.allow(PenPalSwitch.ASSIGNMENTS, true, MING, signIn)

        assertEquals(listOf(lin.id), people.map { it.id })
        assertNull(list.tables.value.penPalsETag)
        assertEquals(listOf(signIn), reads)
    }

    @Test
    fun `a switch not sent throws and changes nothing`() {
        holding(penPal(MING))
        backend.answer("allow $MING") { throw IOException("offline") }

        assertThrows(IOException::class.java) { runBlocking { changes.allow(PenPalSwitch.CLUBS, true, MING, signIn) } }

        assertEquals(penPal(MING).penPal!!.iAllow, iAllow(MING))
        assertEquals("\"v1\"", list.tables.value.penPalsETag)
        assertEquals(emptyList<SignIn>(), reads)
    }

    @Test
    fun `ending a pairing removes the pen pal and reads the list again with no ETag, also once the backend has no such pairing`() = runTest {
        val lin = imported("Lin")
        holding(lin, penPal(MING), penPal(HUA))
        backend.answer("end $MING") { }
        backend.answer("end $HUA") { throw PenPalRefusedException(PenPalRefusal.PEN_PAL_NOT_FOUND, 404) }

        changes.end(penPal(MING), blocking = false, signIn)
        assertNull(list.tables.value.penPalsETag)
        changes.end(penPal(HUA), blocking = false, signIn)

        assertEquals(listOf(lin.id), people.map { it.id })
        assertEquals(listOf("end $MING", "end $HUA"), backend.requests)
        assertEquals(listOf(signIn, signIn), reads)
    }

    @Test
    fun `an end not sent throws and keeps the pen pal`() {
        holding(penPal(MING))
        backend.answer("end $MING") { throw IOException("offline") }

        assertThrows(IOException::class.java) { runBlocking { changes.end(penPal(MING), blocking = false, signIn) } }

        assertEquals(listOf(MING), people.map { it.id })
        assertEquals(emptyList<SignIn>(), reads)
    }

    /**
     * The backend passes over the block of an end when the other student had ended the pairing first,
     * so the block goes by a request of its own, which needs no pairing.
     */
    @Test
    fun `an end that blocks blocks the student by a request of its own, also once the pairing was gone`() = runTest {
        holding(penPal(MING), penPal(HUA))
        val (ming, hua) = people
        backend.answer("end $MING blocking") { }
        backend.answer("refuse ${ming.studentId} blocking") { }
        backend.answer("end $HUA blocking") { throw PenPalRefusedException(PenPalRefusal.PEN_PAL_NOT_FOUND, 404) }
        backend.answer("refuse ${hua.studentId} blocking") { throw IOException("offline") }

        changes.end(ming, blocking = true, signIn)
        assertEquals(listOf(HUA), people.map { it.id })

        assertThrows(IOException::class.java) { runBlocking { changes.end(hua, blocking = true, signIn) } }
        assertEquals("a block not taken keeps the pen pal, so the student can try again", listOf(HUA), people.map { it.id })
    }

    @Test
    fun `the demo's block is kept beside its list, newest first`() = runTest {
        runBlocking { list.update(demo) { listOf(penPal(MING), penPal(HUA).copy(studentId = "B11300010")) } }
        val (ming, hua) = people

        changes.end(ming, blocking = true, demo)
        changes.end(hua, blocking = true, demo)

        assertEquals(listOf(hua.studentId, ming.studentId), demoBlocks.blocks.map { it.studentId })
        assertEquals(emptyList<String>(), backend.requests)
    }

    @Test
    fun `an end never removes an imported class table that has the id`() = runTest {
        val lin = imported("Lin")
        holding(lin)
        backend.answer("end ${lin.id}") { }

        changes.end(lin, blocking = false, signIn)

        assertEquals(listOf(lin.id), people.map { it.id })
    }

    @Test
    fun `the demo's pen pal changes on this device alone, and nothing is asked or read`() = runTest {
        runBlocking { list.update(demo) { listOf(penPal(MING), penPal(HUA)) } }

        changes.allow(PenPalSwitch.ASSIGNMENTS, true, MING, demo)
        changes.end(penPal(HUA), blocking = false, demo)

        assertEquals(penPal(MING).penPal!!.iAllow.with(PenPalSwitch.ASSIGNMENTS, true), iAllow(MING))
        assertEquals(listOf(MING), people.map { it.id })
        assertEquals(emptyList<String>(), backend.requests)
        assertEquals(emptyList<SignIn>(), reads)
    }

    @Test
    fun `a second change waits for the one out, so the answers land in the order they were sent`() = runBlocking {
        holding(penPal(MING))
        val first = CompletableDeferred<ListedPenPal>()
        val clubsOn = penPal(MING).penPal!!.iAllow.with(PenPalSwitch.CLUBS, true)
        val both = clubsOn.with(PenPalSwitch.ASSIGNMENTS, true)
        backend.answer("allow $MING") { first.await() }
        backend.answer("allow $MING") { answered(MING, both) }

        val sending = launch(Dispatchers.Unconfined) { changes.allow(PenPalSwitch.CLUBS, true, MING, signIn) }
        val next = launch(Dispatchers.Unconfined) { changes.allow(PenPalSwitch.ASSIGNMENTS, true, MING, signIn) }

        assertEquals("the second is not sent while the first is out", 1, backend.allowChanges.size)
        first.complete(answered(MING, clubsOn))
        sending.join()
        next.join()

        assertEquals(2, backend.allowChanges.size)
        assertEquals(both, iAllow(MING))
    }

    @Test
    fun `a change the list could not keep throws once the list is read again, so the page tells it`() {
        holding(penPal(MING))
        backend.answer("end $MING") { }
        // A folder with something in it where the file goes, which no write can replace.
        assertTrue(file.delete())
        assertTrue(File(file, "kept").apply { parentFile!!.mkdirs() }.createNewFile())

        assertThrows(IOException::class.java) { runBlocking { changes.end(penPal(MING), blocking = false, signIn) } }
        assertThrows(IOException::class.java) { runBlocking { changes.end(penPal(MING), blocking = false, demo) } }

        assertEquals(listOf(MING), people.map { it.id })
        assertEquals("the demo's list is read by nothing", listOf(signIn), reads)
    }

    @Test
    fun `the list says whether this is the last sharing device, read whole with no ETag`() = runTest {
        for (said in listOf(true, false, null)) {
            listing(said)
            assertEquals(said, changes.isLastSharingDevice(testSignIn()))
        }
        assertEquals(listOf<String?>(null, null, null), backend.listETags)
    }

    @Test
    fun `a failed read says nothing, so the student is asked`() = runTest {
        backend.answer("list") { throw IOException("offline") }

        assertNull(changes.isLastSharingDevice(testSignIn()))
    }

    @Test
    fun `the demo's pen pal pauses nothing, and no request goes`() = runTest {
        assertFalse(changes.isLastSharingDevice(demo)!!)
        assertEquals(0, backend.count("list"))
    }
}
