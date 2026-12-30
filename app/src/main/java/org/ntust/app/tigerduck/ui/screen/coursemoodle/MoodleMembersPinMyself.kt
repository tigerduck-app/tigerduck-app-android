package org.ntust.app.tigerduck.ui.screen.coursemoodle

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.GuessDepartmentsPreference
import org.ntust.app.tigerduck.data.preferences.PinMyselfPreference
import org.ntust.app.tigerduck.ui.component.PageMenuSwitch

/**
 * "Pin myself" in the members list's ⋮, above Settings, as iOS's `PageMenuToggle(row: .pinMyself)`
 * (tigerduck-app#1032). Settings has the same switch (`PinMyselfSetting`).
 */
@Composable
internal fun PinMyselfMenuSwitch(pin: PinMyselfPreference, close: () -> Unit) {
    val on by pin.flow.collectAsStateWithLifecycle()
    PageMenuSwitch(stringResource(R.string.course_members_pin_myself), on, icon = Icons.Filled.PushPin, onCheckedChange = {
        pin.value = it
        close()
    })
}

/** "Show guessed departments" after it, as iOS's `PageMenuToggle(row: .guessDepartments)`; Settings has the same switch (`GuessDepartmentsSetting`). */
@Composable
internal fun GuessDepartmentsMenuSwitch(guess: GuessDepartmentsPreference, close: () -> Unit) {
    val on by guess.flow.collectAsStateWithLifecycle()
    PageMenuSwitch(stringResource(R.string.course_members_show_guessed_departments), on, onCheckedChange = {
        guess.value = it
        close()
    })
}
