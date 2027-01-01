package org.ntust.app.tigerduck.penpal

import android.content.Context
import com.google.gson.JsonObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.ScriptedBackend
import org.ntust.app.tigerduck.clubs.ClubSubscriptions
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.HUA
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.YUN
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.at
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.entry
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.imported
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.penPal
import org.ntust.app.tigerduck.push.ClubSubscriptionsSyncer
import org.ntust.app.tigerduck.push.SettingsDocumentApiClient
import org.ntust.app.tigerduck.push.StampedDocumentSyncs
import org.ntust.app.tigerduck.push.Stamped
import org.ntust.app.tigerduck.sync.SyncOutcome
import org.ntust.app.tigerduck.sync.SyncPolicies
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn
import java.io.File

/** The `pen_pals` document's runs, beside the club document's, as iOS's PenPalsDocumentTests run them. */
class PenPalsSyncTest {

    private val context: Context = JvmContext()
    private val list = ImportedClassTableStore(
        { File(context.noBackupFilesDir, "imported_class_tables.json") }, { "B11300000" }, Dispatchers.Unconfined,
    )
    private val preferences = PenPalPreferences(
        context.getSharedPreferences("pen_pals", Context.MODE_PRIVATE), list, covers = { false }, now = { at(5).instant },
    )
    private val server = PenPalsServer()
    private var syncOn = true
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val signIn = testSignIn()
    private val syncer = PenPalsSyncer({ server }, { preferences }, { syncOn }, scope)

    private fun listing(vararg people: ImportedPerson) = runBlocking { list.update(signIn) { people.toList() } }

    @Test
    fun `no request goes while TigerSync is off, and the edit waits for it`() = runBlocking {
        listing(penPal(MING))
        preferences.recordList(listOf(penPal(MING, "阿明")), signIn)
        syncOn = false

        assertEquals(SyncOutcome.SKIPPED, syncer.sync(signIn))
        syncer.afterFullSync(signIn, revision = 1).join()
        syncer.retryIfOwed(signIn)

        assertEquals(emptyList<String>(), server.requests)
        assertTrue(preferences.hasUnsentChanges)

        syncOn = true
        assertEquals(SyncOutcome.SYNCED, syncer.sync(signIn))
        assertEquals(listOf("GET", "PUT"), server.requests)
        assertFalse(preferences.hasUnsentChanges)
    }

    @Test
    fun `TigerSync turned off while a run waits for its store sends nothing`() = runBlocking {
        val turningOff = PenPalsSyncer({ server }, { syncOn = false; preferences }, { syncOn }, scope)

        assertEquals(SyncOutcome.SKIPPED, turningOff.sync(signIn))

        assertEquals(emptyList<String>(), server.requests)
    }

    @Test
    fun `a server copy the list cannot be saved with leaves the run owed, and the retry applies it`() = runBlocking {
        listing(penPal(HUA))
        server.hold(PenPalsWire.json(PenPalsDocument(penPals = mapOf(HUA to entry(nickname = "小華", nicknameAt = 1)))), revision = 2)
        // A folder with something in it where the list's file goes, which its written copy cannot be moved over.
        val file = File(context.noBackupFilesDir, "imported_class_tables.json")
        assertTrue(file.delete())
        assertTrue(File(file, "kept").apply { parentFile!!.mkdirs() }.createNewFile())

        assertEquals(SyncOutcome.FAILED, syncer.sync(signIn))
        assertTrue(syncer.owesRun)
        assertEquals("王小明", list.tables.value.people.single().nickname)
        assertEquals(PenPalsDocument(), preferences.stored.value)

        assertTrue(file.deleteRecursively())
        syncer.afterFullSync(signIn, revision = 2).join()

        assertEquals(listOf("GET", "GET"), server.requests)
        assertEquals("小華", list.tables.value.people.single().nickname)
        assertFalse(syncer.owesRun)
    }

    @Test
    fun `the document is the pen_pals namespace`() {
        assertEquals("pen_pals", PenPalsCodec.namespace)
        assertEquals("pen_pals", PenPalsDocument.NAMESPACE)
    }

    @Test
    fun `the server's copy names and places the list's pen pals, read with nothing written`() = runBlocking {
        val imported = imported("Imported")
        listing(penPal(MING), imported, penPal(HUA))
        val held = PenPalsDocument(
            penPals = mapOf(HUA to entry(nickname = "小華", nicknameAt = 1, section = "longPressMenu", sectionAt = 1)),
            order = Stamped(listOf(HUA, MING), at(1)),
            ownNickname = Stamped("我", at(1)),
        )
        server.hold(PenPalsWire.json(held), revision = 2)

        assertEquals(SyncOutcome.SYNCED, syncer.sync(signIn))

        assertEquals(listOf("GET"), server.requests)
        assertEquals(listOf(HUA, imported.id, MING), list.tables.value.people.map { it.id })
        assertEquals(listOf("小華", "Imported", "王小明"), list.tables.value.people.map { it.nickname })
        assertEquals("我", preferences.ownNickname.value)
        assertFalse(preferences.hasUnsentChanges)
    }

    @Test
    fun `a write keeps a pairing the device does not know and sends no entry of one the list lost, and the order the backend pruned settles`() = runBlocking {
        listing(penPal(MING), penPal(HUA))
        preferences.recordList(listOf(penPal(HUA, "小華"), penPal(MING, "阿明")), signIn)
        listing(penPal(MING, "阿明"))
        val unknown = PenPalsDocument(
            penPals = mapOf(YUN to entry(nickname = "雲", nicknameAt = 1, section = "other", sectionAt = 1)),
            order = Stamped(listOf(YUN), at(1)),
        )
        server.hold(PenPalsWire.json(unknown).apply { add("future", JsonObject().apply { addProperty("x", 1) }) }, revision = 4)

        assertEquals(SyncOutcome.SYNCED, syncer.sync(signIn))

        assertEquals(listOf("GET", "PUT"), server.requests)
        val sent = server.writes.single()
        assertEquals(setOf(MING, YUN), sent.getAsJsonObject("pen_pals").keySet())
        assertEquals(1, sent.getAsJsonObject("future").get("x").asInt)
        assertEquals(listOf(HUA, MING), PenPalsWire.read(sent).order?.value)
        assertFalse(preferences.hasUnsentChanges)
        assertEquals(setOf(MING, YUN), preferences.stored.value.penPals.keys)
        assertEquals(listOf("阿明"), list.tables.value.people.map { it.nickname })

        // The backend drops the order's pairings that are not the student's, at the same time.
        val pruned = sent.deepCopy().apply {
            add("order", PenPalsWire.json(PenPalsDocument(order = Stamped(listOf(MING), PenPalsWire.read(sent).order!!.at))).get("order"))
        }
        server.hold(pruned, revision = 5)
        assertEquals(SyncOutcome.SYNCED, syncer.sync(signIn))
        assertEquals(listOf("GET", "PUT", "GET"), server.requests)
        assertEquals(listOf(MING), preferences.stored.value.order?.value)

        // An ended pairing's entry, dropped by the backend, is not sent again.
        server.hold(pruned.deepCopy().apply { add("pen_pals", JsonObject()) }, revision = 6)
        assertEquals(SyncOutcome.SYNCED, syncer.sync(signIn))
        assertEquals(listOf("GET", "PUT", "GET", "GET"), server.requests)
        assertTrue(preferences.stored.value.penPals.isEmpty())
    }

    @Test
    fun `a failed read leaves the run owed, and the retry runs it`() = runBlocking {
        server.failReads = 1

        assertEquals(SyncOutcome.FAILED, syncer.sync(signIn))
        assertTrue(syncer.owesRun)

        syncer.retryIfOwed(signIn)
        assertEquals(listOf("GET", "GET"), server.requests)
        assertFalse(syncer.owesRun)
    }

    /** The documents' syncs as Hilt builds them, which a full sync and Home's poll run: the pen pals' among them. */
    @Test
    fun `the documents' syncs a full sync runs hold the pen pals' document`() = runBlocking {
        val clubs = ClubSubscriptionsSyncer(
            documents = { PenPalsServer() },
            subscriptions = { ClubSubscriptions(context.getSharedPreferences("club_subscriptions", Context.MODE_PRIVATE)) },
            tigerSyncOn = { true },
            scope = scope,
        )
        val documents = StampedDocumentSyncs(listOf(clubs, syncer), scope)
        server.failReads = 1

        documents.afterFullSync(signIn, revision = 1).join()
        assertEquals(listOf("GET"), server.requests)
        assertTrue(documents.owesRun)

        documents.retryIfOwed(signIn)
        assertEquals(listOf("GET", "GET"), server.requests)
        assertFalse(documents.owesRun)
    }

    /** Over the app's settings client, to a backend scripted in its place. */
    private class Backend {
        val backend = ScriptedBackend(under = "/v4")
        val context = JvmContext()
        val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:9/v3" }
        val manager: AuthTokenManager

        init {
            // Never the real backend, even past the scripted one.
            assertTrue(resolveAnnouncementEndpoint(prefs).overrideApplied)
            val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-pen-pals-test", Context.MODE_PRIVATE))
            tokens.save("access-a", "refresh-a", Long.MAX_VALUE)
            manager = AuthTokenManager(tokens, backend.client, prefs, "device-1")
        }

        fun syncer(preferences: PenPalPreferences, scope: CoroutineScope) = PenPalsSyncer(
            SettingsDocumentApiClient(backend.client, prefs, manager), { preferences }, SyncPolicies(prefs), Dispatchers.Unconfined, scope,
        )
    }

    @Test
    fun `as Hilt builds it, the document is read from the pen_pals settings`() = runBlocking {
        val backend = Backend()
        // TigerSync is off for good on F-Droid.
        assumeTrue(backend.prefs.cloudSyncEnabled)
        backend.backend.answer("GET /settings/pen_pals", 404)

        assertEquals(SyncOutcome.SYNCED, backend.syncer(preferences, scope).sync(backend.manager.session.signIns.current))

        assertEquals(listOf("GET /settings/pen_pals"), backend.backend.endpoints())
    }

    @Test
    fun `as Hilt builds it, nothing is asked while TigerSync is off`() = runBlocking {
        val backend = Backend()
        backend.prefs.cloudSyncEnabled = false

        assertEquals(SyncOutcome.SKIPPED, backend.syncer(preferences, scope).sync(backend.manager.session.signIns.current))

        assertEquals(emptyList<String>(), backend.backend.endpoints())
    }
}
