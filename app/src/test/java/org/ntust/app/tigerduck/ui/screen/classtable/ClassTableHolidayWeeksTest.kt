package org.ntust.app.tigerduck.ui.screen.classtable

import android.app.Application
import android.content.Context
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.clock.ClockOverride
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import org.ntust.app.tigerduck.shared.timeline.CourseChangeFixture
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * The class table's week from today follows the user's holiday choice (還要上課？) as they make it,
 * on their own table alone: someone else's, an imported one or a pen pal's, fades every holiday,
 * as iOS `ClassTableToday.holidayWeekdays(_:now:ownTable:)` (tigerduck-app#1231).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class ClassTableHolidayWeeksTest {

    private val context: Application = RuntimeEnvironment.getApplication()

    /** 115-1, with 校慶 on Thursday 2026-12-17, as the backend sends it. */
    private val store: AcademicCalendarStore by lazy {
        context.getSharedPreferences("academic_calendar", Context.MODE_PRIVATE).edit().putString(
            "payload",
            """{"revision":1,"semesters":[{"code":"1151","start":"2026-09-07","end":"2027-01-15"}],
              "holidays":[{"id":9,"name_zh":"校慶","name_en":"Founding Day","start":"2026-12-17","end":"2026-12-17"}]}""",
        ).commit()
        AcademicCalendarStore(context, OkHttpClient(), AppPreferences(context))
    }

    private val own = ShownClassTable(null, "1151", listOf("1151"), emptyList(), switches = 0)

    private val theirs = own.copy(
        person = ImportedPerson(
            id = "6f1c2d1e-0b8a-4a57-9a8e-3c1f0e2d4b51", studentId = null, nickname = "Lin",
            importedAt = Instant.EPOCH, sharedAt = null, terms = emptyList(),
        ),
        switches = 1,
    )

    @Test
    fun `the user's own table follows their holiday choice as they make it, someone else's ignores it`() = runTest {
        val shown = MutableStateFlow(own)
        val week = ClassTableThisWeek.weeks(
            MutableStateFlow(CourseChangeFixture.changes()), shown, MutableStateFlow(LocalDate.of(2026, 12, 15)), MutableStateFlow(0), store,
            currentSemester = { "1151" },
        ).stateIn(backgroundScope, SharingStarted.Eagerly, null)
        runCurrent()
        assertEquals("校慶 on Thursday", setOf(4), week.value?.holidays)

        store.setNotifyOnHoliday(9, true)
        runCurrent()
        assertEquals("the user still has class on it", emptySet<Int>(), week.value?.holidays)

        shown.value = theirs
        runCurrent()
        assertEquals("someone else's table ignores the choice", setOf(4), week.value?.holidays)

        shown.value = own
        runCurrent()
        assertEquals("back on the user's own table, their choice holds again", emptySet<Int>(), week.value?.holidays)

        store.setNotifyOnHoliday(9, false)
        runCurrent()
        assertEquals(setOf(4), week.value?.holidays)
    }

    @After
    fun releaseClock() {
        AppClock.setOverride(null)
    }

    private fun taipei(at: String): Long = LocalDateTime.parse(at).atZone(TaipeiClock.zone).toInstant().toEpochMilli()

    /**
     * A frozen debug clock moved exactly one week on keeps its weekday and minute, which is all a
     * [ClassTableSelection.DayTime] holds: the week follows the date too, so it shows the new
     * week's dates and the holiday in it.
     */
    @Test
    fun `a frozen clock moved a week on shows the new week's dates and holidays`() = runTest(UnconfinedTestDispatcher()) {
        AppClock.setOverride(ClockOverride(taipei("2026-12-10T10:00:00"), frozen = true, savedAtRealMillis = 0L))
        val restarts = MutableStateFlow(0)
        // As the view model keeps the minute: a StateFlow of the DayTime.
        val minute = ClassTableSelection.dayTimes(restarts).stateIn(backgroundScope, SharingStarted.Eagerly, null)
        val week = ClassTableThisWeek.weeks(
            MutableStateFlow(CourseChangeFixture.changes()), MutableStateFlow(own), ClassTableSelection.days(restarts), minute, store,
            currentSemester = { "1151" },
        ).stateIn(backgroundScope, SharingStarted.Eagerly, null)
        runCurrent()
        assertEquals(LocalDate.of(2026, 12, 10), week.value?.today)
        assertEquals(emptySet<Int>(), week.value?.holidays)

        AppClock.setOverride(ClockOverride(taipei("2026-12-17T10:00:00"), frozen = true, savedAtRealMillis = 0L))
        runCurrent()
        assertEquals(LocalDate.of(2026, 12, 17), week.value?.today)
        assertEquals("校慶 is today", setOf(4), week.value?.holidays)
    }
}
