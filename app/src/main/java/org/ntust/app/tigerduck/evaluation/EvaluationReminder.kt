package org.ntust.app.tigerduck.evaluation

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.StoredPasswordLatch
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.finishedCurrentOnboarding
import org.ntust.app.tigerduck.demo.EvaluationDemo
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.network.NetworkChecker
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Every read of the school's evaluation list, recorded for the red dot on its card and tab, and the
 * automatic check that reads it at the app's return to the foreground and at Home's pull. As the
 * iPhone's `CourseEvaluationReminder`. Each read and each post counts as an attempt; an automatic
 * check waits [ATTEMPT_INTERVAL_MS] after any attempt, failed ones included, and while a stored
 * result is fresh ([EvaluationCheck.isFresh]).
 */
@Singleton
class EvaluationReminder internal constructor(
    private val memory: EvaluationMemory,
    private val claims: EvaluationClaims,
    /** The student's stored id and password, or null for none. */
    private val credentials: () -> Pair<String, String>?,
    private val sites: (studentId: String, password: String, signIn: SignIn) -> EvaluationSite,
    /** What else holds a check back: the demo, onboarding, a sign-in under way, a refused password. */
    private val mayStart: () -> Boolean,
    /** Whether the account is the demo, which never reaches the school and records nothing. */
    private val inDemo: () -> Boolean,
    private val online: () -> Boolean,
    /** Where a check runs, apart from any page: the app's scope. */
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    @Inject constructor(
        memory: EvaluationMemory,
        claims: EvaluationClaims,
        sites: EvaluationSites,
        auth: AuthService,
        latch: StoredPasswordLatch,
        prefs: AppPreferences,
        demo: EvaluationDemo,
        network: NetworkChecker,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        memory = memory,
        claims = claims,
        credentials = { auth.storedStudentId?.let { id -> auth.storedPassword?.let { id to it } } },
        sites = sites::site,
        mayStart = { prefs.finishedCurrentOnboarding && !auth.isLoggingIn.value && latch.rejection.value == null },
        inDemo = demo::active,
        online = network::isAvailable,
        scope = scope,
    )

    /**
     * Guards [running], [reads], [post] and [screens] together, so a check's go-ahead and its claim
     * are one step, and so are a read's and a post's: no two checks, no check beside a page's read or
     * post, and no read beside a post ever run at once. Two would sign in to SSO twice and replace
     * each other's cookies with the school, and a read the school sent to SSO drops the service's
     * cookies, which a post must never meet.
     */
    private val lock = Any()

    private var screens = 0
    private var running: Job? = null

    /** The page's reads under way, each complete once its read ends: a post waits for every one. */
    private val reads = mutableSetOf<Job>()

    /** The post under way, or waiting for the reads before it: no read or check starts until it completes. */
    private var post: Job? = null

    /** A count: a form page can show before or after the list beneath it goes. */
    val screensOpen: Int get() = synchronized(lock) { screens }

    fun screenAppeared() = synchronized(lock) { screens++ }

    fun screenDisappeared() = synchronized(lock) { screens = maxOf(0, screens - 1) }

    /**
     * Reads the list when a check is due ([isDue]), [manual] for Home's pull, under [signIn]: never
     * while the page is open or reading, a post or another check is under way, the account is the
     * demo or signing in, the stored password was refused, or onboarding is unfinished.
     */
    fun check(signIn: SignIn, manual: Boolean) {
        val job = synchronized(lock) {
            if (!signIn.isCurrent || !mayCheckLocked()) return
            val (studentId, password) = credentials() ?: return
            if (!isDue(memory.check.value, memory.checkAttemptedAtMs, now(), manual)) return
            if (!online()) return
            // Claimed before the lock is let go; it starts once its end is watched.
            scope.launch(start = CoroutineStart.LAZY) { read(studentId, password, signIn) }.also { running = it }
        }
        job.invokeOnCompletion { synchronized(lock) { if (running === job) running = null } }
        job.start()
    }

    // A sign-out meanwhile refuses the check's requests (AccountSessionGuard) and drops what it records.
    private suspend fun read(studentId: String, password: String, signIn: SignIn) {
        val site = sites(studentId, password, signIn)
        val started = noteAttempt(signIn)
        val list = try {
            site.openList()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        record(list, started, signIn)
    }

    fun mayCheck(): Boolean = synchronized(lock) { mayCheckLocked() }

    private fun mayCheckLocked(): Boolean =
        !inDemo() && running == null && reads.isEmpty() && post == null && screens == 0 &&
            claims.courses.value.isEmpty() && mayStart()

    /**
     * [block], one read of the page, once any post under way has ended and after any check under
     * way, with no check starting until it ends; a post asked for meanwhile waits for it.
     */
    private suspend fun <T> pageRead(block: suspend () -> T): T {
        val mine = Job()
        var check: Job? = null
        while (true) {
            val ahead = synchronized(lock) {
                post.also {
                    if (it == null) {
                        reads += mine
                        check = running
                    }
                }
            } ?: break
            ahead.join()
        }
        try {
            check?.join()
            return block()
        } finally {
            synchronized(lock) { reads -= mine }
            mine.complete()
        }
    }

    suspend fun openList(site: EvaluationSite): EvaluationList? = pageRead {
        val started = noteAttempt(site.signIn)
        site.openList().also { record(it, started, site.signIn) }
    }

    /** A course's form opened for the student: a read too, which may sign in again. */
    suspend fun form(course: EvaluationCourse, list: EvaluationList, site: EvaluationSite): EvaluationForm = pageRead {
        site.form(course, list)
    }

    /**
     * [block], one send or one tap's whole run, once every read of the page and any check under way
     * have ended, with none starting until it ends: a read signs in again and may drop the service's
     * cookies under the post, and its list must not land after the post's own. Its reads and its
     * sends go through [Posting] alone. One post at a time: a second waits for the first.
     */
    suspend fun <T> posting(block: suspend (Posting) -> T): T {
        val mine = Job()
        var before: List<Job> = emptyList()
        while (true) {
            val ahead = synchronized(lock) {
                post.also {
                    if (it == null) {
                        post = mine
                        before = reads.toList() + listOfNotNull(running)
                    }
                }
            } ?: break
            ahead.join()
        }
        try {
            before.forEach { it.join() }
            return block(Posting())
        } finally {
            synchronized(lock) { if (post === mine) post = null }
            mine.complete()
        }
    }

    /** What a post reads and sends, inside [posting], which holds every other read off meanwhile. */
    inner class Posting internal constructor() {
        suspend fun list(term: EvaluationTerm, site: EvaluationSite): EvaluationList {
            val started = noteAttempt(site.signIn)
            return site.list(term).also { record(it, started, site.signIn) }
        }

        suspend fun submit(body: String, form: EvaluationForm, before: EvaluationList, site: EvaluationSite): SubmitAnswer {
            noteAttempt(site.signIn)
            val answer = site.submit(body, form, before)
            answer.list?.let { record(it, answer.listReadStartedAtMs, site.signIn) }
            return answer
        }
    }

    /** Each read of the list, a post's included, with the time its own read began. */
    fun record(list: EvaluationList?, readStartedAtMs: Long, signIn: SignIn) {
        if (inDemo()) return
        memory.record(list, readStartedAtMs, signIn, now())
    }

    private fun noteAttempt(signIn: SignIn): Long = now().also { memory.noteAttempt(it, signIn) }

    companion object {
        const val ATTEMPT_INTERVAL_MS = 30 * 60 * 1000L

        /**
         * Not more often than [ATTEMPT_INTERVAL_MS], and not while the last list is fresh. Home's pull
         * ([manual]) reads past a fresh one, and while the red dot shows at once: the student may have
         * just filled the last one in (#1061).
         */
        fun isDue(stored: EvaluationCheck?, lastAttemptMs: Long?, nowMs: Long, manual: Boolean = false): Boolean {
            if (manual && stored?.showsDot(nowMs) == true) return true
            if (!manual && stored?.isFresh(nowMs) == true) return false
            if (lastAttemptMs == null) return true
            val age = nowMs - lastAttemptMs
            return age >= ATTEMPT_INTERVAL_MS || age < 0
        }
    }
}
