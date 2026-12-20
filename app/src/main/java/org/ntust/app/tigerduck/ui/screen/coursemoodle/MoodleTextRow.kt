package org.ntust.app.tigerduck.ui.screen.coursemoodle

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.network.model.moodle.MoodlePageMedia
import org.ntust.app.tigerduck.network.model.moodle.MoodlePageText
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

/**
 * A label or a section summary in a Materials card: two lines of its text, or, for media alone,
 * the media's names, `[圖片] [影片] [網站] [音訊]`, each once in its order. It opens its page
 * ([onOpen]) when the two lines cut its text or its HTML holds more than text. Ported from iOS
 * `MoodleTextRow`.
 */
@Composable
internal fun MoodleTextRow(text: MoodlePageText, onOpen: () -> Unit) {
    var cut by remember(text) { mutableStateOf(false) }
    val opens = text.hasRichContent || cut
    val names = text.shownMedia.map { stringResource(it.nameRes) }
    val label = text.text.ifEmpty { names.joinToString(", ") }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (opens) Modifier.clickable(onClick = onOpen) else Modifier)
            .heightIn(min = 44.dp)
            .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp)
            .clearAndSetSemantics {
                contentDescription = label
                if (opens) {
                    role = Role.Button
                    onClick { onOpen(); true }
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = text.text.ifEmpty { names.joinToString(" ") { "[$it]" } },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { cut = it.hasVisualOverflow },
            modifier = Modifier.weight(1f),
        )
        if (opens) {
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.DISABLED),
            )
        }
    }
}

/** The name a row of media alone shows for this kind. */
internal val MoodlePageMedia.nameRes: Int
    @StringRes get() = when (this) {
        MoodlePageMedia.IMAGE -> R.string.moodle_materials_image_label
        MoodlePageMedia.VIDEO -> R.string.moodle_materials_video_label
        MoodlePageMedia.WEBSITE -> R.string.moodle_materials_website_label
        MoodlePageMedia.AUDIO -> R.string.moodle_materials_audio_label
    }
