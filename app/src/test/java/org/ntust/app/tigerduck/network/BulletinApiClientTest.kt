package org.ntust.app.tigerduck.network

import android.content.Context
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.AuthTokenManager.SignInAttempt
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.auth.ScriptedBackend
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.network.backend.BackendException
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.util.JvmContext

/**
 * The bulletin feed's three reads (`docs/api-v4.md` rows 22 to 24, "Feed session"): the Play build
 * sends them with the session, as the iPhone does, and nothing without one; F-Droid's go without
 * one, until the backend asks one of every reader, which it tells apart.
 */
class BulletinApiClientTest {

    private val backend = ScriptedBackend(under = "/v4")
    private val context = JvmContext()
    private val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:9/v3" }
    private val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-bulletin-feed", Context.MODE_PRIVATE))
    private val manager = AuthTokenManager(tokens, backend.client, prefs, "device-1")

    init {
        // Never the real backend, even past the scripted one.
        assertTrue(resolveAnnouncementEndpoint(prefs).overrideApplied)
    }

    private fun client(feedsNeedSession: Boolean) = BulletinApiClient(backend.client, prefs, manager, feedsNeedSession)

    private val signIn: SignIn get() = manager.session.signIns.current

    /** The three reads, each under the sign-in it is given. */
    private fun reads(client: BulletinApiClient): Map<String, suspend (SignIn) -> Unit> = mapOf(
        TAXONOMY to { signIn -> client.fetchTaxonomy(signIn) },
        LIST to { signIn -> client.fetchList(signIn) },
        DETAIL to { signIn -> client.fetchDetail(7, signIn) },
    )

    private fun answerAll() {
        backend.answer(TAXONOMY, 200, """{"orgs":[],"tags":[],"default_tags":[]}""")
        backend.answer(LIST, 200, """{"items":[],"next_cursor":null}""")
        backend.answer(DETAIL, 200, """{"id":7,"external_id":"e7","title":"Seven","body_clean":"Body"}""")
    }

    @Test
    fun `the Play build sends the session on all three reads`() = runTest {
        tokens.save("access-1", "refresh-1", Long.MAX_VALUE)
        answerAll()
        val client = client(feedsNeedSession = true)

        assertEquals(emptyList<Any>(), client.fetchTaxonomy(signIn).orgs)
        assertEquals(emptyList<Any>(), client.fetchList(signIn).items)
        assertEquals("Seven", client.fetchDetail(7, signIn).title)

        assertEquals(listOf(TAXONOMY, LIST, DETAIL), backend.endpoints())
        for (endpoint in backend.endpoints()) {
            assertEquals(endpoint, listOf("Bearer access-1"), backend.received(endpoint).map { it.authorization })
        }
        assertEquals("limit=30", backend.received(LIST).single().query)
    }

    @Test
    fun `signed out, the Play build sends nothing`() = runTest {
        val client = client(feedsNeedSession = true)

        for ((name, read) in reads(client)) {
            val failure = runCatching { read(signIn) }.exceptionOrNull()

            assertTrue("$name got $failure", failure is NotSignedInException)
        }
        assertEquals(emptyList<String>(), backend.endpoints())
    }

    @Test
    fun `F-Droid's reads go without the session it holds`() = runTest {
        tokens.save("access-1", "refresh-1", Long.MAX_VALUE)
        answerAll()
        val client = client(feedsNeedSession = false)

        for (read in reads(client).values) read(signIn)

        assertEquals(listOf(TAXONOMY, LIST, DETAIL), backend.endpoints())
        assertEquals(listOf<String?>(null, null, null), backend.endpoints().flatMap(backend::received).map { it.authorization })
    }

    @Test
    fun `F-Droid's reads go signed out too`() = runTest {
        answerAll()

        for (read in reads(client(feedsNeedSession = false)).values) read(signIn)

        assertEquals(listOf(TAXONOMY, LIST, DETAIL), backend.endpoints())
    }

    @Test
    fun `an F-Droid read the backend refuses for want of a session says so`() = runTest {
        for (endpoint in listOf(TAXONOMY, LIST, DETAIL)) backend.answer(endpoint, 401, """{"error":"missing_bearer_token"}""")

        for ((name, read) in reads(client(feedsNeedSession = false))) {
            val failure = runCatching { read(signIn) }.exceptionOrNull()

            assertTrue("$name got $failure", failure is BulletinsNeedSessionException)
        }
        assertEquals("each asked once", listOf(TAXONOMY, LIST, DETAIL), backend.endpoints())
    }

    @Test
    fun `a read of an ended sign-in goes unsent on F-Droid too`() = runTest {
        val ended = signIn
        manager.logout()
        manager.session.open()

        for ((name, read) in reads(client(feedsNeedSession = false))) {
            val failure = runCatching { read(ended) }.exceptionOrNull()

            assertTrue("$name got $failure", failure is NotSignedInException)
        }
        assertEquals(emptyList<String>(), backend.endpoints())
    }

    @Test
    fun `a refused session signs in again and the read goes once more with the new pair`() = runTest {
        tokens.save("access-1", "refresh-1", Long.MAX_VALUE)
        backend.answer(LIST, 401, """{"error":"invalid_access_token"}""")
        backend.answer(LIST, 200, """{"items":[],"next_cursor":null}""")
        manager.signInWithStoredAccount = {
            tokens.save("access-2", "refresh-2", Long.MAX_VALUE)
            SignInAttempt.SIGNED_IN
        }

        client(feedsNeedSession = true).fetchList(signIn)

        assertEquals(listOf("Bearer access-1", "Bearer access-2"), backend.received(LIST).map { it.authorization })
    }

    @Test
    fun `a session refused again after the new sign-in is the backend's refusal`() = runTest {
        tokens.save("access-1", "refresh-1", Long.MAX_VALUE)
        backend.answer(DETAIL, 401, 401)
        manager.signInWithStoredAccount = {
            tokens.save("access-2", "refresh-2", Long.MAX_VALUE)
            SignInAttempt.SIGNED_IN
        }

        val failure = runCatching { client(feedsNeedSession = true).fetchDetail(7, signIn) }.exceptionOrNull()

        assertEquals(401, (failure as? BackendException)?.error?.status)
        assertEquals(2, backend.received(DETAIL).size)
    }

    @Test
    fun `any other refusal is the backend's, with its status`() = runTest {
        backend.answer(TAXONOMY, 503)

        val failure = runCatching { client(feedsNeedSession = false).fetchTaxonomy(signIn) }.exceptionOrNull()

        assertEquals(503, (failure as? BackendException)?.error?.status)
    }

    private companion object {
        const val TAXONOMY = "GET /bulletins/taxonomy"
        const val LIST = "GET /bulletins"
        const val DETAIL = "GET /bulletins/7"
    }
}
