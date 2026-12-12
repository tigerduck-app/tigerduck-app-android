package org.ntust.app.tigerduck.ui.screen.announcements

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.notification.AppPermission
import org.ntust.app.tigerduck.notification.SystemPermissions
import org.ntust.app.tigerduck.push.BulletinPushSwitch
import org.ntust.app.tigerduck.ui.component.ContentCard
import org.ntust.app.tigerduck.ui.component.flashOnRequest
import org.ntust.app.tigerduck.ui.screen.settings.rememberAllowNotificationsAction
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

/** iOS's `.orange`, as the page's other warnings. */
private val WarningColor = Color(0xFFFF9500)

/**
 * The device's bulletin push switch, on top of the bulletin notifications page (play only: F-Droid
 * has no push and shows its notice instead), as iOS's `BulletinPushSection`: under the push
 * settings' header, which a search for them flashes, with the footer that says how pushes are
 * delivered. [onTurn] turns it; see [BulletinPushCard] for when it is asked.
 */
internal fun LazyListScope.bulletinPushSection(
    push: BulletinPushSwitch.State,
    systemPermissions: SystemPermissions,
    onTurn: (Boolean) -> Unit,
) {
    item {
        Text(
            text = stringResource(R.string.bulletin_push_settings_header),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.outline,
        )
    }
    item { BulletinPushCard(push, systemPermissions, onTurn) }
    item {
        Text(
            text = stringResource(R.string.bulletin_push_footer),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
        )
    }
}

/**
 * The switch itself. Turning it on needs the notification permission first, as iOS's `enablePush`
 * asks for it: allowed already, or below Android 13, it turns at once; otherwise the shared
 * "allow notifications" action asks, or opens the settings page once the system will not ask
 * again, and the switch turns only once the permission is given: at the prompt's answer, or at
 * the return from the settings page, once, whatever was done there. Turning it off needs nothing.
 * While it is off and the system will not ask, a line says the settings page is where to allow
 * them, as iOS's footer does.
 */
@Composable
private fun BulletinPushCard(
    push: BulletinPushSwitch.State,
    systemPermissions: SystemPermissions,
    onTurn: (Boolean) -> Unit,
) {
    val turn by rememberUpdatedState(onTurn)
    var blocked by remember { mutableStateOf(systemPermissions.notificationsOnlyInSettings()) }
    // A turn on that went to ask for the permission, taken up at the return to the page.
    var askedToTurnOn by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        blocked = systemPermissions.notificationsOnlyInSettings()
        if (askedToTurnOn) {
            askedToTurnOn = false
            if (systemPermissions.isGranted(AppPermission.NOTIFICATIONS)) turn(true)
        }
        onPauseOrDispose { }
    }
    val allowNotifications = rememberAllowNotificationsAction(systemPermissions) {
        askedToTurnOn = false
        blocked = systemPermissions.notificationsOnlyInSettings()
        if (systemPermissions.isGranted(AppPermission.NOTIFICATIONS)) turn(true)
    }
    ContentCard(applyOuterPadding = false) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .flashOnRequest(stringResource(R.string.bulletin_push_settings_header))
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.bulletin_push_status_label),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                )
                Text(
                    text = stringResource(R.string.bulletin_push_enable_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (!push.on && blocked) Warning(stringResource(R.string.permission_not_granted_tap_settings))
                if (push.failed) Warning(stringResource(R.string.settings_server_push_update_failed))
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = push.on,
                enabled = !push.busy,
                onCheckedChange = { on ->
                    when {
                        !on -> onTurn(false)
                        systemPermissions.isGranted(AppPermission.NOTIFICATIONS) -> onTurn(true)
                        else -> {
                            askedToTurnOn = true
                            allowNotifications()
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun Warning(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = WarningColor,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/** Notifications are off and the system will no longer ask: only the settings page turns them on. */
private fun SystemPermissions.notificationsOnlyInSettings(): Boolean =
    !isGranted(AppPermission.NOTIFICATIONS) && !canPromptForNotifications()
