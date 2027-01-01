package org.ntust.app.tigerduck.push

import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Call
import okhttp3.Request
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.network.BackendServices
import org.ntust.app.tigerduck.network.EmptyBody
import org.ntust.app.tigerduck.network.backend.BackendError
import org.ntust.app.tigerduck.network.backend.BackendException
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.MoodleTokenWithheldException
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.auth.guardedBy
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.network.retryAfterMs
import org.ntust.app.tigerduck.data.CourseDeleteKind
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.DeviceClocks
import org.ntust.app.tigerduck.sync.EditTime
import org.ntust.app.tigerduck.sync.SyncPolicies
import org.ntust.app.tigerduck.sync.outbox.EditFloors
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PushApiClient @Inject constructor(
    baseClient: OkHttpClient,
    private val prefs: AppPreferences,
    private val authTokenManager: AuthTokenManager,
    /** What a write's age is read by as it is sent (`age_ms`); the wall clock alone in tests. */
    private val clocks: DeviceClocks = DeviceClocks.WALL,
    uploadNews: dagger.Lazy<CourseUploadListener>? = null,
    /** Where each write's end raises the floors of the edits of its key still queued: the outbox; none in tests. */
    floors: dagger.Lazy<EditFloors>? = null,
    private val dataCache: org.ntust.app.tigerduck.data.cache.DataCache? = null, // whose courses withdrawn from go with a term's upload; none in tests
    assignmentNews: dagger.Lazy<AssignmentUploadListener>? = null,
    private val registrationMark: RegistrationMark? = null,
) {
    // Whether a write goes, as the switches stand at each read; the re-enable hold is the callers'.
    private val policies = SyncPolicies(prefs)

    private val baseUrl: String
        get() = resolveAnnouncementEndpoint(prefs).url.trimEnd('/')
    private val gson = Gson()

    // Without the session's guard: the sign-out's unregister names its backend
    // and token itself, from the debt.
    private val unguarded = baseClient.newBuilder()
        .addInterceptor { chain ->
            val builder = chain.request().newBuilder()
                .header("Accept", "application/json")
            chain.proceed(builder.build())
        }
        .build()

    private val client = unguarded.newBuilder()
        .guardedBy(authTokenManager)
        .build()

    // The endpoints, each sent through the client its call went through before Retrofit.
    private val api = BackendServices(PushApi::class.java, client)
    private val noRedirects by lazy { BackendServices(PushApi::class.java, client.newBuilder().followRedirects(false).followSslRedirects(false).build()) }
    private val deletes by lazy { BackendServices(PushApi::class.java, deleteClient) }
    private val uploads = BackendServices(PushApi::class.java) { request -> uploadCall(request) }

    // The sync writes, each in a file of its own beside this one, each aged by the device's clocks,
    // one write of a key at a time, an edit from the end of a write of its key out when it was made (FieldAges).
    private val ages = FieldAges(clocks) { floors?.get() }
    private val overrides = OverrideRequests(api, policies, { baseUrl }, ::authHeader, ages)
    private val courseSync = CourseSyncRequests(api, uploads, prefs, policies, { baseUrl }, ::authHeader, ages, uploadNews) { dataCache?.withdrawnRows?.toUpload(it) }

    /** [semester]'s courses withdrawn from, as an upload says them: none while the class table does not show them. */
    internal suspend fun withdrawnToUpload(semester: String): List<Course>? =
        if (prefs.showWithdrawnCourses.value) dataCache?.withdrawnRows?.toUpload(semester) else emptyList()

    private val assignmentUploads = AssignmentUploads(api, prefs, policies, { baseUrl }, ::authHeader, assignmentNews)

    private val departmentUpload = DepartmentUpload(api, prefs, policies, { baseUrl }, ::authHeader)

    /** The student's own department, when it changed and the class table syncs; see [DepartmentUpload.upload]. */
    suspend fun uploadDepartment(name: String, signIn: SignIn) = departmentUpload.upload(name, signIn)

    /** Which course announcements the student's own Moodle notifications name, for the backend to read. */
    internal val moodleReports = MoodleReportRequests(api, { baseUrl }, authTokenManager::heldAuthHeader)

    /** The time of an edit made now, by the clocks the writes read their ages by: for a caller's own adds. */
    internal fun editedNow(): EditTime = clocks.now()

    /**
     * The Bearer Authorization header of a request of [signIn]'s, signing in
     * first when there is no session. Without one, or once [signIn] has ended,
     * it throws [NotSignedInException] and the request is not sent.
     */
    private suspend fun authHeader(signIn: SignIn): String = authTokenManager.requireAuthHeader(signIn)

    /**
     * Register the device with no account attached.
     *
     * Unauthenticated by design — there is no session yet. Deliberately does
     * not send an Authorization header even if one happens to exist: the
     * signed-in path is [register], and mixing the two would create a second,
     * unlinked row for a device that already has one. A refusal is a [BackendException].
     */
    suspend fun registerAnonymous(req: AnonymousDeviceRequest): Unit =
        withContext(Dispatchers.IO) {
            api.at(baseUrl).anonymousDevice(req).execute().use { response ->
                if (!response.isSuccessful) {
                    throw BackendException(
                        BackendError.of(response),
                        "anonymous register failed: HTTP ${response.code} ${response.body.string()}",
                    )
                }
            }
        }

    suspend fun register(req: DeviceRegisterRequest, signIn: SignIn): DeviceRegisterResponse =
        withContext(Dispatchers.IO) {
            val service = api.at(baseUrl)
            service.registeredDevice(authHeader(signIn), req).execute().use { response ->
                val text = response.body.string()
                if (!response.isSuccessful) {
                    throw PushApiException("register failed: HTTP ${response.code} $text", response.code, response.retryAfterMs())
                }
                // Gson throws JsonSyntaxException on "" instead of returning
                // null, so the null branch alone wouldn't surface our message.
                if (text.isBlank()) throw PushApiException("register: empty body")
                gson.fromJson(text, DeviceRegisterResponse::class.java)
                    ?: throw PushApiException("register: empty body")
            }
        }

    /**
     * Deletes this device's row as the account that signed out, with [accessToken] from the
     * session it left, at [base], the backend that issued it, and gives the HTTP status. The
     * sign-out's unregister runs after the tokens are wiped, and a session looked up now could be
     * the next account's, or its sign-in, whose row the DELETE would remove; and the endpoint
     * setting may name another host by now. Throws [java.io.IOException] when no reply came back,
     * and [UnregisterHeldBack] when [mayDepart], asked right before the request goes, says no.
     */
    suspend fun deleteDevice(
        base: String,
        deviceId: String,
        accessToken: String,
        mayDepart: () -> Boolean = { true },
    ): Int = withContext(Dispatchers.IO) {
        if (!mayDepart()) throw UnregisterHeldBack()
        // DELETE /devices/{client_device_id}, scoped to the authed user
        // (matches iOS + the server). `deviceId` is PushIdentity.uuid().
        deletes.at(base).removeDevice("Bearer $accessToken", deviceId, EmptyBody).execute().use { response -> response.code }
    }

    // A sign-in of the same student waits for the sign-out's unregister, so its
    // DELETE gives up within a bound; and it is retried by its own debt, never
    // sent again by OkHttp on its own.
    internal val deleteClient: OkHttpClient by lazy {
        unguarded.newBuilder()
            .retryOnConnectionFailure(false)
            .callTimeout(DELETE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    /** One holiday's choice, with the backend's answer; see [OverrideRequests.putHoliday]. */
    suspend fun putHolidayOverrideAnswered(holidayId: Int, notify: Boolean, signIn: SignIn, madeAt: EditTime?): WriteAnswer =
        overrides.putHoliday(holidayId, notify, signIn, madeAt)

    suspend fun updateDevicePreferences(
        deviceId: String,
        signIn: SignIn,
        serverPushEnabled: Boolean? = null,
        syncCourses: Boolean? = null,
        syncCourseColors: Boolean? = null,
        syncCourseNames: Boolean? = null,
        syncAssignments: Boolean? = null,
        syncAssignmentReminders: Boolean? = null,
        syncLiveActivity: Boolean? = null,
        cloudSyncEnabled: Boolean? = null,
        notificationPermission: String? = null,
        locale: String? = null,
        bulletinPushEnabled: Boolean? = null,
        penPalPushEnabled: Boolean? = null,
    ): DevicePreferencesResponse = updateDevicePreferences(
        deviceId, signIn,
        UpdateDevicePreferencesRequest(
            serverPushEnabled = serverPushEnabled,
            syncCourses = syncCourses,
            syncCourseColors = syncCourseColors,
            syncCourseNames = syncCourseNames,
            syncAssignments = syncAssignments,
            syncAssignmentReminders = syncAssignmentReminders,
            syncLiveActivity = syncLiveActivity,
            cloudSyncEnabled = cloudSyncEnabled,
            notificationPermission = notificationPermission,
            locale = locale,
            bulletinPushEnabled = bulletinPushEnabled,
            penPalPushEnabled = penPalPushEnabled,
        ),
    )

    /** Sends [payload], a body built whole, as [COURSE_SYNC_OFF] is; the guard and the answer are the same. */
    suspend fun updateDevicePreferences(
        deviceId: String,
        signIn: SignIn,
        payload: UpdateDevicePreferencesRequest,
    ): DevicePreferencesResponse = withContext(Dispatchers.IO) {
        // Guards updateCloudSyncEnabled and updateSyncPreferences, which
        // have no fdroid check of their own — see preferencesPatchBlockedOnFdroid.
        // Never trips for the locale-only call (syncLocalePreference), the notification
        // permission's (NotificationPermissionReport), on every flavor, or for
        // updateServerPushOptOut's PATCH, which already refuses itself
        // before ever reaching here.
        if (preferencesPatchBlockedOnFdroid(payload)) {
            throw PushApiException("updateDevicePreferences refused: fdroid cannot change sync or push preferences")
        }
        val call = api.at(baseUrl).devicePreferences(authHeader(signIn), deviceId, payload)
        val (answer, text) = try {
            call.execute().use { it to it.body.string() }
        } catch (e: java.io.IOException) {
            registrationMark?.lapse() // The backend may have taken it (#1051).
            throw e
        }
        if (!answer.isSuccessful) {
            registrationMark?.lapse()
            throw PushApiException("updateDevicePreferences failed: HTTP ${answer.code} $text")
        }
        if (text.isBlank()) throw PushApiException("updateDevicePreferences: empty body")
        gson.fromJson(text, DevicePreferencesResponse::class.java)
            ?: throw PushApiException("updateDevicePreferences: empty body")
    }

    suspend fun updateCredentials(
        moodleToken: String,
        signIn: SignIn,
        moodlePrivateToken: String? = null,
    ) = withContext(Dispatchers.IO) {
        val backend = baseUrl.also(MoodleTokenWithheldException::check) // One backend, checked and sent to.
        val payload = mapOf(
            "moodle_token" to moodleToken,
            "moodle_private_token" to moodlePrivateToken.takeUnless { resolveAnnouncementEndpoint(prefs).overrideApplied },
        )
        val service = (if (MoodleTokenWithheldException.followsNoRedirect) noRedirects else api).at(backend)
        service.credentials(authHeader(signIn), payload).execute().use { response ->
            if (!response.isSuccessful) {
                throw PushApiException("updateCredentials failed: HTTP ${response.code}", response.code, response.retryAfterMs())
            }
        }
    }

    /**
     * One assignment's mark, with the backend's answer, while [allowed], its caller's gate (a queue's
     * re-enable check), lets it go; see [OverrideRequests.patchMark]. Use Local's own marks, which
     * resolve that check, have no gate but the switch.
     */
    suspend fun patchAssignmentOverrideAnswered(
        assignmentId: Int, localStatus: String, signIn: SignIn, madeAt: EditTime?, allowed: () -> Boolean = { true },
    ): WriteAnswer = overrides.patchMark(assignmentId, localStatus, signIn, madeAt, allowed)

    /** One course's color, or its name in [locale], with the backend's answer; see [OverrideRequests.patchCourse]. */
    suspend fun patchCourseOverrideAnswered(
        target: CourseRef, signIn: SignIn, colorHex: String? = null, customName: String? = null, locale: String? = null,
        allowed: () -> Boolean = { true }, madeAt: EditTime? = null,
    ): WriteAnswer = overrides.patchCourse(target, signIn, colorHex, customName, locale, allowed, madeAt)

    /** An automatic color of a course, stamped [hlc]; see [OverrideRequests.fillColor]. */
    suspend fun fillCourseColor(target: CourseRef, colorHex: String, hlc: Long, signIn: SignIn, allowed: () -> Boolean): WriteAnswer =
        overrides.fillColor(target, colorHex, hlc, signIn, allowed)

    /** Whether a course's assignments are ignored, with the backend's answer, while [allowed] lets it go; see [OverrideRequests.patchIgnore]. */
    suspend fun patchCourseIgnoreAnswered(
        target: CourseRef, ignore: Boolean?, moodleCourseId: Int?, signIn: SignIn, madeAt: EditTime?, allowed: () -> Boolean = { true },
    ): WriteAnswer = overrides.patchIgnore(target, ignore, moodleCourseId, signIn, madeAt, allowed)

    /** The assignment list, when it is due and assignments sync; see [AssignmentUploads.upload]. */
    suspend fun uploadAssignments(assignments: List<Assignment>, signIn: SignIn) = assignmentUploads.upload(assignments, signIn)

    /**
     * The course upload's call, with a deadline for the whole of it. PendingCourseAdds holds its
     * send lock through the upload, and a course delete or term reset waits on that lock: the
     * client's per-read timeouts alone would let an answer trickled in byte by byte hold it.
     */
    internal fun uploadCall(request: Request): Call =
        client.newCall(request).apply { timeout().timeout(UPLOAD_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS) }

    companion object {
        /** See [uploadCall]: longer than any upload of a term's courses takes. */
        const val UPLOAD_CALL_TIMEOUT_SECONDS = 60L
    }

    /** [uploadCoursesAnswered]'s course numbers settled: see [CourseSyncRequests.uploadCoursesAnswered]. */
    suspend fun uploadCourses(
        courses: List<Course>, semester: String, signIn: SignIn, forceKeys: List<String> = emptyList(), resend: Boolean = false,
        rosterTerms: List<String> = emptyList(), addedAt: Map<String, EditTime> = emptyMap(),
    ): List<String>? = uploadCoursesAnswered(courses, semester, signIn, forceKeys, resend, rosterTerms, addedAt)?.settled

    /** See [CourseSyncRequests.uploadCoursesAnswered]. */
    suspend fun uploadCoursesAnswered(
        courses: List<Course>, semester: String, signIn: SignIn, forceKeys: List<String> = emptyList(), resend: Boolean = false,
        rosterTerms: List<String> = emptyList(), addedAt: Map<String, EditTime> = emptyMap(),
    ): CourseUploadAnswer? = courseSync.uploadCoursesAnswered(courses, semester, signIn, forceKeys, resend, rosterTerms, addedAt)

    /** See [CourseSyncRequests.serverDropped]. */
    suspend fun serverDropped(semester: String, courseNos: Collection<String>) = courseSync.serverDropped(semester, courseNos)

    /** A course's delete, with the backend's answer; see [CourseSyncRequests.deleteCourse]. */
    suspend fun deleteCourseAnswered(courseKey: String, signIn: SignIn, hiddenAt: EditTime?, kind: CourseDeleteKind? = null): WriteAnswer =
        courseSync.deleteCourse(courseKey, signIn, hiddenAt, kind)

    /** A term's reset, or every term's, with the backend's answer; see [CourseSyncRequests.deleteAllCourses]. */
    suspend fun deleteAllCoursesAnswered(semester: String?, signIn: SignIn, resetAt: EditTime?): WriteAnswer =
        courseSync.deleteAllCourses(semester, signIn, resetAt)
}

/**
 * Whether a `PATCH .../preferences` [request] must be refused before it ever
 * reaches the network, because [flavor] can never honor a sync- or
 * push-preference change regardless of what the caller believes.
 *
 * `locale` is deliberately excluded from the fields checked below:
 * [PushRegistrationService.syncLocalePreference] calls
 * [PushApiClient.updateDevicePreferences] with only that field set, on every
 * flavor including fdroid, and must keep working — a locale-only request
 * always reads as not blocked, regardless of [flavor].
 *
 * [flavor] defaults to [BuildConfig.FLAVOR] for the one production call
 * site, [PushApiClient.updateDevicePreferences]. Tests pass it explicitly,
 * for the same reason
 * [org.ntust.app.tigerduck.data.preferences.effectiveCloudSyncEnabled] does:
 * [PushApiClient] can't be constructed on the plain JVM this module's tests
 * run on (real OkHttp / [org.ntust.app.tigerduck.data.preferences.AppPreferences]
 * dependencies, and this module has neither Robolectric nor a mocking
 * library), so this pure function is what a unit test exercises.
 */
internal fun preferencesPatchBlockedOnFdroid(
    request: UpdateDevicePreferencesRequest,
    flavor: String = BuildConfig.FLAVOR,
): Boolean {
    val changesAPreference = request.serverPushEnabled != null ||
        request.cloudSyncEnabled != null ||
        request.syncCourses != null ||
        request.syncCourseColors != null ||
        request.syncCourseNames != null ||
        request.syncAssignments != null ||
        request.syncAssignmentReminders != null ||
        request.syncLiveActivity != null ||
        request.bulletinPushEnabled != null ||
        request.penPalPushEnabled != null
    return changesAPreference && flavor.equals("fdroid", ignoreCase = true)
}

private const val DELETE_TIMEOUT_SECONDS = 20L

/** A sign-out's device unregister not sent, as its caller said right before it would go. */
class UnregisterHeldBack : java.io.IOException("unregister held back")
