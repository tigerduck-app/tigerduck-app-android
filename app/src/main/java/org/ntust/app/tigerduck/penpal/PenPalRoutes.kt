package org.ntust.app.tigerduck.penpal

import com.google.gson.JsonObject
import okhttp3.Call
import okhttp3.RequestBody
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.HTTP
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * The backend's pen pal routes, relative to its base (`…/v4`), for [PenPalClient]. `Authorization`
 * is the Bearer header the client resolves before the call. An [id] is a pairing's or a request's,
 * in lower case, and Retrofit encodes it as one segment. A pairing code and a student ID go only in
 * a JSON body, never in a path, since request paths are logged. A DELETE carries an empty body
 * ([org.ntust.app.tigerduck.network.EmptyBody]), as the other clients' do.
 */
@JvmSuppressWildcards
internal interface PenPalRoutes {

    /** [etag] is the one the last list came with, or null for none; a 304 says it still holds. */
    @GET("pen-pals")
    fun list(@Header("Authorization") auth: String, @Header("If-None-Match") etag: String?): Call

    @GET("pen-pals/{id}/class-table")
    fun classTable(@Header("Authorization") auth: String, @Path("id") id: String): Call

    @GET("pen-pals/{id}/clubs")
    fun clubs(@Header("Authorization") auth: String, @Path("id") id: String): Call

    @GET("pen-pals/{id}/assignments")
    fun assignments(@Header("Authorization") auth: String, @Path("id") id: String): Call

    /** [body] is `{"allow": {…}}`, naming only the switches it sets. */
    @PATCH("pen-pals/{id}")
    fun allow(@Header("Authorization") auth: String, @Path("id") id: String, @Body body: JsonObject): Call

    /** [block] is `true` to block the other student too, else left out. */
    @HTTP(method = "DELETE", path = "pen-pals/{id}", hasBody = true)
    fun end(@Header("Authorization") auth: String, @Path("id") id: String, @Query("block") block: Boolean?, @Body empty: RequestBody): Call

    @GET("pen-pals/link")
    fun link(@Header("Authorization") auth: String): Call

    @POST("pen-pals/link/reset")
    fun resetLink(@Header("Authorization") auth: String): Call

    @GET("pen-pals/requests")
    fun requests(@Header("Authorization") auth: String): Call

    /** [body] is `{"student_id": …}`, as for the other routes that name a student. */
    @POST("pen-pals/requests")
    fun request(@Header("Authorization") auth: String, @Body body: JsonObject): Call

    @POST("pen-pals/requests/withdraw")
    fun withdrawRequest(@Header("Authorization") auth: String, @Body body: JsonObject): Call

    @POST("pen-pals/requests/{id}/accept")
    fun acceptRequest(@Header("Authorization") auth: String, @Path("id") id: String): Call

    /** [body] may say `"block": true`, which blocks the student whether or not a request of theirs waits. */
    @POST("pen-pals/requests/refuse")
    fun refuseRequest(@Header("Authorization") auth: String, @Body body: JsonObject): Call

    @GET("pen-pals/blocks")
    fun blocks(@Header("Authorization") auth: String): Call

    @POST("pen-pals/blocks/remove")
    fun unblock(@Header("Authorization") auth: String, @Body body: JsonObject): Call

    @POST("pen-pals/reports")
    fun report(@Header("Authorization") auth: String, @Body body: JsonObject): Call

    /** [body] is `{"code": …}`, as for [ask] and [withdraw]. */
    @POST("pen-pals/codes/look")
    fun look(@Header("Authorization") auth: String, @Body body: JsonObject): Call

    @POST("pen-pals/codes/ask")
    fun ask(@Header("Authorization") auth: String, @Body body: JsonObject): Call

    @POST("pen-pals/codes/withdraw")
    fun withdraw(@Header("Authorization") auth: String, @Body body: JsonObject): Call
}
