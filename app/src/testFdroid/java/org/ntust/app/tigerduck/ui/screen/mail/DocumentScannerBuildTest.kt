package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Application
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class DocumentScannerBuildTest {

    @Test
    fun `this build has no scanner, and nothing of Google's`() {
        assertNull(DocumentScannerBuild.scanner(Application()))
        assertNull(DocumentScannerBuild.scansDir(Application()))
        for (name in listOf("com.google.mlkit.vision.documentscanner.GmsDocumentScanning", "com.google.android.gms.common.GoogleApiAvailability")) {
            assertThrows(ClassNotFoundException::class.java) { Class.forName(name) }
        }
    }
}
