package org.ntust.app.tigerduck.auth

import android.content.Context
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.network.moodle.MoodleSite
import org.ntust.app.tigerduck.push.PushApiClient
import org.ntust.app.tigerduck.util.JvmContext

/**
 * While a debug build uses a local Moodle, no Moodle token, the local one or NTUST's, goes to
 * TigerDuck's production backend: neither a sign-in nor a credentials update sends anything there,
 * and each fails with a reason of its own. A backend of the developer's own gets the local token as
 * before, and with no local Moodle the production backend gets the token as it always did.
 */
class LocalMoodleBackendTest {

    private val backend = ScriptedBackend(under = "/v4")

    @After
    fun backToNtust() = MoodleSite.setLocalMoodle(null)

    private fun useLocalMoodle() =
        MoodleSite.setLocalMoodle(MoodleSite.LocalMoodle.of("https://localhost:8443", LOCAL_TOKEN, "local-private")!!)

    private fun manager(endpoint: String, signedIn: Boolean = false): Pair<AuthTokenManager, AppPreferences> {
        val context = JvmContext()
        val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = endpoint }
        val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-local-moodle-test", Context.MODE_PRIVATE))
        tokens.clear()
        if (signedIn) tokens.save("access-1", "refresh-1", expiresAt = Long.MAX_VALUE)
        return AuthTokenManager(tokens, backend.client, prefs, "device-1") to prefs
    }

    private suspend fun login(manager: AuthTokenManager, token: String) =
        runCatching { manager.login("B00000000", moodleToken = token, moodlePrivateToken = null, signIn = manager.session.signIns.current) }
            .exceptionOrNull()

    @Test
    fun `with a local Moodle no Moodle token signs in at the production backend`() = runTest {
        useLocalMoodle()
        val (manager, _) = manager(PRODUCTION)

        listOf(LOCAL_TOKEN, "ntust-made-up").forEach { token ->
            val failure = login(manager, token)
            assertTrue("got $failure", failure is MoodleTokenWithheldException)
        }
        assertEquals(emptyList<String>(), backend.endpoints())
    }

    @Test
    fun `with a local Moodle no Moodle token goes to the production backend's credentials`() = runTest {
        useLocalMoodle()
        val (manager, prefs) = manager(PRODUCTION, signedIn = true)

        val failure = runCatching {
            PushApiClient(backend.client, prefs, manager).updateCredentials(LOCAL_TOKEN, manager.session.signIns.current, "local-private")
        }.exceptionOrNull()

        assertTrue("got $failure", failure is MoodleTokenWithheldException)
        assertEquals(emptyList<String>(), backend.endpoints())
    }

    @Test
    fun `with a local Moodle a backend of the developer's own gets the local token`() = runTest {
        useLocalMoodle()
        val (manager, prefs) = manager(DEVELOPMENT, signedIn = true)

        assertEquals(null, login(manager, LOCAL_TOKEN))
        PushApiClient(backend.client, prefs, manager).updateCredentials(LOCAL_TOKEN, manager.session.signIns.current)

        assertTrue(backend.received("POST /auth/login").single().body.contains(LOCAL_TOKEN))
        assertTrue(backend.received("PATCH /auth/credentials").single().body.contains(LOCAL_TOKEN))
    }

    @Test
    fun `with NTUST's Moodle the production backend gets the token as always`() = runTest {
        val (manager, _) = manager(PRODUCTION)

        assertEquals(null, login(manager, "ntust-made-up"))
        assertTrue(backend.received("POST /auth/login").single().body.contains("ntust-made-up"))
    }

    @Test
    fun `the production backend is TigerDuck's own host, whatever the path or case`() {
        listOf("https://api.tigerduck.app/v3", "https://API.tigerduck.app/v4/", "https://api.tigerduck.app").forEach {
            assertTrue(it, MoodleTokenWithheldException.isProduction(it))
        }
        listOf("http://10.0.2.2:40000/v3", "https://dev.example.org/v4", "https://api.tigerduck.app.example.org/v3", "not a url").forEach {
            assertTrue(it, !MoodleTokenWithheldException.isProduction(it))
        }
    }

    private companion object {
        const val PRODUCTION = "https://api.tigerduck.app/v3"
        const val DEVELOPMENT = "http://127.0.0.1:9/v3"
        const val LOCAL_TOKEN = "local-made-up"
    }
}
