package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Application
import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.mail.MailAccount
import org.ntust.app.tigerduck.mail.store.MailCache
import java.io.File

/** The Play build's document scanner, Google's. The other flavor ships a same-named object with none. */
internal object DocumentScannerBuild {
    /** As the app starts, for a scan whose page is still open from before the system ended it ([MlKitComponentFactory]), and for what each scan leaves. */
    fun install(app: Application) {
        MlKitStart.app = app
        app.registerActivityLifecycleCallbacks(MlKitActivities { samePages ->
            val _ = EntryPointAccessors.fromApplication(app, ScannersMail::class.java).scannerClosed(samePages)
        })
    }

    fun scanner(context: Context): DocumentScanner? = PlayDocumentScanner(context.applicationContext)

    /** Where ML Kit leaves the PDF of each scan, by the name its library gives the folder. It clears none of an earlier scan's as it opens the next. */
    fun scansDir(context: Context): File? = File(context.cacheDir, "mlkit_docscan_ui_client")
}

/** What [DocumentScannerBuild] needs of School Mail, outside what Hilt makes. */
@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface ScannersMail {
    fun cache(): MailCache
    fun account(): MailAccount
    @ApplicationScope fun scope(): CoroutineScope
}

/**
 * The scanner's page has closed: a scan that no composer waits for goes, its composer or its student having left under
 * the scanner. Without [samePages] a composer may be on its way back for it, so it is left to a sign-out or the next
 * composer that opens, unless nobody is signed in.
 */
internal fun ScannersMail.scannerClosed(samePages: Boolean): Job =
    scope().launch(Dispatchers.IO) { if (samePages || !account().signedIn.value) cache().sweepScans() }
