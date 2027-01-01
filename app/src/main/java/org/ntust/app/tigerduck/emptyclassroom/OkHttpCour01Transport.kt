package org.ntust.app.tigerduck.emptyclassroom

import android.util.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.ntust.app.tigerduck.network.isTransientStatus
import org.ntust.app.tigerduck.network.retryAfterMs
import org.ntust.app.tigerduck.util.logSummary
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * cour01 over the NTUST session's client, a call cancelled with the coroutine that waits for it.
 * [host] is the site's; [log] is where a failure is written, for the tests to read.
 */
internal class OkHttpCour01Transport(
    private val client: () -> OkHttpClient,
    private val host: String = ClassroomUsageService.HOST,
    private val log: (String) -> Unit = { message -> Log.w("ClassroomUsage", message) },
) : Cour01Transport {
    override suspend fun get(url: String): String? = load(Request.Builder().url(url).get().build())

    override suspend fun post(url: String, fields: List<Pair<String, String>>): String? {
        val body = FormBody.Builder().apply { fields.forEach { (name, value) -> add(name, value) } }.build()
        return load(Request.Builder().url(url).header("Referer", url).post(body).build())
    }

    private suspend fun load(request: Request): String? = suspendCancellableCoroutine { continuation ->
        val call = client().newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        when {
                            it.request.url.host != host -> null
                            isTransientStatus(it.code) -> throw ClassroomUsageError.ServerError(it.code, it.retryAfterMs())
                            else -> it.body.string()
                        }
                    }
                }
                result.onSuccess { continuation.resume(it) }
                    .onFailure { e ->
                        // Leaving the screen or signing out cancels the call; that is no failure
                        // (tigerduck-app#514), and a server error is the caller's to report.
                        if (!call.isCanceled() && e !is ClassroomUsageError) log("cour01 body unreadable: ${e.logSummary()}")
                        continuation.resumeWithException(e)
                    }
            }
        })
    }
}
