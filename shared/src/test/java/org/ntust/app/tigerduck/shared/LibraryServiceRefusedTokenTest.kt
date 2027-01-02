package org.ntust.app.tigerduck.shared

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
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
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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

        /** Another account with a token of its own, as the phone hands one to the watch. */
        fun handOver(username: String, token: String) = account.replaceAccount {
            libraryUsername = username
            libraryToken = token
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
    private val codesAsked = Collections.synchronizedList(mutableListOf<String>())
    private var whileAsked: (String) -> Unit = {}
    private var whileSigningIn: () -> Unit = {}

    /** The tokens the library takes; [refusal] answers the others. */
    private var takes: (String) -> Boolean = { it == "token-1" }
    private var refusal = 200 to """{"data":null,"error":{"code":401,"message":"token invalid"}}"""
    private var signInAnswer: (Int) -> Pair<Int, String> = { 200 to """{"data":{"username":"B10000001","token":"token-$it","expirationTimeStamp":${Long.MAX_VALUE}}}""" }

    private val service = LibraryService(store, clock = { now }, extraInterceptors = listOf(Interceptor { chain ->
        val (status, body) = if (chain.request().url.encodedPath.endsWith(LibraryApi.PATH_LOGIN)) {
            whileSigningIn()
            signInAnswer(++signIns)
        } else {
            val sent = Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()
            val token = Regex("\"(ended\\d*|token-\\d+)\"").find(sent)!!.groupValues[1]
            codesAsked += token
            whileAsked(token)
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

    @Test
    fun `the wait of one account does not hold another back`() {
        takes = { false }
        assertTrue(code().isFailure)
        assertEquals(1, signIns)

        store.handOver("B10000002", "ended")
        takes = { it == "token-2" }
        assertEquals("code", code().getOrNull())
        assertEquals(2, signIns)
    }

    @Test
    fun `a token just issued and refused is not followed by another sign-in, for whoever waited for it`() {
        store.libraryTokenExpiry = 1L
        takes = { false }
        whileSigningIn = { Thread.sleep(300) }
        runBlocking {
            List(3) { async(Dispatchers.IO) { runCatching { service.generateQRCode() } } }.awaitAll().forEach { assertTrue(it.isFailure) }
        }
        assertEquals(1, signIns)
        assertEquals(listOf("token-1", "token-1", "token-1"), codesAsked)
    }

    @Test
    fun `an older token refused late says nothing of the one stored since`() {
        val lateAsked = CountDownLatch(1)
        val lateAnswer = CountDownLatch(1)
        val signingIn = CountDownLatch(1)
        val signedIn = CountDownLatch(1)
        whileAsked = { if (it == "ended") { lateAsked.countDown(); lateAnswer.await(5, TimeUnit.SECONDS) } }
        whileSigningIn = { signingIn.countDown(); signedIn.await(5, TimeUnit.SECONDS) }
        runBlocking {
            val late = async(Dispatchers.IO) { service.generateQRCode() }
            assertTrue(lateAsked.await(5, TimeUnit.SECONDS))
            store.libraryToken = "ended2"
            val current = async(Dispatchers.IO) { service.generateQRCode() }
            assertTrue(signingIn.await(5, TimeUnit.SECONDS))
            lateAnswer.countDown()
            delay(300)
            signedIn.countDown()
            assertEquals(listOf("code", "code"), listOf(late.await(), current.await()))
        }
        assertEquals("ended2 is not sent again once refused", listOf("ended", "ended2", "token-1", "token-1"), codesAsked)
        assertEquals(1, signIns)
    }

    @Test
    fun `a sign-in that brings the same token again ends its refusal`() {
        signInAnswer = { 503 to "<html>unavailable</html>" }
        assertTrue(code().isFailure)

        signInAnswer = { 200 to """{"data":{"username":"B10000001","token":"ended","expirationTimeStamp":${Long.MAX_VALUE}}}""" }
        takes = { it == "ended" }
        repeat(3) { assertEquals("code", code().getOrNull()) }
        assertEquals("the one that failed, and one more", 2, signIns)
    }
}
