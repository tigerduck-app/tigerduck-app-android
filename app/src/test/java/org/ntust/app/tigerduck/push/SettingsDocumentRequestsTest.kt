package org.ntust.app.tigerduck.push

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.ScriptedBackend
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.ClassTableSwitch
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.display.DisplayChoices
import org.ntust.app.tigerduck.display.HomeLayoutSyncer
import org.ntust.app.tigerduck.display.ScheduleDisplayCodec
import org.ntust.app.tigerduck.display.ScheduleDisplaySyncer
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.sync.SyncOutcome
import org.ntust.app.tigerduck.sync.SyncPolicies
import org.ntust.app.tigerduck.util.JvmContext

/** A stamped document's requests as they go over the wire, to the backend's answers. */
class SettingsDocumentRequestsTest {

    private val context = JvmContext()
    private val prefs = AppPreferences(context)
    private val backend = ScriptedBackend(under = "/v4")
    private val tokens = V3TokenStore(context.getSharedPreferences("test_credentials", 0))
    private lateinit var manager: AuthTokenManager
    private lateinit var syncer: ScheduleDisplaySyncer
    private val choices = DisplayChoices(prefs, context.getSharedPreferences("tigerduck_prefs", 0), { "B11300000" })
    private var syncOn = true

    @Before
    fun setUp() {
        prefs.announcementApiBaseUrlOverride = "http://127.0.0.1:9/v3"
        // Never the real backend, even past the scripted one.
        assumeTrue(resolveAnnouncementEndpoint(prefs).overrideApplied)
        tokens.save("access-1", "refresh-1", Long.MAX_VALUE)
        manager = AuthTokenManager(tokens, backend.client, prefs, "device-1")
        val client = SettingsDocumentApiClient(backend.client, prefs, manager)
        syncer = ScheduleDisplaySyncer(
            settingsDocuments(client, ScheduleDisplayCodec.namespace), choices, { syncOn }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
    }

    private val signIn get() = manager.session.signIns.current

    private fun sent(): JsonObject = JsonParser.parseString(backend.received("PUT $PATH").single().body).asJsonObject

    @Test
    fun `a write sends back the explicit nulls it read, and leaves out the revision of a document never written`() = runBlocking {
        val held = """{"card_text_scale": {"value": 1.35, "at": "2026-12-09T02:05:00.000Z", "source": null}, "room": {"value": true, "at": "2026-11-01T00:00:00.000Z", "by": [null, 1]}, "future": null}"""
        backend.answer("GET $PATH", 200, """{"document": $held, "revision": 4}""")
        backend.answer("PUT $PATH", 200, """{"document": {}, "revision": 5}""")
        choices.set(ClassTableSwitch.PIN_TODAY, true, signIn)

        assertEquals(SyncOutcome.SYNCED, syncer.sync(signIn))

        val document = sent().getAsJsonObject("document").apply { remove("pin_today") }
        assertEquals(JsonParser.parseString(held), document)
        assertEquals(4, sent().get("base_revision").asInt)
        assertEquals(1, sent().get("schema_version").asInt)
    }

    @Test
    fun `the first write of a document carries no revision`() = runBlocking {
        backend.answer("GET $PATH", 404)
        backend.answer("PUT $PATH", 200, """{"document": {}, "revision": 1}""")
        choices.set(ClassTableSwitch.PIN_TODAY, true, signIn)
        assertEquals(SyncOutcome.SYNCED, syncer.sync(signIn))
        assertFalse(sent().has("base_revision"))
    }

    @Test
    fun `TigerSync turned off while the token is renewed sends no read, and owes none`() = runBlocking {
        tokens.save("access-1", "refresh-1", 0L)
        val refresh = backend.hold("POST /auth/refresh")
        val run = async(Dispatchers.IO) { syncer.sync(signIn) }
        refresh.arrived.await()
        syncOn = false
        refresh.release(200)

        assertEquals(SyncOutcome.SKIPPED, run.await())
        assertEquals(listOf("POST /auth/refresh"), backend.endpoints())
        assertFalse(syncer.owesRun)
    }

    /** As Hilt builds them, TigerSync's switch is what the policies say, which is off on F-Droid whatever is stored. */
    @Test
    fun `both documents' runs ask for nothing on F-Droid, or with TigerSync off`() = runBlocking {
        val client = SettingsDocumentApiClient(backend.client, prefs, manager)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val runs = listOf(
            "GET $PATH" to ScheduleDisplaySyncer(client, choices, SyncPolicies(prefs), scope),
            "GET /settings/home_layout" to HomeLayoutSyncer(client, choices, SyncPolicies(prefs), scope),
        )
        prefs.cloudSyncEnabled = false
        for ((_, syncer) in runs) assertEquals(SyncOutcome.SKIPPED, syncer.sync(signIn))
        assertEquals(emptyList<String>(), backend.endpoints())

        prefs.cloudSyncEnabled = true
        runs.forEach { (get, syncer) -> backend.answer(get, 404); syncer.sync(signIn) }
        assertEquals(if (BuildConfig.FLAVOR == "fdroid") emptyList() else runs.map { it.first }, backend.endpoints())
    }

    private companion object {
        const val PATH = "/settings/schedule_display"
    }
}
