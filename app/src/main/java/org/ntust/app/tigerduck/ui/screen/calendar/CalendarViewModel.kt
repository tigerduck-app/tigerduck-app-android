package org.ntust.app.tigerduck.ui.screen.calendar

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.CourseRosterMerge
import org.ntust.app.tigerduck.data.RefreshPolicy
import org.ntust.app.tigerduck.data.RefreshTriggers
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.model.CalendarEvent
import org.ntust.app.tigerduck.data.model.EventSource
import org.ntust.app.tigerduck.network.CalendarService
import org.ntust.app.tigerduck.network.MoodleService
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.UiLanguageMonitor
import org.ntust.app.tigerduck.liveactivity.LiveActivityManager
import org.ntust.app.tigerduck.network.NetworkChecker
import org.ntust.app.tigerduck.network.OfflineRetry
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.util.SingleFlight
import org.ntust.app.tigerduck.widget.WidgetUpdater
import java.time.LocalDate
import java.util.Calendar
import java.util.Date
import javax.inject.Inject
import kotlin.time.Duration.Companion.minutes

/**
 * When the calendar fetches on its own — see [RefreshPolicy]. The same as
 * Home's, because the calendar shows the same Moodle assignments.
 */
internal val CalendarRefreshPolicy = RefreshPolicy(
    onLaunch = true,
    onForeground = true,
    onRevisit = true,
    background = 15.minutes,
    minInterval = 1.minutes,
)

@HiltViewModel
class CalendarViewModel @Inject constructor(
    networkChecker: NetworkChecker,
    private val calendarService: CalendarService,
    private val moodleService: MoodleService,
    private val authService: AuthService,
    private val dataCache: DataCache,
    private val prefs: AppPreferences,
    private val uiLanguage: UiLanguageMonitor,
    @param:dagger.hilt.android.qualifiers.ApplicationContext
    private val context: android.content.Context,
    private val academicCalendar: org.ntust.app.tigerduck.academic.AcademicCalendarStore,
    private val pendingHolidayOverrides: org.ntust.app.tigerduck.data.PendingHolidayOverrides,
    private val widgetUpdater: WidgetUpdater,
    private val liveActivityManager: LiveActivityManager,
    private val notificationScheduler: org.ntust.app.tigerduck.notification.AssignmentNotificationScheduler,
    private val sessions: AccountSessions,
) : ViewModel() {

    private val _events = MutableStateFlow<List<CalendarEvent>>(emptyList())
    val events: StateFlow<List<CalendarEvent>> = _events

    private val _selectedDate = MutableStateFlow(Date(AppClock.nowMillis()))
    val selectedDate: StateFlow<Date> = _selectedDate

    private val _displayedMonth = MutableStateFlow(Date(AppClock.nowMillis()))
    val displayedMonth: StateFlow<Date> = _displayedMonth

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    val isLoggedIn: StateFlow<Boolean> = authService.authState

    /** For the sync dot's "Last synced" row; see [AppPreferences.schoolDataSyncedAtMs]. */
    val schoolDataSyncedAtMs: StateFlow<Long> = prefs.schoolDataSyncedAtMs

    private var hasLoaded = false
    private var loadJob: Job? = null

    // Every fetch goes through this, so launch, a sign-in and a pull that
    // land together fetch once. Above `init`, whose collectors run during
    // construction.
    private val fetchFlight = SingleFlight(viewModelScope)

    private val refreshTriggers = RefreshTriggers(CalendarRefreshPolicy, SystemClock::elapsedRealtime)
    private val offlineRetry = OfflineRetry(networkChecker, viewModelScope) { if (authService.authState.value) fetchOnReturn() }

    /**
     * Semester boundaries and school holidays, from the published academic calendar.
     *
     * Rebuilt on every read rather than cached because the holiday name is
     * locale-dependent and the app language can change under us. Cheap —
     * a few dozen rows off an in-memory list.
     *
     * Kept separate from the fetched sources so it survives the sign-out
     * path that empties the rest: the school calendar is public information
     * the user can still use while logged out.
     */
    private fun academicEvents(): List<CalendarEvent> {
        // Both the holiday name and the boundary titles are resolved against the language the user
        // picked, not against `Locale.getDefault()` and the injected `@ApplicationContext`. Below
        // API 33 AppCompat applies the in-app language to Activity configurations only, so those
        // two keep reporting the *device* language: on a Taiwanese phone running the app in English
        // or Japanese every holiday came back as its Chinese name and every term boundary as
        // "115-1 開始", on a screen that was otherwise correctly translated. The tag comes from the
        // same context as the titles, so the two cannot disagree.
        val localized = AppLanguageManager.localizedContext(context, prefs.appLanguage)
        return org.ntust.app.tigerduck.academic.AcademicCalendarEvents.eventsFor(
            calendar = academicCalendar.current(),
            languageTag = localized.resources.configuration.locales[0].toLanguageTag(),
            startTitle = { localized.getString(R.string.calendar_semester_start, it) },
            endTitle = { localized.getString(R.string.calendar_semester_end, it) },
            formatCode = ::calendarTermLabel,
            zone = org.ntust.app.tigerduck.AppConstants.TAIPEI_ZONE,
        )
    }

    /**
     * The holiday a row belongs to, or null when it is a term boundary or an
     * ordinary event. Drives whether the "still remind me" toggle appears.
     */
    fun holidayIdFor(event: CalendarEvent): Int? =
        org.ntust.app.tigerduck.academic.AcademicCalendarEvents.holidayIdFor(event)

    private val _holidayOverrides =
        MutableStateFlow(academicCalendar.optedInHolidayIds)

    /** Holidays the user has opted back into, as a flow so a row redraws as its toggle flips. */
    val holidayOverrides: StateFlow<Set<Int>> = _holidayOverrides

    /**
     * Flip the exception for one holiday.
     *
     * The local write is what makes the guard behave; the upload only makes
     * the user's other devices agree, so a failure there is not rolled back.
     * It waits in [org.ntust.app.tigerduck.data.PendingHolidayOverrides] until
     * the backend has it, marked as this launch runs up to its first
     * suspension (Main.immediate), so a sync meanwhile keeps it.
     */
    fun setNotifyOnHoliday(holidayId: Int, notify: Boolean) {
        if (!academicCalendar.setNotifyOnHoliday(holidayId, notify)) return
        _holidayOverrides.value = academicCalendar.optedInHolidayIds
        // The widgets and the Live Update go quiet on a holiday the user has
        // not opted back into. Without these they keep the old answer until their next class
        // boundary or 30-minute refresh.
        widgetUpdater.requestUpdate()
        liveActivityManager.refresh()
        viewModelScope.launch { pendingHolidayOverrides.send(holidayId, signInNow()) }
    }

    @OptIn(StartsAccountWork::class)
    private fun signInNow() = sessions.school.current

    /** Replaces the academic rows in [base] with freshly-built ones. */
    private fun withAcademicEvents(base: List<CalendarEvent>): List<CalendarEvent> =
        base.filterNot { it.sourceRaw in ACADEMIC_SOURCES } + academicEvents()

    /**
     * [base] with its Moodle rows rebuilt from the assignment cache, which
     * Home, the class table and the worker write as well. This screen used
     * to see their fetches only through a fetch of its own.
     */
    private suspend fun withCachedAssignments(base: List<CalendarEvent>): List<CalendarEvent> =
        withMoodleRows(base, dataCache.loadAssignments())

    init {
        viewModelScope.launch {
            // The published calendar arrives asynchronously: `MainActivityHost`
            // starts the fetch on resume, which routinely lands after this
            // screen has already built its rows from the on-disk copy. A
            // snapshot read would leave a newly published semester or
            // holiday invisible until the next cold launch.
            academicCalendar.calendar.collect {
                _events.value = withAcademicEvents(_events.value)
            }
        }
        viewModelScope.launch {
            // A sync took another device's holiday choices: the switches show
            // the set as it now stands, not the one this screen was built with.
            academicCalendar.changes.collect { _holidayOverrides.value = academicCalendar.optedInHolidayIds }
        }
        viewModelScope.launch {
            // Switching language recreates the Activity, but this ViewModel is
            // retained across that, so the already-built rows would keep the
            // titles of the language they were built in. They are cheap to
            // rebuild and nothing else refreshes them. UiLanguageMonitor, not
            // the setting: on API 33+ the setting changes before the new
            // language reaches the context the titles are read from.
            uiLanguage.changes.collect {
                _events.value = withAcademicEvents(_events.value)
            }
        }
        viewModelScope.launch {
            // A fetch Home or the worker finished: launch and a return to the
            // app fetch here only when the data is stale, so this is how
            // most new assignments reach the calendar.
            dataCache.backgroundSyncVersion.drop(1).collect {
                if (!authService.authState.value) return@collect
                val signIn = signInNow()
                val assignments = dataCache.loadAssignments()
                // Signed out while the file was read: the rows are the departing account's.
                // The other rows as they are after the read, not before: a fetch of this
                // screen's own can land while the file is read.
                signIn.ifCurrent { _events.value = withMoodleRows(_events.value, assignments) }
            }
        }
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            // Clear / refresh in sync with auth changes — a sign-in while the app is open, not
            // the state this collector starts from. load() fetches for a user signed in at
            // launch; fetching on that as well fetched twice on every cold start.
            var wasAuthed: Boolean? = null
            sessions.school.changes.collect { isAuthed ->
                val signedIn = isAuthed && wasAuthed == false
                wasAuthed = isAuthed
                if (!isAuthed) {
                    // A fetch still running belongs to the account that
                    // left, and so does a load still reading its cache.
                    fetchFlight.cancel()
                    loadJob?.cancel()
                    // Holidays are public school information, so they stay
                    // on the calendar after a sign-out; only the account's
                    // own events go.
                    _events.value = academicEvents()
                    // The sign-out cleared the departing account's holiday
                    // choices before it said so, which the store does not emit.
                    _holidayOverrides.value = academicCalendar.optedInHolidayIds
                    hasLoaded = false
                } else if (signedIn) {
                    // As a launch, so the page counts as loaded and a return
                    // to the app fetches again. Launched, so a sign-out
                    // mid-fetch is not held up by it.
                    loadNow(fetch = true)
                }
            }
        }
    }

    /** [events] by Taipei date, grouped once per change; see [groupByTaipeiDay]. */
    val eventsByDay: StateFlow<Map<LocalDate, List<CalendarEvent>>> =
        _events.map(::groupByTaipeiDay)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val selectedDateEvents: StateFlow<List<CalendarEvent>> =
        combine(eventsByDay, _selectedDate) { days, selectedDate ->
            days[selectedDate.taipeiDate()].orEmpty().sortedBy { it.date }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * The Moodle deadlines whose rows open their assignment's page, read again as the
     * assignments, the courses, their hides, the term or the account change; see
     * [openableAssignmentIds]. A hide can land alone, as Use Server writes the server's.
     * Conflated: a change landing during a read needs one more read, not one each.
     */
    val openableAssignmentIds: StateFlow<Set<String>> = merge(
        dataCache.assignmentsVersion, dataCache.coursesVersion, dataCache.courseHidesVersion,
        dataCache.currentTerms(academicCalendar.calendar), sessions.school.changes,
    ).conflate().map { openableAssignmentIds(dataCache) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    fun eventsOnDate(date: Date): List<CalendarEvent> =
        _events.value.filter { it.date.isSameDay(date) }

    fun selectDate(date: Date) {
        _selectedDate.value = date
        _displayedMonth.value = date
    }

    fun previousMonth() {
        val cal = Calendar.getInstance(org.ntust.app.tigerduck.AppConstants.TAIPEI_TZ).apply {
            time = _displayedMonth.value
            add(Calendar.MONTH, -1)
        }
        _displayedMonth.value = cal.time
    }

    fun nextMonth() {
        val cal = Calendar.getInstance(org.ntust.app.tigerduck.AppConstants.TAIPEI_TZ).apply {
            time = _displayedMonth.value
            add(Calendar.MONTH, 1)
        }
        _displayedMonth.value = cal.time
    }

    fun setDisplayedMonth(date: Date) {
        _displayedMonth.value = date
    }

    fun goToToday() {
        val today = Date(AppClock.nowMillis())
        _selectedDate.value = today
        _displayedMonth.value = today
    }

    fun load() {
        if (hasLoaded) return
        loadNow(fetch = refreshTriggers.onLaunch())
    }

    /**
     * The cache onto the screen, then the school servers if [fetch]: at
     * launch as CalendarRefreshPolicy says, and always on a sign-in, which
     * is this page's launch for the account signing in.
     */
    private fun loadNow(fetch: Boolean) {
        hasLoaded = true
        loadJob = viewModelScope.launch {
            _events.value =
                withAcademicEvents(withCachedAssignments(dataCache.loadCalendarEvents()))
            // The school ICS is public, but the user expects a logged-out
            // calendar to stay completely idle (no spinner, no network).
            if (authService.authState.value && fetch) {
                offlineRetry.watch { fetchFlight.join(::fetchData) }
            }
        }
    }

    /** The app came back to the foreground. */
    fun onAppForeground() {
        if (!hasLoaded || !authService.authState.value) return
        if (refreshTriggers.onForeground()) fetchOnReturn()
    }

    /** The calendar was shown: on launch, or on coming back to it from another page. */
    fun onPageShown() {
        if (!authService.authState.value) return
        if (refreshTriggers.onShown()) fetchOnReturn()
    }

    /** The page left the screen for another page; see PageLeftEffect. */
    fun onPageLeft() = refreshTriggers.onLeft()

    // Quietly, and not at all offline: nobody asked, so no snackbar.
    private fun fetchOnReturn() {
        viewModelScope.launch { if (offlineRetry.online() && authService.authState.value) refetch() }
    }

    /** The fetch, and for a pull, one made offline too, what was just submitted, confirmed ones included. */
    private suspend fun refetch(): Unit = offlineRetry.fetch(moodleService::recheckingSubmissions) { fetchFlight.join(::fetchData) }

    private val _noNetworkEvent = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val noNetworkEvent: SharedFlow<Unit> = _noNetworkEvent.asSharedFlow()

    private val _syncCompleteEvent = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val syncCompleteEvent: SharedFlow<Unit> = _syncCompleteEvent.asSharedFlow()

    fun refresh() {
        // Unconditional, and ahead of the auth guard: the academic calendar
        // is the one source on this screen that needs no account, so a pull
        // must still refresh it for a signed-out user.
        viewModelScope.launch { academicCalendar.refresh() }
        if (!authService.authState.value) return
        // What Moodle has now, not an answer kept for sharing.
        moodleService.expireSharedResults()
        offlineRetry.pull()
        viewModelScope.launch {
            _isLoading.value = true
            if (org.ntust.app.tigerduck.ui.component.NetworkWait(isOnline = offlineRetry::online).online() != true) { // After 1/3/5 s (#882).
                _noNetworkEvent.tryEmit(Unit)
                _isLoading.value = false
                return@launch
            }
            if (!authService.authState.value) { _isLoading.value = false; return@launch } // Signed out while it waited (#882).
            refetch()
        }
    }

    private suspend fun fetchData() {
        val signIn = signInNow()
        // Whatever asked for it, a pull included — see RefreshPolicy.minInterval.
        refreshTriggers.fetchStarted()
        _isLoading.value = true
        try {
            val (schoolEvents, assignments) = coroutineScope {
                val schoolEventsJob = async { calendarService.schoolEvents(signIn) }
                val assignmentsJob = async { refreshAssignments() }
                schoolEventsJob.await() to assignmentsJob.await()
            }

            val hadMoodleRows = _events.value.any { it.sourceRaw == EventSource.MOODLE.raw }
            val current = withMoodleRows(_events.value, assignments).toMutableList()

            if (schoolEvents.isNotEmpty()) {
                current.removeAll { it.sourceRaw == EventSource.SCHOOL.raw }
                current.addAll(schoolEvents)
            }
            if (schoolEvents.isNotEmpty() || assignments.isNotEmpty() || hadMoodleRows) {
                _events.value = withAcademicEvents(current)
                dataCache.saveCalendarEvents(current, signIn)
                _syncCompleteEvent.tryEmit(Unit)
            }
        } catch (e: Exception) {
            // Keep existing events
        } finally {
            _isLoading.value = false
        }
    }

    /** The assignment cache as a refresh from Moodle leaves it, failed or not. */
    private suspend fun refreshAssignments(): List<Assignment> {
        val studentId = authService.storedStudentId
        val password = authService.storedPassword

        if (studentId.isNullOrBlank() || password.isNullOrBlank()) {
            return dataCache.loadAssignments()
        }

        return try {
            // Re-establish NTUST session before Moodle call, so calendar refresh works standalone.
            if (!authService.ensureAuthenticated()) {
                return dataCache.loadAssignments()
            }
            val enrolled = moodleService.fetchEnrolledCourses(thenAssignments = true)
            val cached = dataCache.loadAssignments()
            // The same rules Home and the class table store by: a fetch with
            // no course to ask about keeps the cache, and a confirmed
            // submission stays submitted. This cache is every screen's, so a
            // status call that failed here used to mark the assignment
            // outstanding everywhere.
            val answer = moodleService.fetchAssignments(enrolled) ?: return cached
            val merged = CourseRosterMerge.assignmentsToStore(
                remote = answer.assignments,
                cached = cached,
            ) ?: return cached
            // The list as written, which the write reconciles against newer
            // answers; nothing to publish when the write was refused.
            val assignments = moodleService.storeAssignments(merged, answer) ?: return cached
            // The reminders and the Live Update follow the cache, as Home
            // and the worker make them do.
            notificationScheduler.rescheduleFromCache(dataCache, prefs)
            liveActivityManager.refresh()
            assignments
        } catch (_: Exception) {
            // Keep calendar useful when Moodle auth/network is temporarily unavailable.
            dataCache.loadAssignments()
        }
    }

    /**
     * Both sources the academic feed produces. Rows carrying either are
     * rebuilt from the feed on every merge, so a boundary left over from a
     * build that still filed them under `holiday` is dropped rather than
     * kept forever from the on-disk cache.
     */
    private companion object {
        val ACADEMIC_SOURCES =
            setOf(EventSource.HOLIDAY.raw, EventSource.SEMESTER.raw)
    }

    private fun Date.isSameDay(other: Date): Boolean {
        val cal1 = Calendar.getInstance(org.ntust.app.tigerduck.AppConstants.TAIPEI_TZ)
            .apply { time = this@isSameDay }
        val cal2 = Calendar.getInstance(org.ntust.app.tigerduck.AppConstants.TAIPEI_TZ)
            .apply { time = other }
        return cal1.get(Calendar.YEAR) == cal2.get(Calendar.YEAR) &&
                cal1.get(Calendar.DAY_OF_YEAR) == cal2.get(Calendar.DAY_OF_YEAR)
    }
}

internal fun calendarTermLabel(code: String) = if (code.length == 4) org.ntust.app.tigerduck.shared.time.AcademicTerm.labelOf(code) else code
