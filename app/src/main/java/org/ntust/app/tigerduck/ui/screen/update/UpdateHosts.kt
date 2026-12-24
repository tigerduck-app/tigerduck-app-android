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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.update.UpdateChecker
import org.ntust.app.tigerduck.update.UpdateStore
import java.util.UUID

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
 * The notice of a build the backend no longer serves ([tooOld]), and one prompt at a time: [held],
 * the prompts that wait for it, shows while the notice is not up, so none stays held once it was
 * closed. They wait for the wizard or the privacy page shown again too ([setupPageShowing]), which
 * the notice comes up over: it is answered first.
 */
@Composable
internal fun UpdatePrompts(
    tooOld: Boolean,
    setupPageShowing: Boolean,
    openStore: (Context) -> Unit = { UpdateStore.open(it) },
    run: String = THIS_RUN,
    held: @Composable () -> Unit,
) {
    // The gate never un-latches, so without this the notice would come straight back. The run of the
    // app it was read in, as a window the system rebuilds in a new process is a launch: told again.
    var readIn by rememberSaveable { mutableStateOf<String?>(null) }
    // A notice can come up over a prompt already open: what it saved comes back with it.
    val kept = rememberSaveableStateHolder()
    if (tooOld && readIn != run) {
        UpdateNotice(onRead = { readIn = run }, openStore)
    } else if (!setupPageShowing) {
        kept.SaveableStateProvider(HELD) { held() }
    }
}

private const val HELD = "held"

/** Names this process, as no other one is named. */
private val THIS_RUN = UUID.randomUUID().toString()

/**
 * The notice of a build a self-hosted backend no longer serves, or that was answered a 410 naming no
 * code; [openStore] opens the store the build came from, Play or F-Droid. One the official backend
 * names retired gets the page that cannot be closed instead ([RequiredUpdateWall]).
 *
 * Not a hard wall: only what goes through our backend stops, syncing and pen pals above all. The
 * class table, the school's own pages and the mail go on, so it can be closed once read, and
 * returns at the next launch once the backend has answered that one too, so not while offline.
 */
@Composable
private fun UpdateNotice(onRead: () -> Unit, openStore: (Context) -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onRead,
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
        dismissButton = {
            TextButton(onClick = onRead) {
                Text(stringResource(R.string.action_got_it))
            }
        },
    )
}
