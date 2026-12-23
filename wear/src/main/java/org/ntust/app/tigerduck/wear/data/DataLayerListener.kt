package org.ntust.app.tigerduck.wear.data

import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.WearableListenerService
import org.ntust.app.tigerduck.shared.AccentGradient
import org.ntust.app.tigerduck.shared.AccentGradientDirection
import org.ntust.app.tigerduck.shared.WearProtocol

class DataLayerListener : WearableListenerService() {

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        // Copied out before the buffer is closed by the platform, and stored by the process's inbox:
        // the system may destroy this service as soon as this returns, and tells a change only once.
        val items = dataEvents.filter { it.type == DataEvent.TYPE_CHANGED }.mapNotNull { phoneItem(it.dataItem) }
        PhoneInbox.get(this).receive(items)
    }
}

internal fun notifyTileAndComplication(context: android.content.Context) {
    org.ntust.app.tigerduck.wear.tile.NextClassTileService.requestUpdate(context)
    org.ntust.app.tigerduck.wear.complication.NextClassComplicationService.requestUpdate(context)
}

/**
 * The accent gradient a schedule payload carries, or null for a single color: the gradient's JSON
 * ([WearProtocol.Schedule.KEY_ACCENT_GRADIENT]), which reads as none when it is damaged, of another
 * type, or from a newer build with a style this one does not know. A phone of the release before
 * sends an end and a direction instead, which read as two stops of a linear gradient from the
 * accent, running from the top left without a direction.
 */
internal fun accentGradientOf(map: DataMap): AccentGradient? {
    if (map.containsKey(WearProtocol.Schedule.KEY_ACCENT_GRADIENT)) {
        // getString answers null for a value of another type, as Bundle does.
        return AccentGradient.decode(map.getString(WearProtocol.Schedule.KEY_ACCENT_GRADIENT))
    }
    val start = rgbOf(map.getString(WearProtocol.Schedule.KEY_ACCENT)) ?: return null
    val end = rgbOf(map.getString(WearProtocol.Schedule.KEY_ACCENT_END)) ?: return null
    // DataMap.getInt answers 0, a direction of its own, for a key it lacks.
    val direction = if (map.containsKey(WearProtocol.Schedule.KEY_ACCENT_DIRECTION)) {
        map.getInt(WearProtocol.Schedule.KEY_ACCENT_DIRECTION)
    } else {
        AccentGradientDirection.DEFAULT.code
    }
    return AccentGradient.legacy(start, end, direction)
}

/** The RGB of a `#RRGGBB` the phone sends, or null for anything else. */
internal fun rgbOf(hex: String?): Int? =
    hex?.takeIf { it.length == 7 && it.startsWith("#") }?.drop(1)?.toIntOrNull(16)
