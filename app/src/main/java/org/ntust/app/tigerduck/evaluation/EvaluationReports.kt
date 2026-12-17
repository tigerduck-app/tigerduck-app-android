package org.ntust.app.tigerduck.evaluation

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.network.backend.backendError
import org.ntust.app.tigerduck.shared.account.SignIn
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Sends the backend each evaluation page this app could not read, and each form the rules do not
 * fully list, for their rules to be fixed (`POST /v4/course-evaluations/reports`). Only a page
 * fetched before anything is filled in goes, redacted ([EvaluationRedaction]); a page without the
 * student's name where the school shows it is not sent, nor one over [MAX_PAGE_LENGTH] characters.
 * The caller sends only a page that came back 2xx. As the iPhone's `CourseEvaluationReports`.
 *
 * The send ledger: one send per page at a time, by the redacted page's SHA-256, so the same page
 * read on every visit is one; a page the backend took (2xx), or dropped for good (413, 422), is
 * remembered and never sent again; one that failed otherwise (no network, a 5xx, a session the
 * backend refused) goes again on a later visit. A 429 holds every report of that student until the
 * next launch.
 */
@Singleton
class EvaluationReports internal constructor(
    private val backend: EvaluationBackend,
    private val prefs: SharedPreferences,
    private val scope: CoroutineScope,
    private val appVersion: String,
    private val work: CoroutineDispatcher = Dispatchers.Default,
) {
    @Inject constructor(
        backend: EvaluationBackend,
        @ApplicationContext context: Context,
        @ApplicationScope scope: CoroutineScope,
    ) : this(backend, context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE), scope, BuildConfig.VERSION_NAME)

    /** The student ids the backend answered with a 429, whose reports wait for the next launch. */
    private val refused = ConcurrentHashMap.newKeySet<String>()

    /** One lock per page, so a second send of a page waits for the first and then finds it sent. */
    private val pages = ConcurrentHashMap<String, Mutex>()

    private val lock = Any()

    /**
     * Sends [page] as [kind], on the app's scope, under [signIn]; nothing when the page names no
     * student, when it is too long, or when it went before. The page is read, redacted and digested
     * in the job, on [work], never on the caller's thread. Returns the job, or null for none.
     */
    fun send(
        kind: EvaluationReport.Kind,
        term: EvaluationTerm,
        problems: List<String>,
        page: String,
        studentId: String,
        rulesEtag: String?,
        signIn: SignIn,
    ): Job? {
        if (!signIn.isCurrent || studentId in refused) return null
        return scope.launch(work) {
            val name = EvaluationRedaction.studentName(page) ?: return@launch
            val redacted = EvaluationRedaction.redacted(page, studentId, name)
            if (redacted.codePointCount(0, redacted.length) > MAX_PAGE_LENGTH) return@launch
            val digest = sha256(redacted)
            if (digest in reported()) return@launch
            val report = EvaluationReport(
                kind = kind,
                term = term,
                problems = EvaluationRedaction.lines(problems.map { EvaluationRedaction.redacted(it, studentId, name, source = page) }),
                page = redacted,
                rulesEtag = rulesEtag,
                platform = PLATFORM,
                appVersion = appVersion,
            )
            deliver(report, digest, studentId, signIn)
        }
    }

    private suspend fun deliver(report: EvaluationReport, digest: String, studentId: String, signIn: SignIn) {
        pages.getOrPut(digest) { Mutex() }.withLock {
            if (digest in reported() || studentId in refused || !signIn.isCurrent) return
            try {
                backend.report(report, signIn)
                remember(digest)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                when (e.backendError()?.status) {
                    HTTP_TOO_MANY -> refused += studentId
                    HTTP_TOO_LARGE, HTTP_UNPROCESSABLE -> remember(digest)
                    else -> Log.i(TAG, "course evaluation report failed: ${e.javaClass.simpleName}")
                }
            }
        }
    }

    /** The digests of the pages sent, oldest first. */
    internal fun reported(): List<String> = synchronized(lock) {
        prefs.getString(KEY_REPORTED, null)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()
    }

    private fun remember(digest: String) = synchronized(lock) {
        prefs.edit().putString(KEY_REPORTED, remembering(digest, reported()).joinToString("\n")).apply()
    }

    companion object {
        /** The backend's limit for a page. */
        const val MAX_PAGE_LENGTH = 200_000

        /** How many sent pages are remembered, the latest. */
        const val PAGES_REMEMBERED = 200

        private const val PLATFORM = "android"
        private const val TAG = "EvaluationReports"
        private const val PREFS_NAME = "course_evaluation_reports"
        private const val KEY_REPORTED = "reported_pages"
        private const val HTTP_TOO_MANY = 429
        private const val HTTP_TOO_LARGE = 413
        private const val HTTP_UNPROCESSABLE = 422

        fun remembering(digest: String, pages: List<String>): List<String> = (pages.filter { it != digest } + digest).takeLast(PAGES_REMEMBERED)

        fun sha256(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
