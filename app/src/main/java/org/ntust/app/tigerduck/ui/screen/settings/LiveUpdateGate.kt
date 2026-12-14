// What stands between the user and a working Live Update, for its settings page: a
// permission it needs (LiveActivityPermissions), or, on overseas vivo and OPPO, the
// phone's own battery manager holding the app back, which stalls a Live Update where it
// stands. In the second case the master switch is closed, whatever is stored, until the
// user lets the app run in the background (notification/VendorBattery.kt).

package org.ntust.app.tigerduck.ui.screen.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.liveactivity.LiveActivityPermissions
import org.ntust.app.tigerduck.notification.AppPermission
import org.ntust.app.tigerduck.notification.SystemPermissions
import org.ntust.app.tigerduck.notification.displayBrand
import org.ntust.app.tigerduck.notification.liveUpdatesBlockedByBackground
import org.ntust.app.tigerduck.ui.component.ContentCard
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

/** The permissions a Live Update is [missing], and the phone's brand while it holds the app back. */
internal data class LiveUpdateGaps(val missing: List<AppPermission>, val heldBackBy: String?)

/**
 * [LiveUpdateGaps], read again at each ON_RESUME, as NotificationPermissionSettingsScreen
 * does: the user leaves to grant something and comes back, and the page has to have
 * noticed. Read-only on purpose: recordCurrentGrants() stays with 通知權限設定 and
 * the warning popup's own ON_RESUME, so the revocation warning keeps its writers
 * where they are, though the battery card here opens a setting too.
 */
@Composable
internal fun rememberLiveUpdateGaps(systemPermissions: SystemPermissions): LiveUpdateGaps {
    fun read() = LiveUpdateGaps(
        missing = LiveActivityPermissions.missing(systemPermissions.states()),
        heldBackBy = systemPermissions.deviceSkin().displayBrand.takeIf { systemPermissions.liveUpdatesBlockedByBackground() },
    )
    var gaps by remember { mutableStateOf(read()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) gaps = read()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return gaps
}

/**
 * The master switch. While [heldBackBy]'s phone holds the app back it is closed, shown off,
 * with the reason under it and the way to the battery settings.
 */
@Composable
internal fun LiveUpdateEnableCard(
    enabled: Boolean,
    heldBackBy: String?,
    onEnabledChange: (Boolean) -> Unit,
    onOpenBatterySettings: () -> Unit,
) {
    val reason = heldBackBy?.let { stringResource(R.string.live_activity_blocked_background, it) }
    ContentCard {
        Column {
            SettingsToggleRow(
                stringResource(R.string.live_activity_settings_enable),
                enabled && reason == null,
                closedReason = reason,
                onCheckedChange = onEnabledChange,
            )
            if (reason != null) {
                HorizontalDivider()
                Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
                    Text(
                        reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
                    )
                    TextButton(onClick = onOpenBatterySettings, contentPadding = PaddingValues(horizontal = 0.dp)) {
                        Text(stringResource(R.string.action_go_to_settings))
                    }
                }
            }
        }
    }
}
