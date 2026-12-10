package org.ntust.app.tigerduck.coursechanges

import com.google.gson.JsonObject
import okhttp3.Call
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Query

/** The course changes of the backend's current term, relative to its base, for [CourseChangeStore]. */
internal interface CourseChangeApi {

    /**
     * The whole term, as the apps released before 4.2.0 ask and F-Droid still does, without a
     * session. [kinds] lists the kinds beyond the first five this build reads, which the feed
     * otherwise sends as notes (ADR 0031); its comma goes as it is, as the iPhone sends it. [etag]
     * is the one the stored feed came with, or null for none; a 304 says it still holds.
     */
    @GET("calendar/course-changes")
    fun courseChanges(
        @Query("kinds", encoded = true) kinds: String,
        @Header("Accept") accept: String,
        @Header("If-None-Match") etag: String?,
    ): Call

    /**
     * The changes of the courses [body] lists, with the session (`docs/api-v4.md` 28a): `{term,
     * kinds, courses, version?}`, the courses in the body, where the request log does not see them.
     * A `version` that still holds is answered `unchanged`.
     */
    @POST("calendar/course-changes")
    fun listed(
        @Header("Authorization") auth: String,
        @Header("Accept") accept: String,
        @Body body: JsonObject,
    ): Call
}
