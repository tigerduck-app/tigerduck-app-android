package org.ntust.app.tigerduck.update

import android.content.Context
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.ui.BrowserPreference
import org.ntust.app.tigerduck.ui.openLink

/**
 * Where an F-Droid build is updated: this app's F-Droid page. The system
 * browser opens it, so the F-Droid client takes the link when installed. The
 * play flavor ships a same-named object that opens the Play Store instead.
 */
object UpdateStore {
    internal fun pageUrl(applicationId: String): String = "https://f-droid.org/packages/$applicationId/"

    /** True once the page opened; false when nothing can open it. */
    fun open(context: Context): Boolean =
        openLink(context, pageUrl(BuildConfig.APPLICATION_ID), BrowserPreference.SYSTEM)
}
