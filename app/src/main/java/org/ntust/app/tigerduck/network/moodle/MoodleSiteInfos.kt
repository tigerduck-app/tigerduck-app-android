package org.ntust.app.tigerduck.network.moodle

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInBound
import java.io.InterruptedIOException
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** What `core_webservice_get_site_info` says about the account a token belongs to. */
data class MoodleSiteInfo(
    val userId: Int,
    /** The web-service functions the site lets this token call. A feature whose call is missing hides. */
    val functions: Set<String>,
    /** `userprivateaccesskey`, which file URLs carry in place of the token. A secret: never logged. */
    val privateAccessKey: String?,
    /**
     * A key of another form than Moodle's ([MoodleFileUrls.isAccessKey]), which no URL may carry;
     * [privateAccessKey] is then null. Only the check of what Moodle lists reads it. A secret too.
     */
    val unusableKey: String? = null,
) {
    /** The key to check a list for, usable or not. */
    val keys: List<String> get() = listOfNotNull(privateAccessKey, unusableKey)
}

/**
 * The sign-in the Moodle calls of a coroutine are made for, which [MoodleWebservice.withToken]
 * sets around its body: its token, renewal, lookups and requests stop once that sign-in ends. A
 * renewal keeps it through its own scope and every request of the school sign-in it walks. As iOS's
 * `MoodleWebserviceClient.signIn`.
 */
class MoodleSignIn(val signIn: SignIn) : AbstractCoroutineContextElement(MoodleSignIn) {
    companion object Key : CoroutineContext.Key<MoodleSignIn>
}

/** The sign-in this coroutine's Moodle calls are made for; null when nothing set one. */
internal suspend fun moodleSignIn(): SignIn? = currentCoroutineContext()[MoodleSignIn]?.signIn

/** Runs [block] for one sign-in from start to end: the caller's, or the one [now] gives. */
internal suspend fun <T> forOneSignIn(now: () -> SignIn, block: suspend (SignIn) -> T): T {
    val signIn = moodleSignIn() ?: now()
    return withContext(MoodleSignIn(signIn)) { block(signIn) }
}

/** Throws as `AccountSessionGuard` refuses a request, which nothing retries, once this sign-in has ended. */
internal fun SignIn.orStop() {
    if (!isCurrent) throw InterruptedIOException("the account this request was for has signed out")
}

/**
 * The site info [fetch] answers for a token, asked once per token and sign-in. Concurrent callers
 * share one lookup. Ported from iOS `MoodleSiteInfoService`.
 */
internal class MoodleSiteInfos(private val fetch: suspend (token: String) -> MoodleSiteInfo) {

    private class Answer(val token: String, val sentAt: Long, val info: MoodleSiteInfo)

    private val cached = SignInBound<Answer?>(null)
    private val lock = Mutex()

    /** Orders lookups against [mark]s, as a clock would, but with no two at one time. */
    private val order = AtomicLong()

    /** This moment, for [get]'s `sentAfter`. */
    fun mark(): Long = order.incrementAndGet()

    /**
     * [token]'s site info for [signIn], which is asked before the cache is read, before the lookup
     * is sent and before its answer is kept; one that ends meanwhile throws ([orStop]). With
     * [sentAfter], only an answer to a lookup sent since that [mark] counts.
     */
    suspend fun get(token: String, signIn: SignIn, sentAfter: Long? = null): MoodleSiteInfo {
        signIn.orStop()
        known(token, sentAfter)?.let { return it }
        return lock.withLock {
            signIn.orStop()
            known(token, sentAfter)?.let { return@withLock it }
            val sentAt = mark()
            val info = fetch(token)
            signIn.orStop()
            cached.set(Answer(token, sentAt, info), signIn)
            info
        }
    }

    private fun known(token: String, sentAfter: Long?): MoodleSiteInfo? =
        cached.value?.takeIf { it.token == token && (sentAfter == null || it.sentAt > sentAfter) }?.info
}
