package org.ntust.app.tigerduck.penpal

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.HUA
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.PAIRED
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.at
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.imported
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.penPal
import org.ntust.app.tigerduck.push.Stamped
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.sync.SyncOutcome
import org.ntust.app.tigerduck.util.JvmContext

/** The pen pals page's own order, apart from the class table list's, as iOS's PenPalsPageOrder keeps and syncs it. */
class PenPalsPageOrderTest {

    private val prefs = JvmContext().getSharedPreferences("pen_pals_page", Context.MODE_PRIVATE)
    private val signIn = SignInSeries().current
    private var clock = at(5).instant

    private fun started() = PenPalsPageOrder(prefs, { it.isDemo }, { clock })
    private val order = started()

    private val ming = penPal(MING, pairedAt = PAIRED)
    private val hua = penPal(HUA, pairedAt = PAIRED.plusSeconds(60))
    private val people = listOf(hua, imported("Lin"), ming)

    private fun shown(order: PenPalsPageOrder = this.order) = order.stored.value.penPals(people).map { it.id }

    @Test
    fun `pen pals never moved come by the time they paired, and no imported class table among them`() {
        assertEquals(listOf(MING, HUA), shown())
    }

    @Test
    fun `an order set is there at the next start, unsent, and a pen pal it does not name comes last`() {
        assertTrue(order.set(listOf(HUA, MING), people, signIn))

        assertEquals(listOf(HUA, MING), shown(started()))
        assertTrue(started().hasUnsentChanges)
        val yun = penPal("new", pairedAt = PAIRED.minusSeconds(600))
        assertEquals(listOf(HUA, MING, "new"), order.stored.value.penPals(people + yun).map { it.id })
    }

    @Test
    fun `a card let go where it was changes nothing`() {
        assertFalse(order.set(listOf(MING, HUA), people, signIn))
        assertFalse(order.hasUnsentChanges)
        assertNull(order.stored.value.order)
    }

    /** Another device of the student may hold it. */
    @Test
    fun `a pairing this device does not list stays in the order`() = runBlocking {
        order.adopt(PenPalsPageDocument(Stamped(listOf("elsewhere", MING, HUA), at(1))), signIn)

        order.set(listOf(HUA, MING), people, signIn)

        assertEquals(listOf(HUA, MING, "elsewhere"), order.stored.value.order?.value)
    }

    @Test
    fun `the demo's order is never marked to send, and a sign-out forgets the account's`() {
        order.set(listOf(HUA, MING), people, SignInSeries(demo = true).current)
        assertFalse(order.hasUnsentChanges)

        order.set(listOf(MING, HUA), people, signIn)
        order.forgetAccount()

        assertEquals(PenPalsPageDocument(), started().stored.value)
        assertFalse(started().hasUnsentChanges)
    }

    @Test
    fun `the later order wins, and an edit made under a clock behind it is stamped after it`() = runBlocking {
        order.set(listOf(HUA, MING), people, signIn)
        order.adopt(PenPalsPageDocument(Stamped(listOf(MING, HUA), at(3))), signIn)
        assertEquals(listOf(HUA, MING), shown())
        assertTrue("still to send", order.hasUnsentChanges)

        order.adopt(PenPalsPageDocument(Stamped(listOf(MING, HUA), at(9))), signIn)
        assertEquals(listOf(MING, HUA), shown())
        assertFalse(order.hasUnsentChanges)

        order.set(listOf(HUA, MING), people, signIn)
        assertTrue(order.stored.value.order!!.at.instant > at(9).instant)
    }

    private fun json(text: String): JsonObject = JsonParser.parseString(text).asJsonObject

    @Test
    fun `the document is the order with its time, and one of another shape reads as none`() {
        val document = PenPalsPageDocument(Stamped(listOf(MING, HUA), at(5)))

        val written = PenPalsPageCodec.json(document)

        assertEquals(setOf("order"), written.keySet())
        assertEquals(setOf("ids", "at"), written.getAsJsonObject("order").keySet())
        assertEquals(document, PenPalsPageCodec.read(written))
        for (other in listOf("{}", """{"order": []}""", """{"order": {"ids": ["a"]}}""")) {
            assertEquals(other, PenPalsPageDocument(), PenPalsPageCodec.read(json(other)))
        }
    }

    @Test
    fun `the page's order syncs as a document of its own, only while TigerSync is on`() = runBlocking {
        val server = PenPalsServer()
        var on = false
        val syncer = PenPalsPageSyncer({ server }, { order }, { on }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        order.set(listOf(HUA, MING), people, signIn)

        syncer.sync(signIn)
        assertEquals(emptyList<String>(), server.requests)
        assertTrue(order.hasUnsentChanges)

        on = true
        assertEquals(SyncOutcome.SYNCED, syncer.sync(signIn))
        assertEquals(listOf("GET", "PUT"), server.requests)
        assertFalse(order.hasUnsentChanges)
    }
}
