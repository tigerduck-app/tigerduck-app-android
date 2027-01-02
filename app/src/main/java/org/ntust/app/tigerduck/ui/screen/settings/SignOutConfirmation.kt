package org.ntust.app.tigerduck.ui.screen.settings

import androidx.annotation.StringRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.clubs.ClubSubscriptions
import org.ntust.app.tigerduck.data.MoodleColorBook
import org.ntust.app.tigerduck.data.UnsentMarks
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.demo.DemoPenPals
import org.ntust.app.tigerduck.display.DisplayChoices
import org.ntust.app.tigerduck.penpal.PenPalPreferences
import org.ntust.app.tigerduck.shared.Course
import javax.inject.Inject

/**
 * What signing out of the school account deletes that exists nowhere else, each named by a line
 * of the confirmation the sign-out asks first with. With none, it signs out at once.
 */
enum class SignOutLoss(@param:StringRes val message: Int) {
    /**
     * The user's own edits that TigerSync does not keep: it is off, that kind's switch is, or no
     * full sync has taken that kind on this phone yet.
     */
    UNSYNCED_DATA(R.string.settings_sign_out_unsynced_data),

    /**
     * The class tables imported from share codes, which only this phone has; not a pen pal's, which
     * the backend lists again at the next sign-in (iOS ImportedClassTableStore.swift:251). Last: "…too".
     */
    IMPORTED_CLASS_TABLES(R.string.settings_sign_out_imported_tables),
}

/** The user's own edits on this phone, by the TigerSync switch that would keep each. */
data class LocalEdits(
    /** Courses added by hand, or hidden from the class table. */
    val courses: Boolean = false,
    val courseNames: Boolean = false,
    val courseColours: Boolean = false,
    /** Assignments ignored on their own. */
    val assignmentMarks: Boolean = false,
    /** Courses whose assignments are ignored, which sync only with assignments and courses both. */
    val ignoredCourses: Boolean = false,
    /** Holidays the user kept their classes shown on, which sync with TigerSync alone. */
    val holidays: Boolean = false,
)

/**
 * Edits the server has not confirmed, which a sign-out deletes even with their kind synced: a
 * course added by hand that has not been uploaded or whose add still waits (PendingCourseAdds),
 * a removal whose DELETE still waits (PendingCourseDeletes), a colour or name still waiting to go
 * up (PendingCourseOverrides), a name on a course with no Moodle ID, which never goes up
 * ([holdsLocalOnlyCourseNames]), a holiday choice still waiting to go up
 * (PendingHolidayOverrides), an ignore not yet confirmed, an assignment's mark still waiting to
 * be sent (UnsentMarks), edits whose upload the re-enable check holds back (the sign-out
 * drops the hold), and a change of the pen pals', the clubs' or the display documents not yet sent (iOS
 * SignOutCheck.swift:14).
 */
data class Unconfirmed(
    val courses: Boolean = false,
    val courseNames: Boolean = false,
    val courseColours: Boolean = false,
    val assignments: Boolean = false,
    val holidays: Boolean = false,
    /**
     * A change of the `pen_pals` document the backend has not taken: a pen pal's nickname, section
     * or place, or the student's own nickname ([PenPalPreferences.hasUnsentChanges]).
     */
    val penPals: Boolean = false,
    /** A club's subscription, color, order or ignored activity the backend has not taken ([ClubSubscriptions.hasUnsentChanges]). */
    val clubs: Boolean = false,
    /**
     * A class table switch, Home's layout or the bottom bar's tabs the backend has not taken while
     * TigerSync is on ([DisplayChoices]): kept for the same student's return, and lost once anyone
     * else signs in.
     */
    val display: Boolean = false,
)

/** What TigerSync keeps for the account; on fdroid, nothing. */
data class SyncedKinds(
    val enabled: Boolean,
    val courses: Boolean,
    val courseNames: Boolean,
    val courseColours: Boolean,
    val assignments: Boolean,
    /**
     * The kinds, by their re-enable check names ([REENABLE_CATEGORIES]), whose server data a full
     * sync has taken on this phone for the account: [AppPreferences.syncedCategories]. Before that,
     * as after a sign-in, the server may hold none of what the phone has.
     */
    val syncedOnce: Set<String>,
)

fun signOutLosses(
    edits: LocalEdits,
    synced: SyncedKinds,
    hasImportedClassTables: Boolean,
    unconfirmed: Unconfirmed = Unconfirmed(),
): Set<SignOutLoss> {
    // As the iPhone's signOutDeletesUnsyncedData: TigerSync on, the kind's switch on, and its data
    // taken by a full sync here.
    fun kept(switchedOn: Boolean, category: String) = synced.enabled && switchedOn && category in synced.syncedOnce
    val keepsAssignments = kept(synced.assignments, "assignments")
    val keepsCourses = kept(synced.courses, "courses")
    val unsynced = (edits.courses && !keepsCourses) ||
        (edits.courseNames && !kept(synced.courseNames, "course_names")) ||
        (edits.courseColours && !kept(synced.courseColours, "course_colors")) ||
        (edits.assignmentMarks && !keepsAssignments) ||
        // CourseIgnoreSync.syncsCourseIgnores: both switches.
        (edits.ignoredCourses && !(keepsAssignments && keepsCourses)) ||
        // No switch of their own: a full sync sends and takes them with TigerSync on.
        (edits.holidays && !synced.enabled) ||
        unconfirmed.holidays || unconfirmed.penPals || unconfirmed.clubs || unconfirmed.display ||
        unconfirmed.courses || unconfirmed.courseNames || unconfirmed.courseColours || unconfirmed.assignments
    return buildSet {
        if (unsynced) add(SignOutLoss.UNSYNCED_DATA)
        if (hasImportedClassTables) add(SignOutLoss.IMPORTED_CLASS_TABLES)
    }
}

/**
 * Whether a name the user gave a course in [courses] stays on this phone alone. A name goes up
 * under its course's Moodle ID (`ClassTableViewModel.syncCourseOverride`), and the course upload
 * carries none, so a course without one, as every course added by hand is, keeps its name here
 * whatever the course_names switch says. Each course by its own ID: a rename goes up through the
 * course renamed alone, so another term's course of that number with a Moodle ID has not sent it.
 * As iOS's holdsLocalOnlyCourseNames (tigerduck-app/tigerduck-app#744).
 */
internal fun holdsLocalOnlyCourseNames(names: Map<String, Map<String, String>>, courses: List<Course>): Boolean =
    courses.any { course ->
        course.moodleIdNumber == null &&
            (course.customCourseName != null || names[course.courseNo].orEmpty().values.any { it.isNotEmpty() })
    }

/**
 * Reads what this phone holds for [signOutLosses]. Off the main thread: it reads every term's
 * cached courses.
 */
class SignOutLossCheck @Inject constructor(
    private val dataCache: DataCache,
    private val prefs: AppPreferences,
    private val importedClassTables: ImportedClassTableStore,
    /** Built here at the first check, off the main thread, rather than with the Settings page. */
    private val penPals: dagger.Lazy<PenPalPreferences>,
    private val clubs: dagger.Lazy<ClubSubscriptions>,
    private val display: DisplayChoices,
    /** The demo marks its club changes unsent too, and never sends them. */
    private val demo: DemoPenPals,
    /** Tells a mark that waits from one that can never go; none in a test that leaves it out, which counts each. */
    private val unsentMarks: UnsentMarks? = null,
) {
    suspend fun losses(): Set<SignOutLoss> {
        MoodleColorBook.shared.ensureLoaded()
        val terms = dataCache.loadEveryTermCourses()
        val courses = terms.values.flatten()
        val names = dataCache.loadCourseCustomNames()
        val edits = LocalEdits(
            courses = courses.any { it.isManual } || dataCache.loadDeletedCourseNos().isNotEmpty(),
            courseNames = courses.any { it.customCourseName != null } || names.values.any { it.isNotEmpty() },
            courseColours = courses.any(MoodleColorBook.shared::isPicked),
            assignmentMarks = dataCache.loadIgnoredAssignments().isNotEmpty(),
            ignoredCourses = dataCache.loadIgnoredCourses().isNotEmpty(),
            holidays = prefs.holidayNotifyOverrides.isNotEmpty(),
        )
        val switchedOn = categoriesSwitchedOn(prefs)
        val synced = SyncedKinds(
            enabled = prefs.cloudSyncEnabled,
            courses = "courses" in switchedOn,
            courseNames = "course_names" in switchedOn,
            courseColours = "course_colors" in switchedOn,
            assignments = "assignments" in switchedOn,
            // The background worker's full sync records only that it took the marks.
            syncedOnce = prefs.school.syncedCategories.get() + if (prefs.school.assignmentMarksSyncedOnce.get()) setOf("assignments") else emptySet(),
        )
        // Held back for the re-enable check, by its category names (REENABLE_CATEGORIES).
        val held = prefs.school.pendingConflictCategories.get()
        val serverKnown = dataCache.loadServerKnownNos()
        val overrides = dataCache.loadPendingCourseOverrides()
        // Only adds whose course is still here: PendingCourseAdds lets the others go unsent.
        val adds = dataCache.loadPendingCourseAdds()
        val unconfirmed = Unconfirmed(
            courses = (edits.courses && "courses" in held) || terms.any { (semester, termCourses) ->
                termCourses.any {
                    (it.isManual && it.courseNo !in serverKnown[semester].orEmpty()) ||
                        it.courseNo in adds[semester].orEmpty()
                }
            } || dataCache.loadPendingCourseDeletes().values.any { it.isNotEmpty() },
            courseNames = (edits.courseNames && "course_names" in held) || overrides.any { it.customName != null } ||
                holdsLocalOnlyCourseNames(names, courses),
            courseColours = (edits.courseColours && "course_colors" in held) || overrides.any { it.colorHex != null },
            assignments = ((edits.assignmentMarks || edits.ignoredCourses) && "assignments" in held) ||
                dataCache.loadPendingCourseIgnores().isNotEmpty() ||
                // A mark tapped offline waits in unsent_marks.json for the next sync.
                (unsentMarks?.holdsUnsynced() ?: dataCache.loadUnsentMarks().isNotEmpty()),
            holidays = prefs.holidayOverridesAwaitingUpload.isNotEmpty(),
            // Asked from the main thread: built there, they would read and decode their file on it.
            penPals = withContext(Dispatchers.IO) { penPals.get().hasUnsentChanges },
            clubs = !demo.isSignedIn() && withContext(Dispatchers.IO) { clubs.get().hasUnsentChanges },
            display = synced.enabled && (display.scheduleDisplay.hasUnsentChanges || display.homeLayout.hasUnsentChanges),
        )
        return signOutLosses(edits, synced, importedClassTables.load().hasImportedClassTables, unconfirmed)
    }
}
