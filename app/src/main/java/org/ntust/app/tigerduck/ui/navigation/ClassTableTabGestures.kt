package org.ntust.app.tigerduck.ui.navigation

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics

/**
 * A tab's one long-press action, [onLongPress], as the Home and More tabs have (#892, iOS
 * TabBarQuickAction). It only watches the tab's touches, ahead of the tab itself, so a tap still
 * switches tabs at once. A long press takes the rest of its touch, so letting go opens no tab.
 * TalkBack offers it as the tab's long-click action, labeled [label]. Good for any button Material
 * gives no long press of its own, as Moodle's "Open in Moodle".
 */
@Composable
internal fun Modifier.tabLongPress(label: String, onLongPress: () -> Unit): Modifier = tabPresses(label, onLongPress) { null }

/**
 * The Class Table tab's long press, which opens the class table switcher on the tab, and double
 * tap, which goes back to the class table shown before, or steps on to the next one; see
 * [org.ntust.app.tigerduck.ui.screen.classtable.ClassTableViewModel.tabDoubleTapped].
 *
 * The long press is [tabLongPress]'s, labeled [longPressLabel]. The double tap is recognized
 * alongside the tab's taps, never instead: a tap on the tab already shown still does nothing. A
 * double tap counts only when the class table was showing as it began, as on iOS: from another
 * tab its first tap has just opened the class table.
 */
@Composable
internal fun Modifier.classTableTabGestures(
    isShowingClassTable: () -> Boolean,
    onLongPress: () -> Unit,
    onDoubleTap: () -> Unit,
    longPressLabel: String,
): Modifier {
    val showing by rememberUpdatedState(isShowingClassTable)
    val doubleTap by rememberUpdatedState(onDoubleTap)
    return tabPresses(longPressLabel, onLongPress) { doubleTapTimeoutMs ->
        val taps = ClassTableTabTaps(doubleTapTimeoutMs)
        object : TabTaps {
            override fun down(timeMs: Long) = taps.down(timeMs, showing())
            override fun tapped(timeMs: Long) {
                if (taps.tapped(timeMs)) doubleTap()
            }
            override fun interrupted() = taps.interrupted()
        }
    }
}

/** What a tab hears of its touches besides its long press: each one down, and how it ended. */
private interface TabTaps {
    /** A touch came down at [timeMs]. */
    fun down(timeMs: Long)

    /** The touch was let go as a tap at [timeMs]. */
    fun tapped(timeMs: Long)

    /** The touch became a long press, moved off the tab or was taken. */
    fun interrupted()
}

/**
 * [tabLongPress]'s long press, with every touch told to the [TabTaps] that [taps] makes from the
 * double-tap timeout, when it makes one. [taps] is called once, so what it reads that changes is
 * read through state.
 */
@Composable
private fun Modifier.tabPresses(label: String, onLongPress: () -> Unit, taps: (doubleTapTimeoutMs: Long) -> TabTaps?): Modifier {
    val longPress by rememberUpdatedState(onLongPress)
    return this
        .semantics {
            onLongClick(label = label) {
                longPress()
                true
            }
        }
        .pointerInput(Unit) {
            val heard = taps(viewConfiguration.doubleTapTimeoutMillis)
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                heard?.down(down.uptimeMillis)
                val up = try {
                    withTimeout(viewConfiguration.longPressTimeoutMillis) {
                        waitForUpOrCancellation(PointerEventPass.Initial)
                    }
                } catch (_: PointerEventTimeoutCancellationException) {
                    heard?.interrupted()
                    longPress()
                    consumeUntilUp()
                    return@awaitEachGesture
                }
                // Null when it moved off the tab, or something else took it.
                if (up == null) heard?.interrupted() else heard?.tapped(up.uptimeMillis)
            }
        }
}

/**
 * Pairs the Class Table tab's taps into double taps: a second tap down within
 * [doubleTapTimeoutMs] of the first one's release. One counts only when the class table was
 * showing as its first tap came down.
 */
internal class ClassTableTabTaps(private val doubleTapTimeoutMs: Long) {
    /** When the last single tap was let go, or -1 with no tap to pair with. */
    private var lastTapUp = -1L
    private var isSecondTap = false
    private var startedOnClassTable = false

    /** A touch came down at [timeMs]; [showingClassTable] is whether the class table shows now. */
    fun down(timeMs: Long, showingClassTable: Boolean) {
        isSecondTap = lastTapUp >= 0 && timeMs - lastTapUp <= doubleTapTimeoutMs
        if (!isSecondTap) startedOnClassTable = showingClassTable
    }

    /** The touch was let go as a tap at [timeMs]; true when it ends a double tap that counts. */
    fun tapped(timeMs: Long): Boolean {
        if (!isSecondTap) {
            lastTapUp = timeMs
            return false
        }
        lastTapUp = -1L
        return startedOnClassTable
    }

    /** The touch became a long press, moved off the tab or was taken: no tap to pair with. */
    fun interrupted() {
        lastTapUp = -1L
    }
}

/** Takes the rest of a touch from the tab under it, so it does not take the release as a tap. */
private suspend fun AwaitPointerEventScope.consumeUntilUp() {
    do {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        event.changes.forEach { it.consume() }
    } while (event.changes.any { it.pressed })
}
