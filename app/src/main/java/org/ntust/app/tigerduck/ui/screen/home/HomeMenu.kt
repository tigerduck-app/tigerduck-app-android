package org.ntust.app.tigerduck.ui.screen.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.AppState
import org.ntust.app.tigerduck.ui.component.PageMenu
import org.ntust.app.tigerduck.ui.component.PageMenuSwitch
import org.ntust.app.tigerduck.ui.component.PageSettings
import org.ntust.app.tigerduck.ui.component.PageSettingsItem
import org.ntust.app.tigerduck.ui.screen.settings.AssignmentReminderSwitch
import org.ntust.app.tigerduck.ui.screen.settings.LiveUpdatesSwitch
import javax.inject.Inject

/**
 * Home's three switches as the ⋮ shows them, read as their settings rows show them: Live Updates
 * held back by the phone ([LiveUpdatesSwitch.isHeldBack]) read off and dimmed in both. The full
 * due date's switch went with tigerduck-app-android#930: a row shows its date and time anyway.
 */
internal data class HomeMenuSwitches(
    val invertSlider: Boolean,
    val assignmentReminders: Boolean,
    val liveUpdates: Boolean,
    val liveUpdatesHeldBack: Boolean = false,
)

/**
 * What Home's ⋮ reads and turns. Each switch writes what its row in Settings writes, through the
 * same code: the slider's direction on [AppState], as Settings and Other settings set it;
 * reminders and Live Updates through the switches their own pages turn.
 *
 * None of the three waits for TigerSync on this phone, unlike iOS, where the backend sends the
 * reminders and the Live Activity: Android arms its own reminders and posts its own Live Update,
 * both pages work with TigerSync off, and fdroid has no TigerSync to turn on. So none is dimmed
 * for it. Live Updates are dimmed only where the phone holds them back, as on their own page,
 * which says why and links to the setting.
 */
@HiltViewModel
class HomeMenuViewModel @Inject constructor(
    private val appState: AppState,
    private val assignmentReminders: AssignmentReminderSwitch,
    private val liveUpdates: LiveUpdatesSwitch,
) : ViewModel() {
    internal fun switches() = HomeMenuSwitches(
        invertSlider = appState.invertSliderDirection,
        assignmentReminders = assignmentReminders.isOn,
        liveUpdates = liveUpdates.isOn,
        liveUpdatesHeldBack = liveUpdates.isHeldBack,
    )

    fun setInvertSlider(on: Boolean) {
        appState.invertSliderDirection = on
    }

    fun setAssignmentReminders(on: Boolean) = assignmentReminders.setEnabled(on, viewModelScope)

    fun setLiveUpdates(on: Boolean) = liveUpdates.setEnabled(on)
}

/** Home's ⋮, as iOS's: Edit Home, then three of its settings, then Settings. */
@Composable
internal fun rememberHomeMenu(onEdit: () -> Unit, viewModel: HomeMenuViewModel = hiltViewModel()): PageMenu =
    homeMenu(
        switches = viewModel::switches,
        onEdit = onEdit,
        onInvertSlider = viewModel::setInvertSlider,
        onAssignmentReminders = viewModel::setAssignmentReminders,
        onLiveUpdates = viewModel::setLiveUpdates,
    )

/** [switches] is read as the menu opens: it shows them as they are then, and a pick closes it. */
@Composable
internal fun homeMenu(
    switches: () -> HomeMenuSwitches,
    onEdit: () -> Unit,
    onInvertSlider: (Boolean) -> Unit,
    onAssignmentReminders: (Boolean) -> Unit,
    onLiveUpdates: (Boolean) -> Unit,
) = PageMenu(label = stringResource(R.string.home_more_actions)) { close ->
    val on = switches()
    val closing: ((Boolean) -> Unit) -> (Boolean) -> Unit = { write -> { close(); write(it) } }
    DropdownMenuItem(
        text = { Text(stringResource(R.string.home_edit)) },
        leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
        onClick = {
            close()
            onEdit()
        },
    )
    HorizontalDivider()
    PageMenuSwitch(stringResource(R.string.settings_invert_slider_direction), on.invertSlider, closing(onInvertSlider), icon = Icons.Filled.SwapHoriz)
    PageMenuSwitch(
        stringResource(R.string.settings_assignment_due_reminder), on.assignmentReminders, closing(onAssignmentReminders), icon = Icons.Filled.Notifications,
    )
    PageMenuSwitch(
        stringResource(R.string.live_activity_channel_name), on.liveUpdates, closing(onLiveUpdates),
        enabled = !on.liveUpdatesHeldBack, icon = Icons.Filled.Bolt,
    )
    HorizontalDivider()
    PageSettingsItem(PageSettings.HOME, close)
}
