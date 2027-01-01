package org.ntust.app.tigerduck.ui.screen.penpals

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import java.time.Instant
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.penpal.PenPalClass
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.time.DateText
import org.ntust.app.tigerduck.ui.component.PersonAvatar
import org.ntust.app.tigerduck.ui.component.STACKED_ROW_FONT_SCALE
import org.ntust.app.tigerduck.ui.component.rememberAppClockVersion
import org.ntust.app.tigerduck.ui.screen.classtable.PausedPenPalIcon
import org.ntust.app.tigerduck.ui.screen.classtable.courseColorThemed
import org.ntust.app.tigerduck.ui.screen.classtable.ownerCourseColor
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.SwipeToRemove
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

/** What a pen pal's card does: open their page, ask to remove them, and keep the cards in the order of the ids given. */
internal class PenPalCardActions(
    val open: (ImportedPerson) -> Unit,
    val remove: (ImportedPerson) -> Unit,
    val reorder: (ids: List<String>) -> Unit,
)

/**
 * The cards of [penPals]. Holding one lifts it, and a drag moves it past the others, which the
 * page keeps once it is let go. TalkBack offers the moves as actions.
 */
@Composable
internal fun PenPalCards(
    penPals: List<ImportedPerson>,
    isPaused: (ImportedPerson) -> Boolean,
    classOf: (ImportedPerson, Instant) -> PenPalClass?,
    actions: PenPalCardActions,
) {
    // The order while a drag is under way, null until it moves a card; the page's own again once it ends.
    var dragged by remember { mutableStateOf<List<String>?>(null) }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableMapOf<String, Float>() }
    val byId = penPals.associateBy { it.id }
    val order = dragged ?: penPals.map { it.id }
    // The classes follow the clock, the debug one included.
    val clock by rememberAppClockVersion()
    val now = remember(clock) { AppClock.instant() }
    Column {
        order.forEachIndexed { index, id ->
            val person = byId[id] ?: return@forEachIndexed
            key(id) {
                val lifted = draggingId == id
                val held = Modifier.heldToMove(
                    id,
                    onStart = { draggingId = id; offset = 0f },
                    onDrag = { delta ->
                        offset += delta
                        val from = dragged ?: order
                        val step = if (offset > 0) 1 else -1
                        val past = from.getOrNull(from.indexOf(id) + step)?.let { heights[it] }
                        if (past != null && kotlin.math.abs(offset) > past / 2) {
                            dragged = moved(from, id, step)
                            offset -= step * past
                        }
                    },
                    onEnd = {
                        // Held and let go without a move, it says nothing of the order, which may have synced meanwhile.
                        dragged?.let(actions.reorder)
                        dragged = null
                        draggingId = null
                    },
                    onCancel = { dragged = null; draggingId = null },
                )
                Box(
                    Modifier
                        .zIndex(if (lifted) 1f else 0f)
                        .graphicsLayer { translationY = if (lifted) offset else 0f }
                        .onSizeChanged { heights[id] = it.height.toFloat() }
                        .padding(horizontal = 16.dp, vertical = 5.dp)
                        .then(if (lifted) Modifier.shadow(6.dp, CARD_SHAPE) else Modifier)
                        .clip(CARD_SHAPE),
                ) {
                    SwipeToRemove(onRemove = { actions.remove(person) }) {
                        PenPalCard(
                            person = person,
                            shown = if (isPaused(person)) null else remember(person, now) { classOf(person, now) },
                            isPaused = isPaused(person),
                            onOpen = { actions.open(person) },
                            held = held,
                            accessibilityActions = listOfNotNull(
                                CustomAccessibilityAction(stringResource(R.string.pen_pal_end)) { actions.remove(person); true },
                                moveAction(R.string.desktop_settings_sidebar_move_up, order, id, -1, actions.reorder),
                                moveAction(R.string.desktop_settings_sidebar_move_down, order, id, 1, actions.reorder),
                            ),
                        )
                    }
                }
            }
        }
    }
}

private val CARD_SHAPE = RoundedCornerShape(12.dp)

/** [ids] with [id] moved by [step], one place up or down; unchanged at either end. */
internal fun moved(ids: List<String>, id: String, step: Int): List<String> {
    val at = ids.indexOf(id)
    val to = at + step
    if (at < 0 || to !in ids.indices) return ids
    return ids.toMutableList().apply { add(to, removeAt(at)) }
}

@Composable
private fun moveAction(label: Int, order: List<String>, id: String, step: Int, reorder: (List<String>) -> Unit): CustomAccessibilityAction? {
    val text = stringResource(label)
    val after = moved(order, id, step)
    return if (after == order) null else CustomAccessibilityAction(text) { reorder(after); true }
}

@Composable
private fun Modifier.heldToMove(key: String, onStart: () -> Unit, onDrag: (Float) -> Unit, onEnd: () -> Unit, onCancel: () -> Unit): Modifier {
    // The gesture outlives the composition it started in, and the list it moves changes under it.
    val start by rememberUpdatedState(onStart)
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onEnd)
    val cancel by rememberUpdatedState(onCancel)
    return pointerInput(key) {
        detectDragGesturesAfterLongPress(
            onDragStart = { start() },
            onDrag = { change, by -> change.consume(); drag(by.y) },
            onDragEnd = { end() },
            onDragCancel = { cancel() },
        )
    }
}

/** A pen pal, with the class they are in or have next today, or that they are paused; TalkBack reads it as one button. */
@Composable
private fun PenPalCard(
    person: ImportedPerson,
    shown: PenPalClass?,
    isPaused: Boolean,
    onOpen: () -> Unit,
    held: Modifier,
    accessibilityActions: List<CustomAccessibilityAction>,
) {
    val stacked = LocalDensity.current.fontScale >= STACKED_ROW_FONT_SCALE
    val spoken = spokenCard(person, shown, isPaused)
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .clearAndSetSemantics {
                contentDescription = spoken
                role = Role.Button
                customActions = accessibilityActions
                onClick { onOpen(); true }
            }
            .clickable(onClick = onOpen)
            // Inside the click, so letting a held card go opens nothing.
            .then(held)
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PersonAvatar(person.penPal?.name, person.studentId, 48.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            TwoParts(stacked, { m -> CardText(person.nickname, stacked, m, isTitle = true) }, shown?.let { at -> { CardDetail(at.time) } })
            if (shown != null) {
                val room = shown.slot.room(stringResource(R.string.course_change_online))
                TwoParts(
                    stacked,
                    { m -> CardText(shown.slot.course.displayName, stacked, m, dimmed = shown.progress == null) },
                    room.takeIf { it.isNotEmpty() }?.let { { CardDetail(it) } },
                )
                shown.progress?.let { ClassProgress(it, shown.color(person)) }
            } else if (isPaused) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(PausedPenPalIcon, contentDescription = null, tint = secondaryColor(), modifier = Modifier.size(16.dp))
                    CardDetail(stringResource(R.string.a11y_pen_pal_paused))
                }
            }
        }
    }
}

/** [first] with [second] at the row's end, or under it at the largest text sizes. */
@Composable
private fun TwoParts(stacked: Boolean, first: @Composable (Modifier) -> Unit, second: (@Composable () -> Unit)?) {
    if (stacked) {
        first(Modifier)
        second?.invoke()
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        first(Modifier.weight(1f))
        second?.invoke()
    }
}

@Composable
private fun CardText(text: String, stacked: Boolean, modifier: Modifier, isTitle: Boolean = false, dimmed: Boolean = false) = Text(
    text,
    modifier = modifier,
    style = if (isTitle) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
    fontWeight = if (isTitle) FontWeight.SemiBold else null,
    color = if (dimmed) secondaryColor() else MaterialTheme.colorScheme.onSurface,
    maxLines = if (stacked) Int.MAX_VALUE else 1,
    overflow = TextOverflow.Ellipsis,
)

@Composable
private fun CardDetail(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), color = secondaryColor())

@Composable
private fun secondaryColor(): Color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY)

@Composable
private fun ClassProgress(progress: Float, color: Color) {
    Box(Modifier.padding(top = 5.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(color.copy(alpha = 0.2f))) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).clip(CircleShape).background(color))
    }
}

/** The course's color on [person]'s class table. */
private fun PenPalClass.color(person: ImportedPerson): Color =
    courseColorThemed(slot.course.courseNo, ownerCourseColor(person.ownerColors(semester), slot.course.courseNo))

private val PenPalClass.time: String get() = "${DateText.time(slot.startsAt)} - ${DateText.time(slot.endsAt)}"

@Composable
private fun spokenCard(person: ImportedPerson, shown: PenPalClass?, isPaused: Boolean): String = listOfNotNull(
    person.nickname,
    if (isPaused) stringResource(R.string.a11y_pen_pal_paused) else null,
    shown?.slot?.course?.displayName,
    shown?.let { stringResource(R.string.a11y_time_range, DateText.time(it.slot.startsAt), DateText.time(it.slot.endsAt)) },
    shown?.slot?.room(stringResource(R.string.course_change_online)),
).filter { it.isNotEmpty() }.joinToString(", ")

/** A button whose press cannot be taken back. */
@Composable
internal fun errorButtonColors(): ButtonColors = ButtonDefaults.buttonColors(
    containerColor = MaterialTheme.colorScheme.error,
    contentColor = MaterialTheme.colorScheme.onError,
)
