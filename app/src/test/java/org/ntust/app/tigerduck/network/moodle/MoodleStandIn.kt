package org.ntust.app.tigerduck.network.moodle

import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.ntust.app.tigerduck.shared.account.SignInSeries
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A stand-in Moodle for the key checks: a site info per lookup, one course's contents and any file
 * by its URL. What reached it is in [sent].
 */
internal class MoodleStandIn(var token: String = "0f3a9c51d2e84b7a9c0d1e2f3a4b5c6d") {
    val sent = CopyOnWriteArrayList<Request>()

    /** Each site info lookup's `userprivateaccesskey`, in order, the last one for any more; null fails the lookup. */
    var keys: List<String?> = listOf("K3YVALUE")

    var contents = "[]"

    /** Runs before a web-service [function]'s answer, on the call's own thread. */
    var beforeAnswer: (function: String) -> Unit = {}

    /** Files and pages by URL; any other is a 404. */
    var pages: Map<String, (Request) -> Response> = emptyMap()

    val series = SignInSeries()
    var renewals = 0

    private var lookups = 0

    fun calls(function: String): Int = sent.count { it.url.queryParameter("wsfunction") == function }

    val siteInfos: Int get() = calls(MoodleWebservice.SITE_INFO_FUNCTION)

    fun sentTo(url: String): Int = sent.count { it.url.toString() == url }

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        sent += request
        val function = request.url.queryParameter("wsfunction") ?: return@addInterceptor pages[request.url.toString()]
            ?.invoke(request) ?: answer(request, 404, "text/html", "<html></html>".toByteArray())
        val key = if (function == MoodleWebservice.SITE_INFO_FUNCTION) synchronized(this) { keys[minOf(lookups++, keys.size - 1)] } else null
        beforeAnswer(function)
        val form = request.body as FormBody
        when {
            (0 until form.size).none { form.name(it) == "wstoken" && form.value(it) == token } ->
                json(request, """{"exception": "moodle_exception", "errorcode": "invalidtoken"}""")
            function == MoodleCourseApi.CONTENTS_FUNCTION -> json(request, contents)
            function != MoodleWebservice.SITE_INFO_FUNCTION -> json(request, "{}")
            key == null -> answer(request, 500, "text/html", "<html>busy</html>".toByteArray())
            else -> json(
                request,
                """{"userid": 42, "functions": [{"name": "${MoodleCourseApi.CONTENTS_FUNCTION}"}], "userprivateaccesskey": "$key"}""",
            )
        }
    }.build()

    private fun json(request: Request, body: String) = answer(request, 200, "application/json", body.toByteArray())

    val webservice = MoodleWebservice(
        { client },
        object : MoodleWebservice.TokenSource {
            override fun stored() = token
            override suspend fun renew(rejected: String?): String = token.also { renewals++ }
        },
        currentSignIn = { series.current },
    )

    val api = LiveMoodleCourseApi(webservice)

    companion object {
        fun answer(request: Request, code: Int, type: String, bytes: ByteArray, location: String? = null): Response = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("")
            .apply { location?.let { header("Location", it) } }
            .body(bytes.toResponseBody(type.toMediaType()))
            .build()
    }
}
