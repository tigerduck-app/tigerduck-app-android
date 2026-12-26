package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.PageSettings
import org.ntust.app.tigerduck.ui.component.PageSettingsItem

/**
 * The ⋮ menu's items on the user's own class table, in the iPhone's order:
 * adding to it and subscribing to clubs (greyed out, [onSubscribeClubs] null, off the term clubs are
 * drawn on, as iOS), sharing it ([onShare], the pairing code), exporting it as
 * a screenshot or an ICS file, then the page's settings right above resetting it, in red. Each
 * action closes the menu itself before it acts; [close] is for the settings. Taking in someone
 * else's class table is the tab's Scan, and the pairing code's.
 */
@Composable
internal fun ColumnScope.OwnClassTableMenuItems(
    onAddCourse: () -> Unit,
    onSubscribeClubs: (() -> Unit)?,
    shareEnabled: Boolean,
    onShare: () -> Unit,
    exports: ClassTableExports,
    onReset: () -> Unit,
    close: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(stringResource(R.string.add_course_title)) },
        leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null) },
        onClick = onAddCourse,
    )
    // The club subscriptions, whose activities the grid shows.
    DropdownMenuItem(
        text = { Text(stringResource(R.string.class_table_subscribe_clubs)) },
        leadingIcon = { Icon(Icons.Filled.Groups, contentDescription = null) },
        onClick = { onSubscribeClubs?.invoke() },
        enabled = onSubscribeClubs != null,
    )
    HorizontalDivider()
    DropdownMenuItem(
        text = { Text(stringResource(R.string.class_table_share)) },
        leadingIcon = { Icon(Icons.Filled.QrCode, contentDescription = null) },
        onClick = onShare,
        enabled = shareEnabled,
    )
    HorizontalDivider()
    ClassTableExportItems(exports)
    HorizontalDivider()
    PageSettingsItem(PageSettings.CLASS_TABLE, close)
    DropdownMenuItem(
        text = { Text(stringResource(R.string.class_table_reset_title), color = MaterialTheme.colorScheme.error) },
        leadingIcon = { Icon(Icons.Filled.Sync, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        onClick = onReset,
    )
}

/**
 * The ⋮ menu over someone else's class table, which is read-only: export as on the user's own,
 * then what applies to the person, with the page's settings right above its delete, as on the
 * iPhone (ClassTableSwitcher.swift:117-125). For a pen pal ([isPenPal]) the delete is the end of
 * the pairing, as on their page in the class table list.
 */
@Composable
internal fun ColumnScope.PersonClassTableMenuItems(
    exports: ClassTableExports,
    onRename: () -> Unit,
    isPenPal: Boolean,
    onDelete: () -> Unit,
    close: () -> Unit,
) {
    ClassTableExportItems(exports)
    HorizontalDivider()
    DropdownMenuItem(
        text = { Text(stringResource(R.string.class_table_rename_title)) },
        leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
        onClick = onRename,
    )
    PageSettingsItem(PageSettings.CLASS_TABLE, close)
    DropdownMenuItem(
        text = {
            Text(
                stringResource(if (isPenPal) R.string.pen_pal_end else R.string.class_table_remove),
                color = MaterialTheme.colorScheme.error,
            )
        },
        leadingIcon = {
            Icon(
                if (isPenPal) Icons.Filled.PersonRemove else Icons.Filled.Delete,
                contentDescription = null, tint = MaterialTheme.colorScheme.error,
            )
        },
        onClick = onDelete,
    )
}

/**
 * What the ⋮ menu's two exports do, each null while it cannot, which shows it greyed out: the
 * screenshot, and the term as an ICS file.
 */
internal class ClassTableExports(val onScreenshot: (() -> Unit)?, val onCalendar: (() -> Unit)?)

/** The screenshot export, then Export ICS beside it, as on the iPhone. */
@Composable
private fun ColumnScope.ClassTableExportItems(exports: ClassTableExports) {
    DropdownMenuItem(
        text = { Text(stringResource(R.string.class_table_export_screenshot)) },
        leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
        onClick = { exports.onScreenshot?.invoke() },
        enabled = exports.onScreenshot != null,
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.class_table_export_ics)) },
        leadingIcon = { Icon(Icons.Filled.CalendarMonth, contentDescription = null) },
        onClick = { exports.onCalendar?.invoke() },
        enabled = exports.onCalendar != null,
    )
}
