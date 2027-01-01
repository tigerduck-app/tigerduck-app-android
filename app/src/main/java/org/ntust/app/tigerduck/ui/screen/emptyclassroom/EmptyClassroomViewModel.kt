package org.ntust.app.tigerduck.ui.screen.emptyclassroom

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.emptyclassroom.BuildingDirectory
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.timeline.CourseMeetings
import org.ntust.app.tigerduck.emptyclassroom.CampusUsage
import org.ntust.app.tigerduck.emptyclassroom.ClassStop
import org.ntust.app.tigerduck.emptyclassroom.ClassroomUsageError
import org.ntust.app.tigerduck.emptyclassroom.ClassroomUsageService
import org.ntust.app.tigerduck.emptyclassroom.EmptyClassroomSchedule
import org.ntust.app.tigerduck.emptyclassroom.KeptUsage
import org.ntust.app.tigerduck.emptyclassroom.RoomUsage
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.component.ServerStatus
import org.ntust.app.tigerduck.ui.component.retryingForPage
import java.time.LocalDate
import javax.inject.Inject

/**
 * The finder's state: the chosen day and period, that day's rooms, the user's classes that day,
 * and the building the user picked. Everything else on the screen derives from these.
 */
@HiltViewModel
class EmptyClassroomViewModel internal constructor(
    private val service: ClassroomUsageService,
    private val env: FinderEnvironment,
    /** How many weekdays are read ahead once the day on screen is. */
    private val daysAhead: Int = DAYS_AHEAD,
) : ViewModel() {
    @Inject
    constructor(service: ClassroomUsageService, env: AppFinderEnvironment) : this(service, env as FinderEnvironment)

    private val _state = MutableStateFlow(
        env.now().let {
            FinderState(
                now = it, selectedDay = it.toLocalDate(), pickedBuilding = env.pickedBuilding,
                buildingOrder = env.buildingOrder, opensWebPage = env.opensWebPage(),
            )
        },
    )
    val state: StateFlow<FinderState> = _state.asStateFlow()

    val signedIn: StateFlow<Boolean> get() = env.signedIn

    private var courses: List<Course> = emptyList()
    private var hasOpened = false

    /** Between [appear] and [disappear]: only then does the finder read anything. */
    private var isStarted = false
    private var loadJob: Job? = null
    private var tickerJob: Job? = null
    private var coursesJob: Job? = null

    /** The day the load in flight reads, and which load it is. */
    private var running: Pair<LocalDate, Int>? = null
    private var loads = 0

    /** What reads the days after the one on screen, and the one it is at. */
    private var aheadJob: Job? = null
    private var aheadDay: LocalDate? = null

    init {
        // A sign-out, or a sign-in on another account, while the screen exists: what it holds
        // belonged to the account before.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            env.accountChanges.drop(1).collect { accountChanged() }
        }
        // A sync that rewrote the timetable while the screen is open; off screen, the next
        // appear() reads the courses anyway.
        viewModelScope.launch { env.coursesChanged.drop(1).collect { if (isStarted) reloadCourses() } }
        viewModelScope.launch { env.classDaysChanged.collect { refreshClasses() } }
        viewModelScope.launch { env.courseChangesChanged.collect { refreshClasses() } }
    }

    /**
     * Opens on the current period, or the next weekday's first, the first time, after the
     * day shown has passed and once the period chosen today has ended; then loads the day. A
     * pinned tab keeps this model, so a morning's period would otherwise stay into the afternoon.
     * As iOS (tigerduck-app/tigerduck-app#533).
     */
    fun appear() {
        isStarted = true
        tick()
        val state = _state.value
        if (!hasOpened || state.selectedDay < state.today || state.selectedPeriod < state.endedPeriods) {
            val (day, period) = EmptyClassroomSchedule.opening(state.now, EmptyClassroomSchedule.DAY_COUNT - 1)
            edit { it.copy(selectedDay = day, selectedPeriod = period) }
            hasOpened = true
        }
        startTicker()
        reloadCourses()
        load(force = false)
    }

    /**
     * The screen went away. A read it started goes on, as a day takes long to read, and its
     * spinners with it: a return to the day joins the read instead of sending its requests again.
     * As iOS (tigerduck-app/tigerduck-app#628).
     */
    fun disappear() {
        isStarted = false
        tickerJob?.cancel()
        tickerJob = null
    }

    /**
     * The signed-in account changed: what the screen holds belonged to the one before, a read
     * still running off screen included. Off screen that is only forgotten; the next [appear]
     * reads for the new account.
     */
    fun accountChanged() {
        stopLoading()
        coursesJob?.cancel()
        coursesJob = null
        courses = emptyList()
        edit {
            it.copy(
                content = FinderContent.Loading,
                syncedAtMs = null,
                classes = emptyList(),
                pickedBuilding = env.pickedBuilding,
                isRefreshing = false,
                isReading = false,
                siteStatus = ServerStatus.UNKNOWN,
                opensWebPage = env.opensWebPage(),
            )
        }
        if (!isStarted) return
        reloadCourses()
        load(force = false)
    }

    /**
     * The user's classes come from the class table, which a sync can change while the screen is
     * open. The cache read suspends, so a read the account has changed under shows nothing.
     */
    fun reloadCourses() {
        coursesJob?.cancel()
        val signIn = env.signIn()
        val account = env.account()
        coursesJob = viewModelScope.launch {
            val read = runCatching { env.courses() }.getOrElse { if (it is CancellationException) throw it else emptyList() }
            if (!signIn.isCurrent || env.account() != account) return@launch
            courses = read
            refreshClasses()
        }
    }

    fun select(day: LocalDate) {
        if (day == _state.value.selectedDay) return
        edit { it.copy(selectedDay = day) }
        refreshClasses()
        load(force = false)
    }

    fun select(period: Int) {
        if (period !in EmptyClassroomSchedule.periodIds.indices) return
        edit { it.copy(selectedPeriod = period) }
    }

    fun pick(building: String) {
        env.pickedBuilding = building
        edit { it.copy(pickedBuilding = building) }
    }

    /** Keeps the buildings on screen in the order [moved] gives them. */
    fun reorder(moved: List<String>) {
        val shown = _state.value.directory?.buildings?.map { it.code } ?: return
        env.buildingOrder = BuildingDirectory.reordered(env.buildingOrder, shown, moved)
        edit { it.copy(buildingOrder = env.buildingOrder) }
    }

    fun open(room: RoomUsage) {
        edit { it.copy(openRoomName = room.room) }
    }

    fun closeRoom() {
        edit { it.copy(openRoomName = null) }
    }

    /** A pull: reads the day again even when it was read moments ago, and the user's classes. */
    fun refresh() {
        edit { it.copy(isRefreshing = true) }
        reloadCourses()
        load(force = true)
    }

    fun retry() {
        edit { it.copy(content = FinderContent.Loading, syncedAtMs = null) }
        load(force = true)
    }

    private fun refreshClasses() {
        val state = _state.value
        val slots = CourseMeetings.meetingSlots(courses, state.selectedDay, env.courseChanges(), env::isClassDay)
        val classes = ClassStop.stops(slots)
        val remaining = java.time.temporal.ChronoUnit.DAYS.between(state.selectedDay, state.days.last()).toInt()
        edit {
            it.copy(
                classes = classes,
                nextWeekday = EmptyClassroomSchedule.nextWeekday(state.selectedDay, remaining),
            )
        }
    }

    /** [keepingAheadOf]: a day that, being read ahead already, goes on, as the load that takes over waits for it. */
    private fun stopLoading(keepingAheadOf: LocalDate? = null) {
        loadJob?.cancel()
        loadJob = null
        running = null
        if (keepingAheadOf == null || aheadDay != keepingAheadOf) {
            aheadJob?.cancel()
            aheadDay = null
        }
    }

    private fun load(force: Boolean) {
        val day = _state.value.selectedDay
        // A repeated appear() while this day loads keeps that load, and so does a return after
        // disappear(). Another day, a pull and an account change still end it, so a new read
        // does not queue behind it.
        if (!force && running?.first == day) return
        stopLoading(keepingAheadOf = day.takeUnless { force })
        refreshClasses()
        if (EmptyClassroomSchedule.isWeekend(day)) return show(FinderContent.NoData)
        val credentials = env.credentials() ?: return show(FinderContent.Loading)
        val isToday = day == _state.value.today
        val id = ++loads
        running = day to id
        val signIn = env.signIn()
        loadJob = viewModelScope.launch {
            if (!service.hasLoadedKept) {
                edit { it.copy(content = FinderContent.Loading, syncedAtMs = null, isReading = true) }
                service.loadKept(signIn)
            }
            val kept = service.keptUsage(day)
            edit { it.copy(content = kept?.let(::contentOf) ?: FinderContent.Loading, syncedAtMs = kept?.fetchedAtMs, isReading = true) }
            var read: CampusUsage? = null
            val onPart = { part: CampusUsage ->
                read = part
                if (kept == null && _state.value.selectedDay == day) edit { it.copy(content = FinderContent.Rooms(part, null)) }
            }
            val outcome = try {
                Result.success(
                    retryingForPage(env::isReachable, { isStarted }) { service.usage(day, isToday, force, credentials, signIn, onPart) },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (running?.second == id) running = null
            if (!isActive || _state.value.selectedDay != day || !env.isCurrent(credentials)) return@launch
            outcome.onSuccess { fresh ->
                edit {
                    it.copy(
                        content = contentOf(fresh),
                        syncedAtMs = fresh.fetchedAtMs,
                        isRefreshing = false,
                        isReading = false,
                        siteStatus = ServerStatus.OK,
                    )
                }
                readAhead(credentials, signIn)
            }.onFailure { error -> if (error !is ClassroomUsageError.SignedOut) failed(kept, read, offline = env.isOffline(error)) }
        }
    }

    /** What shows already, [kept] or the pages [read], stays; with a kept day too old to stand in, those pages take its place. */
    private fun failed(kept: KeptUsage?, read: CampusUsage?, offline: Boolean) = edit {
        val stays = it.content != FinderContent.Loading && (kept == null || service.standsIn(kept.fetchedAtMs))
        it.copy(
            content = if (stays) it.content else read?.let { part -> FinderContent.Rooms(part, null) } ?: FinderContent.Failed(offline),
            syncedAtMs = it.syncedAtMs.takeIf { stays },
            isRefreshing = false,
            isReading = false,
            isOffline = offline,
            siteStatus = ServerStatus.FAILED,
        )
    }

    /** Reads the next weekdays too, one after the other, for as long as the page is open and the phone is not saving data. */
    private fun readAhead(credentials: ClassroomUsageService.Credentials, signIn: SignIn) {
        aheadJob?.cancel()
        aheadDay = null
        val days = _state.value.days.drop(1).filterNot(EmptyClassroomSchedule::isWeekend).take(daysAhead)
        aheadJob = viewModelScope.launch {
            for (day in days) {
                if (!isStarted || env.savesData()) return@launch
                aheadDay = day
                try {
                    service.usage(day, isToday = false, force = false, credentials, signIn)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    return@launch
                }
            }
        }
    }

    private fun show(content: FinderContent) {
        edit { it.copy(content = content, syncedAtMs = null, isRefreshing = false, isReading = false) }
    }

    private fun contentOf(kept: KeptUsage): FinderContent =
        if (kept.usage.rooms.isEmpty()) FinderContent.NoData else FinderContent.Rooms(kept.usage, kept.fetchedAtMs)

    /** The app clock, read again as each minute passes; a day that has passed reopens the finder. */
    private fun startTicker() {
        if (tickerJob?.isActive == true) return
        tickerJob = viewModelScope.launch {
            while (isActive) {
                val now = env.now()
                delay(((60 - now.second) * 1000L - now.nano / 1_000_000).coerceAtLeast(1_000L))
                val before = _state.value.today
                tick()
                if (_state.value.today != before && _state.value.selectedDay < _state.value.today) {
                    hasOpened = false
                    appear()
                }
            }
        }
    }

    private fun tick() {
        edit { it.copy(now = env.now()) }
    }

    /**
     * Every change of the state goes through here, so an open room's sheet closes on another day
     * and once the rooms on screen lack the room, a loading screen included; the room's return
     * in a later read does not open it again.
     */
    private inline fun edit(transform: (FinderState) -> FinderState) {
        _state.update { old ->
            val new = transform(old)
            val closes = new.openRoomName != null && (new.selectedDay != old.selectedDay || new.openRoom == null)
            if (closes) new.copy(openRoomName = null) else new
        }
    }

    override fun onCleared() {
        stopLoading()
    }

    private companion object {
        const val DAYS_AHEAD = 3
    }
}
