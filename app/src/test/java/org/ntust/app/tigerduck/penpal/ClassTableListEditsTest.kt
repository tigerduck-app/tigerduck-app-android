package org.ntust.app.tigerduck.penpal

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableChange
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.data.sharing.ImportedPerson.Placement
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.HUA
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.imported
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.penPal
import org.ntust.app.tigerduck.push.DocumentStamp
import org.ntust.app.tigerduck.push.Stamped
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import java.io.File
import java.time.Instant

/**
 * The class table list's edits, as iOS's list store records them (ImportedClassTableStore.onEdit,
 * PenPalPreferences.recordList): saved in the list and recorded in the `pen_pals` document in one
 * step, then sent, so the next adopt keeps a pen pal's new nickname and place.
 */
class ClassTableListEditsTest {

    private val context: Context = JvmContext()
    private val file get() = File(context.noBackupFilesDir, "imported_class_tables.json")
    private val list = ImportedClassTableStore({ file }, { "B11300000" }, Dispatchers.Unconfined)
    private val preferences = PenPalPreferences(
        context.getSharedPreferences("pen_pals", Context.MODE_PRIVATE), list, covers = { it.isDemo }, now = { NOW },
    )
    private val syncs = mutableListOf<SignIn>()
    private val edits = ClassTableListEdits(list, { preferences }, { syncs += it })
    private val signIn = SignInSeries().current

    private val document get() = preferences.stored.value
    private val people get() = list.tables.value.people

    private fun listing(vararg people: ImportedPerson) = runBlocking { list.update(signIn) { people.toList() } }

    private fun ended(): SignIn = SignInSeries().apply { end() }.current

    @Test
    fun `renaming a pen pal records the nickname, and renaming them back to the default records none, each sent`() = runBlocking {
        listing(penPal(MING), penPal(HUA))

        assertEquals(ImportedClassTableChange.SAVED, edits.rename(MING, " 阿明 ", signIn))
        assertEquals(Stamped("阿明", DocumentStamp.of(NOW)), document.penPals.getValue(MING).nickname)
        assertEquals("阿明", people.first { it.id == MING }.nickname)

        edits.rename(MING, "王小明", signIn)

        assertEquals("", document.penPals.getValue(MING).nickname?.value)
        assertEquals(listOf(signIn, signIn), syncs)
        assertTrue(preferences.hasUnsentChanges)
    }

    @Test
    fun `a move records the pen pal's section and the order of the pen pals`() = runBlocking {
        listing(penPal(MING), penPal(HUA))

        assertEquals(ImportedClassTableChange.SAVED, edits.move(HUA, Placement.ROTATION, before = MING, signIn))
        edits.move(MING, Placement.OTHER, before = null, signIn)

        assertEquals(listOf(HUA, MING), people.map { it.id })
        assertEquals(Placement.OTHER.stored, document.penPals.getValue(MING).section?.value)
        assertNull("the first section is the default, which goes unrecorded", document.penPals[HUA]?.section)
        assertEquals(listOf(HUA, MING), document.order?.value)
        assertEquals(listOf(signIn, signIn), syncs)
    }

    @Test
    fun `renaming or moving an imported class table changes the list and leaves the document as it was`() = runBlocking {
        val lin = imported("Lin")
        listing(lin, penPal(MING))
        val before = document

        edits.rename(lin.id, "Xiao Lin", signIn)
        edits.move(lin.id, Placement.OTHER, before = null, signIn)

        assertEquals(listOf("王小明" to Placement.ROTATION, "Xiao Lin" to Placement.OTHER), people.map { it.nickname to it.placement })
        assertEquals(before, document)
        assertEquals(emptyList<SignIn>(), syncs)
    }

    @Test
    fun `a move of an imported class table between two pen pals records the pen pals' order alone`() = runBlocking {
        val lin = imported("Lin")
        // Out of pairing order, which the document has not recorded yet.
        listing(penPal(HUA), lin, penPal(MING))

        edits.move(lin.id, Placement.ROTATION, before = null, signIn)

        assertEquals(listOf(HUA, MING), document.order?.value)
        assertEquals("their nicknames and sections are the defaults", emptySet<String>(), document.penPals.keys)
    }

    @Test
    fun `the own nickname is stamped and sent, trimmed`() = runBlocking {
        edits.renameOwn(" 小我 ", signIn)

        assertEquals(Stamped("小我", DocumentStamp.of(NOW)), document.ownNickname)
        assertEquals("小我", preferences.ownNickname.value)
        assertEquals(listOf(signIn), syncs)

        edits.renameOwn("小我", signIn)

        assertEquals("an unchanged nickname is not sent again", listOf(signIn), syncs)
    }

    @Test
    fun `an ended sign-in renames, moves, deletes and names nothing, and sends nothing`() = runBlocking {
        val lin = imported("Lin")
        listing(lin, penPal(MING))
        val ended = ended()

        assertEquals(ImportedClassTableChange.SKIPPED, edits.rename(MING, "阿明", ended))
        assertEquals(ImportedClassTableChange.SKIPPED, edits.move(MING, Placement.OTHER, before = null, ended))
        assertEquals(ImportedClassTableChange.SKIPPED, edits.delete(lin.id, ended))
        edits.renameOwn("小我", ended)

        assertEquals(listOf("Lin", "王小明"), people.map { it.nickname })
        assertEquals(listOf(Placement.ROTATION, Placement.ROTATION), people.map { it.placement })
        assertEquals(PenPalsDocument(), document)
        assertEquals(emptyList<SignIn>(), syncs)
    }

    @Test
    fun `a deletion takes an imported class table, never a pen pal, and records nothing`() = runBlocking {
        val lin = imported("Lin")
        listing(lin, penPal(MING))

        assertEquals(ImportedClassTableChange.SKIPPED, edits.delete(MING, signIn))
        assertEquals(ImportedClassTableChange.SAVED, edits.delete(lin.id, signIn))

        assertEquals(listOf(MING), people.map { it.id })
        assertEquals(PenPalsDocument(), document)
        assertEquals(emptyList<SignIn>(), syncs)
    }

    private companion object {
        val NOW: Instant = Instant.ofEpochSecond(1_796_790_000)
    }
}
