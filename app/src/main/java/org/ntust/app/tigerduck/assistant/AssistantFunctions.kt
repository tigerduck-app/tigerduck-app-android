package org.ntust.app.tigerduck.assistant

import android.app.PendingIntent
import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionPermissionRequiredException
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.AppLink
import org.ntust.app.tigerduck.academic.AcademicCalendarStore
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.coursechanges.CourseChangeStore
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.pendingIntent
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import java.time.LocalDate
import java.time.format.DateTimeParseException
import javax.inject.Inject

/**
 * What Gemini, or another assistant the system lets, may ask the app, as the iPhone's Siri
 * shortcuts (`ClassShortcuts`): the class table this phone holds, and the library pass opened.
 * Each reads or opens and changes nothing, asks nothing of the school or the backend, and answers
 * in data the assistant puts into words. The KDoc of each function is what the assistant reads.
 *
 * The compiler makes `AssistantFunctionService`, which the manifest names, from this class. Phones
 * before Android 16 never start it.
 */
@RequiresApi(36)
@AndroidEntryPoint
@AppFunctionServiceEntryPoint(
    serviceName = "AssistantFunctionService",
    appFunctionXmlFileName = "assistant_functions",
)
abstract class AssistantFunctions : AppFunctionService() {
    @Inject internal lateinit var dataCache: DataCache
    @Inject internal lateinit var authService: AuthService
    @Inject internal lateinit var session: AccountSession
    @Inject internal lateinit var courseChanges: CourseChangeStore
    @Inject internal lateinit var academicCalendar: AcademicCalendarStore

    /**
     * Gets the student's class going on now and the next one, with the course, room, date and times.
     *
     * @return The class going on now and the next one; both null when there is no class within 7 days.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun getNextClass(): NowAndNextClass = withContext(Dispatchers.IO) {
        answers().nowAndNext(AppClock.localDateTime().atZone(TaipeiClock.zone).toInstant())
    }

    /**
     * Lists the student's classes on one day of the current term, such as today or tomorrow.
     *
     * @param date The day to list, as yyyy-MM-dd in Taipei time. Today when left out.
     * @return The classes of that day, by start time.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun getClasses(date: String? = null): ClassesOfDay = withContext(Dispatchers.IO) {
        val day = dayAsked(date, today = AppClock.localDateTime().toLocalDate())
            ?: throw AppFunctionInvalidArgumentException("The date must be yyyy-MM-dd.")
        answers().on(day)
    }

    /**
     * Opens the student's library pass, the QR code that opens the gate of the NTUST library.
     *
     * @return What opens the pass in TigerDuck. The code itself is never returned.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    fun openLibraryPass(): PendingIntent = AppLink.Library.pendingIntent(this)

    @OptIn(StartsAccountWork::class)
    private suspend fun answers(): ClassAnswers {
        val signIn = session.current
        val semester = dataCache.currentSemesterCode()
        val courses = dataCache.loadCourses(semester)
        // After the read, so a class table read while its student signed out is not handed out, nor to the next one.
        if (!signIn.isCurrent || !authService.authState.value) throw AppFunctionPermissionRequiredException("The student is not signed in to TigerDuck.")
        return ClassAnswers(courses, courseChanges.current(), academicCalendar.quietDays(semester))
    }
}

/** The day [date] names, [today] for none, as an argument left out arrives null or blank, and null for no date at all. */
internal fun dayAsked(date: String?, today: LocalDate): LocalDate? {
    if (date.isNullOrBlank()) return today
    return try {
        LocalDate.parse(date.trim())
    } catch (e: DateTimeParseException) {
        null
    }
}
