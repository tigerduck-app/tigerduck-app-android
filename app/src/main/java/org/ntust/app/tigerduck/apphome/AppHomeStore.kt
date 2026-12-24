package org.ntust.app.tigerduck.apphome

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.BackendServices
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.shared.RequestStop
import org.ntust.app.tigerduck.update.RequiredUpdate
import org.ntust.app.tigerduck.util.logSummary
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the portal sets for the app's Home (`GET /v4/app-home`, docs/api-v4.md, MOCK-SPEC 3.4-3.5):
 * the greeting rules and the order the Default icon follows, as the iPhone's `AppHomeFetch`.
 *
 * Public, as the academic calendar is, so fetched without an account, whatever the sync setting
 * and the flavor. Revalidated with the stored ETag at launch and at each return ([AppHomeRefresh]);
 * a 304 counts as a fetch. The answer is kept whole, the greetings too for Home's greeting
 * ([Greeting]), with the endpoint it came from, and used for [SHOWN_FOR_MS] from its last fetch
 * ([fresh]); a failure, an error or an answer this build cannot read keeps it. Another endpoint's
 * answer is not used, nor its ETag sent. Unlike the calendar's, this GET tells the server status
 * nothing.
 */
@Singleton
class AppHomeStore internal constructor(
    private val prefs: SharedPreferences,
    client: OkHttpClient,
    private val endpoint: () -> String,
    private val appVersion: String,
    private val now: () -> Long,
    /**
     * Told the minimum versions of each answer the backend at a base gave, or confirmed with a 304
     * ([RequiredUpdate.minimumAnswered]). Not of the stored answer read again, nor of a failure.
     */
    private val onMinimums: (base: String, minimums: Map<String, String>) -> Unit = { _, _ -> },
) {
    @Inject constructor(
        @ApplicationContext context: Context,
        baseClient: OkHttpClient,
        appPreferences: AppPreferences,
        requiredUpdate: RequiredUpdate,
    ) : this(
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        baseClient,
        { resolveAnnouncementEndpoint(appPreferences).url },
        BuildConfig.VERSION_NAME,
        System::currentTimeMillis,
        requiredUpdate::minimumAnswered,
    )

    // Past any HTTP cache, which could answer from a copy the ETag no longer matches; the store
    // keeps its own copy and sends its own If-None-Match.
    // Without the stop of every request: this answer is what frees an app that must be updated, once
    // a minimum set wrongly is lowered again. The only client that goes without it (RequestStopTest).
    private val api = BackendServices(
        AppHomeApi::class.java,
        client.newBuilder().cache(null).apply {
            interceptors().remove(RequestStop)
            networkInterceptors().remove(RequestStop.BeforeFirstHop)
        }.build(),
    )
    private val refreshMutex = Mutex()

    // Guards the stored answer: each read and each write of it whole under it.
    private val lock = Any()

    /** Revalidates the stored answer; one at a time. Returns whether the backend answered, a 304 included. */
    suspend fun refresh(): Boolean = refreshMutex.withLock {
        withContext(Dispatchers.IO) {
            val base = endpoint()
            val etag = synchronized(lock) {
                stored(base)?.let { prefs.getString(KEY_ETAG, null) }?.takeIf { it.isNotEmpty() }
            }
            val call = api.at(base).appHome(PLATFORM, appVersion, "application/json", etag)
            runCatching {
                call.execute().use { response ->
                    when {
                        response.code == HTTP_NOT_MODIFIED -> true.also { if (etag != null) fetchedAgain(base, etag) }
                        response.isSuccessful -> keep(base, response.body.string(), response.header("ETag"))
                        else -> false
                    }
                }
            }.getOrElse { e ->
                if (e is CancellationException) throw e
                Log.w(TAG, "app-home refresh failed: ${e.logSummary()}")
                false
            }
        }
    }

    private val _revision = MutableStateFlow(0L)

    /**
     * Moves each time an answer is kept or fetched again, after [fresh] answers with it: Home reads
     * its greeting again then, so the first answer, or one an endpoint change brought, shows at once.
     */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    /** The stored answer, when it is this endpoint's and was fetched less than [SHOWN_FOR_MS] ago; else null. */
    fun fresh(): AppHome? = synchronized(lock) {
        stored(endpoint())?.takeIf { now() - it.fetchedAtMs < SHOWN_FOR_MS }
    }

    // A 304 to [etag] at [base]: the stored answer is fetched again, while it is still that one.
    private fun fetchedAgain(base: String, etag: String) = synchronized(lock) {
        val answer = stored(base)
        if (answer == null || prefs.getString(KEY_ETAG, null) != etag) return@synchronized
        onMinimums(base, answer.minimumVersions)
        if (endpoint() != base) return@synchronized
        prefs.edit().putLong(KEY_FETCHED_AT, now()).apply()
        _revision.update { it + 1 }
    }

    // A 200 from [base]: kept in place of the stored answer, unless the endpoint moved meanwhile.
    // Throws, keeping nothing, on a body this build cannot read.
    private fun keep(base: String, body: String, etag: String?): Boolean {
        val fetchedAt = now()
        val answer = AppHome.decode(body, fetchedAt)
        return synchronized(lock) {
            // Said by [base], wherever the setting has moved meanwhile.
            onMinimums(base, answer.minimumVersions)
            if (endpoint() != base) return@synchronized false
            prefs.edit()
                .putString(KEY_PAYLOAD, body)
                .putString(KEY_ETAG, etag.orEmpty())
                .putString(KEY_ENDPOINT, base)
                .putLong(KEY_FETCHED_AT, fetchedAt)
                .apply()
            _revision.update { it + 1 }
            true
        }
    }

    // The stored answer if it is [base]'s; one this build cannot read is dropped with its ETag, so
    // the next refresh asks for it whole rather than keep it behind a 304. Called under [lock].
    private fun stored(base: String): AppHome? {
        val raw = prefs.getString(KEY_PAYLOAD, null) ?: return null
        if (prefs.getString(KEY_ENDPOINT, null) != base) return null
        return runCatching { AppHome.decode(raw, prefs.getLong(KEY_FETCHED_AT, 0L)) }.getOrElse {
            Log.w(TAG, "stored app-home answer unreadable; discarding: ${it.logSummary()}")
            prefs.edit().remove(KEY_PAYLOAD).remove(KEY_ETAG).apply()
            null
        }
    }

    companion object {
        /** How long an answer is used after its last fetch, a 304 included: 7 days, as on the iPhone. */
        const val SHOWN_FOR_MS = 7L * 24 * 60 * 60 * 1000

        private const val PLATFORM = "android"
        private const val TAG = "AppHome"
        private const val PREFS_NAME = "app_home"
        private const val KEY_PAYLOAD = "payload"
        private const val KEY_ETAG = "etag"
        private const val KEY_ENDPOINT = "endpoint"
        private const val KEY_FETCHED_AT = "fetchedAt"
        private const val HTTP_NOT_MODIFIED = 304
    }
}
