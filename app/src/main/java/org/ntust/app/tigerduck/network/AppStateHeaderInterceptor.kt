package org.ntust.app.tigerduck.network

import android.app.ActivityManager
import okhttp3.Interceptor
import okhttp3.Response
import org.ntust.app.tigerduck.data.preferences.AppPreferences

/**
 * Says so when a request to our own backend goes out while the student is not using the app:
 * `TigerDuck-App-State: background` (#889, tigerduck-backend#353, `docs/api-v4.md`), on a
 * periodic or push-started sync and a widget's refresh. The backend leaves such a request out of
 * the portal's count of active students; a request without it counts as before. As iOS's
 * `BackendClient`, which adds it while the app is in the background.
 *
 * Asked at each request rather than kept from the lifecycle: a process started for a worker, a
 * push or a widget is a background one from its first request, and one started for a screen is a
 * foreground one before its first activity has started. Only our backend gets it, as with
 * [ApiVersionInterceptor]: the shared client also reaches the school, Moodle and the library.
 */
class AppStateHeaderInterceptor internal constructor(
    private val onScreen: () -> Boolean,
    // Our backend's base URL as the endpoint setting names it now; null when it cannot be read.
    private val backend: () -> String?,
) : Interceptor {

    constructor(prefs: AppPreferences) : this(::processIsOnScreen, { backendBase(prefs) })

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!isBackendRequest(backend(), request.url.toString()) || onScreen()) return chain.proceed(request)
        return chain.proceed(request.newBuilder().header(HEADER, BACKGROUND).build())
    }

    companion object {
        const val HEADER = "TigerDuck-App-State"
        const val BACKGROUND = "background"
    }
}

/**
 * Whether this process shows the student a screen now: Android ranks it as the foreground's or
 * as a visible one's. A foreground service, a worker, a push or a widget ranks lower.
 */
internal fun processIsOnScreen(): Boolean {
    val state = ActivityManager.RunningAppProcessInfo()
    ActivityManager.getMyMemoryState(state)
    return isOnScreen(state.importance)
}

/** Whether a process of this [importance] shows the student a screen. */
internal fun isOnScreen(importance: Int): Boolean =
    importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND ||
        importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
