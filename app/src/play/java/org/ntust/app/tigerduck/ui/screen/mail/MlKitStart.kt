package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import com.google.mlkit.common.MlKit

/**
 * Starts ML Kit, which Google's document scanner is part of, for a scan and not before: what starts it with
 * every start of the app is taken out of the Play manifest. It refuses a second start in one process.
 */
internal object MlKitStart {
    private var started = false

    @Synchronized
    fun ensure(context: Context) {
        if (started) return
        MlKit.initialize(context)
        started = true
    }
}

/**
 * Runs [start] before an activity of ML Kit's own is made. The scanner's page closes into one in this app, and
 * when the system ended the app under that page, it is the first thing the new process shows, before any
 * page of ours could start ML Kit: without it that activity ends the app.
 *
 * Runs [closed] once that activity has finished, which it does with the scan's PDF written: with true over the pages
 * it was opened from, and false where the system took one of them, or the whole app, away meanwhile, which
 * may then be on its way back for the scan.
 */
internal class MlKitActivities(private val start: () -> Unit, private val closed: (samePages: Boolean) -> Unit = {}) : Application.ActivityLifecycleCallbacks {
    private var samePages = false

    override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
        if (!activity.isMlKits) return
        start()
        if (savedInstanceState == null) samePages = true
    }

    override fun onActivityDestroyed(activity: Activity) {
        if (!activity.isFinishing && !activity.isChangingConfigurations) samePages = false
        if (activity.isFinishing && activity.isMlKits) closed(samePages)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    private val Activity.isMlKits get() = javaClass.name.startsWith("com.google.mlkit.")
}
