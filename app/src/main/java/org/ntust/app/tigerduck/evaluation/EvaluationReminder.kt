package org.ntust.app.tigerduck.evaluation

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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
import java.util.concurrent.atomic.AtomicInteger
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

    private val screens = AtomicInteger(0)

    @Volatile
    private var running: Job? = null

    /** A count: a form page can show before or after the list beneath it goes. */
    val screensOpen: Int get() = screens.get()

    fun screenAppeared() {
        screens.incrementAndGet()
    }

    fun screenDisappeared() {
        screens.updateAndGet { maxOf(0, it - 1) }
    }

    /**
     * Reads the list when a check is due, or whenever [manual] (Home's pull), under [signIn]: never
     * while the page is open, a post is under way, the account is the demo or signing in, the stored
     * password was refused, or onboarding is unfinished.
     */
    fun check(signIn: SignIn, manual: Boolean) {
        if (!signIn.isCurrent || !mayCheck()) return
        val (studentId, password) = credentials() ?: return
        if (!manual && !isDue(memory.check.value, memory.checkAttemptedAtMs, now())) return
        if (!online()) return
        // A sign-out meanwhile refuses the check's requests (AccountSessionGuard) and drops what it records.
        val job = scope.launch {
            val site = sites(studentId, password, signIn)
            val started = noteAttempt(signIn)
            val list = try {
                site.openList()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@launch
            }
            record(list, started, signIn)
        }
        running = job
        job.invokeOnCompletion { if (running === job) running = null }
    }

    fun mayCheck(): Boolean =
        !inDemo() && running == null && screensOpen == 0 && claims.courses.value.isEmpty() && mayStart()

    /** The page's read, after any check under way, so the two never replace each other's cookies with the school. */
    suspend fun openList(site: EvaluationSite): EvaluationList? {
        running?.join()
        val started = noteAttempt(site.signIn)
        return site.openList().also { record(it, started, site.signIn) }
    }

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

    /** Each read of the list, a post's included, with the time its own read began. */
    fun record(list: EvaluationList?, readStartedAtMs: Long, signIn: SignIn) {
        if (inDemo()) return
        memory.record(list, readStartedAtMs, signIn, now())
    }

    private fun noteAttempt(signIn: SignIn): Long = now().also { memory.noteAttempt(it, signIn) }

    companion object {
        const val ATTEMPT_INTERVAL_MS = 30 * 60 * 1000L

        fun isDue(stored: EvaluationCheck?, lastAttemptMs: Long?, nowMs: Long): Boolean {
            if (stored?.isFresh(nowMs) == true) return false
            if (lastAttemptMs == null) return true
            val age = nowMs - lastAttemptMs
            return age >= ATTEMPT_INTERVAL_MS || age < 0
        }
    }
}
