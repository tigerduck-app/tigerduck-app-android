package org.ntust.app.tigerduck.ui.screen.score

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.demo.looksUpCourses
import org.ntust.app.tigerduck.demo.opensSchoolWebPages
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.CourseGrade
import org.ntust.app.tigerduck.data.model.GradeStatus
import org.ntust.app.tigerduck.data.model.ManualGrade
import org.ntust.app.tigerduck.data.model.ScoreReport
import org.ntust.app.tigerduck.data.preferences.AccountKey
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.isOffline
import org.ntust.app.tigerduck.network.CourseService
import org.ntust.app.tigerduck.network.NetworkChecker
import org.ntust.app.tigerduck.network.OfflineRetry
import org.ntust.app.tigerduck.network.NtustScoreError
import org.ntust.app.tigerduck.network.NtustScoreService
import org.ntust.app.tigerduck.notification.SyncSource
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.time.AcademicTerm
import org.ntust.app.tigerduck.ui.component.NetworkWait
import org.ntust.app.tigerduck.ui.component.ServerFailureSimulator
import org.ntust.app.tigerduck.ui.component.ServerKind
import org.ntust.app.tigerduck.ui.component.ServerStatus
import org.ntust.app.tigerduck.ui.component.ServerStatusTracker
import org.ntust.app.tigerduck.ui.component.retryingTransient
import javax.inject.Inject

@HiltViewModel
class ScoreViewModel internal constructor(
    authState: StateFlow<Boolean>,
    /** Whether the account is signed in as it is now, then every change: [AccountSession.changes]. */
    accountChanges: Flow<Boolean>,
    private val storedStudentId: () -> String?,
    private val storedPassword: () -> String?,
    /** The student's cached grades, with when they were fetched; see [NtustScoreService.cachedScoreReport]. */
    private val cachedSnapshot: suspend (studentId: String) -> DataCache.ScoreReportSnapshot?,
    private val fetchReport: suspend (studentId: String, password: String, force: Boolean) -> ScoreReport,
    isOnline: suspend () -> Boolean,
    private val session: AccountSession,
    private val strings: (Int) -> String,
    /** The class table's cached courses of a term, portal and hand-added together; see [DataCache.loadCourses]. */
    private val rosterCourses: suspend (term: String) -> List<Course>,
    /** The courses withdrawn from in a term, as this phone kept them; see [WithdrawnCourseRows][org.ntust.app.tigerduck.data.WithdrawnCourseRows]. */
    private val withdrawnCourses: suspend (term: String) -> List<Course> = { emptyList() },
    /** A course as the school's public course query has it, null when it has none or can't be asked. */
    private val listedCourse: suspend (term: String, courseNo: String) -> Course? = { _, _ -> null },
    /** The grades the student picked, on this phone alone; see [SchoolKeys.manualGrades][org.ntust.app.tigerduck.data.preferences.SchoolKeys.manualGrades]. */
    private val manualGrades: AccountKey<Map<String, String>> = AccountKey(read = { emptyMap() }, write = {}, empty = emptyMap()),
    /** Where the score system's answer is reported, for the sync dot; [ServerStatusTracker] in the app. */
    private val recordStatus: (ServerKind, ServerStatus) -> Unit = { server, status -> ServerStatusTracker.set(status, server) },
    /** When a refresh that found no network is worth another try: [NetworkChecker.returns]. */
    networkReturns: Flow<Unit> = emptyFlow(),
    /** The clock [NetworkWait] times its looks with, in ms. */
    waitClock: () -> Long = { System.nanoTime() / 1_000_000 },
) : ViewModel() {

    @OptIn(StartsAccountWork::class)
    @Inject
    constructor(
        @ApplicationContext context: Context,
        authService: AuthService,
        scoreService: NtustScoreService,
        networkChecker: NetworkChecker,
        dataCache: DataCache,
        sessions: AccountSessions,
        prefs: AppPreferences,
        courseService: CourseService,
    ) : this(
        authState = authService.authState,
        accountChanges = sessions.school.changes,
        storedStudentId = { authService.storedStudentId },
        storedPassword = { authService.storedPassword },
        cachedSnapshot = scoreService::cachedScoreReport,
        fetchReport = { id, password, force ->
            if (BuildConfig.DEBUG) ServerFailureSimulator.check(ServerKind.SCORE_SYSTEM)
            scoreService.fetchScoreReport(id, password, sessions.school.current, forceRefresh = force)
        },
        isOnline = networkChecker::isReachable,
        session = sessions.school,
        strings = context::getString,
        rosterCourses = { term -> dataCache.loadCourses(term) },
        withdrawnCourses = { term -> dataCache.withdrawnRows.toUpload(term) },
        listedCourse = { term, courseNo -> courseService.lookupOrFallback(term, courseNo, moodle = null).course },
        manualGrades = prefs.school.manualGrades,
        networkReturns = networkChecker.returns,
    )

    /** This page alone fetches the scores, at launch and on a pull, so it makes its own offline refresh again. */
    private val offlineRetry = OfflineRetry(isOnline, networkReturns, viewModelScope) {
        if (storedStudentId() != null) accountScope.launch { refresh(force = false) }
    }

    /** The no-network check before a refresh, looked at again after the retries' waits (#882). */
    private val networkWait = NetworkWait(isOnline = offlineRetry::online, now = waitClock)

    /** A refresh found no network; the page says so, as the other tabs do. */
    private val _noNetworkEvent = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val noNetworkEvent: SharedFlow<Unit> = _noNetworkEvent.asSharedFlow()

    enum class RankingScope { SEMESTER, CUMULATIVE }

    private val _report = MutableStateFlow(ScoreReport.EMPTY)
    val report: StateFlow<ScoreReport> = _report.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _rankingScope = MutableStateFlow(RankingScope.SEMESTER)
    val rankingScope: StateFlow<RankingScope> = _rankingScope.asStateFlow()

    private val _collapsedTerms = MutableStateFlow<Set<String>>(emptySet())
    val collapsedTerms: StateFlow<Set<String>> = _collapsedTerms.asStateFlow()

    val isLoggedIn: StateFlow<Boolean> = authState

    /**
     * Whether the page's ⋮ offers the transcript on the school's site: not to the demo account.
     * Read again at each sign-in and sign-out, the demo's start and end among them.
     */
    val opensWebPage: StateFlow<Boolean> = accountChanges
        .map { session.opensSchoolWebPages }
        .stateIn(viewModelScope, SharingStarted.Eagerly, session.opensSchoolWebPages)

    private val syncedAt = ScoreSyncedAt(viewModelScope, accountChanges, cachedSnapshot)

    /** For the sync dot's "Last synced" row; see [ScoreSyncedAt]. */
    val syncedAtMs: StateFlow<Long> = syncedAt.value

    private var hasSeededCollapse = false

    /**
     * Whose report [report] is, null while signed out. Score as the first tab is never popped,
     * so this view model outlives a sign-out and the next student's sign-in.
     */
    private var reportStudentId: String? = null

    /** The sign-in [report] is shown under, which a picked grade is kept with. */
    private var reportSignIn: SignIn? = null

    /** The student [load] has loaded for: once per student, not once per view model. */
    private var loadedFor: String? = null

    /** Runs the current student's loads and refreshes; an account change cancels it. */
    private var accountScope = newAccountScope()

    /** Courses grouped by term, newest-first. */
    val groupedCourses: List<Pair<String, List<CourseGrade>>>
        get() = _report.value.courses
            .groupBy { it.term }
            .map { (term, list) -> term to list.sortedBy { it.index ?: 0 } }
            .sortedWith { a, b -> AcademicTerm.newestFirstStable.compare(a.first, b.first) }

    val hasContent: Boolean
        get() = _report.value.courses.isNotEmpty() || _report.value.rankings.isNotEmpty()

    init {
        // A sign-in from this page's own lock, and a sign-out with another student's sign-in
        // after it, both land while the view model lives. A sign-out empties the page whoever is
        // stored by the time this hears of it: the same student again has a new sign-in to load.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            accountChanges.collect { signedIn ->
                if (!signedIn) switchAccount(to = null)
                load()
            }
        }
    }

    fun load() {
        val studentId = storedStudentId()
        switchAccount(to = studentId)
        if (studentId == null || loadedFor == studentId) return
        loadedFor = studentId

        accountScope.launch {
            val cached = cachedSnapshot(studentId)
            syncedAt.show(cached)
            // report is nullable (Gson Unsafe defense) — skip the instant
            // paint on a degraded snapshot and let refresh() repopulate.
            cached?.report?.let {
                show(it)
                applyDefaultCollapseRule()
            }
            refresh(force = false)
        }
    }

    private fun show(schoolReport: ScoreReport) {
        _report.value = schoolReport.applying(manualGrades.get())
    }

    /** Keeps [grade] for [course] until the school grades it, null for none; nothing for a report shown no more. */
    fun pickGrade(course: CourseGrade, grade: ManualGrade?) {
        val signIn = reportSignIn ?: return
        if (_report.value.courses.none { it.id == course.id && it.status == GradeStatus.PENDING }) return
        val key = course.manualGradeKey
        val picks = manualGrades.get()
        if (manualGrades.set(if (grade == null) picks - key else picks + (key to grade.raw), signIn)) show(_report.value)
    }

    /**
     * A pull's refresh. It starts in place rather than dispatched, so [isRefreshing] is on before
     * this returns and stays on until the transcript refresh ends: the pull and the dot follow that
     * state, and never see the refresh end before it has (tigerduck-app#1197, #1198).
     */
    fun triggerRefresh() {
        if (_isRefreshing.value) return
        accountScope.launch(start = CoroutineStart.UNDISPATCHED) { refresh(force = true) }
    }

    /** Empties the page for another student, or for nobody, and drops the previous one's work. */
    @OptIn(StartsAccountWork::class)
    private fun switchAccount(to: String?) {
        if (to == reportStudentId) return
        reportStudentId = to
        reportSignIn = to?.let { session.current }
        loadedFor = null
        offlineRetry.takePull() // The student's who left.
        accountScope.cancel()
        accountScope = newAccountScope()
        _report.value = ScoreReport.EMPTY
        _collapsedTerms.value = emptySet()
        hasSeededCollapse = false
        _errorMessage.value = null
        _isRefreshing.value = false
    }

    /** A child of [viewModelScope] whose failures stay its own, so one refresh's throw cannot cancel the page. */
    private fun newAccountScope(): CoroutineScope =
        CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[Job]))

    fun setRankingScope(scope: RankingScope) {
        _rankingScope.value = scope
    }

    fun toggleCollapse(term: String) {
        val current = _collapsedTerms.value
        _collapsedTerms.value = if (term in current) current - term else current + term
    }

    fun isCollapsed(term: String): Boolean = term in _collapsedTerms.value

    /**
     * The class-table course [course] is, from the cached roster of its own
     * term, else the courses kept of those withdrawn from, else the school's
     * course query, or null when none has it: the score page names a course only
     * by number and term, and NTUST reissues numbers across terms when a
     * student retakes, so another term's roster is never consulted. Read on
     * demand, not with the report: a transcript spans years of terms, and
     * only the tapped course's roster is wanted.
     */
    suspend fun rosterCourse(course: CourseGrade): Course? {
        // The cache is keyed by the class table's semester code, which the
        // score page's term may not spell the same way; see semesterCode.
        val semester = ScoreCourseRoster.semesterCode(course.term) ?: return null
        ScoreCourseRoster.match(rosterCourses(semester), course)?.let { return it }
        ScoreCourseRoster.match(withdrawnCourses(semester), course)?.let { return it }
        val courseNo = course.code.trim()
        if (courseNo.isEmpty() || !session.looksUpCourses) return null
        return listedCourse(semester, courseNo)
    }

    private suspend fun refresh(force: Boolean) {
        if (_isRefreshing.value) return
        val studentId = storedStudentId()
        val password = storedPassword()
        if (studentId == null || password == null) {
            _errorMessage.value = strings(R.string.common_not_signed_in)
            return
        }
        // Another student's page from here on; load() empties it first.
        if (studentId != reportStudentId) return

        // Refreshing from here, the waits for the network and between retries included, so a
        // pull meanwhile starts no second request beside this one (#882).
        _isRefreshing.value = true
        if (force) offlineRetry.pull()
        try {
            if (networkWait.online() != true) {
                _noNetworkEvent.tryEmit(Unit)
                return
            }
            // A pull made offline passes the day-long cache once it is made again, as it would have.
            val pastCache = offlineRetry.takePull()
            // The demo account has no scores and no server to ask for them: the
            // empty state, not the refusal reported as a load failure.
            if (session.isDemo) return

            _errorMessage.value = null
            val fresh = syncedAt.afterRefresh(studentId) {
                retryingTransient(ServerKind.SCORE_SYSTEM) { fetchReport(studentId, password, pastCache) }
            }
            // The student signed out while the school answered; cancelled with
            // the account's work, unless the fetch could not be stopped.
            if (studentId != reportStudentId) return
            show(fresh)
            applyDefaultCollapseRule()
            recordStatus(ServerKind.SCORE_SYSTEM, ServerStatus.OK)
        } catch (e: CancellationException) {
            throw e
        } catch (e: NtustScoreError) {
            if (studentId != reportStudentId) return
            recordStatus(ServerKind.SCORE_SYSTEM, ServerStatus.FAILED)
            _errorMessage.value = when (e) {
                is NtustScoreError.NotAuthenticated -> strings(R.string.common_not_signed_in)
                is NtustScoreError.RedirectedToSSO -> strings(R.string.score_error_sign_in_expired)
                is NtustScoreError.InvalidResponse -> strings(R.string.score_error_invalid_response)
                is NtustScoreError.ParseFailed -> strings(R.string.score_error_parse_failed)
            }
        } catch (e: Exception) {
            if (studentId != reportStudentId) return
            recordStatus(ServerKind.SCORE_SYSTEM, ServerStatus.FAILED)
            _errorMessage.value = strings(if (isOffline(e)) R.string.error_network_unavailable else R.string.score_error_load_failed)
        } finally {
            if (studentId == reportStudentId) _isRefreshing.value = false
        }
    }

    /** Collapse every term except the most recent the first time data lands. */
    private fun applyDefaultCollapseRule() {
        val terms = _report.value.courses.map { it.term }.toSet()
        val latest = terms.maxWithOrNull(AcademicTerm::compareStable) ?: return
        if (!hasSeededCollapse) {
            _collapsedTerms.value = terms.filter { it != latest }.toSet()
            hasSeededCollapse = true
        } else {
            // Drop stale terms that no longer exist.
            _collapsedTerms.value = _collapsedTerms.value.intersect(terms)
        }
    }
}
