package org.ntust.app.tigerduck.penpal

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.data.sharing.ImportedPerson.Placement
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.HUA
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.PAIRED
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.YUN
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.at
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.entry
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.imported
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.penPal
import org.ntust.app.tigerduck.push.DocumentStamp
import org.ntust.app.tigerduck.push.SettingsDocumentEnvelope
import org.ntust.app.tigerduck.push.Stamped
import org.ntust.app.tigerduck.push.syncStampedDocument
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn
import java.io.File
import java.io.IOException

/** The device's copy of the `pen_pals` document, as iOS's PenPalPreferences: what it sends, keeps and applies to the list. */
class PenPalPreferencesTest {

    private val context: Context = JvmContext()
    private val prefs = context.getSharedPreferences("pen_pals", Context.MODE_PRIVATE)
    private val file get() = File(context.noBackupFilesDir, "imported_class_tables.json")
    private val list = ImportedClassTableStore({ file }, { "B11300000" }, Dispatchers.Unconfined)
    private val signIn = testSignIn()

    private fun preferences() = PenPalPreferences(prefs, list, covers = { it.isDemo }, now = { at(5).instant })

    private fun listing(vararg people: ImportedPerson) = runBlocking { list.update(signIn) { people.toList() } }

    private fun ended(): SignIn = SignInSeries().apply { end() }.current

    /** Seeds the stored copy as an earlier run left it, with nothing unsent. */
    private fun storing(document: PenPalsDocument) {
        prefs.edit().putString("document", PenPalsWire.json(document).toString()).apply()
    }

    private val held = PenPalsDocument(
        penPals = mapOf(MING to entry(nickname = "阿明", nicknameAt = 1), YUN to entry(nickname = "雲", nicknameAt = 1)),
        order = Stamped(listOf(YUN, MING), at(1)),
        ownNickname = Stamped("我", at(1)),
    )

    @Test
    fun `with nothing unsent, a run sends no pen pal's entry, but the order and the own nickname`() {
        listing(penPal(MING), penPal(YUN))
        storing(held)
        val preferences = preferences()

        assertFalse(preferences.hasUnsentChanges)
        assertEquals(held, preferences.stored.value)
        assertEquals(PenPalsDocument(order = held.order, ownNickname = held.ownNickname), preferences.toSend())
    }

    @Test
    fun `with a change unsent, a run sends the entries of the pen pals in the list alone`() {
        listing(imported("Imported"), penPal(MING))
        storing(held)
        val preferences = preferences()

        assertTrue(preferences.setOwnNickname("小我", signIn))

        assertTrue(preferences.hasUnsentChanges)
        assertEquals(setOf(MING), preferences.toSend().penPals.keys)
        assertEquals("小我", preferences.toSend().ownNickname?.value)
    }

    @Test
    fun `a rename or a move of a pen pal is stamped and marked unsent, and one of an imported class table is not`() {
        val imported = imported("Imported")
        listing(imported, penPal(MING), penPal(HUA))
        val preferences = preferences()

        assertFalse(preferences.recordList(listOf(imported.copy(nickname = "Still imported"), penPal(MING), penPal(HUA)), signIn))
        assertFalse(preferences.hasUnsentChanges)

        assertTrue(preferences.recordList(listOf(imported, penPal(HUA), penPal(MING, "阿明")), signIn))

        assertTrue(preferences.hasUnsentChanges)
        assertEquals(Stamped("阿明", DocumentStamp.of(at(5).instant)), preferences.stored.value.penPals[MING]?.nickname)
        assertEquals(listOf(HUA, MING), preferences.stored.value.order?.value)
        // Kept for the next start.
        assertEquals(preferences.stored.value, preferences().stored.value)
        assertTrue(preferences().hasUnsentChanges)
    }

    @Test
    fun `the demo account's change is kept and not marked unsent`() {
        val demo = SignInSeries(demo = true).current
        val preferences = preferences()

        assertTrue(preferences.recordList(listOf(penPal(MING, "阿明")), demo))
        assertTrue(preferences.setOwnNickname("我", demo))

        assertEquals("阿明", preferences.stored.value.penPals[MING]?.nickname?.value)
        assertEquals("我", preferences.ownNickname.value)
        assertFalse(preferences.hasUnsentChanges)
    }

    @Test
    fun `the own name is the own nickname, else the student ID`() {
        val preferences = preferences()
        assertEquals("B11300000", preferences.ownName("B11300000"))
        assertEquals("", preferences.ownNickname.value)

        preferences.setOwnNickname("我", signIn)
        assertEquals("我", preferences.ownName("B11300000"))
        assertEquals("我", preferences.ownNickname.value)

        // An empty nickname stands for none.
        preferences.setOwnNickname("", signIn)
        assertEquals("B11300000", preferences.ownName("B11300000"))
    }

    @Test
    fun `an ended sign-in changes nothing`() = runBlocking {
        listing(penPal(MING))
        val preferences = preferences()
        val before = preferences.stored.value
        val ended = ended()

        assertFalse(preferences.setOwnNickname("late", ended))
        assertFalse(preferences.recordList(listOf(penPal(MING, "阿明")), ended))
        assertFalse(preferences.keepImports(listOf(MING), listOf(penPal(MING, "阿明")), ended))
        assertFalse(preferences.adopt(PenPalsDocument(ownNickname = Stamped("late", at(9))), ended))

        assertEquals(before, preferences.stored.value)
        assertFalse(preferences.hasUnsentChanges)
        assertEquals("王小明", list.tables.value.people.single().nickname)
    }

    @Test
    fun `the sign-out drops the document and its unsent mark`() {
        val preferences = preferences()
        preferences.setOwnNickname("我", signIn)

        preferences.forgetAccount()

        assertEquals(PenPalsDocument(), preferences.stored.value)
        assertEquals("", preferences.ownNickname.value)
        assertFalse(preferences.hasUnsentChanges)
        assertFalse(prefs.contains("document"))
        assertFalse(prefs.contains("unsent"))
        assertEquals(PenPalsDocument(), preferences().stored.value)
    }

    @Test
    fun `an imported class table that became the pen pal keeps its values, stamped when they paired`() {
        val earlier = PAIRED.minusSeconds(60)
        // The section another device chose after the pairing stays; the nickname and the order are carried.
        storing(PenPalsDocument(penPals = mapOf(MING to entry(section = "longPressMenu", sectionAt = 9))))
        val people = listOf(penPal(MING, "阿明", placement = Placement.OTHER), penPal(HUA, pairedAt = earlier))
        val preferences = preferences()

        assertTrue(preferences.keepImports(listOf(MING.uppercase()), people, signIn))

        val paired = DocumentStamp.of(PAIRED)
        val document = preferences.stored.value
        assertEquals(Stamped("阿明", paired), document.penPals[MING]?.nickname)
        assertEquals(Stamped("longPressMenu", at(9)), document.penPals[MING]?.section)
        assertNull(document.penPals[HUA])
        assertEquals(Stamped(listOf(MING, HUA), paired), document.order)
        assertTrue(preferences.hasUnsentChanges)
    }

    @Test
    fun `a carried import skips a value the document holds, and an order set after the pairing`() {
        storing(
            PenPalsDocument(
                penPals = mapOf(MING to entry(nickname = "", nicknameAt = 0)),
                order = Stamped(listOf(HUA, MING), at(9)),
            ),
        )
        val people = listOf(penPal(MING, "阿明"), penPal(HUA, pairedAt = PAIRED.minusSeconds(60)))
        val preferences = preferences()

        // A carried nickname that is the school's name is none, which a pen pal never named has.
        assertFalse(preferences.keepImports(listOf(MING), people, signIn))
        assertFalse(preferences.keepImports(listOf(HUA), listOf(penPal(HUA, pairedAt = PAIRED.minusSeconds(60))), signIn))
        assertFalse(preferences.hasUnsentChanges)
    }

    @Test
    fun `the server's copy names, places and orders the list's pen pals`() = runBlocking {
        val imported = imported("Imported")
        listing(penPal(MING), imported, penPal(HUA))
        val preferences = preferences()
        val server = PenPalsDocument(
            penPals = mapOf(HUA to entry(nickname = "小華", nicknameAt = 1, section = "longPressMenu", sectionAt = 1)),
            order = Stamped(listOf(HUA, MING), at(1)),
            ownNickname = Stamped("我", at(1)),
        )

        assertFalse(preferences.adopt(server, signIn))

        val people = list.tables.value.people
        assertEquals(listOf(HUA, imported.id, MING), people.map { it.id })
        assertEquals(listOf("小華", "Imported", "王小明"), people.map { it.nickname })
        assertEquals(Placement.LONG_PRESS_MENU, people.first().placement)
        assertEquals("我", preferences.ownNickname.value)
        assertEquals(server, preferences.stored.value)
        assertFalse(preferences.hasUnsentChanges)
    }

    @Test
    fun `the unsent mark goes only once the server holds every change`() = runBlocking {
        listing(penPal(MING))
        val preferences = preferences()
        preferences.recordList(listOf(penPal(MING, "阿明")), signIn)
        val sent = preferences.toSend()

        preferences.adopt(PenPalsDocument(ownNickname = Stamped("我", at(1))), signIn)
        assertTrue(preferences.hasUnsentChanges)
        assertEquals("阿明", preferences.stored.value.penPals[MING]?.nickname?.value)
        assertEquals("阿明", list.tables.value.people.single().nickname)

        preferences.adopt(PenPalsDocument.merged(local = sent, server = PenPalsDocument(ownNickname = Stamped("我", at(1)))), signIn)
        assertFalse(preferences.hasUnsentChanges)
        assertEquals("我", preferences.ownNickname.value)
    }

    @Test
    fun `a server copy the list cannot be saved with is not kept`() = runBlocking {
        listing(penPal(HUA))
        val preferences = preferences()
        val server = PenPalsDocument(penPals = mapOf(HUA to entry(nickname = "小華", nicknameAt = 1)))
        preferences.adopt(server, signIn)
        val kept = preferences.stored.value
        // A folder with something in it where the file goes, which the written copy cannot be moved over.
        assertTrue(file.delete())
        assertTrue(File(file, "kept").apply { parentFile!!.mkdirs() }.createNewFile())

        val failed = runCatching { preferences.adopt(server.withNickname("華", HUA, at(2)), signIn) }.exceptionOrNull()

        // A failure, so the run is owed and tried again.
        assertTrue(failed.toString(), failed is IOException)
        assertEquals(kept, preferences.stored.value)
        assertEquals("小華", list.tables.value.people.single().nickname)
    }

    @Test
    fun `an adopt waits for a list edit and its recording, so the edit stays on the list`() = runBlocking {
        listing(penPal(MING))
        val preferences = preferences()
        val written = CompletableDeferred<List<ImportedPerson>>()
        val recording = CompletableDeferred<Unit>()
        val edit = launch {
            preferences.editingList {
                list.update(signIn) { people -> people.map { it.copy(nickname = "Ming") } }
                written.complete(list.tables.value.people)
                recording.await()
                preferences.recordList(written.await(), signIn)
            }
        }
        written.await()

        // The server's copy, another device's older rename, arrives between the write and its recording.
        val adopting = async { preferences.adopt(PenPalsDocument(penPals = mapOf(MING to entry(nickname = "Mike", nicknameAt = 1))), signIn) }
        yield()
        recording.complete(Unit)
        edit.join()
        adopting.await()

        assertEquals("Ming", list.tables.value.people.single().nickname)
        assertEquals("Ming", preferences.stored.value.penPals[MING]?.nickname?.value)
        assertTrue(preferences.hasUnsentChanges)
    }

    /**
     * A list over the same file whose each publish runs [onWrite]: a step taken while adopt writes
     * the list. On a dispatcher of its own, as the app's I/O, so a caller cancelled meanwhile learns
     * of it as the write returns.
     */
    @Volatile
    private var onWrite: () -> Unit = {}
    private val hooked = ImportedClassTableStore({ file }, { "B11300000" }, Dispatchers.IO) { onWrite(); false }

    @Test
    fun `an own nickname set while the list is written does not bring back an entry the server dropped`() = runBlocking {
        runBlocking { hooked.update(signIn) { listOf(penPal(MING, "阿明")) } }
        storing(PenPalsDocument(penPals = mapOf(MING to entry(nickname = "阿明", nicknameAt = 1))))
        val preferences = PenPalPreferences(prefs, hooked, covers = { false }, now = { at(5).instant })
        onWrite = { onWrite = {}; preferences.setOwnNickname("我", signIn) }

        preferences.adopt(PenPalsDocument(ownNickname = Stamped("you", at(1))), signIn)

        assertEquals("王小明", hooked.tables.value.people.single().nickname)
        assertNull(preferences.stored.value.penPals[MING])
        assertEquals("我", preferences.ownNickname.value)
        assertTrue(preferences.hasUnsentChanges)
        assertEquals(PenPalsDocument(ownNickname = Stamped("我", at(5))), preferences.toSend())
    }

    @Test
    fun `an adopt cancelled once the list is written still keeps the server's copy`() = runBlocking {
        runBlocking { hooked.update(signIn) { listOf(penPal(HUA)) } }
        val preferences = PenPalPreferences(prefs, hooked, covers = { false }, now = { at(5).instant })
        val server = PenPalsDocument(penPals = mapOf(HUA to entry(nickname = "小華", nicknameAt = 1)))
        lateinit var adopting: Job
        onWrite = { onWrite = {}; adopting.cancel() }

        adopting = launch(start = CoroutineStart.LAZY) { preferences.adopt(server, signIn) }
        adopting.join()

        assertTrue(adopting.isCancelled)
        assertEquals("小華", hooked.tables.value.people.single().nickname)
        assertEquals(server, preferences.stored.value)
    }

    @Test
    fun `an own nickname set while adopt writes the list outlasts the server's, even one stamped ahead`() = runBlocking {
        runBlocking { hooked.update(signIn) { listOf(penPal(HUA)) } }
        val preferences = PenPalPreferences(prefs, hooked, covers = { false }, now = { at(5).instant })
        val ahead = DocumentStamp.read("2099-01-01T00:00:00.000Z")!!
        val server = PenPalsDocument(penPals = mapOf(HUA to entry(nickname = "小華", nicknameAt = 1)), ownNickname = Stamped("theirs", ahead))
        onWrite = { onWrite = {}; preferences.setOwnNickname("mine", signIn) }

        preferences.adopt(server, signIn)

        assertEquals("小華", hooked.tables.value.people.single().nickname)
        assertEquals("mine", preferences.ownNickname.value)
        assertTrue(preferences.hasUnsentChanges)
    }

    @Test
    fun `a list edit cancelled once its write is done is still recorded`() = runBlocking {
        runBlocking { hooked.update(signIn) { listOf(penPal(MING)) } }
        val preferences = PenPalPreferences(prefs, hooked, covers = { false }, now = { at(5).instant })
        lateinit var editing: Job
        onWrite = { onWrite = {}; editing.cancel() }

        editing = launch(start = CoroutineStart.LAZY) {
            preferences.editingList {
                hooked.update(signIn) { people -> people.map { it.copy(nickname = "阿明") } }
                preferences.recordList(hooked.tables.value.people, signIn)
            }
        }
        editing.join()

        assertTrue(editing.isCancelled)
        assertEquals("阿明", preferences.stored.value.penPals[MING]?.nickname?.value)
        assertTrue(preferences.hasUnsentChanges)
    }

    @Test
    fun `a write keeps a pairing the device does not know and sends no entry of one the list lost`() = runBlocking {
        listing(penPal(MING), penPal(HUA))
        val preferences = preferences()
        preferences.recordList(listOf(penPal(HUA, "小華"), penPal(MING, "阿明")), signIn)
        listing(penPal(MING, "阿明"))
        val server = PenPalsServer().apply {
            val unknown = PenPalsDocument(
                penPals = mapOf(YUN to entry(nickname = "雲", nicknameAt = 1, section = "other", sectionAt = 1)),
                order = Stamped(listOf(YUN), at(1)),
            )
            hold(PenPalsWire.json(unknown), revision = 4)
        }

        val synced = syncStampedDocument(preferences.toSend(), PenPalsCodec, server) { true }!!
        preferences.adopt(synced, signIn)

        val sent = server.writes.single()
        assertEquals(setOf(MING, YUN), sent.getAsJsonObject("pen_pals").keySet())
        assertEquals(setOf(MING, YUN), preferences.stored.value.penPals.keys)
        assertEquals(listOf(HUA, MING), PenPalsWire.read(sent).order?.value)
        assertFalse(preferences.hasUnsentChanges)
        assertEquals(listOf("阿明"), list.tables.value.people.map { it.nickname })
        assertEquals(SettingsDocumentEnvelope(sent, 5), server.stored)
    }
}
