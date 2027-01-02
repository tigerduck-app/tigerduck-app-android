package org.ntust.app.tigerduck.display

import com.google.gson.JsonObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.model.HomeSection
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.ClassTableSwitch
import org.ntust.app.tigerduck.data.preferences.effectiveCloudSyncEnabled
import org.ntust.app.tigerduck.push.DocumentServer
import org.ntust.app.tigerduck.push.SettingsDocumentApiException
import org.ntust.app.tigerduck.push.SettingsDocumentEnvelope
import org.ntust.app.tigerduck.push.SettingsDocumentTransport
import org.ntust.app.tigerduck.push.SettingsDocumentsSnapshot
import org.ntust.app.tigerduck.push.SettingsWriteResult
import org.ntust.app.tigerduck.push.StampedDocumentSyncs
import org.ntust.app.tigerduck.push.parseFullSync
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn

/** When the display documents are read and sent, and what it costs. */
@OptIn(ExperimentalCoroutinesApi::class)
class DisplaySyncTest {

    private val context = JvmContext()
    private val prefs = AppPreferences(context)
    private var stored: String? = STUDENT
    private val choices = DisplayChoices(prefs, context.getSharedPreferences("tigerduck_prefs", 0), { stored }).apply { start(STUDENT) }
    private val schedule = DocumentServer()
    private val layout = DocumentServer()
    private val signIn = testSignIn()
    private var syncOn = true

    /** Holds each request as it waits for its bearer, as one does while a sign-in is under way; then asked whether it still goes. */
    private var bearer: CompletableDeferred<Unit>? = null

    private inner class Bearing(private val server: DocumentServer) : SettingsDocumentTransport by server {
        override suspend fun read(isCurrent: () -> Boolean): SettingsDocumentEnvelope<JsonObject>? {
            bearer?.await()
            if (!isCurrent()) throw SettingsDocumentApiException("read: no longer wanted")
            return server.read()
        }

        override suspend fun write(document: JsonObject, baseRevision: Long?, isCurrent: () -> Boolean): SettingsWriteResult<JsonObject> {
            bearer?.await()
            return server.write(document, baseRevision, isCurrent)
        }
    }

    private inner class Syncs(scope: TestScope) {
        val scheduleSyncer = ScheduleDisplaySyncer({ Bearing(schedule) }, choices, { syncOn }, scope)
        val layoutSyncer = HomeLayoutSyncer({ Bearing(layout) }, choices, { syncOn }, scope)
        val all = StampedDocumentSyncs(listOf(scheduleSyncer, layoutSyncer), scope)
        val edits = DisplayEdits(choices, scheduleSyncer, layoutSyncer, scope)
    }

    private val requests get() = listOf(schedule.reads, schedule.writes.size, layout.reads, layout.writes.size)

    /** The snapshot as the backend sends it, holding what each server holds. */
    private fun snapshot(): SettingsDocumentsSnapshot {
        val rows = listOf("schedule_display" to schedule, "home_layout" to layout).mapNotNull { (namespace, server) ->
            server.stored?.let { """{"namespace": "$namespace", "schema_version": 1, "document": ${it.document}, "revision": ${it.revision}}""" }
        }
        return parseFullSync(JSONObject("""{"assignments": [], "settings_documents": [${rows.joinToString(",")}]}""")).settingsDocuments!!
    }

    @Test
    fun `a full sync's snapshot carries the documents, so neither is asked for`() = runTest {
        val syncs = Syncs(this)
        syncs.all.afterFullSync(signIn, revision = 1, snapshot()).join()
        assertEquals("never written, and nothing to send", listOf(0, 0, 0, 0), requests)

        choices.set(ClassTableSwitch.ROOM, false, signIn)
        syncs.all.afterFullSync(signIn, revision = 1, snapshot()).join()
        assertEquals("the first write makes it, with no read", listOf(0, 1, 0, 0), requests)

        syncs.all.afterFullSync(signIn, revision = 2, snapshot()).join()
        assertEquals(listOf(0, 1, 0, 0), requests)
    }

    @Test
    fun `a snapshot older than the server's copy writes nothing over it`() = runTest {
        val syncs = Syncs(this)
        val old = snapshot()
        choices.set(ClassTableSwitch.ROOM, false, signIn)
        syncs.scheduleSyncer.sync(signIn)
        assertEquals(1, schedule.writes.size)

        syncs.all.afterFullSync(signIn, revision = 1, old).join()

        assertEquals("the refused write carried the newer copy", 1, schedule.writes.size)
        assertFalse(prefs.showClassroomInClassTable)
        assertFalse(choices.scheduleDisplay.hasUnsentChanges)
    }

    @Test
    fun `a snapshot without the section, or a document it cannot read, has the document read`() = runTest {
        assertNull(parseFullSync(JSONObject("""{"assignments": []}""")).settingsDocuments)
        val odd = parseFullSync(
            JSONObject("""{"assignments": [], "settings_documents": [{"namespace": "home_layout", "document": {}}, {"namespace": "schedule_display", "revision": 3}]}"""),
        ).settingsDocuments!!
        val syncs = Syncs(this)
        syncs.all.afterFullSync(signIn, revision = 1, odd).join()
        assertEquals(listOf(1, 0, 1, 0), requests)
        syncs.all.afterFullSync(signIn, revision = 2).join()
        assertEquals(listOf(2, 0, 2, 0), requests)
    }

    @Test
    fun `edits made one after another go in one read and one write`() = runTest {
        val syncs = Syncs(this)
        val sections = HomeSection.defaults()
        syncs.edits.setSections(sections.reversed(), signIn)
        syncs.edits.setSections(sections, signIn)
        syncs.edits.setSections(sections.reversed(), signIn)
        syncs.edits.set(ClassTableSwitch.ROOM, false, signIn)
        syncs.edits.set(ClassTableSwitch.PIN_TODAY, true, signIn)
        advanceUntilIdle()
        assertEquals(listOf(1, 1, 1, 1), requests)
        syncs.edits.set(ClassTableSwitch.PIN_TODAY, true, signIn)
        advanceUntilIdle()
        assertEquals("the same again is no edit", listOf(1, 1, 1, 1), requests)
    }

    @Test
    fun `with TigerSync off nothing is read or sent, and turning it on sends what was changed`() = runTest {
        val syncs = Syncs(this)
        syncOn = false
        syncs.edits.set(ClassTableSwitch.ROOM, false, signIn)
        syncs.edits.setTabs(listOf(AppFeature.HOME), signIn)
        advanceUntilIdle()
        syncs.all.retryIfOwed(signIn)
        syncs.all.afterFullSync(signIn, revision = 1, snapshot()).join()
        assertEquals(listOf(0, 0, 0, 0), requests)
        assertFalse(prefs.showClassroomInClassTable)

        syncOn = true
        syncs.all.retryIfOwed(signIn)
        advanceUntilIdle()
        assertEquals(listOf(1, 1, 1, 1), requests)
    }

    @Test
    fun `on F-Droid, whose answer is off whatever is stored, a change and a full sync ask for nothing`() = runTest {
        syncOn = effectiveCloudSyncEnabled(storedValue = true, flavor = "fdroid")
        val syncs = Syncs(this)
        syncs.edits.set(ClassTableSwitch.ROOM, false, signIn)
        syncs.edits.setTabs(listOf(AppFeature.HOME), signIn)
        advanceUntilIdle()
        syncs.all.retryIfOwed(signIn)
        syncs.all.afterFullSync(signIn, revision = 1).join()
        advanceUntilIdle()
        assertEquals(listOf(0, 0, 0, 0), requests)
        assertFalse("the change is kept here", prefs.showClassroomInClassTable)
    }

    @Test
    fun `nothing of the demo's is read or sent, though a change waits`() = runTest {
        val demo = SignInSeries(demo = true).current
        val syncs = Syncs(this)
        syncs.edits.setTabs(listOf(AppFeature.HOME), demo)
        choices.set(ClassTableSwitch.ROOM, false, signIn)
        advanceUntilIdle()
        syncs.all.retryIfOwed(demo)
        syncs.all.afterFullSync(demo, revision = 1, snapshot()).join()
        assertEquals(listOf(0, 0, 0, 0), requests)
        assertTrue(choices.scheduleDisplay.hasUnsentChanges)
    }

    /** The time signed out is the next sign-in's ([SignInSeries]), so a run begun in it goes on under whoever signs in. */
    private fun signedOut() { stored = null }

    private fun signsIn(studentId: String) {
        stored = studentId
        choices.studentDidSignIn(studentId, signIn)
    }

    @Test
    fun `a run begun signed out sends nothing of the last student's as the next one's, who gets a run of their own`() = runTest {
        for (isSnapshot in listOf(true, false)) {
            val before = requests
            signsIn(STUDENT)
            choices.setTabs(listOf(AppFeature.HOME), signIn)
            val syncs = Syncs(this)
            signedOut()
            bearer = CompletableDeferred()
            // An edit's run, a poll's, and a full sync's, which starts from its snapshot and waits at its write alone.
            syncs.edits.set(ClassTableSwitch.ROOM, false, signIn)
            if (isSnapshot) syncs.all.afterFullSync(signIn, revision = 1, snapshot()) else syncs.all.retryIfOwed(signIn)
            advanceUntilIdle()

            signsIn(OTHER)
            bearer!!.complete(Unit)
            advanceUntilIdle()
            assertEquals("nothing read or sent for nobody", before, requests)
            assertTrue(prefs.showClassroomInClassTable)

            syncs.edits.set(ClassTableSwitch.PIN_TODAY, !prefs.pinTodayCoursesOnClassTable, signIn)
            syncs.all.afterFullSync(signIn, revision = 2)
            advanceUntilIdle()
            assertEquals(setOf("pin_today"), schedule.stored!!.document.keySet())
            assertEquals("their own run reads the layout, and has nothing to send", 0, layout.writes.size)
            assertEquals(before[2] + 1, layout.reads)
        }
    }

    @Test
    fun `an edit made signed out asks for nothing, and goes up once the same student is back`() = runTest {
        val syncs = Syncs(this)
        signedOut()
        syncs.edits.set(ClassTableSwitch.ROOM, false, signIn)
        syncs.edits.setTabs(listOf(AppFeature.HOME), signIn)
        advanceUntilIdle()
        syncs.all.retryIfOwed(signIn)
        syncs.all.afterFullSync(signIn, revision = 1).join()
        advanceUntilIdle()
        assertEquals(listOf(0, 0, 0, 0), requests)
        assertTrue(choices.scheduleDisplay.hasUnsentChanges && choices.homeLayout.hasUnsentChanges)

        signsIn(STUDENT)
        syncs.all.afterFullSync(signIn, revision = 1).join()
        assertEquals(listOf(1, 1, 1, 1), requests)
        assertEquals(setOf("room"), schedule.stored!!.document.keySet())
        assertEquals(setOf("tabs"), layout.stored!!.document.keySet())
        assertFalse(choices.scheduleDisplay.hasUnsentChanges || choices.homeLayout.hasUnsentChanges)
    }

    private companion object {
        const val STUDENT = "B11300000"
        const val OTHER = "B11300001"
    }
}
