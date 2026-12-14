package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.notification.AppPermission
import org.ntust.app.tigerduck.notification.SystemPermissions
import org.ntust.app.tigerduck.notification.vendorAdvice
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

/**
 * Watches the device's notification / exact-alarm / battery-optimisation
 * permission states while any part of the app is on-screen. If a permission
 * that the user previously granted has been silently revoked (e.g. from the
 * system settings), or one they turned down when the app asked, surface a
 * single unified warning with per-permission "fix it" buttons and a
 * "以後不再提醒" checkbox per row.
 */
@Composable
fun PermissionWarningDialogHost(systemPermissions: SystemPermissions) {
    var revoked by remember { mutableStateOf<List<AppPermission>>(emptyList()) }

    LaunchedEffect(Unit) {
        revoked = systemPermissions.revokedOrDeclinedUnmuted()
    }

    // Re-check each time the activity returns to the foreground — that covers
    // the case where the user just came back from the system settings app.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                systemPermissions.recordCurrentGrants()
                revoked = systemPermissions.revokedOrDeclinedUnmuted()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Before the return below, so a guide opened from the popup outlives it.
    val openSettings = rememberPermissionSettingsOpener(systemPermissions)

    if (revoked.isEmpty()) return

    // Up: said to SystemPermissions, so the Play rating ask
    // (ReviewPromptHost) does not open over the dialog; taken back when it
    // closes.
    DisposableEffect(Unit) {
        systemPermissions.setWarningShowing(true)
        onDispose { systemPermissions.setWarningShowing(false) }
    }

    // Closing the popup acknowledges any launch-prompt refusal it showed, so
    // that refusal is not listed again on the next ON_RESUME; a revoke after
    // grant still is, until muted.
    val close = {
        systemPermissions.dismissRefusalWarnings()
        revoked = emptyList()
    }
    TigerDuckDialog(
        onDismissRequest = close,
        icon = { Icon(Icons.Filled.Warning, contentDescription = null) },
        title = stringResource(R.string.permission_warning_title),
        confirmText = stringResource(R.string.permission_warning_action_later),
        onConfirm = close,
        content = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.permission_warning_description),
                    style = MaterialTheme.typography.bodyMedium,
                )
                revoked.forEachIndexed { idx, p ->
                    if (idx > 0) HorizontalDivider()
                    RevokedPermissionItem(
                        permission = p,
                        systemPermissions = systemPermissions,
                        // The settings page even for notifications, never the
                        // runtime prompt: this row shows once the user has
                        // switched the permission off or refused it — usually
                        // the launch prompt moments ago — and from there stock
                        // Android answers the prompt with a silent denial (a
                        // dead button) while HyperOS shows it all over again.
                        // ON_RESUME re-checks once they come back.
                        onOpenSettings = { openSettings(p) },
                        onMute = {
                            systemPermissions.setMuted(p, true)
                            revoked = systemPermissions.revokedOrDeclinedUnmuted()
                        },
                    )
                }
            }
        },
    )
}

@Composable
private fun RevokedPermissionItem(
    permission: AppPermission,
    systemPermissions: SystemPermissions,
    onOpenSettings: () -> Unit,
    onMute: () -> Unit,
) {
    var muteChecked by remember(permission) { mutableStateOf(systemPermissions.isMuted(permission)) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            stringResource(SystemPermissions.displayNameResId(permission)),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
        )
        // Every row here is off, so on vivo or ColorOS the battery row says what to set there.
        val advice = systemPermissions.vendorAdvice(permission, granted = false)
        Text(
            if (advice != null) stringResource(advice.text, advice.brand) else stringResource(SystemPermissions.descriptionResId(permission)),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
            modifier = Modifier.padding(top = 2.dp),
        )
        TextButton(
            onClick = onOpenSettings,
            contentPadding = PaddingValues(horizontal = 0.dp),
        ) { Text(stringResource(R.string.action_go_to_settings)) }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    muteChecked = !muteChecked
                    if (muteChecked) onMute() else systemPermissions.setMuted(permission, false)
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = muteChecked,
                onCheckedChange = {
                    muteChecked = it
                    if (it) onMute() else systemPermissions.setMuted(permission, false)
                },
            )
            Text(
                stringResource(R.string.permission_warning_mute_item),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}
