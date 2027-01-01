package org.ntust.app.tigerduck.ui.screen.emptyclassroom

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.ntust.app.tigerduck.auth.SignedInState
import org.ntust.app.tigerduck.auth.session.Account
import org.ntust.app.tigerduck.auth.session.AccountEvent
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.emptyclassroom.CampusUsage
import org.ntust.app.tigerduck.emptyclassroom.ClassroomPageFixtures as Pages
import org.ntust.app.tigerduck.emptyclassroom.ClassroomUsageError
import org.ntust.app.tigerduck.emptyclassroom.ClassroomUsageService
import org.ntust.app.tigerduck.emptyclassroom.FakeCour01Transport
import org.ntust.app.tigerduck.emptyclassroom.RoomSlotUse
import org.ntust.app.tigerduck.emptyclassroom.RoomUsage
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.ui.component.ServerStatus
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * The finder's screen state against made-up pages: where it opens, the days it never asks the
 * site about, and what a read leaves on screen.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EmptyClassroomViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private class FakeEnvironment(var now: LocalDateTime) : FinderEnvironment {
        var classTable: List<Course> = emptyList()
        var current = true
        var offline = false
        override var pickedBuilding: String? = null
        override val signedIn = MutableStateFlow(true)

        /** The stream a test tells each change on; otherwise the flag, as a test sets it. */
        var told: Flow<Boolean>? = null
        override val accountChanges: Flow<Boolean> get() = told ?: signedIn
        override val coursesChanged = MutableStateFlow(0)
        override val classDaysChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        var quietDay: LocalDate? = null
        override fun isClassDay(day: LocalDate) = day != quietDay
        override var buildingOrder: List<String> = emptyList()
        var saves = false
        override fun savesData() = saves
        var account: String? = "B00000000"
        val series = SignInSeries()

        /** Holds the next course read, which then returns the class table as it was asked for. */
        var courseReadGate: CompletableDeferred<Unit>? = null

        override fun now() = now
        override fun account() = account
        override fun signIn() = series.current
        override suspend fun courses(): List<Course> {
            val asked = classTable
            courseReadGate?.let { courseReadGate = null; it.await() }
            return asked
        }
        override fun credentials() = ClassroomUsageService.Credentials("B00000000", "not-a-password")
        override fun isCurrent(credentials: ClassroomUsageService.Credentials) = current
        override fun isOffline(error: Throwable) = offline || error is IOException
        var reachable = true
        override suspend fun isReachable() = reachable
    }

    private class Harness(
        now: LocalDateTime,
        demo: (LocalDate) -> CampusUsage? = { null },
        told: Flow<Boolean>? = null,
        daysAhead: Int = 0,
    ) {
        val env = FakeEnvironment(now).also { it.told = told }
        val transport = FakeCour01Transport()
        var clockMs = 1_000_000L
        val service = ClassroomUsageService(transport, { _, _ -> true }, {}, demo, { clockMs }, Dispatchers.Unconfined)
        val model = EmptyClassroomViewModel(service, env, daysAhead)

        fun serve(html: String?, gate: CompletableDeferred<Unit>? = null) = transport.serve(html, gate)

        /** A cold read of a day, today included: the query page and the date's one page. */
        fun serveDay(rows: List<String>, gate: CompletableDeferred<Unit>? = null) {
            serve(Pages.page(rows = null, campus = ""))
            serve(Pages.page(rows = rows), gate)
        }

        val state get() = model.state.value
        val requests get() = transport.sent.size
        val rooms get() = state.usage?.rooms?.map { it.room }
    }

    private fun time(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 10, day, hour, minute)
    private fun day(day: Int) = LocalDate.of(2026, 10, day)

    @Test
    fun `it opens on the period in progress, and after the last one on the next weekday`() {
        val wednesday = Harness(time(14, 10, 5))
        wednesday.serveDay(listOf(Pages.row("IB-508", "..............")))
        wednesday.model.appear()
        assertEquals(day(14), wednesday.state.selectedDay)
        assertEquals(2, wednesday.state.selectedPeriod)

        val friday = Harness(time(16, 23))
        friday.serveDay(listOf(Pages.row("IB-508", "..............")))
        friday.model.appear()
        assertEquals(day(19), friday.state.selectedDay)
        assertEquals(0, friday.state.selectedPeriod)
    }

    @Test
    fun `coming back after today's period has ended moves to the current one, and a picked period still ahead stays`() {
        // Pinned to the bottom bar, the finder keeps its model between visits.
        val harness = Harness(time(14, 8, 30))
        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.model.appear()
        assertEquals(0, harness.state.selectedPeriod)
        harness.model.disappear()

        harness.env.now = time(14, 13, 40)
        harness.model.appear()
        assertEquals(day(14), harness.state.selectedDay)
        assertEquals(5, harness.state.selectedPeriod)

        harness.model.select(8)
        harness.model.disappear()
        harness.env.now = time(14, 14, 30)
        harness.model.appear()
        assertEquals(8, harness.state.selectedPeriod)
    }

    @Test
    fun `a weekend shows no data without asking the site, and offers the next weekday`() {
        val harness = Harness(time(14, 10, 5))
        harness.model.select(day(17))

        assertEquals(FinderContent.NoData, harness.state.content)
        assertEquals(0, harness.requests)
        assertEquals(day(19), harness.state.nextWeekday)
    }

    @Test
    fun `the day's rooms show once read, and a day the site has no rooms for is no data`() {
        val harness = Harness(time(14, 22, 30))
        harness.serveDay(listOf(Pages.row("TR-210", "cc..cc..cc...."), Pages.row("IB-508", "..............")))
        harness.model.appear()
        assertEquals(listOf("TR-210", "IB-508"), harness.rooms)

        harness.serveDay(emptyList())
        harness.model.select(day(19))
        assertEquals(FinderContent.NoData, harness.state.content)
        assertEquals(4, harness.requests)
    }

    @Test
    fun `a failed read shows the error, and a later pull that fails keeps the rooms on screen`() {
        val harness = Harness(time(14, 22, 30))
        repeat(4) { harness.serve(Pages.ERROR_PAGE) }
        harness.model.appear()
        assertEquals(FinderContent.Failed(offline = false), harness.state.content)

        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.model.retry()
        assertEquals(listOf("IB-508"), harness.rooms)
        val fetchedAt = (harness.state.content as FinderContent.Rooms).fetchedAtMs

        harness.clockMs += 60 * 60_000L
        repeat(4) { harness.serve(Pages.ERROR_PAGE) }
        harness.model.refresh()

        val shown = harness.state.content as FinderContent.Rooms
        assertEquals(listOf("IB-508"), harness.rooms)
        assertEquals(fetchedAt, shown.fetchedAtMs)
        assertFalse(harness.state.isRefreshing)
    }

    @Test
    fun `the header's dot says how the site last answered, and a failed pull turns it with the rooms still on screen`() {
        val harness = Harness(time(14, 22, 30))
        assertEquals(ServerStatus.UNKNOWN, harness.state.siteStatus)

        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.model.appear()
        assertEquals(ServerStatus.OK, harness.state.siteStatus)

        harness.clockMs += 60 * 60_000L
        repeat(4) { harness.serve(Pages.ERROR_PAGE) }
        harness.model.refresh()
        assertEquals(listOf("IB-508"), harness.rooms)
        assertEquals(ServerStatus.FAILED, harness.state.siteStatus)

        // The answer was the account before's.
        harness.model.disappear()
        harness.env.signedIn.value = false
        assertEquals(ServerStatus.UNKNOWN, harness.state.siteStatus)
    }

    @Test
    fun `the dot's last sync is when the day on screen was read, which a failed pull leaves as it was`() {
        val harness = Harness(time(14, 22, 30))
        assertNull(harness.state.syncedAtMs)

        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.model.appear()
        assertEquals(1_000_000L, harness.state.syncedAtMs)

        harness.clockMs += 60 * 60_000L
        repeat(4) { harness.serve(Pages.ERROR_PAGE) }
        harness.model.refresh()
        assertEquals(1_000_000L, harness.state.syncedAtMs)

        // A site that answers with no rooms was still read.
        harness.serveDay(emptyList())
        harness.model.select(day(19))
        assertEquals(FinderContent.NoData, harness.state.content)
        assertEquals(harness.clockMs, harness.state.syncedAtMs)

        // A weekend is never asked about.
        harness.model.select(day(17))
        assertNull(harness.state.syncedAtMs)
    }

    @Test
    fun `an answer that arrives after the account changed is not shown`() {
        val harness = Harness(time(14, 22, 30))
        harness.env.current = false
        harness.serveDay(listOf(Pages.row("IB-508", "..............")))

        harness.model.appear()

        assertEquals(FinderContent.Loading, harness.state.content)
    }

    @Test
    fun `the user's classes follow the class table while the screen is open`() {
        val harness = Harness(time(14, 10, 5))
        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.model.appear()
        assertTrue(harness.state.classes.isEmpty())

        harness.env.classTable = listOf(
            Course.fromSchedule(
                courseNo = "CS1001301",
                courseName = "計算機網路",
                schedule = mapOf(3 to listOf("1", "2")),
                classroomMap = mapOf("3-1" to "TR-214", "3-2" to "TR-214"),
            ),
        )
        harness.model.reloadCourses()

        assertEquals(listOf("TR-214"), harness.state.classes.map { it.room })
        assertEquals(listOf(1), harness.state.classes.map { it.lastPeriod })
    }

    @Test
    fun `a sign-out and a sign-in landing before it runs are both seen`() {
        val session = AccountSession(SignInSeries(), CoroutineScope(SupervisorJob()))
        val state = SignedInState(true).also { session.signedInFrom(it.signedIn) }
        val late = StandardTestDispatcher()
        Dispatchers.setMain(late)
        val harness = Harness(time(14, 10, 5), told = session.changes)
        try {
            harness.serveDay(listOf(Pages.row("IB-508", "..............")))
            harness.model.appear()
            late.scheduler.runCurrent()
            assertEquals(listOf("IB-508"), harness.rooms)

            // The next account's rooms, read anew once the screen hears of the change.
            harness.serveDay(listOf(Pages.row("TR-313", "..............")))
            harness.service.forget()
            state.set(false) { session.emit(AccountEvent.SignedOut(Account.SCHOOL, SignOutReason.SCHOOL, session.signIns.current, null)) }
            state.set(true) { session.emit(AccountEvent.SignedIn(Account.SCHOOL, byHand = false)) }
            late.scheduler.runCurrent()

            assertEquals(listOf("TR-313"), harness.rooms)
        } finally {
            harness.model.viewModelScope.cancel()
            Dispatchers.setMain(UnconfinedTestDispatcher())
        }
    }

    @Test
    fun `an account change while the screen is away reads nothing until it comes back`() {
        val harness = Harness(time(14, 22, 30))
        harness.env.pickedBuilding = "IB"

        // A sign-out and a sign-in while the finder is not on screen.
        harness.env.signedIn.value = false
        harness.env.pickedBuilding = null
        harness.env.signedIn.value = true

        assertEquals(0, harness.requests)
        assertEquals(FinderContent.Loading, harness.state.content)
        assertNull(harness.state.pickedBuilding)

        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.model.appear()
        assertEquals(listOf("IB-508"), harness.rooms)

        harness.model.disappear()
        harness.env.signedIn.value = false
        assertEquals(2, harness.requests)
    }

    private fun networking(room: String) = Course.fromSchedule(
        courseNo = "CS1001301",
        courseName = "計算機網路",
        schedule = mapOf(3 to listOf("1", "2")),
        classroomMap = mapOf("3-1" to room, "3-2" to room),
    )

    @Test
    fun `an account change drops the classes at once`() {
        val harness = Harness(time(14, 10, 5))
        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.env.classTable = listOf(networking("TR-214"))
        harness.model.appear()
        assertEquals(listOf("TR-214"), harness.state.classes.map { it.room })

        // The new account's course read is held up; the old classes must not wait for it.
        harness.env.courseReadGate = CompletableDeferred()
        harness.env.account = null
        harness.env.signedIn.value = false

        assertTrue(harness.state.classes.isEmpty())
    }

    @Test
    fun `a course read started for the account before shows nothing after the account changes`() {
        val harness = Harness(time(14, 10, 5))
        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.env.classTable = listOf(networking("TR-214"))
        harness.model.appear()

        // A read of the departing account's courses, which the cache read holds up.
        val departing = CompletableDeferred<Unit>()
        harness.env.courseReadGate = departing
        harness.model.reloadCourses()
        harness.model.disappear()

        // The account signs out and another signs in while the finder is away.
        harness.env.account = null
        harness.env.signedIn.value = false
        harness.env.account = "B11111111"
        harness.env.classTable = listOf(networking("IB-305"))
        harness.env.signedIn.value = true
        departing.complete(Unit)

        assertTrue(harness.state.classes.isEmpty())
        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.model.appear()
        assertEquals(listOf("IB-305"), harness.state.classes.map { it.room })
    }

    @Test
    fun `a course read from before a sign-out shows nothing, the same student back or not`() {
        val harness = Harness(time(14, 10, 5))
        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.env.classTable = listOf(networking("TR-214"))
        harness.model.appear()

        val departing = CompletableDeferred<Unit>()
        harness.env.courseReadGate = departing
        harness.env.classTable = listOf(networking("IB-305"))
        harness.model.reloadCourses()

        // The sign-in ended and the next opened, and the screen has yet to hear of either.
        harness.env.series.end()
        harness.env.series.open()
        departing.complete(Unit)

        assertEquals(listOf("TR-214"), harness.state.classes.map { it.room })
    }

    @Test
    fun `a sync that rewrites the timetable while the screen is open updates the classes`() {
        val harness = Harness(time(14, 10, 5))
        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.model.appear()
        assertTrue(harness.state.classes.isEmpty())

        harness.env.classTable = listOf(networking("TR-214"))
        harness.env.coursesChanged.value++

        assertEquals(listOf("TR-214"), harness.state.classes.map { it.room })
    }

    @Test
    fun `a pull reads the user's classes again`() {
        val harness = Harness(time(14, 22, 30))
        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.model.appear()
        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.model.select(day(21))
        assertTrue(harness.state.classes.isEmpty())

        harness.env.classTable = listOf(networking("TR-214"))
        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.model.refresh()

        assertEquals(listOf("TR-214"), harness.state.classes.map { it.room })
    }

    @Test
    fun `a picked building is kept for the next visit, and an account change forgets it`() {
        val harness = Harness(time(14, 10, 5))
        harness.model.pick("IB")
        assertEquals("IB", harness.state.pickedBuilding)
        assertEquals("IB", harness.env.pickedBuilding)

        // A sign-out clears the stored pick, as AuthService.logout() does, then the screen hears.
        harness.env.pickedBuilding = null
        harness.model.accountChanged()
        assertNull(harness.state.pickedBuilding)
    }

    @Test
    fun `an open room's sheet follows each read of the day and closes once a read lacks the room`() {
        val harness = Harness(time(14, 10, 5))
        harness.serveDay(listOf(Pages.row("TR-214", "..............")))
        harness.model.appear()
        harness.model.open(harness.state.usage!!.rooms.first())
        assertEquals(true, harness.state.openRoom?.isFree(2))

        harness.serveDay(listOf(Pages.row("TR-214", "..b...........")))
        harness.model.refresh()
        assertEquals(false, harness.state.openRoom?.isFree(2))

        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.model.refresh()
        assertNull(harness.state.openRoom)

        // The room back in a later read does not open the sheet again.
        harness.serveDay(listOf(Pages.row("TR-214", "..............")))
        harness.model.refresh()
        assertEquals(listOf("TR-214"), harness.rooms)
        assertNull(harness.state.openRoom)
    }

    @Test
    fun `an open room's sheet closes on another day, even one with the room, and on an account change`() {
        val harness = Harness(time(14, 10, 5))
        harness.serveDay(listOf(Pages.row("TR-214", "..............")))
        harness.model.appear()
        harness.serveDay(listOf(Pages.row("TR-214", "..............")))
        harness.model.select(day(16))
        harness.model.select(day(14))
        val room = harness.state.usage!!.rooms.first()

        harness.model.open(room)
        harness.model.select(day(16))
        assertEquals(listOf("TR-214"), harness.rooms)
        assertNull(harness.state.openRoom)

        harness.model.open(room)
        assertEquals(room, harness.state.openRoom)
        harness.model.accountChanged()
        assertEquals(listOf("TR-214"), harness.rooms)
        assertNull(harness.state.openRoom)
    }

    @Test
    fun `the demo account's day shows at once on the next visit, so an open room's sheet stays`() {
        val demo = CampusUsage(listOf(RoomUsage("TR-214", List(14) { RoomSlotUse.Free })), emptyMap())
        val harness = Harness(time(14, 10, 5), demo = { demo })
        harness.model.appear()
        harness.model.open(harness.state.usage!!.rooms.first())

        // A trip to the background, or the activity rebuilt for a dark-mode change.
        harness.model.disappear()
        harness.model.appear()

        assertEquals("TR-214", harness.state.openRoom?.room)
        assertEquals(0, harness.requests)
    }

    @Test
    fun `a closed room's sheet stays closed`() {
        val harness = Harness(time(14, 10, 5))
        harness.serveDay(listOf(Pages.row("TR-214", "..............")))
        harness.model.appear()
        harness.model.open(harness.state.usage!!.rooms.first())

        harness.model.closeRoom()

        assertNull(harness.state.openRoom)
        assertNull(harness.state.openRoomName)
    }

    @Test
    fun `leaving the screen lets its read finish, so the return shows the day without another`() {
        val harness = Harness(time(14, 22, 30))
        val gate = CompletableDeferred<Unit>()
        harness.serveDay(listOf(Pages.row("IB-508", "..............")), gate)
        harness.model.appear()
        assertEquals(2, harness.requests)

        harness.model.disappear()
        gate.complete(Unit)
        assertEquals(listOf("IB-508"), harness.rooms)

        harness.model.appear()
        assertEquals(listOf("IB-508"), harness.rooms)
        assertEquals(2, harness.requests)
    }

    @Test
    fun `a return while the day still loads joins that read instead of sending its requests again`() {
        // Pinned to the bottom bar, the finder keeps its model between visits.
        val harness = Harness(time(14, 22, 30))
        val gate = CompletableDeferred<Unit>()
        harness.serveDay(listOf(Pages.row("IB-508", "..............")), gate)
        harness.model.appear()
        assertEquals(2, harness.requests)

        harness.model.disappear()
        harness.model.appear()
        gate.complete(Unit)

        assertEquals(listOf("IB-508"), harness.rooms)
        assertEquals(2, harness.requests)
    }

    @Test
    fun `a sign-out while the screen is away ends the read it left running`() {
        val harness = Harness(time(14, 22, 30))
        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.model.appear()
        harness.model.disappear()

        // Back once the day is too old to be fresh, but still shown while it is read again.
        harness.clockMs += 4 * 60 * 60_000L
        val gate = CompletableDeferred<Unit>()
        harness.serveDay(listOf(Pages.row("TR-209", "..............")), gate)
        harness.model.appear()
        assertTrue(harness.state.isReading)
        harness.model.disappear()

        harness.env.account = null
        harness.env.signedIn.value = false
        gate.complete(Unit)

        assertEquals(FinderContent.Loading, harness.state.content)
        assertFalse(harness.state.isReading)
        // The read never finished, so the day is kept as the first read had it.
        assertEquals(1_000_000L, harness.service.keptUsage(day(15))?.fetchedAtMs)
        assertEquals(4, harness.requests)
    }

    @Test
    fun `a second appear while the day loads keeps that load`() {
        val harness = Harness(time(14, 22, 30))
        val gate = CompletableDeferred<Unit>()
        harness.serveDay(listOf(Pages.row("IB-508", "..............")), gate)
        harness.model.appear()

        harness.model.appear()
        gate.complete(Unit)

        assertEquals(listOf("IB-508"), harness.rooms)
        assertEquals(2, harness.requests)
    }

    @Test
    fun `a day chosen while another loads shows its own rooms`() {
        val harness = Harness(time(14, 22, 30))
        val first = CompletableDeferred<Unit>()
        harness.serveDay(listOf(Pages.row("IB-508", "..............")), first)
        harness.model.appear()
        assertEquals(day(15), harness.state.selectedDay)

        // Choosing another day cancels the first read, so the next starts from a new campus page.
        harness.serveDay(listOf(Pages.row("TR-209", "..............")))
        harness.model.select(day(19))
        first.complete(Unit)

        assertEquals(listOf("TR-209"), harness.rooms)
        assertEquals(day(19), harness.state.selectedDay)
    }

    @Test
    fun `a day read before shows at once while it is read again`() {
        val harness = Harness(time(14, 22, 30))
        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.model.appear()
        harness.serveDay(listOf(Pages.row("TR-209", "..............")))
        harness.model.select(day(19))
        harness.clockMs += 4 * 60 * 60_000L

        val gate = CompletableDeferred<Unit>()
        harness.serveDay(listOf(Pages.row("IB-401", "..............")), gate)
        harness.model.select(day(15))

        assertEquals(listOf("IB-508"), harness.rooms)
        assertTrue(harness.state.isReading)
        gate.complete(Unit)
        assertEquals(listOf("IB-401"), harness.rooms)
        assertFalse(harness.state.isReading)
    }

    @Test
    fun `today names the periods that have ended and the one in progress`() {
        val harness = Harness(time(14, 10, 5))
        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.model.appear()
        assertEquals(2, harness.state.endedPeriods)
        assertEquals(2, harness.state.currentPeriod)
        assertEquals(14, harness.state.days.size)

        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.model.select(day(16))
        assertEquals(0, harness.state.endedPeriods)
        assertNull(harness.state.currentPeriod)
    }

    // --- a long day (#1040) -------------------------------------------------------------------

    private val firstPage = Pages.page(
        rows = listOf(Pages.row("E1-306", "..............")), pager = Pages.firstOfTwoPages, viewState = "first",
    )
    private val secondPage = Pages.page(rows = listOf(Pages.row("TR-617", "..............")), pager = Pages.secondOfTwoPages)

    @Test
    fun `a holiday shows its rooms as any weekday, without the classes that do not meet`() {
        val harness = Harness(time(14, 10, 5))
        harness.env.quietDay = day(14)
        harness.env.classTable = listOf(networking("TR-214"))
        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.model.appear()

        assertEquals(listOf("IB-508"), harness.rooms)
        assertTrue(harness.state.classes.isEmpty())

        harness.env.quietDay = null
        harness.env.classDaysChanged.tryEmit(Unit)
        assertEquals(listOf("TR-214"), harness.state.classes.map { it.room })
        assertEquals(2, harness.requests)
    }

    @Test
    fun `the first page shows while the next is read, and stays when that one fails`() {
        val harness = Harness(time(14, 10, 5))
        val gate = CompletableDeferred<Unit>()
        harness.serve(Pages.page(rows = null, campus = ""))
        harness.serve(firstPage)
        harness.serve(Pages.ERROR_PAGE, gate)
        repeat(2) { harness.serve(Pages.ERROR_PAGE) }
        harness.model.appear()

        assertEquals(listOf("E1-306"), harness.rooms)
        assertEquals(false, harness.state.usage?.isComplete)
        assertTrue(harness.state.isReading)
        assertNull("nothing is synced yet", harness.state.syncedAtMs)

        gate.complete(Unit)
        assertEquals(listOf("E1-306"), harness.rooms)
        assertFalse(harness.state.isReading)
        assertEquals(ServerStatus.FAILED, harness.state.siteStatus)
    }

    @Test
    fun `a day read before keeps showing whole while its pages come again`() {
        val harness = Harness(time(14, 10, 5))
        harness.serve(Pages.page(rows = null, campus = ""))
        harness.serve(firstPage)
        harness.serve(secondPage)
        harness.model.appear()

        val gate = CompletableDeferred<Unit>()
        harness.serve(Pages.page(rows = null, campus = ""))
        harness.serve(firstPage)
        harness.serve(secondPage, gate)
        harness.model.refresh()

        assertEquals(listOf("E1-306", "TR-617"), harness.rooms)
        gate.complete(Unit)
    }

    @Test
    fun `a day over 12 hours old shows only while it is read again`() {
        val harness = Harness(time(14, 10, 5))
        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.model.appear()

        harness.clockMs += 13 * 60 * 60_000L
        val gate = CompletableDeferred<Unit>()
        harness.serve(null, gate)
        repeat(3) { harness.serve(Pages.ERROR_PAGE) }
        harness.model.refresh()
        assertEquals(listOf("IB-508"), harness.rooms)

        gate.complete(Unit)
        assertEquals(FinderContent.Failed(offline = false), harness.state.content)
        assertNull(harness.state.syncedAtMs)
    }

    @Test
    fun `with a day over 12 hours old, the pages read anew stay when the next one fails`() {
        val harness = Harness(time(14, 10, 5))
        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.model.appear()

        harness.clockMs += 13 * 60 * 60_000L
        harness.serve(Pages.page(rows = null, campus = ""))
        harness.serve(firstPage)
        repeat(4) { harness.serve(Pages.ERROR_PAGE) }
        harness.model.refresh()

        assertEquals(listOf("E1-306"), harness.rooms)
        assertEquals(false, harness.state.usage?.isComplete)
        assertNull(harness.state.syncedAtMs)
    }

    @Test
    fun `a day picked while it is read ahead shows the pages that read has`() {
        val harness = Harness(time(15, 10, 5), daysAhead = 1)
        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        val gate = CompletableDeferred<Unit>()
        harness.serve(Pages.page(rows = null, campus = ""))
        harness.serve(firstPage)
        harness.serve(secondPage, gate)
        harness.model.appear()
        assertEquals(listOf("IB-508"), harness.rooms)

        harness.model.select(day(16))
        assertEquals(listOf("E1-306"), harness.rooms)
        gate.complete(Unit)
        assertEquals(listOf("E1-306", "TR-617"), harness.rooms)
        assertEquals(5, harness.requests)
    }

    @Test
    fun `the next weekdays are read once the day is, so each opens without a request`() {
        val harness = Harness(time(15, 10, 5), daysAhead = 2)
        repeat(3) { harness.serveDay(listOf(Pages.row("IB-50$it", ".............."))) }
        harness.model.appear()
        assertEquals("the day, then Friday and Monday", 6, harness.requests)

        harness.model.disappear()
        harness.model.select(day(19))
        assertEquals(listOf("IB-502"), harness.rooms)
        assertEquals(6, harness.requests)
    }

    @Test
    fun `no day is read ahead for a page left, for a phone saving data, or after a day that fails`() {
        val saving = Harness(time(15, 10, 5), daysAhead = 3)
        saving.env.saves = true
        saving.serveDay(listOf(Pages.row("IB-508", "..............")))
        saving.model.appear()
        assertEquals(2, saving.requests)

        val left = Harness(time(15, 10, 5), daysAhead = 3)
        val gate = CompletableDeferred<Unit>()
        left.serveDay(listOf(Pages.row("IB-508", "..............")))
        left.serveDay(listOf(Pages.row("IB-508", "..............")), gate)
        left.model.appear()
        left.model.disappear()
        gate.complete(Unit)
        assertEquals("the day under way ends, and no other starts", 4, left.requests)

        val failing = Harness(time(15, 10, 5), daysAhead = 3)
        failing.serveDay(listOf(Pages.row("IB-508", "..............")))
        failing.transport.fail(ClassroomUsageError.ServerError(503))
        failing.model.appear()
        assertEquals(3, failing.requests)
        assertEquals("the day on screen is still fine", ServerStatus.OK, failing.state.siteStatus)
    }

    @Test
    fun `a day chosen while it is read ahead takes that read, and a pull ends it`() {
        val harness = Harness(time(15, 10, 5), daysAhead = 1)
        val gate = CompletableDeferred<Unit>()
        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        harness.serveDay(listOf(Pages.row("TR-209", "..............")), gate)
        harness.model.appear()
        assertEquals(4, harness.requests)

        harness.model.select(day(16))
        assertEquals(FinderContent.Loading, harness.state.content)
        harness.serveDay(listOf(Pages.row("TR-310", "..............")))
        gate.complete(Unit)
        assertEquals(listOf("TR-209"), harness.rooms)
    }

    @Test
    fun `a drag of a building is kept, and the building shown is the one by the coming class`() {
        val harness = Harness(time(14, 7), daysAhead = 0)
        harness.serveDay(listOf("E1-306", "IB-508", "TR-617").map { Pages.row(it, "..............") })
        harness.env.classTable = listOf(networking("IB-305"))
        harness.model.appear()
        val directory = harness.state.directory!!
        assertEquals(listOf("TR", "IB", "E1"), directory.buildings.map { it.code })
        assertEquals("IB", harness.state.shownBuilding(directory))

        harness.model.reorder(listOf("E1", "TR", "IB"))
        assertEquals(listOf("E1", "TR", "IB"), harness.state.directory!!.buildings.map { it.code })
        assertEquals("one not shown keeps its place", listOf("E1", "TR", "T4", "T3", "EE", "IB", "E2"), harness.env.buildingOrder)
    }

    // --- a school page that is away for a moment (#884) -------------------------------------

    private fun passTime(ms: Long) = main.dispatcher.scheduler.run { advanceTimeBy(ms); runCurrent() }

    @Test
    fun `a 5xx is asked again before the dot turns red, the page loading meanwhile`() {
        val harness = Harness(time(14, 10, 5))
        harness.transport.fail(ClassroomUsageError.ServerError(503))
        harness.model.appear()
        assertEquals(FinderContent.Loading, harness.state.content)
        assertEquals(ServerStatus.UNKNOWN, harness.state.siteStatus)
        assertEquals(1, harness.requests)

        harness.serveDay(listOf(Pages.row("IB-508", "..............")))
        passTime(1_000)

        assertEquals(listOf("IB-508"), harness.rooms)
        assertEquals(ServerStatus.OK, harness.state.siteStatus)
        harness.model.viewModelScope.cancel()
    }

    @Test
    fun `the dot turns red after the last try, and not before`() {
        val harness = Harness(time(14, 10, 5))
        repeat(4) { harness.transport.fail(ClassroomUsageError.ServerError(503)) }
        harness.model.appear()

        passTime(8_999)
        assertEquals(ServerStatus.UNKNOWN, harness.state.siteStatus)
        assertEquals(3, harness.requests)
        passTime(1)

        assertEquals(4, harness.requests)
        assertEquals(ServerStatus.FAILED, harness.state.siteStatus)
        assertEquals(FinderContent.Failed(offline = false), harness.state.content)
        harness.model.viewModelScope.cancel()
    }

    @Test
    fun `a finder left meanwhile, or another account, is asked for no more`() {
        val left = Harness(time(14, 10, 5))
        left.transport.fail(ClassroomUsageError.ServerError(503))
        left.model.appear()
        left.model.disappear()
        passTime(10_000)
        assertEquals(1, left.requests)
        left.model.viewModelScope.cancel()

        val out = Harness(time(14, 10, 5))
        out.transport.fail(ClassroomUsageError.ServerError(503))
        out.model.appear()
        out.model.disappear()
        out.model.accountChanged()
        passTime(10_000)
        assertEquals(1, out.requests)
        out.model.viewModelScope.cancel()
    }

    @Test
    fun `nothing is asked while there is no network`() {
        val harness = Harness(time(14, 10, 5))
        harness.transport.fail(IOException("unexpected end of stream", java.io.EOFException()))
        harness.env.reachable = false
        harness.model.appear()

        passTime(9_000)

        assertEquals(1, harness.requests)
        assertEquals(ServerStatus.FAILED, harness.state.siteStatus)
        harness.model.viewModelScope.cancel()
    }
}
