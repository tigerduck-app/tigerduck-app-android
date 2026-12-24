package org.ntust.app.tigerduck.auth

import okhttp3.Call
import okhttp3.EventListener
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Proxy
import java.net.UnknownHostException
import org.ntust.app.tigerduck.shared.RequestsStoppedException

/**
 * What a refresh call got to before it failed. One that began to connect
 * and failed before writing the request never sent the token: a connect
 * timeout, to a host that drops the packets, raises the same
 * SocketTimeoutException as a reply that never came.
 */
internal class SendProgress : EventListener() {
    @Volatile private var connecting = false
    @Volatile private var writing = false

    val failedBeforeWriting: Boolean get() = connecting && !writing

    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
        connecting = true
    }

    override fun requestHeadersStart(call: Call) {
        writing = true
    }
}

// OkHttp sends a request again after some replies, whatever
// retryOnConnectionFailure says: a 503 with Retry-After: 0, and a 307 or a
// 308 with its body. It sends none whose body is one-shot.
internal fun RequestBody.oneShot(): RequestBody = object : RequestBody() {
    override fun contentType() = this@oneShot.contentType()
    override fun contentLength() = this@oneShot.contentLength()
    override fun writeTo(sink: BufferedSink) = this@oneShot.writeTo(sink)
    override fun isOneShot() = true
}

// OkHttp 5 raises these before it writes the request: the DNS lookup's
// UnknownHostException as is, and a refused or unreachable connect as a
// ConnectException or NoRouteToHostException. A timeout or a reset may
// come after the token went out, so either stays a NoReply unless the
// call's SendProgress saw it fail before writing the request. RequestStop refuses one before OkHttp has it.
internal fun IOException.wasNeverSent(): Boolean =
    this is UnknownHostException || this is ConnectException || this is NoRouteToHostException || this is RequestsStoppedException
