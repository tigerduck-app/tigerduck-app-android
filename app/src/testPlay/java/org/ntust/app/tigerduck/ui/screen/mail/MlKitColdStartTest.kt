package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.internal.GmsDocumentScanningDelegateActivity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The process the system makes for the activity a scan returns to, having ended the app under the scanner. One test
 * alone, in classes loaded for it ([Config.instrumentedPackages] gives them a sandbox of their own): ML Kit starts once
 * for all tests that share them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, instrumentedPackages = ["org.ntust.app.tigerduck.coldstart"])
class MlKitColdStartTest {

    @Test
    fun `ML Kit has started before that activity is made, as its constructor needs`() {
        DocumentScannerBuild.install(RuntimeEnvironment.getApplication())
        Robolectric.buildActivity(Activity::class.java).create()
        assertThrows("not for a page of the app", IllegalStateException::class.java) {
            GmsDocumentScanning.getClient(GmsDocumentScannerOptions.DEFAULT_OPTIONS)
        }
        val scan = Robolectric.buildActivity(GmsDocumentScanningDelegateActivity::class.java, Intent()).create(Bundle())
        assertFalse(scan.get().isFinishing)
    }
}
