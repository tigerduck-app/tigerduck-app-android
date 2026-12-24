package org.ntust.app.tigerduck.analytics

import org.ntust.app.tigerduck.data.preferences.AppPreferences
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope

/**
 * F-Droid stub. The fdroid flavor ships without Google Play Services or any
 * Firebase SDK, so all analytics calls are no-ops — nothing leaves the device.
 *
 * Same FQN as the play-flavor implementation so callers in `main/` can inject
 * and call `log(...)` regardless of which flavor is being built.
 */
@Singleton
class AnalyticsLogger @Inject constructor(@Suppress("unused") prefs: AppPreferences) {
    fun log(event: String, params: Map<String, Any?> = emptyMap()) = Unit
    fun setUserProperty(name: String, value: String?) = Unit
    fun setEnabled(enabled: Boolean) = Unit
    fun followRequestStop(scope: CoroutineScope) = Unit
}
