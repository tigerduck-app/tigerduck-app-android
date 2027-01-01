package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.ui.component.SheetContentScroll

/**
 * What a course sheet scrolls, by [scrollState], which the sheet keeps while a page it opened is over
 * it: [content] in one column, centered and held to a readable width on a tablet or in landscape.
 */
@Composable
internal fun CourseSheetColumn(scrollState: ScrollState, content: @Composable ColumnScope.() -> Unit) {
    val sheetScroll = remember(scrollState) { SheetContentScroll(scrollState) }
    ExpandableCardHost { host ->
        Box(
            modifier = Modifier.fillMaxSize().then(host).then(sheetScroll.modifier).verticalScroll(scrollState),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 4.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                content = content,
            )
        }
    }
}
