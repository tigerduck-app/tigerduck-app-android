// Whose class table the page shows, beside the term picker: the owner and the credits, and the
// class table switcher's menu once anyone's class table is in the list.

package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.sharing.ImportedClassTables
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableSwitcherEntry
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableSwitcherMenuItems
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

/**
 * "B11315000 · 20 credits". Plain text until someone's class table has been imported, then the
 * class table switcher's menu: the tab's long press reaches no class table under More or with
 * TalkBack, so this does.
 */
@Composable
internal fun ClassTableOwnerLabel(
    text: String,
    tables: ImportedClassTables,
    userName: String,
    onImport: () -> Unit,
    onShow: (personId: String?) -> Unit,
) {
    if (!tables.hasPeople) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
        )
        return
    }
    var expanded by remember { mutableStateOf(false) }
    val switchLabel = stringResource(R.string.a11y_class_table_switch)
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .semantics(mergeDescendants = true) {
                    role = Role.DropdownList
                    contentDescription = switchLabel
                    stateDescription = text
                }
                .clickable { expanded = true }
                .padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Icon(
                imageVector = Icons.Filled.UnfoldMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = RoundedCornerShape(12.dp),
        ) {
            ClassTableSwitcherMenuItems(ClassTableSwitcherEntry.sections(tables, userName)) { entry ->
                expanded = false
                when (entry) {
                    ClassTableSwitcherEntry.ImportClassTable -> onImport()
                    is ClassTableSwitcherEntry.Person -> onShow(entry.id)
                    is ClassTableSwitcherEntry.User -> onShow(null)
                }
            }
        }
    }
}
