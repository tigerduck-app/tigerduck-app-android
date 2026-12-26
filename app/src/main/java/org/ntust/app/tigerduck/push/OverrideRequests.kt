package org.ntust.app.tigerduck.push

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.network.BackendServices
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.EditTime
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.sync.SyncField
import org.ntust.app.tigerduck.sync.SyncPolicies

/**
 * The four edits of one field each that go up one at a time: a holiday's choice, an assignment's
 * mark, a course's color or name, and whether a course's assignments are ignored. For
 * [PushApiClient], which keeps each as a method of its own under its own name: the callers that
 * must go through an outbox are found by those names. Each is sent with [authHeader]'s header for
 * its sign-in, to the endpoint [baseUrl] names at the time, and answers with the backend's verdict
 * ([WriteAnswer]): [WriteAnswer.NOT_SENT] when its gate stopped it, and a refusal thrown with the
 * backend's code kept. Each goes with its stamp, read by [ages] as the request is built: the age
 * from [madeAt], the time the edit was made (or its floor), or from the end of a write of its key
 * that went out at or before then ([FieldAges]), 0 for an edit made now (null), or `hlc: 0` for the
 * oldest. Each names the fields ([SyncField]) it writes, which give its key: an assignment's, a
 * holiday's, or a course's term.
 */
internal class OverrideRequests(
    private val api: BackendServices<PushApi>,
    private val policies: SyncPolicies,
    private val baseUrl: () -> String,
    private val authHeader: suspend (SignIn) -> String,
    private val ages: FieldAges,
) {
    /**
     * Upload one holiday exception so the user's other devices agree.
     *
     * Not sent when cloud sync is off or on fdroid: the local preference has
     * already been written by then, and this call is only about agreement
     * between devices, not about whether the guard works. Sent only as
     * [signIn]: see `PendingHolidayOverrides`.
     */
    suspend fun putHoliday(holidayId: Int, notify: Boolean, signIn: SignIn, madeAt: EditTime?): WriteAnswer =
        withContext(Dispatchers.IO) {
            if (!policies.current.tigerSyncOn) return@withContext WriteAnswer.NOT_SENT
            val service = api.at(baseUrl())
            val header = authHeader(signIn)
            // Holidays have no switch of their own and no re-enable check: TigerSync is their gate.
            ages.send(
                listOf(SyncField.holiday(holidayId)), madeAt, signIn, { policies.current.tigerSyncOn },
                { service.holidayOverride(header, holidayId, HolidayOverrideRequest.of(notify, it)) },
            ) { response ->
                answerOf(response, "holiday override", WriteAnswer.NOTIFY)
            } ?: WriteAnswer.NOT_SENT
        }

    /**
     * [signIn] pins the request to that sign-in: after a sign-out it goes unsent
     * rather than with the next account's token. Not sent with the switch off, so the mark waits,
     * nor when [allowed], its caller's gate (the marks' re-enable check), says no right before it goes.
     */
    suspend fun patchMark(assignmentId: Int, localStatus: String, signIn: SignIn, madeAt: EditTime?, allowed: () -> Boolean): WriteAnswer =
        withContext(Dispatchers.IO) {
            if (!policies.current.syncs(SyncCategory.ASSIGNMENTS)) return@withContext WriteAnswer.NOT_SENT
            val payload = mapOf("local_status" to localStatus)
            val service = api.at(baseUrl())
            val header = authHeader(signIn)
            ages.send(
                listOf(SyncField.mark(assignmentId.toString())), madeAt, signIn,
                { policies.current.syncs(SyncCategory.ASSIGNMENTS) && allowed() },
                { service.assignmentOverride(header, assignmentId, payload.stampedWith(it)) },
            ) { response ->
                answerOf(response, "patchAssignmentOverride", WriteAnswer.LOCAL_STATUS)
            } ?: WriteAnswer.NOT_SENT
        }

    /**
     * PATCH the color of the course [target], or its name in [locale].
     * Not sent when TigerSync, or the switch for colors or names, is off, or
     * when [allowed] says no right before the request goes, after the header
     * is made. [signIn] pins the request to that sign-in, as [patchMark]'s is.
     */
    suspend fun patchCourse(
        target: CourseRef,
        signIn: SignIn,
        colorHex: String?,
        customName: String?,
        locale: String?,
        allowed: () -> Boolean,
        madeAt: EditTime?,
    ): WriteAnswer = withContext(Dispatchers.IO) {
        if (!policies.current.syncsOverride(color = colorHex != null, name = customName != null)) return@withContext WriteAnswer.NOT_SENT
        val course = target.named("a course override")
        val payload = listOfNotNull(colorHex?.let { "color_hex" to it }, customName?.let { "custom_name" to it }, locale?.let { "locale" to it })
            .toMap()
        val service = api.at(baseUrl())
        val header = authHeader(signIn)
        // Read once the header is made, which can renew the session and so
        // suspend: a hold the course outbox put on the kind meanwhile must
        // stop the request, which the switches above alone would let through.
        if (!allowed()) return@withContext WriteAnswer.NOT_SENT
        val fields = listOfNotNull(colorHex?.let { SyncField.color(course) }, customName?.let { SyncField.name(course, locale.orEmpty()) })
        val gate = { policies.current.syncsOverride(color = colorHex != null, name = customName != null) && allowed() }
        ages.send(fields, madeAt, signIn, gate, { service.courseOverride(header, course, payload.stampedWith(it)) }) { response ->
            answerOf(response, "patchCourseOverride")
        } ?: WriteAnswer.NOT_SENT
    }

    /**
     * PATCH the automatic color of the course [target]. It is no edit made at a time, so it goes with
     * the clock value its snapshot named ([hlc]), the same on every device, rather than an age, and
     * ends no write span that a later edit would age from. Not sent when [patchCourse]'s color would not be.
     */
    suspend fun fillColor(target: CourseRef, colorHex: String, hlc: Long, signIn: SignIn, allowed: () -> Boolean): WriteAnswer =
        withContext(Dispatchers.IO) {
            if (!policies.current.syncsOverride(color = true, name = false)) return@withContext WriteAnswer.NOT_SENT
            val course = target.named("a course color fill")
            val service = api.at(baseUrl())
            val header = authHeader(signIn)
            if (!policies.current.syncsOverride(color = true, name = false) || !allowed() || !signIn.isCurrent) return@withContext WriteAnswer.NOT_SENT
            service.courseOverride(header, course, mapOf("color_hex" to colorHex, HLC to hlc)).execute().use { answerOf(it, "fillCourseColor") }
        }

    /**
     * PATCH whether every assignment of the course [target] is ignored,
     * through the same override as its color and name. [moodleCourseId] is
     * the course's numeric Moodle id, which the backend's reminder scan
     * matches the assignments it fetches itself by. Either may be null, and
     * with neither nothing is sent; nor is it with course or assignment sync
     * off. [values][WriteAnswer.values] holds `ignore_assignments` when the
     * backend stored it, and not from a backend that predates the field and
     * drops it unread. Refused once [signIn] has ended. Not sent when [allowed], its caller's gate
     * (the assignments' re-enable check), says no right before it goes.
     */
    suspend fun patchIgnore(target: CourseRef, ignore: Boolean?, moodleCourseId: Int?, signIn: SignIn, madeAt: EditTime?, allowed: () -> Boolean): WriteAnswer =
        withContext(Dispatchers.IO) {
            if (!policies.current.sendsCourseIgnores) return@withContext WriteAnswer.NOT_SENT
            val payload = mutableMapOf<String, Any>()
            if (ignore != null) payload["ignore_assignments"] = ignore
            if (moodleCourseId != null && moodleCourseId >= 1) payload["moodle_course_id"] = moodleCourseId
            if (payload.isEmpty()) return@withContext WriteAnswer.NOT_SENT
            val course = target.named("a course ignore")
            val service = api.at(baseUrl())
            val header = authHeader(signIn)
            // The Moodle id alone, a fill-in, edits no field of ours.
            val fields = listOfNotNull(ignore?.let { SyncField.ignore(course) })
            val gate = { policies.current.sendsCourseIgnores && allowed() }
            ages.send(fields, madeAt, signIn, gate, { service.courseIgnore(header, course, payload.stampedWith(it)) }) { response ->
                answerOf(response, "patchCourseIgnore")
            } ?: WriteAnswer.NOT_SENT
        }
}
