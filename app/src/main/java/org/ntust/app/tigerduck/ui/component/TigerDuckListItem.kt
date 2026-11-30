package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Material's list row as the app's rows have always been laid out: 16dp at its sides and between
 * its leading or trailing content and its text, 8dp above and below, a one- or two-line row's text
 * centered in it. Material3 1.5's row, which this draws, keeps 12dp beside that content and 10dp
 * above and below. The same parameters as Material's older row, [headlineContent] its text.
 */
@Composable
fun TigerDuckListItem(
    headlineContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    overlineContent: @Composable (() -> Unit)? = null,
    supportingContent: @Composable (() -> Unit)? = null,
    leadingContent: @Composable (() -> Unit)? = null,
    trailingContent: @Composable (() -> Unit)? = null,
    colors: ListItemColors = ListItemDefaults.colors(),
) {
    ListItem(
        modifier = modifier,
        leadingContent = leadingContent?.let { content -> { Box(Modifier.padding(end = ExtraGap)) { content() } } },
        trailingContent = trailingContent?.let { content -> { Box(Modifier.padding(start = ExtraGap)) { content() } } },
        overlineContent = overlineContent,
        supportingContent = supportingContent,
        colors = colors,
        contentPadding = RowPadding,
        content = headlineContent,
    )
}

/** What Material3 1.5's 12dp beside a row's leading and trailing content needs to make 16dp. */
private val ExtraGap = 4.dp

private val RowPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
