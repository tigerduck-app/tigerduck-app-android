package org.ntust.app.tigerduck.ui.screen.update

import android.content.Context
import androidx.activity.compose.LocalActivity
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.update.UpdateChecker
import org.ntust.app.tigerduck.update.UpdateNeed
import org.ntust.app.tigerduck.update.UpdateStore

/**
 * Observes [UpdateChecker.pendingUpdate] and renders [UpdatePromptDialog]
 * when an update is awaiting the user's choice, unless something that comes
 * first is up ([held]). Flavor-safe: on fdroid the flow is permanently null,
 * so the dialog never mounts.
 *
 * Pulls the hosting Activity from `LocalActivity` because the "Update Now"
 * deep link needs an Activity context (FLAG_ACTIVITY_NEW_TASK is required
 * for the Play Store intent, and using the application context for that
 * silently no-ops on some OEM launchers).
 */
@Composable
internal fun UpdatePromptHost(updateChecker: UpdateChecker, held: Boolean) {
    val pending by updateChecker.pendingUpdate.collectAsStateWithLifecycle()
    val activity = LocalActivity.current ?: return
    if (pending != null && !held) {
        UpdatePromptDialog(
            onUpdateNow = { updateChecker.onUpdateNow(activity) },
            onLater = { updateChecker.onLater() },
            onSkipThisVersion = { updateChecker.onSkipThisVersion() },
            onDismissRequest = { updateChecker.dismissPrompt() },
        )
    }
}

/**
 * The one notice for a build the server no longer answers, whichever way it said so; [openStore]
 * opens the store the build came from, Play or F-Droid.
 *
 * [UpdateNeed.ADVISED], after a 410, is not a hard wall: much of the app is local — the class
 * table, the time machine, cached announcements — so it can be dismissed once read, and returns
 * at the next launch's 410.
 *
 * [UpdateNeed.REQUIRED], below the minimum version the maintainers set (#611), stays until the
 * app is updated, or the backend answers with a minimum this build meets.
 */
@Composable
internal fun UpdateRequiredHost(need: UpdateNeed, openStore: (Context) -> Unit = { UpdateStore.open(it) }) {
    // Per-composition, not persisted: the gate never un-latches, so without
    // this the dialog would immediately re-show itself.
    var acknowledged by rememberSaveable { mutableStateOf(false) }
    val required = need == UpdateNeed.REQUIRED
    val context = LocalContext.current
    if (need == UpdateNeed.NONE || (acknowledged && !required)) return

    AlertDialog(
        onDismissRequest = { if (!required) acknowledged = true },
        properties = DialogProperties(dismissOnBackPress = !required, dismissOnClickOutside = !required),
        title = { Text(stringResource(R.string.update_required_title)) },
        text = { Text(stringResource(R.string.update_required_message)) },
        confirmButton = {
            TextButton(onClick = {
                openStore(context)
                acknowledged = true
            }) {
                Text(stringResource(R.string.update_required_action))
            }
        },
        dismissButton = if (required) null else {
            {
                TextButton(onClick = { acknowledged = true }) {
                    Text(stringResource(R.string.action_got_it))
                }
            }
        },
    )
}
