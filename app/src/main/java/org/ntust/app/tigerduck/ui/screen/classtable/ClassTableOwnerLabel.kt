// Whose class table the page shows, beside the term picker: the owner and the credits, or that a pen
// pal is paused in their place, and the class table switcher's menu once anyone's class table is
// in the list.

package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.outlined.PauseCircle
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.sharing.ImportedClassTables
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableSwitcherEntry
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableSwitcherMenuItems
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.choose
import org.ntust.app.tigerduck.ui.theme.ContentAlpha
import org.ntust.app.tigerduck.util.formatCredits

/**
 * "B11315000 · 20 credits", the [owner] leading so a shared screenshot shows whose it is; dropped
 * rather than left as a stray separator when there is none. On a [paused] pen pal's class table, that
 * takes the credits' place, as on the iPhone (ClassTableSemesterBar.swift): a class table the
 * backend serves no more is not the owner's current one, so its credits would add up to nothing.
 * Null [credits] are left out.
 * Plain text until someone's class table is drawn, then the class table switcher's menu: the tab's
 * long press reaches no class table under More or with TalkBack, so this does.
 */
@Composable
internal fun ClassTableOwnerLabel(
    owner: String?,
    credits: Float?,
    paused: Boolean,
    tables: ImportedClassTables,
    userName: String,
    onImport: () -> Unit,
    onShow: (personId: String?) -> Unit,
) {
    val name = owner?.takeIf { it.isNotBlank() }
    val spoken = listOfNotNull(
        name,
        if (paused) stringResource(R.string.a11y_pen_pal_paused)
        else credits?.let { stringResource(R.string.class_table_total_credits_value, it.formatCredits()) },
    ).joinToString(" · ")
    if (!tables.hasPeople) {
        OwnerText(name, paused, MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY), spoken)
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
                    stateDescription = spoken
                }
                .clickable { expanded = true }
                .padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
        ) {
            OwnerText(name, paused, MaterialTheme.colorScheme.primary, spoken, speaks = false)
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
                entry.choose(show = onShow, scan = onImport)
            }
        }
    }
}

/**
 * [text], or with a [name] while [paused], "name · " and the pause symbol, which TalkBack reads as
 * [text] where it [speaks] (iOS ClassTableOwnerLabel); in the switcher, which says it itself, as nothing.
 */
@Composable
private fun OwnerText(name: String?, paused: Boolean, color: Color, text: String, speaks: Boolean = true) {
    val style = MaterialTheme.typography.bodySmall
    if (!paused || name == null) {
        Text(text = text, style = style, color = color)
        return
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.clearAndSetSemantics { if (speaks) contentDescription = text },
    ) {
        Text(text = "$name ·", style = style, color = color)
        Icon(PausedPenPalIcon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
    }
}

/** The symbol of a pen pal whose class table is paused (iOS PausedPenPalMark.symbol). */
internal val PausedPenPalIcon: ImageVector get() = Icons.Outlined.PauseCircle
