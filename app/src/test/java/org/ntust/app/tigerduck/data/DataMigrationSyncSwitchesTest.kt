package org.ntust.app.tigerduck.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.SignOutOwed
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.mail.store.SharedPrefsMailStateStore
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.sync.SyncPolicies
import org.ntust.app.tigerduck.util.JvmContext

/**
 * The schema 8 → 9 step as an upgrade runs it: what a sync switch off means changed, so an install
 * with one off tells the backend its switches again (`SyncPreferencePatches.owed`).
 */
class DataMigrationSyncSwitchesTest {

    private val context = JvmContext()
    private val prefs = AppPreferences(context)

    /** The app's first launch after an upgrade from a build of [schema]. */
    private fun upgrade(schema: Int = 8) {
        prefs.dataSchemaVersion = schema
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val sessions = AccountSessions(
                DebugFixtureStore(context), scope,
                SignOutOwed(context.getSharedPreferences("wipe", Context.MODE_PRIVATE)), SharedPrefsMailStateStore(context),
            )
            val credentials = CredentialManager(context.getSharedPreferences("credentials", Context.MODE_PRIVATE))
            assertEquals(DataMigration.Outcome.Ok, DataMigration(context, prefs, credentials, sessions).run())
        } finally {
            scope.cancel()
        }
    }

    private val owed get() = context.getSharedPreferences("push_diagnostics", Context.MODE_PRIVATE).getBoolean("sync_preferences_owed", false)

    @Test
    fun `an update with a switch off owes the backend the switches, whichever it is`() {
        for (off in listOf<(Boolean) -> Unit>(
            { prefs.syncCourses = it }, { prefs.syncAssignments = it },
            { prefs.syncAssignmentReminders = it }, { prefs.syncLiveActivity = it },
        )) {
            context.getSharedPreferences("push_diagnostics", Context.MODE_PRIVATE).edit().clear().commit()
            off(false)
            upgrade()
            assertTrue(owed)
            assertEquals(DataMigration.CURRENT_SCHEMA, prefs.dataSchemaVersion)
            off(true)
        }
    }

    @Test
    fun `an update with every switch on owes nothing, and each choice stays as stored`() {
        upgrade()
        assertFalse(owed)

        prefs.syncCourses = false
        prefs.syncAssignments = true
        upgrade()
        assertFalse(prefs.syncCourses)
        assertTrue(prefs.syncAssignments)
    }

    /** Colors and names sync with the class table at once, each field's newest change winning, so nothing is asked. */
    @Test
    fun `an update with colors or names off tells the backend they sync now, and holds nothing`() {
        val file = context.getSharedPreferences(AppPreferences.PREFS_FILE, Context.MODE_PRIVATE)
        for (key in listOf("syncCourseColors", "syncCourseNames")) {
            context.getSharedPreferences("push_diagnostics", Context.MODE_PRIVATE).edit().clear().commit()
            file.edit().putBoolean(key, false).commit()
            upgrade()
            assertTrue(owed)
            assertEquals(emptySet<String>(), prefs.school.pendingConflictCategories.get())
            assertEquals(SyncCategory.entries.toSet(), SyncPolicies(prefs).switchedOn())
            file.edit().remove(key).commit()
        }
    }
}
