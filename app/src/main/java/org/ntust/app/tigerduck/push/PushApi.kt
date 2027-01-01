package org.ntust.app.tigerduck.push

import okhttp3.Call
import okhttp3.RequestBody
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.HTTP
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * The backend's device and sync endpoints, relative to its base, for
 * [PushApiClient]. `Authorization` is the Bearer header the client resolves
 * before the call. Paths and queries are given already encoded, as the
 * client wrote its URLs before Retrofit. A DELETE carries an empty body
 * ([org.ntust.app.tigerduck.network.EmptyBody]), as OkHttp's `delete()` did.
 */
@JvmSuppressWildcards
internal interface PushApi {

    @POST("devices/anonymous")
    fun anonymousDevice(@Body request: AnonymousDeviceRequest): Call

    @POST("devices/register")
    fun registeredDevice(@Header("Authorization") auth: String, @Body request: DeviceRegisterRequest): Call

    @HTTP(method = "DELETE", path = "devices/{deviceId}", hasBody = true)
    fun removeDevice(
        @Header("Authorization") auth: String,
        @Path("deviceId", encoded = true) deviceId: String,
        @Body empty: RequestBody,
    ): Call

    @PUT("sync/holiday-overrides/{holidayId}")
    fun holidayOverride(
        @Header("Authorization") auth: String,
        @Path("holidayId", encoded = true) holidayId: Int,
        @Body request: HolidayOverrideRequest,
    ): Call

    /** `flags`, each true or false for the calling student. */
    @GET("me/flags")
    fun flags(@Header("Authorization") auth: String): Call

    /** The forum discussions of the student's Moodle notifications, by their ids alone; see [MoodleReportRequests]. */
    @POST("moodle/reports")
    fun moodleReport(@Header("Authorization") auth: String, @Body report: Map<String, List<Map<String, Int>>>): Call

    @PATCH("devices/{deviceId}/preferences")
    fun devicePreferences(
        @Header("Authorization") auth: String,
        @Path("deviceId", encoded = true) deviceId: String,
        @Body request: UpdateDevicePreferencesRequest,
    ): Call

    @PATCH("auth/credentials")
    fun credentials(@Header("Authorization") auth: String, @Body credentials: Map<String, String?>): Call

    /** The student's departments, by kind; a kind left out keeps what the backend holds. */
    @PATCH("departments")
    fun departments(@Header("Authorization") auth: String, @Body departments: Map<String, String>): Call

    @PATCH("sync/assignments/{assignmentId}/override")
    fun assignmentOverride(
        @Header("Authorization") auth: String,
        @Path("assignmentId", encoded = true) assignmentId: Int,
        @Body override: Map<String, Any>,
    ): Call

    /** [courseKey], `client:{semester}:{course_no}`, raw, as it may hold a `/`. */
    @PATCH("sync/courses/{courseKey}/override")
    fun courseOverride(
        @Header("Authorization") auth: String,
        @Path("courseKey", encoded = true) courseKey: String,
        @Body override: Map<String, Any?>,
    ): Call

    /** The same override as [courseOverride], whose answer says whether the backend kept the field. */
    @PATCH("sync/courses/{courseKey}/override")
    fun courseIgnore(
        @Header("Authorization") auth: String,
        @Path("courseKey", encoded = true) courseKey: String,
        @Body override: Map<String, Any>,
    ): Call

    /** [body] is the JSON already written, which the upload's fingerprint was taken of. */
    @POST("sync/assignments/upload")
    fun assignmentsUpload(@Header("Authorization") auth: String, @Body body: RequestBody): Call

    @POST("sync/courses/upload")
    fun coursesUpload(@Header("Authorization") auth: String, @Body body: RequestBody): Call

    /**
     * [ageMs] the hide's age at this send, in ms (`age_ms`), or for the oldest hide [hlc] 0 in its
     * place, each null where it goes not ([org.ntust.app.tigerduck.sync.EditStamp]); [kind] `hide` or
     * `remove` (`CourseDeleteKind`), or null for none, where the backend decides from its row.
     */
    @HTTP(method = "DELETE", path = "sync/courses/{courseKey}", hasBody = true)
    fun removeCourse(
        @Header("Authorization") auth: String,
        @Path("courseKey", encoded = true) courseKey: String,
        @Body empty: RequestBody,
        @Query(AGE_MS) ageMs: Long?,
        @Query(HLC) hlc: Long?,
        @Query("kind") kind: String?,
    ): Call

    /** [semester] form-encoded already (`URLEncoder`), or null for every term; [ageMs] or [hlc] the reset's stamp, as [removeCourse]'s. */
    @HTTP(method = "DELETE", path = "sync/courses", hasBody = true)
    fun removeCourses(
        @Header("Authorization") auth: String,
        @Query("semester", encoded = true) semester: String?,
        @Body empty: RequestBody,
        @Query(AGE_MS) ageMs: Long?,
        @Query(HLC) hlc: Long?,
    ): Call
}
