package org.ntust.app.tigerduck.network

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.ntust.app.tigerduck.auth.passwordAttempt
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.CourseGrade
import org.ntust.app.tigerduck.data.model.ScoreReport
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.time.AcademicTerm
import org.ntust.app.tigerduck.util.SharedFetch
import javax.inject.Inject
import javax.inject.Singleton

sealed class NtustScoreError : Exception() {
    class NotAuthenticated : NtustScoreError()
    class RedirectedToSSO : NtustScoreError()
    /**
     * The score system answered [code], a failure status, in place of its page; [retryAfterMs] is
     * what its `Retry-After` asks to wait, which a 429 is asked again after no sooner.
     */
    class InvalidResponse(val code: Int? = null, val retryAfterMs: Long? = null) : NtustScoreError()

    /** A page the score system answered that the app cannot read: a 200 standing in for it (#928). */
    class ParseFailed : NtustScoreError()
}

/**
 * Fetches the NTUST StuScoreQueryServ "DisplayAll" HTML, parses it into a
 * [ScoreReport], and caches the result on disk for up to 24h. Mirrors the
 * iOS NTUSTScoreService flow so cached-first gates stay consistent across
 * both clients.
 */
@Singleton
class NtustScoreService internal constructor(
    private val dataCache: DataCache,
    /** Whether [studentId] is still the account signed in, read again before a fetched report is kept. */
    private val isSignedInAs: (studentId: String) -> Boolean,
    /** The school's page parsed, signing in to the score system first when the session is stale. */
    private val download: suspend (studentId: String, password: String?) -> ScoreReport,
    /** Where a download runs, so one that callers share outlives whichever of them asked first. */
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** Where the cache is read and the answer kept: the IO dispatcher, a test's own in tests. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    @Inject
    constructor(
        sessionManager: NtustSessionManager,
        ssoLoginService: SsoLoginService,
        dataCache: DataCache,
        credentials: CredentialManager,
        @ApplicationScope appScope: CoroutineScope,
    ) : this(
        dataCache = dataCache,
        isSignedInAs = { credentials.ntustStudentId == it },
        download = SchoolScorePage(sessionManager, ssoLoginService)::download,
        scope = appScope,
    )

    /**
     * The download out for each student's sign-in, which a request asked for meanwhile joins
     * (#882): the class table's fetch, the warm of its other terms and the score page each ask,
     * and a pull ends every retry's wait at once, so two would otherwise go side by side. Nothing
     * is kept once it lands; the day-long cache below is what keeps answers.
     */
    private val downloads = SharedFetch<Triple<String, SignIn, Boolean>, ScoreReport>(scope, windowMs = 0L, now = System::currentTimeMillis)

    /**
     * Cancels every download still out, for a school sign-out, before its session goes: one that
     * went on would make its next request under whoever signs in next's cookies.
     */
    fun cancelSharedFetches() = downloads.cancelAll()

    /** Goes up with each report kept, for a screen that shows a grade meanwhile. */
    private val keptReports = MutableStateFlow(0)

    /** The report, asked of the school when the kept one is a day old. Without a [password], none is posted: only while the school session kept still opens the page. */
    suspend fun fetchScoreReport(
        studentId: String,
        password: String?,
        signIn: SignIn,
        forceRefresh: Boolean = false
    ): ScoreReport = withContext(io) {
        if (!forceRefresh) {
            val cached = dataCache.loadScoreReport(studentId)
            // Both fields nullable (Gson Unsafe defense) — treat a snapshot
            // with either field missing as a cache miss and re-fetch.
            val cachedReport = cached?.report
            val cachedAt = cached?.cachedAt
            if (cachedReport != null && cachedAt != null &&
                // A time ahead of the clock, which was set back since, is no age at all.
                System.currentTimeMillis() - cachedAt.time in 0 until CACHE_TTL_MS
            ) return@withContext cachedReport
        }

        // Per sign-in: one after a sign-out never takes what the one before it was downloading.
        // One attempt for every caller: once it posted the password, its failure is final (#882).
        val report = downloads.get(Triple(studentId, signIn, password != null)) { passwordAttempt { download(studentId, password) } }

        // A successful fetch that parses to a fully empty report usually
        // means the HTML was actually the SSO page disguised as a 200 —
        // don't poison the cache with that.
        if (report == ScoreReport.EMPTY) throw NtustScoreError.ParseFailed()

        // Kept only while the student is still signed in and [signIn], read
        // before the fetch, has not ended: the school takes seconds, and a
        // sign-out meanwhile wipes the student's files, which this save would
        // put back. As iOS's persistGuard.
        if (isSignedInAs(studentId) && dataCache.saveScoreReport(report, studentId, signIn)) keptReports.update { it + 1 }
        report
    }

    /** Cached snapshot without the network call, for instant first paint. */
    suspend fun cachedScoreReport(studentId: String): DataCache.ScoreReportSnapshot? =
        dataCache.loadScoreReport(studentId)

    /**
     * [courseNo] in [semester] on the cached report of [studentId], read again with each report kept
     * here; null when it holds none. The last of two, as iOS.
     */
    fun courseGrade(studentId: () -> String?, courseNo: String, semester: String): Flow<CourseGrade?> = keptReports.map {
        studentId()?.let { dataCache.loadScoreReport(it) }?.report?.courses
            ?.lastOrNull { it.code.trim() == courseNo.trim() && AcademicTerm.parse(it.term)?.code == semester }
    }

    suspend fun invalidateCache(studentId: String) = dataCache.invalidateScoreReport(studentId)

    companion object {
        /** 24h — grade updates are a weeks-to-months cadence, stale-hit dominates. */
        private const val CACHE_TTL_MS: Long = 24 * 60 * 60 * 1000

        /** The transcript's front page on the school's site, where its sign-in starts; the score page's ⋮ opens it. */
        const val SCORE_ROOT_URL = "https://stuinfosys.ntust.edu.tw/StuScoreQueryServ/"
    }
}

/** The score system's DisplayAll page, over the school session: [NtustScoreService]'s network half. */
private class SchoolScorePage(
    private val sessionManager: NtustSessionManager,
    private val ssoLoginService: SsoLoginService,
) {
    private val client: OkHttpClient get() = sessionManager.client

    suspend fun download(studentId: String, password: String?): ScoreReport {
        if (!sessionManager.cookiesValid) {
            if (!signIn(studentId, password)) throw NtustScoreError.NotAuthenticated()
        }
        return NtustScoreParser.parse(fetchHtml(studentId, password))
    }

    private suspend fun fetchHtml(studentId: String, password: String?): String {
        val (html, finalHost) = get(SCORE_DISPLAY_URL)
        if (!HtmlParser.isSsoHost(finalHost)) return html

        // SSO bounced us — try one silent re-login and retry once.
        if (!signIn(studentId, password)) throw NtustScoreError.NotAuthenticated()

        val (retryHtml, retryHost) = get(SCORE_DISPLAY_URL)
        if (HtmlParser.isSsoHost(retryHost)) throw NtustScoreError.RedirectedToSSO()
        return retryHtml
    }

    private suspend fun signIn(studentId: String, password: String?): Boolean =
        if (password == null) ssoLoginService.resumeService(NtustScoreService.SCORE_ROOT_URL)
        else ssoLoginService.ensureServiceLogin(NtustScoreService.SCORE_ROOT_URL, studentId, password)

    private suspend fun get(url: String): Pair<String, String> {
        // A sign-out cancels the download: no request of it goes out after that (#882).
        currentCoroutineContext().ensureActive()
        val request = Request.Builder().url(url).get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw NtustScoreError.InvalidResponse(response.code, response.retryAfterMs())
            val html = response.body.string()
            return html to response.request.url.host
        }
    }

    private companion object {
        const val SCORE_DISPLAY_URL =
            "https://stuinfosys.ntust.edu.tw/StuScoreQueryServ/StuScoreQuery/DisplayAll"
    }
}
