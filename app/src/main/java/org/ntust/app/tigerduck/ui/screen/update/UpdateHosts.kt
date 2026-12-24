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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
 * when an update is awaiting the user's choice. Flavor-safe: on fdroid the
 * flow is permanently null, so the dialog never mounts.
 *
 * Pulls the hosting Activity from `LocalActivity` because the "Update Now"
 * deep link needs an Activity context (FLAG_ACTIVITY_NEW_TASK is required
 * for the Play Store intent, and using the application context for that
 * silently no-ops on some OEM launchers).
 */
@Composable
internal fun UpdatePromptHost(updateChecker: UpdateChecker) {
    val pending by updateChecker.pendingUpdate.collectAsStateWithLifecycle()
    val activity = LocalActivity.current ?: return
    if (pending != null) {
        UpdatePromptDialog(
            onUpdateNow = { updateChecker.onUpdateNow(activity) },
            onLater = { updateChecker.onLater() },
            onSkipThisVersion = { updateChecker.onSkipThisVersion() },
            onDismissRequest = { updateChecker.dismissPrompt() },
        )
    }
}

/**
 * The update notice [need] calls for, and one prompt at a time: [held], the prompts that wait for
 * it, shows while the notice is not up, so none stays held once a notice that can be closed is.
 * They wait for the wizard or the privacy page shown again too ([setupPageShowing]), which the
 * notice comes up over: it is answered first.
 */
@Composable
internal fun UpdatePrompts(
    need: UpdateNeed,
    setupPageShowing: Boolean,
    openStore: (Context) -> Unit = { UpdateStore.open(it) },
    held: @Composable () -> Unit,
) {
    // Per window, not kept: the gate never un-latches, so without this the
    // notice would come straight back.
    var read by rememberSaveable { mutableStateOf(false) }
    // A notice can come up over a prompt already open: what it saved comes back with it.
    val kept = rememberSaveableStateHolder()
    if (need.noticeShowing(read)) {
        UpdateNotice(need, onRead = { read = true }, openStore)
    } else if (!setupPageShowing) {
        kept.SaveableStateProvider(HELD) { held() }
    }
}

private const val HELD = "held"

/**
 * The one notice for a build the server no longer answers, whichever way it said so; [openStore]
 * opens the store the build came from, Play or F-Droid.
 *
 * [UpdateNeed.ADVISED], after a 410, is not a hard wall: much of the app is local — the class
 * table, the time machine, cached announcements — so it can be closed once read, and returns
 * at the next launch's 410.
 *
 * [UpdateNeed.REQUIRED], below the minimum version the maintainers set (#611), cannot be closed.
 * It goes when the backend answers with a minimum this build meets, and lasts no longer than the
 * process: the next one shows it once the backend has answered it too, so not while offline.
 */
@Composable
private fun UpdateNotice(need: UpdateNeed, onRead: () -> Unit, openStore: (Context) -> Unit) {
    val required = need == UpdateNeed.REQUIRED
    val context = LocalContext.current

    AlertDialog(
        onDismissRequest = { if (!required) onRead() },
        properties = DialogProperties(dismissOnBackPress = !required, dismissOnClickOutside = !required),
        title = { Text(stringResource(R.string.update_required_title)) },
        text = { Text(stringResource(R.string.update_required_message)) },
        confirmButton = {
            TextButton(onClick = {
                openStore(context)
                onRead()
            }) {
                Text(stringResource(R.string.update_required_action))
            }
        },
        dismissButton = if (required) null else {
            {
                TextButton(onClick = onRead) {
                    Text(stringResource(R.string.action_got_it))
                }
            }
        },
    )
}
