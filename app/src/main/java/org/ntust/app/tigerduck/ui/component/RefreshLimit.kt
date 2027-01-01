// How often the user may refresh by hand, in the whole app (#1050).
//
// Five refreshes may start in any 30 seconds, on whichever pages: a pull, or a Retry button. One more
// sends nothing. It says so at the top of the screen, buzzes three times, and the status dot turns into
// a ring that runs out as the wait does. A pull on a page already refreshing starts nothing and does
// not count, nor does what the app fetches by itself. Signing out does not reset it, as it is the
// servers it spares. As iOS's `PullLimit` (tigerduck-app#1372).

package org.ntust.app.tigerduck.ui.component

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.haptics.HapticScenario
import org.ntust.app.tigerduck.ui.haptics.Haptics

internal class RefreshLimit(private val nowMs: () -> Long = SystemClock::elapsedRealtime) {
    private val starts = ArrayDeque<Long>()
    private val _heldUntilMs = MutableStateFlow<Long?>(null)
    private val _refusals = MutableStateFlow(0)

    /** When a refresh may start again, by [nowMs]'s clock, once one was refused; null otherwise. */
    val heldUntilMs: StateFlow<Long?> = _heldUntilMs.asStateFlow()

    /** Counts the refusals, each of which [RefreshLimitNotice] tells the user of. */
    val refusals: StateFlow<Int> = _refusals.asStateFlow()

    /** Counts a refresh that starts now; or refuses it, and says so. */
    fun start(): Boolean {
        if (refuses()) return false
        starts += nowMs()
        return true
    }

    /** Whether a refresh started now is one too many, which is said at once if so: a pull is told as it is pulled. */
    fun refuses(): Boolean {
        val left = leftMs()
        _heldUntilMs.value = left?.let { nowMs() + it }
        if (left != null) _refusals.update { it + 1 }
        return left != null
    }

    /** How much of [heldUntilMs]'s wait is left, 1 to 0. */
    fun heldFraction(untilMs: Long): Float = ((untilMs - nowMs()).toFloat() / WINDOW_MS).coerceIn(0f, 1f)

    /** The wait [untilMs] is over, unless another has begun. */
    fun holdEnded(untilMs: Long) {
        _heldUntilMs.compareAndSet(untilMs, null)
    }

    /** Whether the next refresh would be refused; asking tells the user nothing. */
    val isSpent: Boolean get() = leftMs() != null

    private fun leftMs(): Long? {
        val now = nowMs()
        while (starts.isNotEmpty() && now - starts.first() >= WINDOW_MS) starts.removeFirst()
        return if (starts.size >= STARTS) WINDOW_MS - (now - starts.first()) else null
    }

    companion object {
        /** The app's one. Main thread only, as what the user does is. */
        val shared = RefreshLimit()

        const val STARTS = 5
        const val WINDOW_MS = 30_000L
    }
}

/** The limit refreshes here are counted by, provided by [RefreshLimited]; null where nothing limits them. */
internal val LocalRefreshLimit = staticCompositionLocalOf<RefreshLimit?> { null }

/** [content], a whole window of the app, whose refreshes by hand count toward the app's limit and say so when one is too many. */
@Composable
internal fun RefreshLimited(modifier: Modifier = Modifier.fillMaxSize(), content: @Composable BoxScope.() -> Unit) {
    CompositionLocalProvider(LocalRefreshLimit provides RefreshLimit.shared) {
        Box(modifier) {
            content()
            RefreshLimitNotice(RefreshLimit.shared)
        }
    }
}

/** [refresh], for a Retry button: counted as a refresh by hand, and not run once it is one too many. */
@Composable
internal fun countedRefresh(refresh: () -> Unit): () -> Unit {
    val limit = LocalRefreshLimit.current
    return { if (limit?.start() != false) refresh() }
}

private const val BUZZES = 3
private const val BUZZ_GAP_MS = 90L
private const val NOTICE_MS = 2_500L

/** What a refused refresh says, at the top of the screen over any page, for a moment. */
@Composable
private fun BoxScope.RefreshLimitNotice(limit: RefreshLimit) {
    val context = LocalContext.current
    var shows by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(limit, lifecycle) {
        // In front alone: the app's own window stays under the browser's, which has one of these too.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            shows = false
            limit.refusals.drop(1).collectLatest {
                shows = true
                repeat(BUZZES) {
                    Haptics.perform(context, HapticScenario.PullToRefresh)
                    delay(BUZZ_GAP_MS)
                }
                delay(NOTICE_MS)
                shows = false
            }
        }
    }
    AnimatedVisibility(
        visible = shows,
        modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding(),
        enter = fadeIn() + slideInVertically { -it },
        exit = fadeOut() + slideOutVertically { -it },
    ) {
        Surface(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shadowElevation = 6.dp,
        ) {
            Text(
                text = stringResource(R.string.refresh_too_often_message),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Assertive },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
