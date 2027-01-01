package org.ntust.app.tigerduck.data

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.SignOutOwed
import org.ntust.app.tigerduck.data.DataMigration.Outcome
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.data.preferences.FullResetOwed
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.mail.store.SharedPrefsMailStateStore
import org.ntust.app.tigerduck.ui.FullReset
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The reset a deleted credential store owes: asked for at every start, whichever process found the
 * store broken, until the user's confirmation has run it, and never again after.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class FullResetOwedTest {

    private val context: Application = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() = scope.cancel()

    private fun sessions() = AccountSessions(
        DebugFixtureStore(context), scope,
        SignOutOwed(context.getSharedPreferences("wipe", Context.MODE_PRIVATE)), SharedPrefsMailStateStore(context),
    )

    /** A later start, whose credential store opens as any does. */
    private fun nextStart(): Outcome = DataMigration(context, AppPreferences(context), healthyStore(), sessions()).run()

    private fun healthyStore() = CredentialManager(context.getSharedPreferences("healthy", Context.MODE_PRIVATE))

    /** A process that cannot open the store: Robolectric has no Android keystore. Says whether the reset was owed as the store went. */
    private fun brokenStart(): Boolean {
        var owedAsItWent = false
        val phone = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun deleteSharedPreferences(name: String): Boolean {
                owedAsItWent = FullResetOwed.isOwed(context)
                return super.deleteSharedPreferences(name)
            }
        }
        assertTrue(runCatching { CredentialManager(phone, sessions()) }.isFailure)
        return owedAsItWent
    }

    @Test
    fun `a store deleted in a process that died is asked about at every start until the reset`() {
        val prefs = AppPreferences(context)
        prefs.dataSchemaVersion = 9

        assertTrue("owed before the store goes", brokenStart())

        assertEquals(Outcome.NeedsUserReset, nextStart())
        // The dialog was up, and the app swiped away.
        assertEquals(Outcome.NeedsUserReset, nextStart())
        assertEquals("no step ran, and none is skipped", 9, prefs.dataSchemaVersion)
    }

    @Test
    fun `the reset the user confirmed settles it`() = runBlocking {
        brokenStart()
        val prefs = AppPreferences(context)

        FullReset(
            signOut = {}, wiped = {}, clearCaches = {}, credentials = healthyStore(), prefs = prefs,
            publishLibraryCredentialsToWatch = {}, clearBrowser = {},
        ).start(this) {}.join()

        assertFalse(FullResetOwed.isOwed(context))
        assertEquals(Outcome.Ok, nextStart())
        assertEquals(DataMigration.CURRENT_SCHEMA, prefs.dataSchemaVersion)
    }

    @Test
    fun `a reset cut short before its wipe is still owed`() = runBlocking {
        brokenStart()

        val reset = runCatching {
            coroutineScope {
                FullReset(
                    signOut = {}, wiped = {}, clearCaches = {}, credentials = healthyStore(), prefs = AppPreferences(context),
                    publishLibraryCredentialsToWatch = { error("made-up failure") }, clearBrowser = {},
                ).start(this) {}
            }
        }

        assertTrue(reset.isFailure)
        assertEquals(Outcome.NeedsUserReset, nextStart())
    }

    @Test
    fun `an update from a build without the flag, and a fresh install, owe nothing`() {
        assertEquals("fresh", Outcome.Ok, nextStart())

        AppPreferences(context).dataSchemaVersion = DataMigration.CURRENT_SCHEMA - 1
        assertEquals("updated", Outcome.Ok, nextStart())
        assertFalse(FullResetOwed.isOwed(context))
    }
}
