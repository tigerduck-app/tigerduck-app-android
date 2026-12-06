package org.ntust.app.tigerduck.appicon

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.library.LibraryQrShortcut
import org.ntust.app.tigerduck.util.logSummary
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The library QR shortcut published again once the launcher's entry changed ([LauncherIcons]), as
 * the system drops a dynamic shortcut whose entry leaves the launcher, labelled in the app's
 * language. Never on the thread that asks: the shortcut service pushes under a lock of its own, so
 * a tap that published itself could wait there behind a stalled push, on the main thread.
 *
 * Published on [scope], the app's, off the main thread, so leaving Settings cuts none short; one
 * at a time, and never under the pick's lock ([choose] and [showKeptIcon] ask once it is let go).
 * A request while one runs is folded into one more after it, which reads the entry enabled then:
 * the shortcut ends on the entry of the last change.
 */
@Singleton
class ShortcutRepublisher internal constructor(scope: CoroutineScope, private val publish: () -> Unit) {
    @Inject constructor(
        @ApplicationContext context: Context,
        prefs: AppPreferences,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        scope + Dispatchers.IO,
        { LibraryQrShortcut.publish(AppLanguageManager.localizedContext(context, prefs.appLanguage)) },
    )

    private val requests = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch {
            for (request in requests) {
                try {
                    publish()
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Could not publish the library QR shortcut: ${e.logSummary()}")
                }
            }
        }
    }

    /** Asks for the shortcut to be published again; returns at once. */
    fun request() {
        requests.trySend(Unit)
    }

    private companion object {
        const val TAG = "ShortcutRepublisher"
    }
}
