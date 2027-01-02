package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Activity
import android.content.Intent
import android.content.IntentSender
import android.net.Uri

/**
 * Scans paper into a PDF with the phone's camera, as the iPhone's document camera does for its mail.
 * Google's scanner, which only the Play build may contain, is behind it: each flavor's
 * [DocumentScannerBuild] hands out the one it has, and F-Droid's has none.
 */
internal interface DocumentScanner {
    /** Whether this phone can run it, or there is nothing to offer. Asks the system, so off the main thread. */
    fun isOffered(): Boolean

    /**
     * What opens the scanner's own page over [activity]. Its first use on a phone downloads it, which [onDownload]
     * is told on the main thread as it goes, from 0 to 1. Throws a [DocumentScannerException] when it cannot be opened.
     */
    suspend fun open(activity: Activity, onDownload: (Float) -> Unit): IntentSender

    /** The PDF named in the [answer] the scanner's page closed with, a file of this app's cache for the caller to take; null without one. */
    fun scanIn(answer: Intent?): Uri?
}

internal class DocumentScannerException(val reason: Reason, cause: Throwable? = null) : Exception(cause) {
    enum class Reason { OFFLINE, UNSUPPORTED, OTHER }
}
