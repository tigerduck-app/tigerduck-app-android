package org.ntust.app.tigerduck.shared

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A token the library no longer takes, though the expiry it came with is still ahead. */
class LibraryServiceRefusedTokenTest {

    private class MemoryStore : LibraryCredentialStore {
        private val account = LibraryAccountGate()
        override var libraryUsername: String? = "B10000001"
        override var libraryPassword: String? = "pw"
        override var libraryToken: String? = "ended"
        override var libraryTokenExpiry: Long = Long.MAX_VALUE
        override var libraryPasswordRefusals: Int = 0
        override var libraryPasswordRefusedAt: Long = 0L
        override val isLibraryTokenValid: Boolean
            get() = libraryToken != null && System.currentTimeMillis() < libraryTokenExpiry
        override val libraryAccountGeneration: Int get() = account.current

        override fun saveLibrarySignIn(
            generation: Int, username: String, password: String, token: String?, tokenExpiry: Long,
            byUser: Boolean, stillCurrent: () -> Boolean,
        ): Boolean = account.saveIfCurrent(generation, byUser, { libraryUsername }, username, stillCurrent) {
            libraryToken = token
            libraryTokenExpiry = tokenExpiry
            libraryPasswordRefusals = 0
        }

        override fun refuseLibraryPassword(generation: Int, password: String, at: Long): Boolean {
            libraryPasswordRefusals++
            libraryPasswordRefusedAt = at
            return true
        }
    }

    private val store = MemoryStore()
    private var now = 1_000_000L
    private var signIns = 0
    private val codesAsked = mutableListOf<String>()

    /** The tokens the library takes; [refusal] answers the others. */
    private var takes: (String) -> Boolean = { it == "token-1" }
    private var refusal = 200 to """{"data":null,"error":{"code":401,"message":"token invalid"}}"""
    private var signInAnswer: (Int) -> Pair<Int, String> = { 200 to """{"data":{"username":"B10000001","token":"token-$it","expirationTimeStamp":${Long.MAX_VALUE}}}""" }

    private val service = LibraryService(store, clock = { now }, extraInterceptors = listOf(Interceptor { chain ->
        val (status, body) = if (chain.request().url.encodedPath.endsWith(LibraryApi.PATH_LOGIN)) {
            signInAnswer(++signIns)
        } else {
            val sent = Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()
            val token = Regex("\"(ended|token-\\d+)\"").find(sent)!!.groupValues[1]
            codesAsked += token
            if (takes(token)) 200 to """{"data":"code"}""" else refusal
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status).message("status")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }))

    private fun code() = runBlocking { runCatching { service.generateQRCode() } }

    @Test
    fun `a refused token is replaced with the stored password, once`() {
        assertEquals("code", code().getOrNull())
        assertEquals("code", code().getOrNull())
        assertEquals(listOf("ended", "token-1", "token-1"), codesAsked)
        assertEquals(1, signIns)
    }

    @Test
    fun `a 401 with no error in it is a refusal too`() {
        refusal = 401 to ""
        assertEquals("code", code().getOrNull())
    }

    @Test
    fun `a library that is down, or refuses a new token as well, is not signed in to again and again`() {
        takes = { false }
        refusal = 503 to "<html>unavailable</html>"
        assertTrue(code().isFailure)
        assertEquals("a server error says nothing of the token", 0, signIns)

        refusal = 200 to """{"data":null,"error":{"code":1,"message":"closed today"}}"""
        repeat(3) { assertEquals("closed today", code().exceptionOrNull()?.message) }
        assertEquals(1, signIns)
        now += LibraryService.SIGN_IN_PAUSE_MS
        assertTrue(code().isFailure)
        assertEquals(2, signIns)
    }

    @Test
    fun `a password refused for the new token waits its turn, and signs the page out`() {
        signInAnswer = { 200 to """{"data":null,"error":{"code":1,"message":"wrong password"}}""" }
        assertTrue(code().exceptionOrNull() is LibraryServiceError.LoginFailed)
        assertFalse(service.hasAccount)
        assertTrue(code().exceptionOrNull() is LibraryServiceError.CredentialsNotFound)
        assertEquals("the lockout schedule holds", 1, signIns)
    }

    @Test
    fun `with no password stored the library's own answer is told`() {
        store.libraryPassword = null
        assertEquals("token invalid", code().exceptionOrNull()?.message)
        assertEquals(0, signIns)
    }
}
