package org.ntust.app.tigerduck.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.auth.InMemoryStoredPasswordLatch
import org.ntust.app.tigerduck.auth.markRejected
import org.ntust.app.tigerduck.network.moodle.forOneSignIn
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries

/** How MoodleTokenService gets, renews and stores the token around its SSO sign-in. */
@OptIn(ExperimentalCoroutinesApi::class)
class MoodleTokenCoordinatorTest {

    private class Tokens : MoodleTokenCoordinator.Tokens {
        override var token: String? = null
        override var studentId: String? = "B11300001"
        override var password: String? = "pw"
        override fun storeIfSignedIn(studentId: String, token: String): Boolean {
            if (this.studentId != studentId) return false
            this.token = token
            return true
        }
    }

    private val tokens = Tokens()
    private val latch = InMemoryStoredPasswordLatch()
    private var now = 1_000_000L
    private val logins = mutableListOf<String>()
    private var loginGate: CompletableDeferred<Unit>? = null
    private var login: suspend (String, String) -> String = { id, _ -> "token-$id-${logins.size}" }

    /** A failure the sign-in meets before it posts the password, such as Moodle's at its launch. */
    private var failBeforePost: Exception? = null

    private fun kotlinx.coroutines.test.TestScope.coordinator() = MoodleTokenCoordinator(
        tokens = tokens,
        login = { id, password, posting ->
            logins += id
            loginGate?.await()
            failBeforePost?.let { throw it }
            posting.post { login(id, password) }
        },
        scope = backgroundScope,
        now = { now },
        pauseMs = 300_000L,
        passwordLatch = latch,
    )

    @Test
    fun `a renewal waiting behind the sign-in takes the token it got, with no second sign-in`() = runTest(UnconfinedTestDispatcher()) {
        loginGate = CompletableDeferred()
        val coordinator = coordinator()
        // The sign-in harvests a token; a Moodle call finds none yet and asks for one meanwhile.
        val signIn = async { coordinator.obtain("b11300001", "pw") }
        runCurrent()
        val renewal = async { coordinator.renew(rejected = null) }
        runCurrent()
        loginGate!!.complete(Unit)

        assertEquals(signIn.await(), renewal.await())
        assertEquals(listOf("B11300001"), logins)
    }

    @Test
    fun `a sign-in waiting behind a renewal takes the token it got, with no second sign-in`() = runTest(UnconfinedTestDispatcher()) {
        loginGate = CompletableDeferred()
        val coordinator = coordinator()
        val renewal = async { coordinator.renew(rejected = null) }
        runCurrent()
        val signIn = async { coordinator.obtain("b11300001", "pw") }
        runCurrent()
        loginGate!!.complete(Unit)

        assertEquals(renewal.await(), signIn.await())
        assertEquals(listOf("B11300001"), logins)
        assertEquals("a later one gets a fresh token of its own", "token-B11300001-2", coordinator.obtain("B11300001", "pw"))
    }

    @Test
    fun `a sign-in waiting behind a renewal that fails signs in by itself`() = runTest(UnconfinedTestDispatcher()) {
        loginGate = CompletableDeferred()
        failBeforePost = MoodleWebserviceError.HttpStatus(502)
        val coordinator = coordinator()
        val renewal = async { runCatching { coordinator.renew(rejected = null) } }
        runCurrent()
        val signIn = async { runCatching { coordinator.obtain("B11300001", "pw") } }
        runCurrent()
        loginGate!!.complete(Unit)

        assertTrue(renewal.await().isFailure)
        signIn.await()
        assertEquals(2, logins.size)
    }

    @Test
    fun `a sign-in waiting behind a renewal takes no other student's token`() = runTest(UnconfinedTestDispatcher()) {
        loginGate = CompletableDeferred()
        val coordinator = coordinator()
        val renewal = async { runCatching { coordinator.renew(rejected = null) } }
        runCurrent()
        tokens.studentId = "B11300002"
        val signIn = async { coordinator.obtain("B11300002", "pw") }
        runCurrent()
        loginGate!!.complete(Unit)

        assertTrue(renewal.await().isFailure)
        assertEquals("token-B11300002-2", signIn.await())
    }

    @Test
    fun `a sign-in takes no token a renewal got for another student, or for an earlier sign-in of the same one`() = runTest(UnconfinedTestDispatcher()) {
        val series = SignInSeries()
        val coordinator = coordinator()
        login = { id, _ -> tokens.studentId = id; "token-$id-${logins.size}" }
        // The renewal gets its token under [before], while a sign-in as [student] under its own waits behind it.
        suspend fun behind(before: SignIn, student: String, own: SignIn): String {
            loginGate = CompletableDeferred()
            val renewal = async { forOneSignIn({ before }) { coordinator.renew(rejected = tokens.token) } }
            runCurrent()
            val signIn = async { forOneSignIn({ own }) { coordinator.obtain(student, "pw") } }
            runCurrent()
            loginGate!!.complete(Unit)
            renewal.await()
            return signIn.await()
        }

        val account = series.current
        assertEquals("another student's", "token-B11300002-2", behind(account, "B11300002", account))
        assertEquals("an earlier sign-in's", "token-B11300002-4", behind(SignInSeries().current, "B11300002", account))
    }

    @Test
    fun `a token a renewal got by posting the stored password is known as such, a stored one is not`() = runTest(UnconfinedTestDispatcher()) {
        tokens.token = "dead"
        val coordinator = coordinator()

        val fresh = coordinator.renew(rejected = "dead")

        assertTrue(coordinator.cameFromPost(fresh))
        assertTrue("a token kept from before posted nothing", !coordinator.cameFromPost("dead"))
        assertEquals("a renewal that finds a live token takes it, posting nothing", fresh, coordinator.renew(rejected = "other"))
        assertEquals(1, logins.size)
    }

    @Test
    fun `every token a posting renewal got stays known as such until the token store is cleared`() = runTest(UnconfinedTestDispatcher()) {
        tokens.token = "dead"
        val coordinator = coordinator()
        val first = coordinator.renew(rejected = "dead")
        // A second renewal posts again while a call still holds the first token.
        val second = coordinator.renew(rejected = first)

        assertTrue(first != second)
        assertTrue("the first token's call still ends its retries", coordinator.cameFromPost(first))
        assertTrue(coordinator.cameFromPost(second))

        tokens.token = null // A sign-out's clear.
        assertTrue(!coordinator.cameFromPost(first) && !coordinator.cameFromPost(second))
    }

    @Test
    fun `a sign-in by hand starts over, so a token it is handed again came from no automatic post`() = runTest(UnconfinedTestDispatcher()) {
        tokens.token = "dead"
        val coordinator = coordinator()
        login = { _, _ -> "same-token" }
        assertTrue(coordinator.cameFromPost(coordinator.renew(rejected = "dead")))

        // Signed out and in again by hand, with no call in between; Moodle hands the same token back.
        tokens.token = null
        assertEquals("same-token", coordinator.obtain("B11300001", "pw"))

        assertTrue(!coordinator.cameFromPost("same-token"))
    }

    @Test
    fun `a token a posting renewal got again counts as the newest`() = runTest(UnconfinedTestDispatcher()) {
        val issued = ArrayDeque(listOf("A", "B", "C", "D", "A", "E"))
        login = { _, _ -> issued.removeFirst() }
        tokens.token = "dead"
        val coordinator = coordinator()
        var rejected = "dead"
        repeat(6) { rejected = coordinator.renew(rejected = rejected) }

        assertTrue("A was got again just before E", coordinator.cameFromPost("A"))
        assertTrue(coordinator.cameFromPost("E"))
        assertTrue("B is the oldest now", !coordinator.cameFromPost("B"))
    }

    @Test
    fun `a renewal stores the token it got`() = runTest(UnconfinedTestDispatcher()) {
        tokens.token = "dead"
        val fresh = coordinator().renew(rejected = "dead")

        assertEquals(fresh, tokens.token)
        assertEquals(1, logins.size)
    }

    @Test
    fun `a sign-in by hand lets renewals try again after a failure`() = runTest(UnconfinedTestDispatcher()) {
        tokens.token = "dead"
        val coordinator = coordinator()
        login = { _, _ -> throw MoodleWebserviceError.SsoLoginRejected(SsoFixtures.WRONG_PASSWORD_LINE) }
        val _ = runCatching { coordinator.renew("dead") }
        assertTrue(runCatching { coordinator.renew("dead") }.exceptionOrNull() is MoodleWebserviceError.SsoLoginRejected)
        assertEquals("refused credentials are not sent twice", 1, logins.size)

        login = { _, _ -> "fresh" }
        coordinator.obtain("B11300001", "pw")
        tokens.token = "dead-again"

        assertEquals("fresh", coordinator.renew("dead-again"))
        assertEquals(3, logins.size)
    }

    @Test
    fun `a token harvested for an account that signed out meanwhile is not kept`() = runTest(UnconfinedTestDispatcher()) {
        tokens.token = "dead"
        login = { _, _ ->
            tokens.studentId = null
            "departing"
        }

        val error = runCatching { coordinator().renew("dead") }.exceptionOrNull()

        assertTrue(error is MoodleWebserviceError.MissingStoredCredentials)
        assertEquals("dead", tokens.token)
        assertNull(tokens.studentId)
    }

    @Test
    fun `a renewal with a password SSO refused sends nothing`() = runTest(UnconfinedTestDispatcher()) {
        tokens.token = "dead"
        val coordinator = coordinator()
        login = { _, _ -> throw MoodleWebserviceError.SsoLoginRejected(SsoFixtures.WRONG_PASSWORD_LINE) }
        val _ = runCatching { coordinator.renew("dead") }

        assertTrue(runCatching { coordinator.renew("dead") }.exceptionOrNull() is MoodleWebserviceError.SsoLoginRejected)
        assertEquals("the refused password is not sent again", 1, logins.size)
    }

    /** A CAPTCHA, an expired form, a busy notice: the wait holds, and says nothing of the password (#928). */
    @Test
    fun `a renewal SSO kept out without calling the password wrong waits quietly, with no pause of its own`() = runTest(UnconfinedTestDispatcher()) {
        tokens.token = "dead"
        val coordinator = coordinator()
        login = { _, _ -> throw MoodleWebserviceError.SsoLoginRejected(SsoFixtures.CAPTCHA_LINE) }

        assertTrue(runCatching { coordinator.renew("dead") }.exceptionOrNull() is MoodleWebserviceError.SignInNotAccepted)
        val waiting = runCatching { coordinator.renew("dead") }.exceptionOrNull()

        assertTrue("got $waiting", waiting is MoodleWebserviceError.SignInWaiting)
        assertNull(latch.rejection.value)
        assertEquals(1, logins.size)
    }

    @Test
    fun `a renewal is paused after a failed sign-in`() = runTest(UnconfinedTestDispatcher()) {
        tokens.token = "dead"
        val coordinator = coordinator()
        failBeforePost = MoodleWebserviceError.SiteMaintenance()
        val _ = runCatching { coordinator.renew("dead") }

        assertTrue(runCatching { coordinator.renew("dead") }.exceptionOrNull() is MoodleWebserviceError.SiteMaintenance)
        assertEquals(1, logins.size)

        now += 300_000L
        failBeforePost = null
        login = { _, _ -> "fresh" }
        assertEquals("fresh", coordinator.renew("dead"))
        assertEquals("the pause over, it signs in", 2, logins.size)
    }

    /** Once the password went out, a failure is counted, and the latch's wait holds the next, quietly (#928). */
    @Test
    fun `a renewal that fails after it posted the password is counted, and the next waits quietly`() = runTest(UnconfinedTestDispatcher()) {
        tokens.token = "dead"
        val coordinator = coordinator()
        login = { _, _ -> throw MoodleWebserviceError.SiteMaintenance() }
        val _ = runCatching { coordinator.renew("dead") }

        val waiting = runCatching { coordinator.renew("dead") }.exceptionOrNull()

        assertTrue("got $waiting", waiting is MoodleWebserviceError.SignInWaiting)
        assertEquals(1, latch.refusals.value)
        assertNull(latch.rejection.value)
        assertEquals(1, logins.size)
    }

    @Test
    fun `refusals are kept in the app-wide latch, which a sign-in by hand lifts`() = runTest(UnconfinedTestDispatcher()) {
        tokens.token = "dead"
        val refused = MoodleWebserviceError.SsoLoginRejected(SsoFixtures.WRONG_PASSWORD_LINE)
        val first = MoodleTokenCoordinator(tokens, { id, _, posting -> logins += id; posting.post { throw refused } }, backgroundScope, { now }, 300_000L, latch)
        val _ = runCatching { first.renew("dead") }
        assertEquals(SsoFixtures.WRONG_PASSWORD_LINE, latch.rejection.value?.reason)

        // Another coordinator over the same latch, as after the app restarts with the persisted one.
        val second = MoodleTokenCoordinator(tokens, { id, _, _ -> logins += id; "fresh" }, backgroundScope, { now }, 300_000L, latch)
        assertTrue(runCatching { second.renew("dead") }.exceptionOrNull() is MoodleWebserviceError.SsoLoginRejected)
        assertEquals(1, logins.size)

        second.obtain("B11300001", "pw")
        assertNull("a sign-in by hand lifts it", latch.rejection.value)
    }

    @Test
    fun `a refusal latched while a renewal waits to post stops it before the password goes out`() = runTest(UnconfinedTestDispatcher()) {
        tokens.token = "dead"
        var posted = false
        val coordinator = MoodleTokenCoordinator(
            tokens,
            { _, _, posting ->
                // Another sign-in's refusal lands while this one is on its way to the form.
                latch.markRejected(latch.generation, "B11300001", "pw", "Locked")
                posting.post {
                    posted = true
                    "fresh"
                }
            },
            backgroundScope, { now }, 300_000L, latch,
        )

        val error = runCatching { coordinator.renew("dead") }.exceptionOrNull()

        assertTrue("got $error", error is MoodleWebserviceError.SsoLoginRejected)
        assertTrue("nothing posted", !posted)
        assertEquals("dead", tokens.token)
    }

    @Test
    fun `a sign-in by hand posts what was typed, latch or not`() = runTest(UnconfinedTestDispatcher()) {
        latch.markRejected(latch.generation, "B11300001", "old", "Wrong")

        assertEquals("token-B11300001-1", coordinator().obtain("B11300001", "new"))
        assertNull(latch.rejection.value)
    }

    @Test
    fun `a sign-out during a sign-in by hand stores nothing of the departing account`() = runTest(UnconfinedTestDispatcher()) {
        tokens.token = null
        login = { _, _ ->
            tokens.studentId = null
            "departing"
        }

        val error = runCatching { coordinator().obtain("B11300001", "pw") }.exceptionOrNull()

        assertTrue("got $error", error is MoodleWebserviceError.MissingStoredCredentials)
        assertNull(tokens.token)
    }

    @Test
    fun `a sign-out right after a renewal checked the account leaves no token behind`() = runTest(UnconfinedTestDispatcher()) {
        var loggedIn = false
        var signedOut = false
        val racing = object : MoodleTokenCoordinator.Tokens {
            private var id: String? = "B11300001"
            override var token: String? = null
            override var password: String? = "pw"
            // The sign-out lands the moment the account is read after the SSO answer.
            override val studentId: String? get() = id.also { if (loggedIn && !signedOut) signOut() }
            // Atomic with a sign-out, as the credential store makes it.
            override fun storeIfSignedIn(studentId: String, token: String): Boolean {
                if (id != studentId) return false
                this.token = token
                return true
            }
            fun signOut() {
                signedOut = true
                id = null
                password = null
                token = null
            }
        }
        val coordinator = MoodleTokenCoordinator(racing, { id, _, _ -> logins += id; loggedIn = true; "departing" }, backgroundScope, { now }, 300_000L, latch)

        val _ = runCatching { coordinator.renew(null) }
        if (!signedOut) racing.signOut()

        assertNull("the departing account's token stays out of the store", racing.token)
    }
}
