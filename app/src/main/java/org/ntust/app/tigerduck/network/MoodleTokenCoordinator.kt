package org.ntust.app.tigerduck.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ntust.app.tigerduck.auth.PasswordPosting
import org.ntust.app.tigerduck.auth.StoredPasswordLatch
import org.ntust.app.tigerduck.auth.guardAutomaticHarvest
import org.ntust.app.tigerduck.network.moodle.moodleSignIn
import org.ntust.app.tigerduck.network.moodle.orStop
import org.ntust.app.tigerduck.shared.account.SignIn

/**
 * When [MoodleTokenService] signs in to SSO for a token, and where it keeps it. Apart from the
 * service's SSO flow so a test can run it: [login] is that flow, a student ID and password in, a
 * wstoken out. It posts the password, and reads SSO's answer to it, through the
 * [PasswordPosting] it is handed.
 *
 * A renewal signs in with the stored password the user did not just type, so it runs under
 * [passwordLatch]: none at all while a refusal of that password waits, a check again right before
 * the password goes out under the lock every automatic post takes, and a refusal counted for the
 * whole app. The sign-in the user makes ([obtain]) posts what they typed.
 *
 * One sign-in at a time: the sign-in a user makes and a renewal both take [mutex]. A renewal goes
 * through [MoodleTokenRenewal], so it keeps its pause and its wait after a refused password, and
 * checks the stored token again once it holds the lock: one that waited behind a sign-in takes the
 * token that sign-in got rather than signing in a second time.
 */
internal class MoodleTokenCoordinator(
    private val tokens: Tokens,
    private val login: suspend (
        studentId: String,
        password: String,
        posting: PasswordPosting,
    ) -> String,
    scope: CoroutineScope,
    now: () -> Long,
    pauseMs: Long,
    private val passwordLatch: StoredPasswordLatch,
) {
    /** Where the token and the account it is harvested with are stored. */
    interface Tokens {
        var token: String?
        val studentId: String?
        val password: String?

        /**
         * Stores [token] only while [studentId] is still the stored account, as one step with a
         * sign-out's clear, so a sign-out can never land between the check and the store.
         */
        fun storeIfSignedIn(studentId: String, token: String): Boolean
    }

    private val mutex = Mutex()

    private val renewal = MoodleTokenRenewal(
        storedToken = { tokens.token },
        credentials = {
            val id = tokens.studentId
            val password = tokens.password
            if (id == null || password == null) null else id to password
        },
        harvest = { rejected ->
            mutex.withLock {
                // It may have waited behind another sign-in past the end of its own.
                moodleSignIn()?.orStop()
                val stored = tokens.token
                if (!stored.isNullOrEmpty() && stored != rejected) stored else harvestUnlocked()
            }
        },
        now = now,
        scope = scope,
        pauseMs = pauseMs,
        refusal = LatchedRefusal(passwordLatch),
    )

    /** A token in place of [rejected]; see [MoodleTokenRenewal]. */
    suspend fun renew(rejected: String?): String = renewal.renew(rejected)

    /**
     * Whether [token] is the one a renewal got by posting the stored password, rather than one
     * kept from before or taken from a live SSO session: a call that fails after it is the last
     * attempt (#882), as a retry could post the password again.
     */
    fun cameFromPost(token: String): Boolean = synchronized(postedTokens) {
        // Cleared with the token store: a sign-out's clear leaves none to answer for.
        if (tokens.token == null) postedTokens.clear()
        token in postedTokens
    }

    /** The tokens posting renewals got, the last few: a call may still hold one renewed since. */
    private val postedTokens = LinkedHashSet<String>()

    private fun notePosted(token: String) = synchronized(postedTokens) {
        // A token Moodle hands out again counts as the newest.
        postedTokens -= token
        postedTokens += token
        while (postedTokens.size > POSTED_TOKENS_KEPT) postedTokens.remove(postedTokens.first())
    }

    /**
     * A token with credentials the user just entered, which clears what held renewals back. It is
     * stored only while [studentId] is still the stored account, as one step with a sign-out's
     * clear: a sign-out during the sign-in leaves none of the departing student's behind. One that
     * waited behind a renewal for the same account sign-in takes the token that got, as fresh as
     * its own would be (tigerduck-app#1320).
     */
    suspend fun obtain(studentId: String, password: String): String {
        val before = renewed
        return mutex.withLock {
            moodleSignIn()?.orStop()
            val normalized = studentId.trim().uppercase()
            renewed?.takeIf { it !== before && it.account === moodleSignIn() && it.studentId == normalized && it.token == tokens.token }?.token
                ?: obtainUnlocked(normalized, password)
        }
    }

    /** A token a renewal got, and for whom. */
    private class Renewed(val token: String, val studentId: String, val account: SignIn?)

    /** The last renewal's token; written under [mutex]. */
    @Volatile private var renewed: Renewed? = null

    private suspend fun obtainUnlocked(normalized: String, password: String): String =
        login(normalized, password, PasswordPosting.Typed).also {
            // A sign-in by hand starts over: no token it is handed came from an automatic post.
            synchronized(postedTokens) { postedTokens.clear() }
            renewal.reset()
            if (!tokens.storeIfSignedIn(normalized, it)) throw MoodleWebserviceError.MissingStoredCredentials()
        }

    private suspend fun harvestUnlocked(): String {
        val sid = tokens.studentId ?: throw MoodleWebserviceError.MissingStoredCredentials()
        val pwd = tokens.password ?: throw MoodleWebserviceError.MissingStoredCredentials()
        var posted = false
        val token = passwordLatch.guardAutomaticHarvest(sid, pwd) { posting ->
            login(sid.trim().uppercase(), pwd, object : PasswordPosting {
                override suspend fun <T> post(send: suspend () -> T): T = posting.post { posted = true; send() }
            })
        }
        // The same student may have signed out and in again: the token is the sign-in's before.
        moodleSignIn()?.orStop()
        // Signed out while it ran: the token is the departing account's, and stored it would
        // answer for whoever signs in next.
        if (!tokens.storeIfSignedIn(sid, token)) throw MoodleWebserviceError.MissingStoredCredentials()
        if (posted) notePosted(token)
        renewed = Renewed(token, sid.trim().uppercase(), moodleSignIn())
        return token
    }
}

/**
 * [StoredPasswordRefusal] as the app-wide [StoredPasswordLatch], a count, so no fingerprint of the
 * credentials is ever kept. Refused while a refusal's wait holds. [guardAutomaticHarvest] counts
 * each, with the school's message and only for the password still stored; a post the school
 * takes and a sign-in by hand end the count.
 */
internal class LatchedRefusal(private val latch: StoredPasswordLatch) : StoredPasswordRefusal {
    override fun isRefused(fingerprint: String): Boolean = latch.postMustWait()
    override fun waitError(): Exception = MoodleWebserviceError.storedPasswordWait(latch.rejection.value)
    override fun markRefused(fingerprint: String) = Unit
    override fun clear() = latch.clear()
}

/** How many tokens from posting renewals [MoodleTokenCoordinator.cameFromPost] keeps. */
private const val POSTED_TOKENS_KEPT = 4
