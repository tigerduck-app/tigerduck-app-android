package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.sharing.ImportedClassTables
import org.ntust.app.tigerduck.data.sharing.ImportedPerson.Placement

/**
 * One row of the class table switcher, which the Class Table tab's menu and the class table's
 * credits label both list, as on the iPhone: Scan on the page's, Share class table on the tab's
 * while there is one to make, else Scan; the user's own class table under their student ID, then
 * the people in the double tap's rotation; the people of the long-press menu; then an Other
 * submenu. A check marks the one shown, and a group with no one in it is left out.
 */
sealed interface ClassTableSwitcherEntry {
    /** A row that picks something when chosen ([choose]). */
    sealed interface Choice : ClassTableSwitcherEntry

    data object ImportClassTable : Choice

    /** Share class table, the class table tab's first row in Scan's place while there is a share to make (#892, #913). */
    data object ShareClassTable : Choice

    data class Person(val id: String, val nickname: String, val isShown: Boolean) : Choice

    data class User(val name: String, val isShown: Boolean) : Choice

    /** The Other submenu, which opens to list [people]. */
    data class Others(val people: List<Person>) : ClassTableSwitcherEntry

    companion object {
        /**
         * The sections in the order a menu opening down the screen lists them, led by [first]: Scan
         * on the page's switcher, and on the tab's [tabFirst] (iOS ClassTableSwitcher.swift).
         */
        fun sections(
            tables: ImportedClassTables,
            userName: String,
            first: Choice = ImportClassTable,
        ): List<List<ClassTableSwitcherEntry>> {
            fun people(placement: Placement) = tables.people.filter { it.placement == placement }
                .map { Person(it.id, it.nickname, it.id == tables.shownPersonId) }
            val others = people(Placement.OTHER)
            return listOf(
                listOf(first),
                listOf(User(userName, tables.shownPersonId == null)) + people(Placement.ROTATION),
                people(Placement.LONG_PRESS_MENU),
                if (others.isEmpty()) emptyList() else listOf(Others(others)),
            ).filter { it.isNotEmpty() }
        }

        /**
         * The class table tab's first row: Share class table while there is a share to make (#892)
         * and the user's own class table is shown, else Scan. Over someone else's, a pen pal's or an
         * imported one, Scan takes its place, as that class table is never passed on (#913); the
         * scanner's own Share still shares the user's. Signed out, with nobody imported and Home off
         * the bar, Scan is the one way to the scanner: the page's switcher shows only with someone
         * imported, and the share and the pairing code, whose QR buttons scan, need a sign-in. iOS's
         * tab shows no row then (ClassTableTabBarGestures.swift:259-261).
         */
        fun tabFirst(canShare: Boolean, tables: ImportedClassTables): Choice =
            if (canShare && tables.shownPerson == null) ShareClassTable else ImportClassTable
    }
}

/**
 * What a row does once chosen: the scanner ([scan]), the share ([share]), or the class table it
 * names ([show], null for the user's own), as iOS's `choose`.
 */
fun ClassTableSwitcherEntry.Choice.choose(show: (personId: String?) -> Unit, scan: () -> Unit, share: () -> Unit = {}) {
    when (this) {
        ClassTableSwitcherEntry.ImportClassTable -> scan()
        ClassTableSwitcherEntry.ShareClassTable -> share()
        is ClassTableSwitcherEntry.Person -> show(id)
        is ClassTableSwitcherEntry.User -> show(null)
    }
}

/** The switcher's rows as the items of a [androidx.compose.material3.DropdownMenu]. */
@Composable
fun ColumnScope.ClassTableSwitcherMenuItems(
    sections: List<List<ClassTableSwitcherEntry>>,
    onChoose: (ClassTableSwitcherEntry.Choice) -> Unit,
) {
    sections.forEachIndexed { index, section ->
        if (index > 0) HorizontalDivider()
        section.forEach { entry ->
            when (entry) {
                ClassTableSwitcherEntry.ImportClassTable -> DropdownMenuItem(
                    // The scanner, which reads pairing codes too, as iOS's row (ClassTableSwitcher.swift:28-34).
                    text = { Text(stringResource(R.string.action_scan)) },
                    leadingIcon = { Icon(Icons.Filled.QrCodeScanner, contentDescription = null) },
                    onClick = { onChoose(ClassTableSwitcherEntry.ImportClassTable) },
                )
                // As the page's menu shows Share class table (ClassTableMenu.kt), and iOS's "qrcode".
                ClassTableSwitcherEntry.ShareClassTable -> DropdownMenuItem(
                    text = { Text(stringResource(R.string.class_table_share)) },
                    leadingIcon = { Icon(Icons.Filled.QrCode, contentDescription = null) },
                    onClick = { onChoose(ClassTableSwitcherEntry.ShareClassTable) },
                )
                is ClassTableSwitcherEntry.Person -> SwitcherRow(entry.nickname, entry.isShown) { onChoose(entry) }
                is ClassTableSwitcherEntry.User -> SwitcherRow(entry.name, entry.isShown) { onChoose(entry) }
                is ClassTableSwitcherEntry.Others -> OthersRow(entry, onChoose)
            }
        }
    }
}

/** "Other", which opens a menu of its own beside it with the people placed there. */
@Composable
private fun OthersRow(others: ClassTableSwitcherEntry.Others, onChoose: (ClassTableSwitcherEntry.Choice) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.class_table_list_section_other)) },
            // No check of its own: the one shown is checked inside.
            leadingIcon = { Spacer(Modifier.size(24.dp)) },
            trailingIcon = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
            onClick = { open = true },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = RoundedCornerShape(12.dp)) {
            others.people.forEach { person ->
                SwitcherRow(person.nickname, person.isShown) {
                    open = false
                    onChoose(person)
                }
            }
        }
    }
}

@Composable
private fun SwitcherRow(title: String, isShown: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        // The check takes its place in every row, so the names line up.
        leadingIcon = {
            if (isShown) {
                Icon(Icons.Filled.Check, contentDescription = null)
            } else {
                Spacer(Modifier.size(24.dp))
            }
        },
        onClick = onClick,
        modifier = Modifier.semantics {
            role = Role.RadioButton
            selected = isShown
        },
    )
}
