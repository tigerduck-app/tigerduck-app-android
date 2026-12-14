// The system-permission rows shown on the notification-permission settings
// screen, plus the routing that decides what tapping one does. Lived on the
// Live Updates settings screen before spec §6 moved the whole
// system-permissions section out to its own screen — Live Updates keeps its
// display/sound/lock-screen/timing settings and shows no permission *states*
// at all now, only the one-line PermissionGapLinkRow below that points back
// here when something it needs is off.
//
// A tap on a row always opens the permission's settings page, notifications
// included. The screen asks for the runtime permission once, on arrival, and
// only while the OS will still show it; a tap that asked again was dead
// whenever the OS answered with a silent
// denial — stock Android after two refusals, HyperOS with notifications
// switched off — though the row says "tap to go to settings". The caller
// re-reads the permission states on every ON_RESUME, which covers the user
// coming back from that page. The "allow notifications" buttons elsewhere
// share one routing too — rememberAllowNotificationsAction below.

package org.ntust.app.tigerduck.ui.screen.settings

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.notification.AppPermission
import org.ntust.app.tigerduck.notification.SystemPermissions
import org.ntust.app.tigerduck.ui.component.flashOnRequest
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

/** iOS systemRed, the "off" dot on every permission surface in the app. */
private val NotGrantedDotColor = Color(0xFFFF3B30)

/** iOS systemOrange: a setting the app cannot read, which the row explains instead. */
internal val VendorAdviceDotColor = Color(0xFFFF9500)

/**
 * What an "allow notifications" button does, for the surfaces that offer one
 * (onboarding, 公告訂閱). One prompt per visit, and only while
 * [SystemPermissions.canPromptForNotifications] says the OS will still show
 * it; every other tap opens the settings page. A second request can come back
 * as a silent denial and leave the tap dead. [onResult] runs after the prompt
 * answers, for the caller to re-read its permission state.
 */
@Composable
internal fun rememberAllowNotificationsAction(
    systemPermissions: SystemPermissions,
    onResult: () -> Unit,
): () -> Unit {
    var askedHere by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            systemPermissions.recordCurrentGrants()
        } else {
            systemPermissions.recordDeclined(AppPermission.NOTIFICATIONS)
        }
        onResult()
    }
    return {
        if (!askedHere && systemPermissions.canPromptForNotifications()) {
            askedHere = true
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            systemPermissions.openSettings(AppPermission.NOTIFICATIONS)
        }
    }
}

/**
 * The single row the Live Updates screen shows above its settings while a
 * permission a Live Update depends on is off — see
 * [org.ntust.app.tigerduck.liveactivity.LiveActivityPermissions] for which
 * ones and why.
 *
 * It is a way in to 通知權限設定, not a second permission list: the states,
 * the runtime prompt and the settings deep links all stay on that screen, so
 * there is only ever one place that asks for a permission. The red dot is
 * [PermissionRow]'s, the chevron [SettingsLinkRow]'s — the row reads as both
 * a warning and a destination because it is both.
 */
@Composable
internal fun PermissionGapLinkRow(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { role = Role.Button }
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(NotGrantedDotColor)
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                stringResource(R.string.notification_permission_settings_nav_title),
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            )
            Text(
                stringResource(R.string.permission_not_granted_tap_settings),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
            )
        }
        Icon(
            Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.DISABLED),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
internal fun PermissionRow(
    state: org.ntust.app.tigerduck.notification.PermissionState,
    onClick: () -> Unit,
) {
    // A granted row opens the same settings page a missing one does, so a
    // permission can be turned off from here as well as on. Only a row for a
    // permission this Android version does not have stays inert: there is no
    // page to send it to.
    val clickable = state.applicable
    val name = stringResource(SystemPermissions.displayNameResId(state.permission))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .flashOnRequest(name)
            .let { if (clickable) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(
                    when {
                        !state.applicable -> Color(0xFFB0B0B0)
                        state.vendorAdvice != null -> VendorAdviceDotColor
                        state.granted -> Color(0xFF34C759)
                        else -> NotGrantedDotColor
                    }
                )
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                name,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            )
            Text(
                when {
                    !state.applicable -> stringResource(R.string.permission_not_applicable)
                    state.vendorAdvice != null -> stringResource(R.string.permission_battery_vendor_check)
                    state.granted -> stringResource(R.string.permission_granted)
                    else -> stringResource(R.string.permission_not_granted_tap_settings)
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
            )
            // The platform's "allowed" is no answer on this phone, so the row says what to set.
            state.vendorAdvice?.let {
                Text(
                    stringResource(it),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}
