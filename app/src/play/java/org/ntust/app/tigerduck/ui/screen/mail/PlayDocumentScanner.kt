package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.ConnectivityManager
import android.net.Uri
import android.util.Log
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleAvailabilityResponse.AvailabilityStatus
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallClient
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusCodes
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.documentscanner.GmsDocumentScanner
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.tasks.await
import org.ntust.app.tigerduck.ui.screen.mail.DocumentScannerException.Reason
import org.ntust.app.tigerduck.util.logSummary

/**
 * Google's document scanner (ML Kit). Its page, its camera and its models are in Play services, so the app
 * needs no camera permission for it. Play services download it on first use, which [open] waits for. [start]
 * starts ML Kit, for a scan alone: whether to offer one asks Play services and the phone, not ML Kit.
 */
internal class PlayDocumentScanner(
    private val context: Context,
    private val playServices: () -> Int = { GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) },
    private val totalMemory: () -> Long = context::totalMemory,
    private val hasNetwork: () -> Boolean = { context.getSystemService(ConnectivityManager::class.java).activeNetwork != null },
    private val modules: () -> ModuleInstallClient = { ModuleInstall.getClient(context) },
    private val start: () -> Unit = { MlKitStart.ensure(context) },
    private val scanner: () -> GmsDocumentScanner = { GmsDocumentScanning.getClient(options()) },
) : DocumentScanner {

    // A Play call can throw against a broken Play install.
    override fun isOffered(): Boolean =
        runCatching { playServices() == ConnectionResult.SUCCESS && totalMemory() >= LEAST_MEMORY }.getOrDefault(false)

    override suspend fun open(activity: Activity, onDownload: (Float) -> Unit): IntentSender = try {
        start()
        val scanner = scanner()
        download(scanner, onDownload)
        scanner.getStartScanIntent(activity).await()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "document scanner not opened: ${e.logSummary()}")
        throw DocumentScannerException(e.reason(), e)
    }

    override fun scanIn(answer: Intent?): Uri? {
        start() // the page may close into another process than the one it was opened from
        return GmsDocumentScanningResult.fromActivityResultIntent(answer)?.pdf?.uri
    }

    /** Returns once Play services have the scanner, at once when they had it before. */
    private suspend fun download(scanner: GmsDocumentScanner, onDownload: (Float) -> Unit) {
        val client = modules()
        when (client.areModulesAvailable(scanner).await().availabilityStatus) {
            AvailabilityStatus.STATUS_ALREADY_AVAILABLE -> return
            AvailabilityStatus.STATUS_UNKNOWN_MODULE -> throw ApiException(Status(ModuleInstallStatusCodes.UNKNOWN_MODULE))
        }
        if (!hasNetwork()) throw ApiException(Status(CommonStatusCodes.NETWORK_ERROR))
        val done = CompletableDeferred<Unit>()
        val listener = InstallStatusListener { update ->
            update.progressInfo?.let { onDownload(it.bytesDownloaded.toFloat() / it.totalBytesToDownload) }
            when (update.installState) {
                InstallState.STATE_COMPLETED -> done.complete(Unit)
                InstallState.STATE_FAILED, InstallState.STATE_CANCELED -> done.completeExceptionally(ApiException(Status(update.errorCode)))
                // For want of a network it may use. Play services go on with it by themselves once there is one.
                InstallState.STATE_DOWNLOAD_PAUSED -> done.completeExceptionally(ApiException(Status(CommonStatusCodes.NETWORK_ERROR)))
            }
        }
        onDownload(0f)
        try {
            val request = ModuleInstallRequest.newBuilder().addApi(scanner).setListener(listener).build()
            if (!client.installModules(request).await().areModulesAlreadyInstalled()) done.await()
        } finally {
            client.unregisterListener(listener)
        }
    }

    private fun Exception.reason(): Reason = when (this) {
        is MlKitException -> when (errorCode) {
            MlKitException.UNSUPPORTED -> Reason.UNSUPPORTED
            MlKitException.NETWORK_ISSUE -> Reason.OFFLINE
            else -> Reason.OTHER
        }
        is ApiException -> when (statusCode) {
            ModuleInstallStatusCodes.UNKNOWN_MODULE, ModuleInstallStatusCodes.NOT_ALLOWED_MODULE -> Reason.UNSUPPORTED
            CommonStatusCodes.NETWORK_ERROR -> Reason.OFFLINE
            else -> Reason.OTHER
        }
        else -> Reason.OTHER
    }

    private companion object {
        const val TAG = "DocumentScanner"

        /** Google asks for 1.7 GB, and turns down a phone with less. */
        const val LEAST_MEMORY = 1_700_000_000L
    }
}

/** What the iPhone's scanner does: the camera alone, as many pages as wanted, cropped, turned and filtered, as one PDF. */
private fun options() = GmsDocumentScannerOptions.Builder()
    .setGalleryImportAllowed(false)
    .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_BASE_WITH_FILTER)
    .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
    .build()

private fun Context.totalMemory(): Long =
    ActivityManager.MemoryInfo().also { getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem
