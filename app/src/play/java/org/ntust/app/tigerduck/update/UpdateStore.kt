package org.ntust.app.tigerduck.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import org.ntust.app.tigerduck.util.logSummary

/**
 * Where a Play build is updated: this app's Play Store listing. Shared by the
 * optional update prompt and the update-required dialog. The fdroid flavor
 * ships a same-named object that opens F-Droid instead.
 */
object UpdateStore {
    private const val TAG = "UpdateStore"

    /**
     * applicationId — not packageName — is the Play store id and the only
     * correct value for the deep link. Strip any debug suffix so the link
     * resolves on test installs too.
     */
    internal fun storeId(packageName: String): String = packageName.removeSuffix(".debug")

    internal fun appUri(packageName: String): String = "market://details?id=${storeId(packageName)}"

    internal fun webUri(packageName: String): String =
        "https://play.google.com/store/apps/details?id=${storeId(packageName)}"

    /**
     * Opens the listing in the Play Store app, else on the web. True once an
     * intent launched; false when neither has a handler.
     */
    fun open(context: Context): Boolean {
        val packageName = context.packageName
        return try {
            context.startActivity(viewIntent(context, appUri(packageName)))
            true
        } catch (e: ActivityNotFoundException) {
            // Play Store app missing (sideloaded play APK / stripped image):
            // fall back to the web product page. Same applicationId scheme.
            runCatching { context.startActivity(viewIntent(context, webUri(packageName))) }
                .onFailure { Log.w(TAG, "Play Store deep link failed: ${it.logSummary()}") }
                .isSuccess
        }
    }

    private fun viewIntent(context: Context, uri: String) =
        Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply {
            // The Play Store app refuses ACTION_VIEW into its own task
            // unless we hand it a fresh one; this matches Google's own
            // sample. Without it, the deep link silently no-ops on some
            // OEM launchers.
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
}
