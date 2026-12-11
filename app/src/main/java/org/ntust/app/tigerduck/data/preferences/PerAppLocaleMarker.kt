package org.ntust.app.tigerduck.data.preferences

import android.content.SharedPreferences

/**
 * Whether the app's language setting has met the per-app locale on API 33+ ([AppLanguageSync],
 * #843). Until it has, a per-app locale with none picked is not yet the user's word: a pick made in
 * the app below API 33 lived in the setting alone, and an upgrade to Android 13 starts the per-app
 * locale empty. So the first meeting tells the system the setting, and from then on the per-app
 * locale is the source, where none picked is "Follow system".
 *
 * Device scope, in [AppPreferences]' file: kept at a sign-out, emptied by a full reset, after which
 * the setting meets the per-app locale again. A plain boolean, false for a phone that has never
 * met it.
 */
class PerAppLocaleMarker internal constructor(private val prefs: SharedPreferences) {
    var adopted: Boolean
        get() = prefs.getBoolean(PER_APP_LOCALE_ADOPTED_KEY, false)
        set(value) = prefs.edit().putBoolean(PER_APP_LOCALE_ADOPTED_KEY, value).apply()

    private companion object {
        const val PER_APP_LOCALE_ADOPTED_KEY = "perAppLocaleAdopted"
    }
}
