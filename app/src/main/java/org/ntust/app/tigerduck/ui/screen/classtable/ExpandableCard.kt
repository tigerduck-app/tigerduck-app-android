// The location's and the time's cards on a course's and a club activity's sheet, as the iPhone's
// ExpandableCard (tigerduck-app#1085, #1087, #1317): each opens to show all of a long value, one at
// a time, and the location's copies it too.

package org.ntust.app.tigerduck.ui.screen.classtable

import android.content.Context
import android.os.Build
import android.view.View
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.rememberTouchExploration

/** The [layoutId] of a card that spans [SideBySideOrStacked]'s row, as an open [ExpandableCard] does. */
internal object OpenAcrossRow

/**
 * Which of a sheet's cards is [open], one at a time, as the iPhone's `CardExpansion`; a tap
 * anywhere else on the sheet closes it ([ExpandableCardHost]).
 */
@Stable
internal class CardExpansion {
    var open by mutableStateOf<Card?>(null)
    internal var host: LayoutCoordinates? = null

    /** A card of the sheet, and where it stands. */
    internal class Card {
        var coordinates: LayoutCoordinates? = null
    }

    /** Whether [position], in the host's coordinates, is off the open card. */
    internal fun isOffCard(position: androidx.compose.ui.geometry.Offset): Boolean {
        val host = host?.takeIf { it.isAttached } ?: return true
        val card = open?.coordinates?.takeIf { it.isAttached } ?: return true
        return !host.localBoundingBoxOf(card).contains(position)
    }
}

private val LocalCardExpansion = staticCompositionLocalOf<CardExpansion?> { null }

/**
 * Lets a [LocationCard] and a [TimeCard] in [content] open; [content] puts `host` on the sheet's outermost node,
 * where a tap anywhere off the card closes it and still goes on to what it landed on. A press that
 * scrolls the sheet closes nothing. Without a host no card opens.
 */
@Composable
internal fun ExpandableCardHost(content: @Composable (host: Modifier) -> Unit) {
    val expansion = remember { CardExpansion() }
    val host = Modifier
        .onGloballyPositioned { expansion.host = it }
        .pointerInput(expansion) {
            awaitEachGesture {
                // Before the sheet's own nodes see it: a tap on a row closes the card and still acts.
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val up = waitForUpOrCancellation(pass = PointerEventPass.Initial) ?: return@awaitEachGesture
                if (expansion.open != null && expansion.isOffCard(up.position)) expansion.open = null
            }
        }
    CompositionLocalProvider(LocalCardExpansion provides expansion) { content(host) }
}

/** The location's card: a tap, or a long press as the iPhone's held press, copies the trimmed location and opens a long one. */
@Composable
internal fun LocationCard(label: String, location: String, modifier: Modifier = Modifier, valueColor: Color? = null) {
    val context = LocalContext.current
    val view = LocalView.current
    val copied = stringResource(R.string.class_table_location_copied)
    val shown = location.trim()
    ExpandableCard(label, shown, modifier, valueColor, stringResource(R.string.class_table_copy_location)) {
        copyLocation(context, view, shown, copied)
    }
}

/** The time's card, which copies nothing: one that fits takes no tap, one too long, such as a course's whole week, opens. */
@Composable
internal fun TimeCard(label: String, time: String, modifier: Modifier = Modifier, valueColor: Color? = null) =
    ExpandableCard(label, time.trim(), modifier, valueColor, copyLabel = null, onCopy = null)

/**
 * An emphasis card whose tap or long press does [onCopy], if any, and opens a [shown] that does not
 * fit on one line at full size, or has a line break, to all of it: across the row over the other
 * card where the cards stand in a row ([OpenAcrossRow]), taller in place where they stack. A tap on
 * the open card closes it without copying again, as one anywhere else on the sheet does. With
 * TalkBack on it never opens: TalkBack reads the whole value anyway. Closed, the value is one line,
 * shrinking to half its size before it is cut, and keeps one full-size line's height, so the two
 * cards stay as tall. An empty value shows the dash and does nothing.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ExpandableCard(
    label: String,
    shown: String,
    modifier: Modifier,
    valueColor: Color?,
    copyLabel: String?,
    onCopy: (() -> Unit)?,
) {
    if (shown.isEmpty()) return EmphasisCard(label, NO_VALUE, modifier, valueColor)
    val expansion = LocalCardExpansion.current
    val self = remember { CardExpansion.Card() }
    val talkBack = rememberTouchExploration()
    val style = emphasisValueStyle()
    val color = valueColor ?: MaterialTheme.colorScheme.onSurface
    val measurer = rememberTextMeasurer()
    // The value's width closed, which the open card leaves as it was.
    var restingWidth by remember { mutableIntStateOf(0) }
    val isCut = remember(shown, style, restingWidth, measurer) {
        '\n' in shown || (restingWidth > 0 && measurer.measure(shown, style, maxLines = 1, softWrap = false).size.width > restingWidth)
    }
    val canOpen = expansion != null && isCut && !talkBack
    val isOpen = canOpen && expansion.open === self
    val tapped = {
        if (isOpen) {
            expansion.open = null
        } else {
            onCopy?.invoke()
            if (canOpen) expansion.open = self
        }
    }
    val card = modifier
        .then(if (isOpen) Modifier.layoutId(OpenAcrossRow) else Modifier)
        .onGloballyPositioned { self.coordinates = it }
        .then(
            if (onCopy == null && !canOpen) {
                Modifier
            } else {
                Modifier.combinedClickable(
                    onClickLabel = copyLabel,
                    hapticFeedbackEnabled = false,
                    onClick = tapped,
                    onLongClick = tapped,
                )
            },
        )
    EmphasisCardFrame(label, card) {
        if (isOpen) {
            Text(shown, Modifier.fillMaxWidth(), style = style, color = color, textAlign = TextAlign.Start)
        } else {
            val fullLine = with(LocalDensity.current) { style.lineHeight.toDp() }
            Text(
                text = shown,
                modifier = Modifier.fillMaxWidth().heightIn(min = fullLine).onSizeChanged { restingWidth = it.width },
                style = style,
                color = color,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * 0.5f, maxFontSize = style.fontSize),
            )
        }
    }
}

/**
 * The location to the clipboard with the copy haptic, said as copied: by a toast up to Android 12L,
 * as Android 13 and later show their own confirmation, and to TalkBack from 13 on, which reads a
 * toast itself.
 */
private fun copyLocation(context: Context, view: View, location: String, copied: String) {
    copyToClipboard(context, "location", location)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
    } else {
        @Suppress("DEPRECATION")
        view.announceForAccessibility(copied)
    }
}
