package org.ntust.app.tigerduck.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The request [NetworkChecker] makes when the system says there is no internet: the backend's
 * `/health`, which carries no account. Any answer over HTTPS proves the network, an error's too:
 * a captive portal cannot answer under the backend's certificate, and a redirect is not followed.
 * Google's own check page is what the system asked already. The demo's client refuses it, as it
 * does every request.
 */
@Singleton
class ReachabilityProbe internal constructor(client: OkHttpClient, private val endpoint: () -> String) {
    @Inject constructor(client: OkHttpClient, prefs: AppPreferences) : this(client, { resolveAnnouncementEndpoint(prefs).url })

    private val client = client.newBuilder()
        .cache(null)
        // A connection of its own each time: a pooled one may still go over the network before this.
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    /** Whether the backend answered. */
    suspend fun answered(): Boolean = withContext(Dispatchers.IO) {
        val url = EndpointHealthCheck.healthUrl(endpoint()) ?: return@withContext false
        val request = Request.Builder().url(url).cacheControl(CacheControl.FORCE_NETWORK).build()
        try {
            // A debug build's own backend may be plain HTTP, which a portal could answer: its health only.
            client.newCall(request).execute().use { url.isHttps || EndpointHealthCheck.isHealthy(it) }
        } catch (_: IOException) {
            false
        }
    }

    private companion object {
        /** As long as [NetworkChecker] waits for it. */
        const val TIMEOUT_SECONDS = 3L
    }
}
