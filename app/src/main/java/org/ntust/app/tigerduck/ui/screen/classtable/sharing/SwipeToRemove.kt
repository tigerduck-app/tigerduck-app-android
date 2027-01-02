package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import org.ntust.app.tigerduck.ui.component.RowSwipe
import org.ntust.app.tigerduck.ui.component.SwipeableRow

/** The row of [id] that a swipe to the start asks to remove, by [onRemove], which asks first: the row comes back. */
@Composable
internal fun SwipeToRemove(id: String, label: String, onRemove: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    SwipeableRow(
        key = id,
        leading = null,
        trailing = RowSwipe.delete(label, tint = colors.onError, fill = colors.error, onSwipe = onRemove),
        content = content,
    )
}
