package org.ntust.app.tigerduck.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.SignOutOwed
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.mail.store.SharedPrefsMailStateStore
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import java.io.File

/**
 * The schema 9 → 10 step as an upgrade runs it: the assignments marked done, which the app no longer
 * offers, are ignored from then on. The files are written as the builds before wrote them.
 */
class DataMigrationDoneMarksTest {

    private val context = JvmContext()
    private val prefs = AppPreferences(context)
    private val cache = DataCache(context, AcademicCalendarStore(context, OkHttpClient(), prefs))
    private val folder = File(context.filesDir, "TigerDuckData").apply { mkdirs() }
    private val done = File(folder, "marked_completed_assignments.json")
    private val ignored = File(folder, "ignored_assignments.json")
    private val waiting = File(folder, "unsent_marks.json")

    /** The app's first launch after an upgrade from a build of [schema]. */
    private fun upgrade(schema: Int) {
        prefs.dataSchemaVersion = schema
        assertEquals(DataMigration.Outcome.Ok, start())
    }

    private fun start(): DataMigration.Outcome {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val sessions = AccountSessions(
                DebugFixtureStore(context), scope,
                SignOutOwed(context.getSharedPreferences("wipe", Context.MODE_PRIVATE)), SharedPrefsMailStateStore(context),
            )
            val credentials = CredentialManager(context.getSharedPreferences("credentials", Context.MODE_PRIVATE))
            return DataMigration(context, prefs, credentials, sessions).run()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `the assignments marked done join the ignored ones, from any older build`() = runTest {
        // From 1: the first step sweeps the course files of the builds before Room went.
        for (schema in 0..9) {
            done.writeText("""["7","8"]""")
            ignored.writeText("""["8","9"]""")

            upgrade(schema)

            assertEquals("from $schema", DataMigration.CURRENT_SCHEMA, prefs.dataSchemaVersion)
            assertEquals("from $schema", setOf("7", "8", "9"), cache.loadIgnoredAssignments())
            assertFalse("from $schema: the old marks go", done.exists())
        }
    }

    @Test
    fun `marks with none ignored before make the ignored file`() = runTest {
        done.writeText("""["7"]""")

        upgrade(9)

        assertEquals(setOf("7"), cache.loadIgnoredAssignments())
    }

    @Test
    fun `a phone with nothing marked done keeps its ignored ones as they are`() = runTest {
        upgrade(9)
        assertFalse(ignored.exists())

        ignored.writeText("""["9"]""")
        done.writeText("[]")
        upgrade(9)
        assertEquals("""["9"]""", ignored.readText())
        assertFalse(done.exists())
    }

    @Test
    fun `files that cannot be read stop nothing`() = runTest {
        done.writeText("""{"a":""")
        ignored.writeText("""["9"]""")
        upgrade(9)
        assertEquals(setOf("9"), cache.loadIgnoredAssignments())

        // A null among the ids, and an ignored file cut short, which the app reads as none.
        done.writeText("""["7",null]""")
        ignored.writeText("""["9""")
        upgrade(9)
        assertEquals(setOf("7"), cache.loadIgnoredAssignments())
    }

    @Test
    fun `the marks move once, so one no longer ignored stays so`() = runTest {
        done.writeText("""["7"]""")
        upgrade(9)
        ignored.writeText("[]")

        assertEquals(DataMigration.Outcome.Ok, start())

        assertEquals(emptySet<String>(), cache.loadIgnoredAssignments())
    }

    @Test
    fun `a write that fails leaves the marks and the step to the next launch`() = runTest {
        done.writeText("""["7"]""")
        assumeTrue(folder.setWritable(false) && !folder.canWrite())
        try {
            upgrade(9)
        } finally {
            folder.setWritable(true)
        }
        assertEquals("not stamped", 9, prefs.dataSchemaVersion)
        assertTrue(done.exists())

        assertEquals(DataMigration.Outcome.Ok, start())
        assertEquals(DataMigration.CURRENT_SCHEMA, prefs.dataSchemaVersion)
        assertEquals(setOf("7"), cache.loadIgnoredAssignments())
    }

    @Test
    fun `a mark taken off before the step could be made does not come back at the next launch`() = runTest {
        prefs.dataSchemaVersion = 9
        done.writeText("""["7","8"]""")
        val signIn = SignInSeries().current

        cache.updateIgnoredAssignments(signIn) { ignored, _ -> ignored + "7" }
        cache.updateIgnoredAssignments(signIn) { ignored, _ -> ignored - "7" }
        assertEquals(DataMigration.Outcome.Ok, start())

        assertEquals(setOf("8"), cache.loadIgnoredAssignments())
    }

    @Test
    fun `a done mark still waiting to be sent stays as it was queued`() = runTest {
        val queued = """[{"assignmentId":"7","status":"locally_completed","attempts":5,"lastRefusedAtMs":12,"madeAtMs":1790000000000}]"""
        done.writeText("""["7"]""")
        waiting.writeText(queued)

        upgrade(9)

        assertEquals(queued, waiting.readText())
        assertEquals("shown as ignored before it goes", setOf("7"), cache.loadIgnoredAssignments())
    }
}
