package org.ntust.app.tigerduck.ui.screen.debug

import android.content.Context
import android.content.Intent

/**
 * Starts the app afresh: its launcher activity on a new task, then this process ends, so the next
 * one starts from nothing. For a debug setting that applies only as the process starts, such as the
 * Moodle backend ([MoodleSiteChange]). Called from a screen in the foreground, which may start an
 * activity.
 */
internal fun restartApp(context: Context) {
    context.packageManager.getLaunchIntentForPackage(context.packageName)?.component?.let { launcher ->
        context.startActivity(Intent.makeRestartActivityTask(launcher))
    }
    Runtime.getRuntime().exit(0)
}
