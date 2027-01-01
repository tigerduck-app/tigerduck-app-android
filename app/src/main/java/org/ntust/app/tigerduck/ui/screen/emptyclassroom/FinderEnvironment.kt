package org.ntust.app.tigerduck.ui.screen.emptyclassroom

import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import org.ntust.app.tigerduck.AppConstants
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.coursechanges.CourseChangeStore
import org.ntust.app.tigerduck.emptyclassroom.BuildingOrder
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.ntust.app.tigerduck.data.CourseTombstoneKeys
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.demo.opensSchoolWebPages
import org.ntust.app.tigerduck.emptyclassroom.ClassroomUsageService
import org.ntust.app.tigerduck.network.CourseService
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.network.NetworkChecker
import org.ntust.app.tigerduck.network.SsoLoginError
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.clock.AppClock
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDateTime
import javax.inject.Inject

/** What the finder reads from the rest of the app, apart so the tests can stand it in. */
interface FinderEnvironment {
    /** Now on the app clock, in Taipei. */
    fun now(): LocalDateTime

    /** Whether the user's classes meet on [day]: not outside the term, nor on a holiday. Its rooms show all the same. */
    fun isClassDay(day: LocalDate): Boolean = true

    /** Emits when the academic calendar [isClassDay] goes by changes, as when it first arrives. */
    val classDaysChanged: Flow<Unit> get() = emptyFlow()

    /** The class table's courses for the term in session, without the ones the user deleted. */
    suspend fun courses(): List<Course>

    /**
     * Moves when a sync has written the timetable again, as the class table and Home hear it;
     * its current value is no change.
     */
    val coursesChanged: StateFlow<Int>

    /** The account signed in now, which a course read is checked against before it is shown. */
    fun account(): String?

    /** The sign-in a read starts under, which it holds until it is done. */
    fun signIn(): SignIn

    /** Null while no one is signed in. */
    fun credentials(): ClassroomUsageService.Credentials?

    val signedIn: StateFlow<Boolean>

    /** Whether the account is signed in as it is now, then every change: a sign-out and a sign-in together are two. */
    val accountChanges: Flow<Boolean>

    /** Whether the account [credentials] were read for is still the one signed in. */
    fun isCurrent(credentials: ClassroomUsageService.Credentials): Boolean

    /** The building the user last picked, kept across visits and dropped at sign-out. */
    var pickedBuilding: String?

    /** The order the user dragged the buildings into, kept on the device; empty for the usual one. */
    var buildingOrder: List<String>
        get() = emptyList()
        set(_) = Unit

    /** Whether the phone is saving data, when no day is read ahead. */
    fun savesData(): Boolean = false

    fun isOffline(error: Throwable): Boolean

    /** Whether there is a network, asked as a failed read's next try comes due (#884). */
    suspend fun isReachable(): Boolean = true

    /** The school's course changes, which cancel, move or retime the user's classes on a date. */
    fun courseChanges(): CourseChanges = CourseChanges.EMPTY

    /** Emits when a new course-changes feed arrives. */
    val courseChangesChanged: Flow<Unit> get() = emptyFlow()

    /** Whether the page's ⋮ offers the room site's own page: not to the demo account. */
    fun opensWebPage(): Boolean = true
}

class AppFinderEnvironment @Inject constructor(
    private val authService: AuthService,
    private val academicCalendar: AcademicCalendarStore,
    private val dataCache: DataCache,
    private val courseService: CourseService,
    private val prefs: AppPreferences,
    private val networkChecker: NetworkChecker,
    private val courseChangeStore: CourseChangeStore,
    private val sessions: AccountSessions,
    private val order: BuildingOrder,
) : FinderEnvironment {
    override fun now(): LocalDateTime = AppClock.localDateTime(AppConstants.TAIPEI_ZONE)

    /** The demo account's week is no term's, so its classes meet on every weekday. */
    override fun isClassDay(day: LocalDate): Boolean = sessions.school.isDemo || day !in academicCalendar.quietDays()

    override val classDaysChanged: Flow<Unit> get() = academicCalendar.changes

    override val coursesChanged: StateFlow<Int> get() = dataCache.backgroundSyncVersion

    override fun account(): String? = authService.storedStudentId

    override suspend fun courses(): List<Course> {
        val hidden = CourseTombstoneKeys.hiddenIn(courseService.currentSemesterCode(), dataCache.loadDeletedCourseNos())
        return dataCache.loadCourses().filterNot { it.courseNo in hidden }
    }

    override fun credentials(): ClassroomUsageService.Credentials? {
        val studentId = authService.storedStudentId
        val password = authService.storedPassword
        if (studentId != null && password != null) return ClassroomUsageService.Credentials(studentId, password)
        // The demo account reads its rooms from the device, and a clean install photographed
        // in it may hold no credentials at all.
        return if (sessions.school.isDemo) ClassroomUsageService.Credentials(studentId.orEmpty(), "") else null
    }

    override val signedIn: StateFlow<Boolean> get() = authService.authState

    override val accountChanges: Flow<Boolean> get() = sessions.school.changes

    @OptIn(StartsAccountWork::class)
    override fun signIn(): SignIn = sessions.school.current

    override fun isCurrent(credentials: ClassroomUsageService.Credentials): Boolean =
        authService.authState.value && authService.storedStudentId.orEmpty() == credentials.studentId

    override var pickedBuilding: String?
        get() = prefs.school.emptyClassroomBuilding.get()
        set(value) {
            prefs.school.emptyClassroomBuilding.set(value, signIn())
        }

    override var buildingOrder: List<String> by order::codes

    override fun savesData(): Boolean = networkChecker.savesData()

    override fun courseChanges(): CourseChanges = courseChangeStore.current()

    override val courseChangesChanged: Flow<Unit> get() = courseChangeStore.changes.drop(1).map { }

    override fun opensWebPage(): Boolean = sessions.school.opensSchoolWebPages

    override suspend fun isReachable(): Boolean = networkChecker.isReachable()

    override fun isOffline(error: Throwable): Boolean {
        if (!networkChecker.isAvailable()) return true
        val cause = (error as? SsoLoginError.NetworkError)?.cause_ ?: error
        return cause is UnknownHostException || cause is ConnectException ||
            cause is NoRouteToHostException || cause is SocketTimeoutException ||
            cause is InterruptedIOException
    }
}
