package org.ntust.app.tigerduck.ui.screen.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import org.ntust.app.tigerduck.appicon.AppIcon
import org.ntust.app.tigerduck.appicon.LauncherIcons
import org.ntust.app.tigerduck.appicon.ShortcutRepublisher
import org.ntust.app.tigerduck.appicon.choose
import org.ntust.app.tigerduck.data.preferences.AppIconPreference
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import javax.inject.Inject

/**
 * The App icon page's pick ([AppIconScreen]): [choice] kept once [show] puts it on the launcher,
 * and the library QR shortcut published again by [shortcut], never on the tap's thread.
 */
@HiltViewModel
class AppIconViewModel internal constructor(
    val choice: AppIconPreference,
    private val shortcut: ShortcutRepublisher,
    private val show: (AppIcon) -> Boolean,
) : ViewModel() {
    @Inject constructor(
        prefs: AppPreferences,
        shortcut: ShortcutRepublisher,
        @ApplicationContext context: Context,
    ) : this(prefs.appIcon, shortcut, LauncherIcons(context)::show)

    /** A tap on [icon]; returns whether the pick was kept. */
    fun choose(icon: AppIcon): Boolean = choice.choose(icon, shortcut, show)
}
