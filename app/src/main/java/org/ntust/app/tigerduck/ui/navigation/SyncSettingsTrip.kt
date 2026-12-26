package org.ntust.app.tigerduck.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalCodeViewModel
import org.ntust.app.tigerduck.ui.screen.settings.SettingsLink

/**
 * A visit to TigerSync's page from the pairing code's Go to settings: the back stack entry it
 * opened as, [pageId], over the page on [from]'s route. iOS opens the settings over the sheet, which
 * is there again as they close; here they are a page, so the sheet opens again on the way back.
 */
data class SyncSettingsTrip(val pageId: String, val from: String?)

/** Opens TigerSync's page for the pairing code; null when it did not open. */
internal fun NavController.startSyncSettingsTrip(): SyncSettingsTrip? {
    openSettings(SettingsLink.CLOUD_SYNC)
    val page = currentBackStackEntry?.takeIf { it.destination.route == SettingsLink.CLOUD_SYNC.route } ?: return null
    return SyncSettingsTrip(page.id, previousBackStackEntry?.destination?.route)
}

/** Whether [trip] still has its page open, on screen or under a page opened from it. */
private fun NavController.isOn(trip: SyncSettingsTrip): Boolean =
    runCatching { getBackStackEntry(SettingsLink.CLOUD_SYNC.route) }.getOrNull()?.id == trip.pageId

/**
 * Ends the visit [codes] waits for once its page is gone: back on the page it was opened from, by
 * whatever way, the pairing code may show again; anywhere else, the student went on to something else.
 */
@Composable
internal fun EndsSyncSettingsTrip(navController: NavController, codes: PenPalCodeViewModel) {
    val trip by codes.trip.collectAsStateWithLifecycle()
    LaunchedEffect(navController, trip) {
        val under = trip ?: return@LaunchedEffect
        navController.currentBackStackEntryFlow.collect { shown ->
            if (!navController.isOn(under)) codes.tripEnded(cameBack = shown.destination.route == under.from)
        }
    }
}
