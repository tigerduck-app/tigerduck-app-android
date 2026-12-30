package org.ntust.app.tigerduck.data.preferences

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.ntust.app.tigerduck.department.SchoolDepartment

/**
 * The school account's keys in `tigerduck_prefs`. Each writes only with a sign-in ([AccountKey]);
 * [AppPreferences] holds the raw file, and `clearSyncStamps` and the sign-out's other clearings
 * take the keys off it.
 */
class SchoolKeys internal constructor(
    private val prefs: SharedPreferences,
    onSchoolDataSynced: (Long) -> Unit,
) {
    /**
     * The re-enable check's categories waiting for the user's answer, and until it comes what
     * every sync leaves alone; see `ReenableCheck`.
     */
    val pendingConflictCategories = AccountKey<Set<String>>(
        read = { prefs.getStringSet("pendingConflictCategories", emptySet()) ?: emptySet() },
        write = { prefs.edit().putStringSet("pendingConflictCategories", it).apply() },
        empty = emptySet(),
    )

    /**
     * The re-enable check's categories, named as in [pendingConflictCategories],
     * whose data a full sync has applied on this phone for the signed-in
     * account. Only these are marked for the check when switched back on: for
     * any other, the phone holds none of the account's data to compare. Added
     * to by `HomeBackendSync.pull`, filled by `DataMigration.migrate3to4`, and
     * cleared at sign-out by [AppPreferences.clearSyncStamps].
     */
    val syncedCategories = AccountKey<Set<String>>(
        read = { prefs.getStringSet("syncedCategories", emptySet()) ?: emptySet() },
        write = { prefs.edit().putStringSet("syncedCategories", it).apply() },
        empty = emptySet(),
    )

    /**
     * The backend's clock (`server_hlc`) of the last snapshot Home's full sync took the course list
     * from, 0 before one of this build's: a reset of every term stamped later is news to this phone
     * ([org.ntust.app.tigerduck.push.BackendSyncResult.isCoursesResetNew]). Cleared at sign-out by
     * [AppPreferences.clearSyncStamps].
     */
    val coursesTakenHlc = AccountKey(
        read = { prefs.getLong("coursesTakenHlc", 0L) },
        write = { prefs.edit().putLong("coursesTakenHlc", it).apply() },
        empty = 0L,
    )

    /**
     * Whether a full sync has taken the signed-in account's assignment marks
     * on this phone, or an older build sent them up as its first sync, so the
     * marks have synced here before (LWW D13): no first sync queues them as
     * the oldest again. Cleared at sign-out by [AppPreferences.clearSyncStamps].
     * Turning sync off keeps it: turning it back on marks the category for
     * the re-enable check, and syncs leave the marks alone until that is
     * settled.
     */
    val assignmentMarksSyncedOnce = AccountKey(
        read = { prefs.getBoolean("assignmentMarksSyncedOnce", false) },
        write = { prefs.edit().putBoolean("assignmentMarksSyncedOnce", it).apply() },
        empty = false,
    )

    /** When the school session last signed in, epoch ms; `NtustSessionManager` dates its cookies by it. */
    val ssoLoginTimestamp = AccountKey(
        read = { prefs.getLong("ssoLoginTimestamp", 0L) },
        write = { prefs.edit().putLong("ssoLoginTimestamp", it).apply() },
        empty = 0L,
    )

    /**
     * When Moodle last answered a whole round of assignments, epoch ms; 0
     * for never, or not since the last sign-out. The age of what Home, the
     * class table and the calendar show, and what the background worker
     * measures its assignment refresh against — see
     * [org.ntust.app.tigerduck.ui.RefreshPolicies]. Read through
     * [AppPreferences.schoolDataSyncedAtMs], the flow that follows this.
     */
    val schoolDataSyncedAtMs = AccountKey(
        read = { prefs.getLong("schoolDataSyncedAtMs", 0L) },
        write = {
            prefs.edit().putLong("schoolDataSyncedAtMs", it).apply()
            onSchoolDataSynced(it)
        },
        empty = 0L,
    )

    /**
     * The assignment list the backend last accepted from this phone, as a
     * fingerprint, and when; see `push.UploadLedger`. Forgotten at sign-out
     * by [AppPreferences.clearSyncStamps] and when a sync switch comes back on
     * by [AppPreferences.forgetUploads].
     */
    val assignmentsUploadFingerprint = AccountKey<String?>(
        read = { prefs.getString("assignmentsUploadFingerprint", null) },
        write = { prefs.edit().putString("assignmentsUploadFingerprint", it).apply() },
        empty = null,
    )

    val assignmentsUploadedAtMs = AccountKey(
        read = { prefs.getLong("assignmentsUploadedAtMs", 0L) },
        write = { prefs.edit().putLong("assignmentsUploadedAtMs", it).apply() },
        empty = 0L,
    )

    private val _departmentShown = MutableStateFlow(readDepartment())

    /** [department], for the pages that show it. */
    val departmentShown: StateFlow<SchoolDepartment?> = _departmentShown.asStateFlow()

    /**
     * The student's own department as the school last named it, and when it was asked; see
     * `SchoolDepartmentRefresh`. Cleared at sign-out by [AppPreferences.forgetSchoolChoices].
     */
    val department = AccountKey<SchoolDepartment?>(
        read = ::readDepartment,
        write = {
            val edit = prefs.edit()
            if (it == null) {
                edit.remove("schoolDepartment").remove("schoolDepartmentCheckedAtMs").remove("schoolDepartmentConfirmed")
            } else {
                edit.putString("schoolDepartment", it.name).putLong("schoolDepartmentCheckedAtMs", it.checkedAtMs)
                    .putBoolean("schoolDepartmentConfirmed", it.confirmed)
            }
            edit.apply()
            _departmentShown.value = it
        },
        empty = null,
    )

    private fun readDepartment(): SchoolDepartment? {
        val checkedAt = prefs.getLong("schoolDepartmentCheckedAtMs", 0L).takeIf { it > 0 } ?: return null
        return SchoolDepartment(prefs.getString("schoolDepartment", null), checkedAt, prefs.getBoolean("schoolDepartmentConfirmed", false))
    }

    /** The department the backend last accepted from this phone, as a fingerprint; see `push.DepartmentUpload`. */
    val departmentUploadFingerprint = AccountKey<String?>(
        read = { prefs.getString("departmentUploadFingerprint", null) },
        write = { prefs.edit().putString("departmentUploadFingerprint", it).apply() },
        empty = null,
    )

    /** When the background worker last synced with the backend, epoch ms. */
    val backgroundOverridesSyncedAtMs = AccountKey(
        read = { prefs.getLong("backgroundOverridesSyncedAtMs", 0L) },
        write = { prefs.edit().putLong("backgroundOverridesSyncedAtMs", it).apply() },
        empty = 0L,
    )

    /**
     * When the background worker last refreshed the timetable, epoch ms. Its
     * own clock, unlike assignments': only the worker reads it, and only if
     * the class table asks for background refreshes.
     */
    val backgroundCoursesSyncedAtMs = AccountKey(
        read = { prefs.getLong("backgroundCoursesSyncedAtMs", 0L) },
        write = { prefs.edit().putLong("backgroundCoursesSyncedAtMs", it).apply() },
        empty = 0L,
    )

    /**
     * The term the background worker last fetched courses in, by the app's clock; null before the
     * first. Its first run in another term fetches that term's courses.
     */
    val backgroundCoursesTerm = AccountKey<String?>(
        read = { prefs.getString("backgroundCoursesTerm", null) },
        write = { prefs.edit().putString("backgroundCoursesTerm", it).apply() },
        empty = null,
    )

    /** Semester the user last viewed in the class table. Null until first pick. */
    val classTableSelectedSemester = AccountKey<String?>(
        read = { prefs.getString("classTableSelectedSemester", null) },
        write = { value ->
            val editor = prefs.edit()
            if (value == null) editor.remove("classTableSelectedSemester")
            else editor.putString("classTableSelectedSemester", value)
            editor.apply()
        },
        empty = null,
    )

    /**
     * The building the empty-classroom finder last showed at the user's pick, by the booking
     * site's code (e.g. "TR"). Null until the first pick; cleared at sign-out, so the next
     * account opens on its own building.
     */
    val emptyClassroomBuilding = AccountKey<String?>(
        read = { prefs.getString("emptyClassroomBuilding", null) },
        write = { value ->
            val editor = prefs.edit()
            if (value == null) editor.remove("emptyClassroomBuilding")
            else editor.putString("emptyClassroomBuilding", value)
            editor.apply()
        },
        empty = null,
    )

    /**
     * The grades the student picked for courses the school has not graded: `ManualGrade.raw` by
     * `CourseGrade.manualGradeKey`, each an entry `key=grade` of the set. On this phone alone: no sync
     * or upload reads it. Cleared at sign-out by [AppPreferences.forgetSchoolChoices].
     */
    val manualGrades = AccountKey<Map<String, String>>(
        read = {
            prefs.getStringSet("manualGrades", emptySet()).orEmpty()
                .associate { it.substringBeforeLast('=') to it.substringAfterLast('=') }
        },
        write = { picks ->
            val editor = prefs.edit()
            if (picks.isEmpty()) editor.remove("manualGrades")
            else editor.putStringSet("manualGrades", picks.mapTo(mutableSetOf()) { (key, grade) -> "$key=$grade" })
            editor.apply()
        },
        empty = emptyMap(),
    )
}
