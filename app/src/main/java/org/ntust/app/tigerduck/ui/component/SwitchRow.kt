package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A row that is one switch, whatever its [text] looks like, as Settings' own `SettingsToggleRow`:
 * TalkBack reads the text with the switch's state, and a tap anywhere on the row turns it. A switch
 * that took the taps itself was a stop of its own with no name ("On, switch").
 */
@Composable
internal fun SwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    gap: Dp = 12.dp,
    text: @Composable ColumnScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        Column(modifier = Modifier.weight(1f), content = text)
        RowSwitch(checked, enabled)
    }
}

/** The switch of a row that takes its taps and says its state, in the room one that takes taps has. */
@Composable
internal fun RowSwitch(checked: Boolean, enabled: Boolean = true) {
    Box(Modifier.sizeIn(minHeight = TOUCH_TARGET), contentAlignment = Alignment.Center) {
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** [RowSwitch], for a checkbox. */
@Composable
internal fun RowCheckbox(checked: Boolean) {
    Box(Modifier.sizeIn(minWidth = TOUCH_TARGET, minHeight = TOUCH_TARGET), contentAlignment = Alignment.Center) {
        Checkbox(checked = checked, onCheckedChange = null)
    }
}

private val TOUCH_TARGET = 48.dp
