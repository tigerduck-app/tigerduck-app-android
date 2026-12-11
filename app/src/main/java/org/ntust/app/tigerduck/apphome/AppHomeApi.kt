package org.ntust.app.tigerduck.apphome

import okhttp3.Call
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Query

/** What the portal sets for the app's Home, relative to the backend's base, for [AppHomeStore]. */
internal interface AppHomeApi {

    /**
     * The greeting rules for [platform] at [appVersion], and the default icon order. No sign-in, as a
     * signed-out device greets too. [etag] is the one the stored answer came with, or null for none;
     * a 304 says it still holds.
     */
    @GET("app-home")
    fun appHome(
        @Query("platform") platform: String,
        @Query("app_version") appVersion: String,
        @Header("Accept") accept: String,
        @Header("If-None-Match") etag: String?,
    ): Call
}
