package org.ntust.app.tigerduck.debug

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.ntust.app.tigerduck.BuildConfig

/**
 * Debug builds only: Home snows whatever the portal's Snow switch says, so the snow can be checked
 * on a phone without turning the switch on for every user. Set over `adb shell am broadcast`
 * (`DebugSnowReceiver`, declared in the debug manifest alone). Kept in its own preferences file, as
 * [PretendMissingApps] is, so it never ends up inside an AppPreferences migration; a release build
 * neither reads nor writes it, but clears it ([DeveloperValues]).
 */
internal object HomeSnowOverride {
    const val FILE = "debug_home_snow"
    private const val KEY = "on"

    private val _on = MutableStateFlow(false)

    @Volatile
    private var read = false

    /** Whether Home snows regardless of the portal; read from disk the first time it is asked. */
    fun on(context: Context): StateFlow<Boolean> {
        if (BuildConfig.DEBUG && !read) {
            synchronized(this) {
                if (!read) _on.value = prefs(context).getBoolean(KEY, false)
                read = true
            }
        }
        return _on.asStateFlow()
    }

    fun set(context: Context, on: Boolean) {
        if (!BuildConfig.DEBUG) return
        synchronized(this) {
            prefs(context).edit().putBoolean(KEY, on).apply()
            _on.value = on
            read = true
        }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
