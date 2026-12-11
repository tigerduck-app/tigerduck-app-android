package org.ntust.app.tigerduck.ui.screen.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.browser.FindMode
import org.ntust.app.tigerduck.ui.component.FieldShape

/**
 * Find in page's bar, in place of the top bar while find is open: Stop finding, the field with
 * its mode at its start and the count, and the previous and next match. It ends find once the
 * page is no longer [usable] ([BrowserPageState.canUsePage]): an error page or the sign-in screen
 * took its place.
 */
@Composable
internal fun FindBar(find: FindState, usable: Boolean, actions: BrowserActions) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { val _ = runCatching { focus.requestFocus() } }
    LaunchedEffect(usable) { if (!usable) actions.endFind() }
    Row(
        Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = actions::endFind) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.browser_find_done))
        }
        val field = stringResource(R.string.browser_find_field)
        TextField(
            value = find.query,
            onValueChange = actions::find,
            modifier = Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = field },
            placeholder = { Text(field) },
            leadingIcon = { FindModeMenu(find.mode, actions::setFindMode) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { actions.findNext(true) }),
            trailingIcon = {
                if (find.query.isNotEmpty() && find.done) {
                    Text(
                        if (find.count == 0) stringResource(R.string.browser_find_none) else "${find.ordinal}/${find.count}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 12.dp),
                    )
                }
            },
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = MaterialTheme.colorScheme.surface,
                unfocusedIndicatorColor = MaterialTheme.colorScheme.surface,
            ),
            shape = FieldShape,
        )
        IconButton(onClick = { actions.findNext(false) }, enabled = find.count > 0) {
            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = stringResource(R.string.browser_find_previous))
        }
        IconButton(onClick = { actions.findNext(true) }, enabled = find.count > 0) {
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.browser_find_next))
        }
    }
}

/** The find field's mode, plain text or a regular expression, at its start; named by the mode it is in. */
@Composable
private fun FindModeMenu(mode: FindMode, onMode: (FindMode) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val names = mapOf(
        FindMode.PLAIN to stringResource(R.string.browser_find_plain),
        FindMode.REGEX to stringResource(R.string.browser_find_regex),
    )
    Box {
        Row(
            Modifier
                .clickable(role = Role.DropdownList) { open = true }
                .semantics(mergeDescendants = true) { contentDescription = names.getValue(mode) }
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(20.dp))
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            names.forEach { (value, name) ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = {
                        open = false
                        onMode(value)
                    },
                    trailingIcon = { if (value == mode) Icon(Icons.Filled.Check, contentDescription = null) },
                    modifier = Modifier.semantics { selected = value == mode },
                )
            }
        }
    }
}
