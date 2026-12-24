package org.ntust.app.tigerduck.update

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.demo.demoShowing
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.network.ApiVersionGate
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.shared.RequestStop
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether this version must be updated before the app is used again (#611), as on the iPhone: the
 * whole screen is then the update page ([org.ntust.app.tigerduck.ui.screen.update.RequiredUpdateWall])
 * and nothing goes out ([RequestStop], which this sets) but `GET /v4/app-home`, which can free the
 * app again. The official backend says so, signed in or not: with a 410 that retires the app version
 * or the API ([ApiVersionGate]), for as long as the process lasts, or with a minimum version above
 * this one in `app-home` ([minimumAnswered]), which is stored and so holds from the first frame of
 * the next start, offline too.
 *
 * What is stored is the minimum, never the verdict: it is judged against the version that runs, so
 * an updated build starts free, and one that cannot be read is none. It sits in [AppPreferences]'
 * file, which the first frame has read already, and a full reset forgets it.
 *
 * Never in the demo, and never while the endpoint setting names another backend: a self-hosted one's
 * student must reach that setting. Both are asked again as they change.
 */
@Singleton
class RequiredUpdate internal constructor(
    private val prefs: SharedPreferences,
    private val minimum: MinimumVersion,
    private val endpoint: () -> String,
    private val demo: StateFlow<Boolean>,
    private val scope: CoroutineScope,
) {
    @Inject constructor(
        @ApplicationContext context: Context,
        appPreferences: AppPreferences,
        sessions: AccountSessions,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        context.getSharedPreferences(AppPreferences.PREFS_FILE, Context.MODE_PRIVATE),
        // The flavors carry the names of the portal's channels.
        MinimumVersion(BuildConfig.FLAVOR, BuildConfig.VERSION_NAME, resolveAnnouncementEndpoint(null).url),
        { resolveAnnouncementEndpoint(appPreferences).url },
        sessions.school.demoShowing,
        scope,
    )

    /** Every write of the preferences may move the endpoint or clear the minimum. Held here: they keep it weakly. */
    private val onPreference = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> judge() }

    /** Judges at once, before anything is sent or drawn, and again at every change. Once, as the app starts. */
    fun start() {
        judge()
        prefs.registerOnSharedPreferenceChangeListener(onPreference)
        // Where the change is made, so the request after it already finds the answer.
        for (change in listOf(ApiVersionGate.retirement, demo)) scope.launch(Dispatchers.Unconfined) { change.collect { judge() } }
    }

    /**
     * The backend at [base] answered `app-home` with [minimums], or confirmed that answer. One this
     * version meets, or none, frees the app at once, an `app_version_retired` of this process included:
     * both go by the backend's one setting. A self-hosted backend's says nothing of this build.
     */
    fun minimumAnswered(base: String, minimums: Map<String, String>) {
        if (!minimum.isOfficial(base)) return
        val oldest = minimum.of(minimums)
        prefs.edit().putString(KEY_MINIMUM, oldest).putString(KEY_FROM, base.takeIf { oldest != null }).apply()
        if (!minimum.refuses(oldest)) ApiVersionGate.versionServed()
        judge()
    }

    @Synchronized
    private fun judge() {
        val refused = ApiVersionGate.retirement.value != null || minimum.refuses(storedMinimum())
        RequestStop.set(refused && !demo.value && minimum.isOfficial(endpoint()))
    }

    private fun storedMinimum(): String? = runCatching {
        prefs.getString(KEY_MINIMUM, null).takeIf { prefs.getString(KEY_FROM, null)?.let(minimum::isOfficial) == true }
    }.getOrNull()

    private companion object {
        const val KEY_MINIMUM = "minimumVersion"

        /** The backend that answered it. */
        const val KEY_FROM = "minimumVersionFrom"
    }
}
