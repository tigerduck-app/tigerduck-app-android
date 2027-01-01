package org.ntust.app.tigerduck.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

/**
 * Tells an item that arrived in a list on screen from the rest, as the iPhone's `NewItems`
 * (tigerduck-app#1357): a first load's, another list's (a filter's, a folder's) and those only read
 * later, as an older page's, are not new.
 */
internal class NewItems<K : Any> {
    private var noted: Pair<List<K>, Any?>? = null

    /** What the list last held, kept while it is empty, so its next item is still one that arrived. */
    private var lastHeld = emptySet<K>()
    private var arrived = emptySet<K>()

    /** Those of [ids] that arrived since the last call; the same again while nothing changes. */
    fun arrivedIn(ids: List<K>, list: Any?, isNew: (K, Set<K>) -> Boolean): Set<K> {
        val before = noted
        val shown = ids to list
        if (before == shown) return arrived
        val isSameList = before != null && before.second == list
        val goesOn = isSameList && lastHeld.isNotEmpty() && (before.first.isEmpty() || ids.any { it in lastHeld })
        arrived = if (goesOn) ids.filterTo(mutableSetOf()) { it !in lastHeld && isNew(it, lastHeld) } else emptySet()
        if (ids.isNotEmpty() || !isSameList) lastHeld = ids.toSet()
        noted = shown
        return arrived
    }
}

/**
 * Those of [ids] that arrived while the list was on screen, for [arriving] or [Arriving] on its rows.
 * [list] names what they are taken from, such as a filter; [isNew] tells an item that arrived from
 * one only read later, by what the list held before.
 */
@Composable
internal fun <K : Any> rememberArrived(ids: List<K>, list: Any? = null, isNew: (K, Set<K>) -> Boolean = { _, _ -> true }): Set<K> {
    val items = remember { NewItems<K>() }
    return remember(ids, list) { items.arrivedIn(ids, list, isNew) }
}

/**
 * A lazy list's row: it fades in where it [isNew], and moves aside for one that is, [anyNew].
 * Without either it changes at once, as a filter does. Its place is followed even then, or the list
 * would not know where it moves from. The phone's own animation scale applies.
 */
internal fun LazyItemScope.arriving(isNew: Boolean, anyNew: Boolean): Modifier = Modifier.animateItem(
    fadeInSpec = if (isNew) tween(FADE_MS) else null,
    placementSpec = if (anyNew) tween(MOVE_MS) else snap(),
    fadeOutSpec = null,
)

/** A row of a list that is no lazy one: it fades in where it [isNew], opening its room meanwhile. */
@Composable
internal fun Arriving(isNew: Boolean, content: @Composable () -> Unit) {
    val shown = remember { MutableTransitionState(!isNew).apply { targetState = true } }
    AnimatedVisibility(shown, enter = expandVertically(tween(MOVE_MS)) + fadeIn(tween(FADE_MS))) { content() }
}

private const val FADE_MS = 600
private const val MOVE_MS = 280
