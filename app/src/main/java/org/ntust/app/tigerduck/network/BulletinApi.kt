package org.ntust.app.tigerduck.network

import okhttp3.Call
import org.ntust.app.tigerduck.network.model.SubscriptionListRequest
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * The backend's bulletins and bulletin subscriptions, relative to its base
 * (`…/v4`), for [BulletinApiClient]. The feed's reads take the session where the
 * build sends one (`docs/api-v4.md`, "Feed session"). A subscription's device is the Bearer
 * token's; the rules are saved as a whole list in one PUT ([subscriptionList]),
 * as `/v4` mounts no per-rule route.
 */
internal interface BulletinApi {

    // The feed's three reads ([auth] null leaves the header out: F-Droid's, which send none).

    @GET("bulletins/taxonomy")
    fun taxonomy(@Header("Authorization") auth: String?): Call

    /** [includeDeleted] is `true`, or null to leave it out. */
    @GET("bulletins")
    fun bulletins(
        @Header("Authorization") auth: String?,
        @Query("limit") limit: Int,
        @Query("cursor") cursor: Int?,
        @Query("include_deleted") includeDeleted: String?,
    ): Call

    @GET("bulletins/{id}")
    fun bulletin(@Header("Authorization") auth: String?, @Path("id", encoded = true) id: Int): Call

    @GET("bulletin-subscriptions")
    fun subscriptions(@Header("Authorization") auth: String): Call

    /** This device's rules become [list], each kept by its `client_id`. */
    @PUT("bulletin-subscriptions")
    fun subscriptionList(@Header("Authorization") auth: String, @Body list: SubscriptionListRequest): Call
}
