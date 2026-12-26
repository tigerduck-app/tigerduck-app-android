package org.ntust.app.tigerduck.network

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import org.ntust.app.tigerduck.shared.executeCredentialPost
import java.io.IOException

/**
 * Executes [request], the POST of a sign-in form that carries the password, by
 * [executeCredentialPost]'s rules: the form goes only where it was addressed, and once. A 307 or a
 * 308 is followed with the same form only to the school's sign-in host itself, over HTTPS, as a
 * load balancer in front of it may send. The caller closes the response it gets.
 *
 * A failure of the POST itself before the form's body, which carries the password, began to go
 * out is a [PasswordNotSentException]: the school never got the password. Where it failed decides,
 * never what failed, so one after, or once the POST was answered, the GET that follows its
 * redirect included, is what it is (#928).
 */
internal fun OkHttpClient.executeSignInFormPost(request: Request): Response? {
    val form = request.body?.let(::WatchedBody)
    val watched = if (form == null) request else request.newBuilder().method(request.method, form).build()
    var answered = false
    return try {
        executeCredentialPost(watched, formMayGoOnTo = ::isSignInHost) { call ->
            call.execute().also { answered = true }
        }
    } catch (e: IOException) {
        throw if (form?.wentOut == false && !answered) PasswordNotSentException(e) else e
    }
}

/** The sign-in form's POST failed before its body, which carries the password, went out (#928). */
class PasswordNotSentException(cause: IOException) : IOException("sign-in form not sent: ${cause.javaClass.simpleName}", cause)

/** [body] as it is, and whether it has begun to go out. */
private class WatchedBody(private val body: RequestBody) : RequestBody() {
    @Volatile
    var wentOut = false
        private set

    override fun contentType() = body.contentType()
    override fun contentLength() = body.contentLength()
    override fun isOneShot() = body.isOneShot()
    override fun writeTo(sink: BufferedSink) {
        wentOut = true
        body.writeTo(sink)
    }
}
