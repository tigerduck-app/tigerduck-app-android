// The header dot's detail popup: each source with its state, how old the page's data is, and why
// a source failed where the state alone would mislead. Opened only from the red dot (#882).
//
// Split from SyncStatusDot.kt, which draws the dot itself.

package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.theme.ContentAlpha
import java.util.concurrent.TimeUnit

/** A row of the detail popup, with its status already resolved. */
internal data class DotSource(
    val status: ServerStatus,
    val icon: ImageVector,
    val name: String,
    val text: String,
)

/**
 * The popup [expanded] beside the dot. While [isLoading] it leads with a syncing row; [syncedAtMs]
 * adds a "Last updated" row (null leaves it out), and [note] says why a source failed.
 */
@Composable
internal fun SyncStatusDetails(
    expanded: Boolean,
    onDismiss: () -> Unit,
    sources: List<DotSource>,
    isLoading: Boolean,
    syncedAtMs: Long?,
    note: String?,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            // IntrinsicSize.Max sizes the column to its widest row, which
            // is what lets each row fillMaxWidth without the popup
            // stretching to the window — DropdownMenu hands its content
            // the full screen width as a max constraint.
            modifier = Modifier
                .width(IntrinsicSize.Max)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (isLoading) {
                SourceRow(
                    color = Color.Transparent,
                    icon = Icons.Filled.Sync,
                    name = stringResource(R.string.sync_status_syncing),
                    text = null,
                )
            }
            sources.forEach { source ->
                SourceRow(
                    color = statusColor(source.status),
                    icon = source.icon,
                    name = source.name,
                    text = source.text,
                )
            }
            // How old the page's data is. A source can be green and its
            // answer still be from this morning; nothing else on the page
            // says which.
            if (syncedAtMs != null) DataAgeRow(syncedAtMs)
            if (note != null) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.widthIn(max = 280.dp),
                )
            }
        }
    }
}

@Composable
private fun DataAgeRow(syncedAtMs: Long) {
    // Kept ticking while the popup is open, or "Just now"
    // would stay what it was when the popup opened.
    val nowMs by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(15_000)
            value = System.currentTimeMillis()
        }
    }
    val age = dataAge(syncedAtMs, nowMs)
    SourceRow(
        color = Color.Transparent,
        icon = Icons.Filled.Schedule,
        name = stringResource(
            if (age == DataAge.Never) R.string.sync_status_never_updated
            else R.string.sync_status_last_updated
        ),
        text = dataAgeText(age),
    )
}

/** How long ago a page's data was fetched, in the steps the popup names. */
internal sealed interface DataAge {
    data object Never : DataAge
    data object JustNow : DataAge
    data class Minutes(val count: Long) : DataAge
    data class Hours(val count: Long) : DataAge
    data class Days(val count: Long) : DataAge
}

/**
 * The age of data fetched at [syncedAtMs] (0 for never) at [nowMs]. A stamp
 * ahead of the clock reads as just now rather than as a negative age.
 */
internal fun dataAge(syncedAtMs: Long, nowMs: Long): DataAge {
    if (syncedAtMs <= 0L) return DataAge.Never
    val ageMs = (nowMs - syncedAtMs).coerceAtLeast(0L)
    return when {
        ageMs < TimeUnit.MINUTES.toMillis(1) -> DataAge.JustNow
        ageMs < TimeUnit.HOURS.toMillis(1) -> DataAge.Minutes(TimeUnit.MILLISECONDS.toMinutes(ageMs))
        ageMs < TimeUnit.DAYS.toMillis(1) -> DataAge.Hours(TimeUnit.MILLISECONDS.toHours(ageMs))
        else -> DataAge.Days(TimeUnit.MILLISECONDS.toDays(ageMs))
    }
}

@Composable
private fun dataAgeText(age: DataAge): String? = when (age) {
    DataAge.Never -> null
    DataAge.JustNow -> stringResource(R.string.sync_status_just_now)
    is DataAge.Minutes -> stringResource(R.string.sync_status_minutes_ago_short, age.count)
    is DataAge.Hours -> stringResource(R.string.sync_status_hours_ago_short, age.count)
    is DataAge.Days -> stringResource(R.string.sync_status_days_ago_short, age.count)
}

/**
 * Dot, icon, name, state. The icon sits in a fixed-width slot so glyphs of
 * different widths still leave every name starting on one column.
 */
@Composable
private fun SourceRow(color: Color, icon: ImageVector, name: String, text: String?) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Canvas(Modifier.size(8.dp)) { drawCircle(color) }
        Box(Modifier.width(20.dp), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
            )
        }
        Text(name, style = MaterialTheme.typography.bodyMedium)
        if (text != null) {
            // Takes the slack so every state lands on the right edge, in one
            // column. A fixed spacer left them ragged, tracking each name's
            // length rather than the popup's edge.
            Spacer(Modifier.weight(1f).widthIn(min = 12.dp))
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
            )
        }
    }
}
