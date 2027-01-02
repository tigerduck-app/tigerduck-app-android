package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Application
import android.content.Context

/** The Play build's document scanner, Google's. The other flavor ships a same-named object with none. */
internal object DocumentScannerBuild {
    /** As the app starts, for a scan whose page is still open from before the system ended it ([MlKitBeforeItsActivities]). */
    fun install(app: Application) = app.registerActivityLifecycleCallbacks(MlKitBeforeItsActivities { MlKitStart.ensure(app) })

    fun scanner(context: Context): DocumentScanner? = PlayDocumentScanner(context.applicationContext)
}
