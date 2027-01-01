package org.ntust.app.tigerduck.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.notification.AppPermission
import org.ntust.app.tigerduck.notification.SystemPermissions
import org.ntust.app.tigerduck.push.DevicePushSwitch
import org.ntust.app.tigerduck.push.PenPalPushSwitch
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalChangeFailedDialog
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalChangeFailure
import javax.inject.Inject

/** The pen pal notifications' switch, turned under the sign-in that stands. */
@HiltViewModel
class PenPalNotificationsViewModel @Inject constructor(
    private val push: PenPalPushSwitch,
    private val sessions: AccountSessions,
    val systemPermissions: SystemPermissions,
) : ViewModel() {
    val state: StateFlow<DevicePushSwitch.State> = push.state

    // Before any coroutine, so a later sign-in never stands in for the one that asked.
    @OptIn(StartsAccountWork::class)
    private fun signInNow() = sessions.school.current

    fun set(on: Boolean) {
        val now = push.state.value
        if (now.busy || now.on == on) return
        val signIn = signInNow()
        viewModelScope.launch {
            try {
                push.set(on, signIn)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Kept by the switch ([DevicePushSwitch.State.failed]), which the row shows.
            }
        }
    }

    fun failureSeen() = push.failureSeen()
}

@Composable
internal fun PenPalNotificationsRow(state: SettingsState) {
    val viewModel: PenPalNotificationsViewModel = hiltViewModel()
    val push by viewModel.state.collectAsStateWithLifecycle()
    PenPalNotificationsRow(state, push, viewModel.systemPermissions, viewModel::set, viewModel::failureSeen)
}

/**
 * Whether the backend tells this device of pen pal requests and new pen pals (iOS
 * PenPalNotificationsToggle). The backend sends them, so the switch moves only once it took the
 * change, and a change it did not take says so. Turning it on asks for the notification
 * permission while the system still shows its prompt, and turns on whatever the answer is: the
 * permission has its own page beside this one.
 */
@Composable
internal fun PenPalNotificationsRow(
    state: SettingsState,
    push: DevicePushSwitch.State,
    systemPermissions: SystemPermissions,
    onTurn: (Boolean) -> Unit,
    onFailureSeen: () -> Unit,
) {
    var asked by rememberSaveable { mutableStateOf(false) }
    val askPermission = rememberAllowNotificationsAction(systemPermissions) { onTurn(true) }
    val row = SettingsRow.NOTIFICATION_PEN_PALS
    SettingsToggleRow(
        label = row.label(),
        checked = state.schoolSignedIn && push.on,
        enabled = !push.busy,
        closedReason = row.closedText(state),
    ) { on ->
        val asks = on && !asked && !systemPermissions.isGranted(AppPermission.NOTIFICATIONS) && systemPermissions.canPromptForNotifications()
        if (asks) {
            asked = true
            askPermission()
        } else {
            onTurn(on)
        }
    }
    // As the iPhone names it, whatever kept the change from being taken.
    if (push.failed) PenPalChangeFailedDialog(PenPalChangeFailure.OFFLINE, onFailureSeen)
}
