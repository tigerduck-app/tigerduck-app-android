package org.ntust.app.tigerduck.crash

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.ntust.app.tigerduck.network.BackendServices
import org.ntust.app.tigerduck.shared.account.SignIn
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST

/** The backend's crash uploads, relative to its base (`docs/api-v4.md`, "POST /crashes"). */
internal interface CrashApi {
    @POST("crashes")
    fun upload(@Header("Authorization") auth: String, @Body body: RequestBody): Call

    @POST("crashes/anonymous")
    fun uploadAnonymous(@Body body: RequestBody): Call
}

/**
 * Sends [CrashUploads]' two uploads through [client], the app's client with the session's guard,
 * so the demo's interceptor refuses both before they leave the phone, at the backend [base] names
 * as each goes. The signed-in one takes its header from [authHeader], the token manager's, and the
 * anonymous one goes with none. Each body is the reports' JSON and nothing else.
 */
internal class CrashApiClient(
    client: OkHttpClient,
    private val base: () -> String,
    private val authHeader: suspend (SignIn) -> String,
) : CrashSender {

    private val api = BackendServices(CrashApi::class.java, client)
    private val jsonType = "application/json".toMediaType()

    override suspend fun signedIn(reports: List<CrashReport>, signIn: SignIn): Int = withContext(Dispatchers.IO) {
        val header = authHeader(signIn)
        val body = JSONObject().put("reports", array(reports))
        api.at(base()).upload(header, body.toString().toRequestBody(jsonType)).execute().use { it.code }
    }

    override suspend fun anonymous(deviceId: String, secret: String, reports: List<CrashReport>): Int = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("device_id", deviceId)
            .put("device_secret", secret)
            .put("reports", array(reports.map(CrashReport::anonymous)))
        api.at(base()).uploadAnonymous(body.toString().toRequestBody(jsonType)).execute().use { it.code }
    }

    private fun array(reports: List<CrashReport>) = JSONArray().apply { reports.forEach { put(it.toJson()) } }
}
