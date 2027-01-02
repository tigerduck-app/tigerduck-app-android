package org.ntust.app.tigerduck.push

import okhttp3.Call
import okhttp3.RequestBody
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/** The backend's sync snapshot and change feed, relative to its base (`…/v4`), for [SyncApiClient]. */
internal interface SyncApi {

    @GET("sync/revision")
    fun revision(@Header("Authorization") auth: String): Call

    @GET("sync")
    fun changes(
        @Header("Authorization") auth: String,
        @Query("since_revision", encoded = true) sinceRevision: Long,
    ): Call

    @GET("sync/full")
    fun full(@Header("Authorization") auth: String): Call

    /** Whether this device applied a `sync` or `sync/full` answer: `result`, and `code` for a failure. */
    @POST("sync/applied")
    fun applied(@Header("Authorization") auth: String, @Body report: Map<String, String>): Call
}

/** The backend's per-namespace settings documents, relative to its base (`…/v4`), for [SettingsDocumentApiClient]. */
@JvmSuppressWildcards
internal interface SettingsDocumentApi {

    @GET("settings/{namespace}")
    fun document(
        @Header("Authorization") auth: String,
        @Path("namespace", encoded = true) namespace: String,
    ): Call

    /** [payload] is `schema_version`, `document` and `base_revision`, left out when null. */
    @PUT("settings/{namespace}")
    fun putDocument(
        @Header("Authorization") auth: String,
        @Path("namespace", encoded = true) namespace: String,
        @Body payload: RequestBody,
    ): Call
}
