package org.ntust.app.tigerduck.evaluation

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.auth.guardedBy
import org.ntust.app.tigerduck.auth.retryingAfterRelogin
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.BackendServices
import org.ntust.app.tigerduck.network.backend.BackendError
import org.ntust.app.tigerduck.network.backend.BackendException
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.shared.account.SignIn
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** A page the app could not read, or a form the rules do not fully list, as `POST /course-evaluations/reports` takes it. */
data class EvaluationReport(
    val kind: Kind,
    val term: EvaluationTerm,
    val problems: List<String>,
    /** The page redacted ([EvaluationRedaction]): never the school's own. */
    val page: String,
    val rulesEtag: String?,
    val platform: String,
    val appVersion: String,
) {
    enum class Kind(val wire: String) { LIST("list"), FORM("form"), UNKNOWN_FORM("unknown_form") }

    /** The body as the backend reads it; `rules_etag` left out for the built-in rules. */
    fun json(): String = JSONObject()
        .put("kind", kind.wire)
        .put("term", term.raw)
        .put("problems", JSONArray(problems))
        .put("page", page)
        .apply { rulesEtag?.let { put("rules_etag", it) } }
        .put("platform", platform)
        .put("app_version", appVersion)
        .toString()
}

/**
 * The backend's course evaluation routes (`docs/api-v4.md` on tigerduck-backend): the captcha's
 * reader and the reports with the account's session, the rules without one. Only the captcha's
 * image and a redacted page leave the phone; the answers stay on it and go to the school alone.
 */
interface EvaluationBackend {
    /**
     * The captcha's four digits, or null when the reader is not sure of every digit. Throws when the
     * backend reads nothing: it is down, or the account has used its reads (429).
     */
    suspend fun readCaptcha(png: ByteArray, signIn: SignIn): String?

    /** The rules at [base], unauthenticated, revalidated with [etag]; throws on any failure. */
    suspend fun rules(base: String, etag: String?): RulesAnswer

    /** Sends [report]; a refusal throws a [BackendException] with its status. */
    suspend fun report(report: EvaluationReport, signIn: SignIn)
}

@JvmSuppressWildcards
internal interface EvaluationRoutes {
    @POST("course-evaluations/captcha")
    fun captcha(@Header("Authorization") auth: String, @Body png: RequestBody): Call

    @GET("course-evaluations/rules")
    fun rules(@Header("If-None-Match") etag: String?): Call

    @POST("course-evaluations/reports")
    fun report(@Header("Authorization") auth: String, @Body body: RequestBody): Call
}

/**
 * [EvaluationBackend] over HTTP, built as [org.ntust.app.tigerduck.penpal.PenPalClient] is: the base
 * read on each call, the header from [AuthTokenManager.requireAuthHeader], the session guard, no
 * redirect followed and no HTTP cache, and a session the backend refuses signed in again once. As
 * the iPhone's `CourseEvaluationCaptchaClient`, `CourseEvaluationRulesStore.fetch` and
 * `CourseEvaluationReports`. Nothing here logs a page, a code or a body.
 */
@Singleton
class EvaluationBackendClient internal constructor(
    baseClient: OkHttpClient,
    private val base: () -> String,
    private val authHeader: suspend (SignIn) -> String,
    private val relogin: suspend (SignIn) -> Boolean,
    guard: (OkHttpClient.Builder) -> OkHttpClient.Builder,
) : EvaluationBackend {
    @Inject constructor(baseClient: OkHttpClient, prefs: AppPreferences, authTokenManager: AuthTokenManager) : this(
        baseClient,
        { resolveAnnouncementEndpoint(prefs).url },
        authTokenManager::requireAuthHeader,
        authTokenManager::signInAgain,
        { it.guardedBy(authTokenManager) },
    )

    private val client = guard(
        baseClient.newBuilder()
            .cache(null)
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("Accept", "application/json").build()) },
    ).build()

    private val captchaRoutes = BackendServices(EvaluationRoutes::class.java, client.newBuilder().callTimeout(15, TimeUnit.SECONDS).build())
    private val rulesRoutes = BackendServices(EvaluationRoutes::class.java, client.newBuilder().callTimeout(5, TimeUnit.SECONDS).build())
    private val reportRoutes = BackendServices(EvaluationRoutes::class.java, client)

    override suspend fun readCaptcha(png: ByteArray, signIn: SignIn): String? =
        session(signIn, { captchaRoutes.at(base()).captcha(it, png.toRequestBody(PNG)) }) { response ->
            val code = try {
                JSONObject(answer(response, "course evaluation captcha")).opt("code")
            } catch (_: JSONException) {
                throw IOException("course evaluation captcha: unreadable answer")
            }
            (code as? String)?.takeIf(FOUR_DIGITS::matches)
        }

    override suspend fun rules(base: String, etag: String?): RulesAnswer = withContext(Dispatchers.IO) {
        rulesRoutes.at(base).rules(etag?.takeIf { it.isNotEmpty() }).execute().use { response ->
            if (etag != null && response.code == HTTP_NOT_MODIFIED) {
                RulesAnswer.NotModified
            } else {
                RulesAnswer.Document(answer(response, "course evaluation rules"), response.header("ETag")?.takeIf { it.isNotEmpty() })
            }
        }
    }

    override suspend fun report(report: EvaluationReport, signIn: SignIn) =
        session(signIn, { reportRoutes.at(base()).report(it, report.json().toRequestBody(JSON)) }) { response ->
            answer(response, "course evaluation report")
            Unit
        }

    /** [call] with [signIn]'s session, once more after a refused session signs in again. */
    private suspend fun <T> session(signIn: SignIn, call: (auth: String) -> Call, take: (Response) -> T): T =
        retryingAfterRelogin(signIn, relogin) { pinned ->
            withContext(Dispatchers.IO) {
                val request = call(authHeader(pinned))
                // Asked again once the header is on, with nothing left to suspend on: a sign-out
                // meanwhile sends nothing.
                if (!pinned.isCurrent) throw NotSignedInException()
                request.execute().use(take)
            }
        }

    private companion object {
        const val HTTP_NOT_MODIFIED = 304
        val PNG = "image/png".toMediaType()
        val JSON = "application/json".toMediaType()
        val FOUR_DIGITS = Regex("[0-9]{4}")

        /** [response]'s body when it is a 2xx; else the backend's refusal, thrown with its status and code. */
        fun answer(response: Response, what: String): String {
            if (!response.isSuccessful) throw BackendException(BackendError.of(response), "$what failed: HTTP ${response.code}")
            return response.body.string()
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class EvaluationBackendModule {
    @Binds
    abstract fun backend(client: EvaluationBackendClient): EvaluationBackend
}
