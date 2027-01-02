package org.ntust.app.tigerduck.ui.screen.mail

import android.content.Context

/** The Play build's document scanner, Google's. The other flavor ships a same-named object with none. */
internal object DocumentScannerBuild {
    fun scanner(context: Context): DocumentScanner? = PlayDocumentScanner(context.applicationContext)
}
