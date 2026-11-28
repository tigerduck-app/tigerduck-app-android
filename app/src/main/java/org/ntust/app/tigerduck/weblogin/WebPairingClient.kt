package org.ntust.app.tigerduck.weblogin

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Response
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.guardedBy
import org.ntust.app.tigerduck.auth.retryingAfterRelogin
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.BackendServices
import org.ntust.app.tigerduck.network.backend.BackendError
import org.ntust.app.tigerduck.network.backend.BackendException
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.shared.account.SignIn
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST
import javax.inject.Inject
import javax.inject.Singleton

/** The app's pairing routes, relative to the backend's base (`…/v4`), for [WebPairingClient]. */
internal interface WebPairingApi {
    @POST("web-pairings/inspect")
    fun inspect(@Header("Authorization") auth: String, @Body body: Map<String, String>): Call

    @POST("web-pairings/approve")
    fun approve(@Header("Authorization") auth: String, @Body body: Map<String, String>): Call

    @POST("web-pairings/deny")
    fun deny(@Header("Authorization") auth: String, @Body body: Map<String, String>): Call
}

/**
 * A1 to A3 of the backend's web sessions (`docs/web-sessions.md`, "App routes"), each a POST of
 * `{"code"}` with the app's own TigerSync session. The code goes in the body, never in the URL, and
 * neither it nor a body is logged.
 */
@Singleton
class WebPairingClient @Inject constructor(
    private val authTokenManager: AuthTokenManager,
    private val prefs: AppPreferences,
    baseClient: OkHttpClient,
) : WebPairings {
    // Resolved per call so the API endpoint setting applies at once, as the other clients do.
    private val baseUrl: String
        get() = resolveAnnouncementEndpoint(prefs).url.trimEnd('/')

    // OkHttp may send a request again on a connection that dropped, as it does for every client:
    // A2 and A3 answer the device that decided as they did the first time, so a decision sent twice
    // is still one.
    private val client = baseClient.newBuilder()
        .cache(null)
        .guardedBy(authTokenManager)
        .build()

    private val api = BackendServices(WebPairingApi::class.java, client)

    override suspend fun inspect(code: WebLoginCode, signIn: SignIn): WebPairing =
        send(signIn) { auth -> inspect(auth, body(code)) }.use { WebPairing.parse(it.body.string()) }

    override suspend fun approve(code: WebLoginCode, signIn: SignIn): WebPairing =
        send(signIn) { auth -> approve(auth, body(code)) }.use { WebPairing.parse(it.body.string()) }

    override suspend fun deny(code: WebLoginCode, signIn: SignIn) {
        send(signIn) { auth -> deny(auth, body(code)) }.close()
    }

    private fun body(code: WebLoginCode) = mapOf("code" to code.value)

    /**
     * [call]'s answer when it is a 2xx; a refusal throws its [BackendError], read once. A refused
     * session signs in again and sends the same request once more, as the other backend calls do:
     * the refusal came before the backend read the code, so nothing was decided.
     */
    private suspend fun send(signIn: SignIn, call: WebPairingApi.(String) -> Call): Response =
        retryingAfterRelogin(signIn, authTokenManager::signInAgain) { under ->
            withContext(Dispatchers.IO) {
                val auth = authTokenManager.requireAuthHeader(under)
                val response = api.at(baseUrl).call(auth).execute()
                if (!response.isSuccessful) {
                    val error = response.use { BackendError.of(it) }
                    throw BackendException(error, "web pairing refused: HTTP ${error.status} ${error.code}")
                }
                response
            }
        }
}

/** The page's three routes are [WebPairingClient]'s; a test hands the page its own. */
@Module
@InstallIn(SingletonComponent::class)
abstract class WebPairingsModule {
    @Binds
    abstract fun webPairings(client: WebPairingClient): WebPairings
}
