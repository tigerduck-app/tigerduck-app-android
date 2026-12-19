// The battery row's way to its settings on vivo and ColorOS, which let no other app open
// the switch that lets an app run in the background: App info opens with its battery row
// flashing, and the rest is up to the user. So before opening it the app says where to
// tap, in a dialog, and names the first tap once more in a toast as the page opens. The labels are the
// phone's own, in its system language (live-updates-compat's backgroundSettingsSteps).

package org.ntust.app.tigerduck.ui.component

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.notification.AppPermission
import org.ntust.app.tigerduck.notification.BatteryGuide
import org.ntust.app.tigerduck.notification.SystemPermissions
import org.ntust.app.tigerduck.notification.batteryGuide
import org.ntust.app.tigerduck.notification.needsBatteryGuide

/**
 * Opens a permission's settings page, as [SystemPermissions.openSettings] does. For the battery
 * row on vivo or ColorOS, while the app is not allowed, it shows the guide first, and opens the
 * page from the guide's button.
 */
@Composable
fun rememberPermissionSettingsOpener(systemPermissions: SystemPermissions): (AppPermission) -> Unit {
    var guide by remember { mutableStateOf<BatteryGuide?>(null) }
    val context = LocalContext.current
    guide?.let { shown ->
        BatteryGuideDialog(
            guide = shown,
            onGo = {
                guide = null
                // The first tap once more as the page opens, where the dialog cannot follow. Only
                // the first: a text toast shows two lines, and vivo's three English labels run
                // past them; the dialog had the whole list.
                shown.steps?.firstOrNull()?.let { first ->
                    Toast.makeText(context, context.getString(R.string.permission_battery_guide_step_first, first), Toast.LENGTH_LONG).show()
                }
                systemPermissions.openSettings(AppPermission.BATTERY_OPTIMIZATION)
            },
            onDismiss = { guide = null },
        )
    }
    val scope = rememberCoroutineScope()
    return remember(systemPermissions, scope) {
        { permission: AppPermission ->
            if (!systemPermissions.needsBatteryGuide(permission)) {
                systemPermissions.openSettings(permission)
            } else {
                // The steps come from the phone's settings apps, each loaded for a label or two:
                // not work for the tap's frame.
                scope.launch {
                    val next = withContext(Dispatchers.IO) { systemPermissions.batteryGuide(permission) }
                    if (next != null) guide = next else systemPermissions.openSettings(permission)
                }
            }
        }
    }
}

@Composable
private fun BatteryGuideDialog(guide: BatteryGuide, onGo: () -> Unit, onDismiss: () -> Unit) {
    TigerDuckDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.permission_battery_guide_title),
        confirmText = stringResource(R.string.action_go_to_settings),
        onConfirm = onGo,
        dismissText = stringResource(R.string.action_cancel),
        content = {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val steps = guide.steps
                if (steps == null) {
                    // The phone's settings apps do not have the labels under the names measured:
                    // what to set, without where.
                    guide.advice?.let { Text(stringResource(it.text, it.brand), style = MaterialTheme.typography.bodyMedium) }
                } else {
                    Text(stringResource(R.string.permission_battery_guide_intro, guide.brand), style = MaterialTheme.typography.bodyMedium)
                    steps.forEachIndexed { i, label ->
                        val step = when (i) {
                            0 -> R.string.permission_battery_guide_step_first
                            steps.lastIndex -> R.string.permission_battery_guide_step_last
                            else -> R.string.permission_battery_guide_step
                        }
                        Text("${i + 1}. " + stringResource(step, label), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
    )
}
