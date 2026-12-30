// The course sheet's cards and rows, which a club activity's sheet shares: the emphasis cards in a
// row or stacked, and the label and value rows, some of which copy their value.

package org.ntust.app.tigerduck.ui.screen.classtable

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.component.WholeWordsText
import org.ntust.app.tigerduck.ui.haptics.HapticScenario
import org.ntust.app.tigerduck.ui.haptics.Haptics
import org.ntust.app.tigerduck.util.formatCredits

/**
 * Big-text card used for the two fields that earn visual emphasis
 * (classroom and time). Label sits small at the top-start; the value
 * renders large and centered so paired cards read as a single
 * at-a-glance unit. On the page's background in the cards' `surface`,
 * as every grouped card in the app is drawn.
 */
@Composable
internal fun EmphasisCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    /** The value's color when it is not the usual one, as a school's change. */
    valueColor: Color? = null,
) {
    EmphasisCardFrame(label, modifier) {
        Text(
            text = value,
            style = emphasisValueStyle(),
            color = valueColor ?: MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The value's style on an [EmphasisCard]. titleMedium (not titleLarge) so longer time strings like
 * "09:10 - 12:00" fit on one line without auto-shrinking, and both cards in the pair use the same
 * size for visual symmetry.
 */
@Composable
internal fun emphasisValueStyle(): TextStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)

/** An [EmphasisCard]'s card and label, with [value] in the place the value takes. */
@Composable
internal fun EmphasisCardFrame(label: String, modifier: Modifier, value: @Composable BoxScope.() -> Unit) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            WholeWordsText(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // weight(1f) on the value Box lets side-by-side cards share
            // the taller card's height (see SideBySideOrStacked) by
            // letting this Box absorb the extra vertical space,
            // vertically centering the value inside it.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 4.dp),
                contentAlignment = Alignment.Center,
                content = value,
            )
        }
    }
}

/**
 * Its cards in a row, sharing the width and the height of the taller, while each card's longest
 * word fits its share. At the app's largest sizes "Classroom" no longer does, and used to break
 * as "Classroo" / "m", so the cards then go one under the other, each across the whole width.
 *
 * In a row, a card marked [OpenAcrossRow] (an open [ExpandableCard]) spans the whole row over the
 * others, as tall as its content asks, and the row grows to hold it; stacked, it grows in place.
 */
@Composable
internal fun SideBySideOrStacked(gap: Dp, content: @Composable () -> Unit) {
    Layout(content = content, modifier = Modifier.fillMaxWidth()) { measurables, constraints ->
        val gapPx = gap.roundToPx()
        val gaps = gapPx * (measurables.size - 1)
        // Unbounded, as an intrinsic measurement asks: each card as wide as its longest word.
        val share = if (constraints.hasBoundedWidth) {
            (constraints.maxWidth - gaps) / measurables.size
        } else {
            measurables.maxOf { it.minIntrinsicWidth(Constraints.Infinity) }
        }
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else share * measurables.size + gaps
        if (measurables.all { it.minIntrinsicWidth(Constraints.Infinity) <= share }) {
            // The last card takes what flooring the shares left over.
            val widths = measurables.indices.map { if (it == measurables.lastIndex) width - gaps - share * it else share }
            val open = measurables.indexOfFirst { it.layoutId == OpenAcrossRow }
            val height = measurables.indices.filter { it != open }.maxOfOrNull { measurables[it].minIntrinsicHeight(widths[it]) } ?: 0
            val placeables = measurables.indices.map {
                val card = measurables[it]
                if (it == open) card.measure(Constraints.fixed(width, maxOf(height, card.minIntrinsicHeight(width))))
                else card.measure(Constraints.fixed(widths[it], height))
            }
            layout(width, placeables.maxOf { it.height }) {
                var x = 0
                placeables.forEachIndexed { index, placeable ->
                    if (index == open) placeable.placeRelative(0, 0, zIndex = 1f) else placeable.placeRelative(x, 0)
                    x += widths[index] + gapPx
                }
            }
        } else {
            val placeables = measurables.map { it.measure(Constraints.fixed(width, it.minIntrinsicHeight(width))) }
            layout(width, placeables.sumOf { it.height } + gaps) {
                var y = 0
                placeables.forEach {
                    it.placeRelative(0, y)
                    y += it.height + gapPx
                }
            }
        }
    }
}

/**
 * A label/value row. A non-null [onCopy] makes the whole row a copy button,
 * marked by a glyph in front of the value — the value is what gets copied, so
 * the glyph reads as a marker on it rather than as a separate control. It
 * turns into a checkmark while [copied].
 */
@Composable
internal fun InfoRow(
    label: String,
    value: String,
    copied: Boolean = false,
    onCopy: (() -> Unit)? = null,
    /** What TalkBack says a tap does; the code row's "Copy code" unless given. */
    copyLabel: String? = null,
) {
    val rowModifier = if (onCopy != null) {
        Modifier
            .fillMaxWidth()
            .clickable(
                onClickLabel = copyLabel ?: stringResource(R.string.course_detail_copy_code),
                role = Role.Button,
                onClick = onCopy,
            )
    } else {
        Modifier.fillMaxWidth()
    }
    Row(
        modifier = rowModifier,
        verticalAlignment = if (onCopy != null) Alignment.CenterVertically else Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.weight(1f))
        if (onCopy != null) {
            Icon(
                imageVector = if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                contentDescription = null,
                tint = if (copied) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier
                    .padding(end = 6.dp)
                    .size(16.dp),
            )
        }
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
        )
    }
}

/**
 * An [InfoRow] whose tap copies [value], trimmed, as the iPhone's `CopyableDetailRow`: to the
 * clipboard as [clipLabel], with a checkmark for a moment, the course code row's haptic and
 * [copiedMessage] said to TalkBack, labeled [copyLabel]. A blank value shows the dash and copies
 * nothing.
 */
@Composable
internal fun CopyInfoRow(label: String, value: String, clipLabel: String, copyLabel: String, copiedMessage: String) {
    val shown = value.trim()
    if (shown.isEmpty()) return InfoRow(label = label, value = NO_VALUE)
    val context = LocalContext.current
    val view = LocalView.current
    var copies by remember { mutableIntStateOf(0) }
    var copied by remember { mutableStateOf(false) }
    // Keyed on the count, so a second copy inside the window restarts the
    // timer instead of having the first one clear its checkmark early.
    LaunchedEffect(copies) {
        if (copies == 0) return@LaunchedEffect
        copied = true
        delay(1_500)
        copied = false
    }
    InfoRow(label = label, value = shown, copied = copied, copyLabel = copyLabel, onCopy = {
        copyToClipboard(context, clipLabel, shown)
        // The checkmark and the haptic are both invisible to TalkBack.
        @Suppress("DEPRECATION")
        view.announceForAccessibility(copiedMessage)
        copies++
    })
}

/** What a card or row shows for a value it does not have. */
internal const val NO_VALUE = "—"

/**
 * [text] to the clipboard as [clipLabel], with the course code row's haptic: through the app's own
 * scenario, like every other haptic here, so the Settings → Vibration sliders govern it too.
 */
internal fun copyToClipboard(context: Context, clipLabel: String, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(clipLabel, text))
    Haptics.perform(context, HapticScenario.CourseCodeCopy)
}

/** The credits and the enrollment; neither is known of a course only named, whose rows are left out. */
@Composable
internal fun CourseCounts(course: Course) {
    if (course.credits <= 0 && course.maxCount <= 0) return
    InfoRow(label = stringResource(R.string.course_detail_credits_label), value = course.credits.formatCredits())
    InfoRow(label = stringResource(R.string.course_detail_enrollment_label), value = "${course.enrolledCount} / ${course.maxCount}")
}
