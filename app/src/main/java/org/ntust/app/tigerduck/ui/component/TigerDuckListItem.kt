package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Material's list row as the app's rows have always been laid out: 16dp at its sides and between
 * its leading or trailing content and its text, 8dp above and below, and its content centered, a
 * title on two lines included. Material3 1.5's row, which this draws, keeps 12dp beside that
 * content and 10dp above and below, and sets a row taller than about two lines from the top. The
 * parameters of Material's older row the app uses, [headlineContent] its text.
 *
 * Material's older row set a three-line row, one whose supporting text wraps, from the top with
 * 12dp above and below; this centers it with 8dp. Of the app's rows only an archive file's details
 * can wrap, on a narrow screen or at a large text size.
 */
@Composable
fun TigerDuckListItem(
    headlineContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    supportingContent: @Composable (() -> Unit)? = null,
    leadingContent: @Composable (() -> Unit)? = null,
    trailingContent: @Composable (() -> Unit)? = null,
    colors: ListItemColors = ListItemDefaults.colors(),
) {
    ListItem(
        modifier = modifier,
        leadingContent = leadingContent?.let { content -> { Box(Modifier.padding(end = ExtraGap)) { content() } } },
        trailingContent = trailingContent?.let { content -> { Box(Modifier.padding(start = ExtraGap)) { content() } } },
        supportingContent = supportingContent,
        verticalAlignment = Alignment.CenterVertically,
        colors = colors,
        contentPadding = RowPadding,
        content = headlineContent,
    )
}

/** What Material3 1.5's 12dp beside a row's leading and trailing content needs to make 16dp. */
private val ExtraGap = 4.dp

private val RowPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
