package org.ntust.app.tigerduck.shared

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * Whether the app may send anything at all. The phone stops every request while its version must be
 * updated first (tigerduck-app-android#611), and the watch never does.
 *
 * On every OkHttp client, as [org.ntust.app.tigerduck.shared.tls.pinnedClientBuilder] starts each,
 * and asked by hand ([check]) where a socket is opened without one: School Mail's. A request on its
 * way when the stop comes is let finish, as the server may have acted on it; the next is refused
 * before it goes out. `RequestStopTest` lists every client and every other way out.
 *
 * An object, as the clients are made in `:shared` and in the app, some before most of the graph.
 */
object RequestStop : Interceptor {
    @Volatile
    private var _stopped = MutableStateFlow(false)

    /** Whether every request is stopped now, for what waits for the end of it. */
    val stopped: StateFlow<Boolean> get() = _stopped

    val isStopped: Boolean get() = _stopped.value

    fun set(stopped: Boolean) {
        _stopped.value = stopped
    }

    /** Throws [RequestsStoppedException] while requests are stopped. */
    fun check() {
        if (isStopped) throw RequestsStoppedException()
    }

    /** Waits until requests may go out, not at all while they may. */
    suspend fun awaitLifted() {
        stopped.first { !it }
    }

    /** Test seam: open again, with whatever a test before left collecting [stopped] let go. */
    fun resetForTesting() {
        _stopped = MutableStateFlow(false)
    }

    /**
     * The network interceptor beside it: asked again as a request is about to be written, since looking
     * its server up and connecting can take seconds. Only for the request the call began with. One it
     * goes on to, after a redirect, is let finish: the first has reached the server by then.
     */
    object BeforeFirstHop : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val first = chain.call().request()
            if (request.url == first.url && request.method == first.method) check()
            return chain.proceed(request)
        }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        check()
        return chain.proceed(chain.request())
    }
}

/**
 * A request [RequestStop] called off before it went out: no failure of the network or of a server,
 * and no answer. An [IOException], so what has no case for it takes it as a request that never left.
 */
class RequestsStoppedException : IOException("called off: this version must be updated first")
