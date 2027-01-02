package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Application
import android.content.Context

/** F-Droid's build has no document scanner: Google's, which the Play build's same-named object hands out, needs Play services. */
internal object DocumentScannerBuild {
    @Suppress("UNUSED_PARAMETER")
    fun install(app: Application) = Unit

    @Suppress("UNUSED_PARAMETER")
    fun scanner(context: Context): DocumentScanner? = null
}
