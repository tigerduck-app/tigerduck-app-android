package org.ntust.app.tigerduck.widget

import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import org.ntust.app.tigerduck.widget.receivers.TodayLightWidgetReceiver
import org.robolectric.Shadows.shadowOf

/**
 * A Today widget placed on the home screen, and the redraws [WidgetUpdater] made of it: each ends
 * by sending the placed widgets an update.
 */
internal class WidgetRedraws(private val app: Application) {

    init {
        val today = AppWidgetProviderInfo().apply { provider = ComponentName(app, TodayLightWidgetReceiver::class.java) }
        shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(WIDGET_ID, today)
    }

    fun count(): Int = shadowOf(app).broadcastIntents.count { it.action == AppWidgetManager.ACTION_APPWIDGET_UPDATE }

    /** Waits up to five seconds for the first, and says whether it came. */
    fun await(): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (count() == 0 && System.currentTimeMillis() < deadline) Thread.sleep(50)
        return count() > 0
    }

    private companion object {
        const val WIDGET_ID = 90
    }
}
