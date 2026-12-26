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

/**
 * The backend's pen pal routes, relative to its base (`…/v4`), for [PenPalClient]. `Authorization`
 * is the Bearer header the client resolves before the call. An [id] is a pairing's or a code's, in
 * lower case, and Retrofit encodes it as one segment. A pairing code goes only in a JSON body, never
 * in a path, since request paths are logged. A DELETE carries an empty body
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

    @HTTP(method = "DELETE", path = "pen-pals/{id}", hasBody = true)
    fun end(@Header("Authorization") auth: String, @Path("id") id: String, @Body empty: RequestBody): Call

    @POST("pen-pals/codes")
    fun issueCode(@Header("Authorization") auth: String): Call

    @GET("pen-pals/codes/{id}")
    fun code(@Header("Authorization") auth: String, @Path("id") id: String): Call

    @POST("pen-pals/codes/{id}/accept")
    fun accept(@Header("Authorization") auth: String, @Path("id") id: String): Call

    @HTTP(method = "DELETE", path = "pen-pals/codes/{id}", hasBody = true)
    fun takeBack(@Header("Authorization") auth: String, @Path("id") id: String, @Body empty: RequestBody): Call

    /** [body] is `{"code": …}`, as for [ask], [withdraw] and [inviter]. */
    @POST("pen-pals/codes/look")
    fun look(@Header("Authorization") auth: String, @Body body: JsonObject): Call

    @POST("pen-pals/codes/ask")
    fun ask(@Header("Authorization") auth: String, @Body body: JsonObject): Call

    @POST("pen-pals/codes/withdraw")
    fun withdraw(@Header("Authorization") auth: String, @Body body: JsonObject): Call

    /** The code's owner, for the share page; the backend takes it without a session. */
    @POST("pen-pals/codes/inviter")
    fun inviter(@Body body: JsonObject): Call
}
