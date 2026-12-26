package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign

/**
 * A sheet's header row with [title] in the middle of the row itself, as iOS's inline title,
 * whatever [start] and [end] take. A title too wide for that moves toward the side with room, and
 * one too wide for the room between the two wraps there, never under a button.
 */
@Composable
internal fun CenteredTitleRow(
    title: String,
    modifier: Modifier = Modifier,
    start: @Composable RowScope.() -> Unit = {},
    end: @Composable RowScope.() -> Unit = {},
) {
    Layout(
        modifier = modifier.fillMaxWidth(),
        content = {
            Row(verticalAlignment = Alignment.CenterVertically, content = start)
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Row(verticalAlignment = Alignment.CenterVertically, content = end)
        },
    ) { (startRow, titleText, endRow), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val before = startRow.measure(loose)
        val after = endRow.measure(loose.copy(maxWidth = (constraints.maxWidth - before.width).coerceAtLeast(0)))
        val width = constraints.maxWidth
        val room = (width - before.width - after.width).coerceAtLeast(0)
        val text = titleText.measure(loose.copy(maxWidth = room))
        val height = maxOf(before.height, text.height, after.height, constraints.minHeight)
        layout(width, height) {
            // Read left to right in the order TalkBack goes: the start, the title, the end.
            before.placeRelative(0, (height - before.height) / 2)
            val furthest = (width - after.width - text.width).coerceAtLeast(before.width)
            text.placeRelative(((width - text.width) / 2).coerceIn(before.width, furthest), (height - text.height) / 2)
            after.placeRelative(width - after.width, (height - after.height) / 2)
        }
    }
}
