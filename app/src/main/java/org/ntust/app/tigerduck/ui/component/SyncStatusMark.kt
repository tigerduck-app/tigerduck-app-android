// What the header's status dot (SyncStatusDot) draws in its slot: the spinner while a fetch runs,
// the red dot once every attempt failed, and otherwise nothing but what a pull shows, the dot
// and the ring closing around it. The spinner is smaller than that ring, as the iPhone's is.
//
// A fetch that ends turns the spinner into a solid dot, which stays for half a second and then fades
// over 0.6s, as the iPhone's does (tigerduck-app#1321); one that failed shows the red dot, which
// stays. Whatever else leaves the slot fades out over the iPhone's 0.35s ease-out
// (tigerduck-app#1181), and whatever comes in shows at once. With the system's animations off
// nothing fades: the dot shows for its half second and goes.

package org.ntust.app.tigerduck.ui.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private const val RING_SPIN_MS = 600
private const val SECOND_MS = 1_000L
private val WAIT_RING_COLOR = Color(0xFFFF9500)

/** The iPhone's `.easeOut(duration: 0.35)` on the dot's removal. */
internal const val MARK_HIDE_MS = 350

/** How long the dot of a fetch that ended stays whole, and then how long it takes to fade. */
internal const val DONE_STAYS_MS = 500L
internal const val DONE_FADE_MS = 600

/**
 * Every mark below is drawn into a canvas that fills the whole 28dp target
 * and is sized off the shared [androidx.compose.ui.graphics.drawscope.DrawScope.center],
 * rather than being a differently-sized child centred by the parent.
 *
 * That is deliberate: `Alignment.Center` rounds each child's offset to whole
 * pixels *independently*, so at some densities two concentric children land
 * on centres half a pixel apart. At density 2.75 the 10dp dot rounds to
 * offset 25 (centre 39.0) while the 22dp ring rounds to offset 8
 * (centre 38.5) — the dot sits visibly down and to the right inside its own
 * ring. Sharing one canvas and one centre makes concentricity exact at
 * every density.
 */
private val DOT_SIZE = 10.dp

/** Outer diameter of the spinner, on the pull ring's center. */
private val SPINNER_SIZE = 12.dp
private val SPINNER_STROKE = 2.dp

/**
 * Outer diameter of the pull ring. A 2dp stroke here puts the ring's inner
 * edge at radius 9dp against the dot's 5dp, so 4dp of clear space separates
 * them — enough that they read as two marks rather than one thick blob —
 * while the whole thing still sits inside the 28dp touch target.
 */
private val PULL_RING_SIZE = 22.dp
private val PULL_RING_STROKE = 2.dp

/** Below this the arc is a speck, and a round cap would draw it as a smudge. */
internal const val PULL_RING_MIN = 0.02f

private enum class Mark { SPINNER, HELD, FAILED, DONE, NONE }

/**
 * The spinner while [isLoading], else the red dot if [failed], else the dot of a fetch that just
 * ended, else only what a pull at [pullProgress] shows. [color] is the status's, for the spinner and the pull's dot and ring.
 *
 * The pull's ring goes around the dot rather than in its place, so the status colour stays
 * readable while the gesture is in flight. None is drawn during a fetch: a second pull cannot
 * trigger anything, and an arc that fills without doing something is a promise the gesture does
 * not keep.
 *
 * After a refresh one too many, a ring that runs out at [heldUntilMs] is in their place ([RefreshLimit]).
 */
@Composable
internal fun SyncStatusMark(isLoading: Boolean, failed: Boolean, color: Color, pullProgress: State<Float>, heldUntilMs: Long? = null) {
    // Set in the frame the fetch ends, so the slot is never empty between the spinner and the dot.
    var loading by remember { mutableStateOf(isLoading) }
    var done by remember { mutableStateOf(false) }
    if (loading != isLoading) {
        loading = isLoading
        done = !isLoading && !failed
    }
    LaunchedEffect(done) {
        if (!done) return@LaunchedEffect
        delay(DONE_STAYS_MS)
        done = false
    }
    val mark = when {
        isLoading -> Mark.SPINNER
        heldUntilMs != null -> Mark.HELD
        failed -> Mark.FAILED
        done -> Mark.DONE
        else -> Mark.NONE
    }
    AnimatedContent(
        targetState = mark,
        transitionSpec = {
            EnterTransition.None togetherWith when {
                // The dot takes the spinner's place.
                targetState == Mark.DONE -> ExitTransition.None
                initialState == Mark.DONE && targetState == Mark.NONE -> fadeOut(tween(DONE_FADE_MS, easing = EaseInOut))
                else -> fadeOut(tween(MARK_HIDE_MS, easing = EaseOut))
            }
        },
        label = "sync_status_mark",
    ) { shown ->
        when (shown) {
            Mark.SPINNER -> SpinningRing(color)
            Mark.HELD -> WaitRing(heldUntilMs)
            // Red whatever the status has turned to, while it fades out.
            Mark.FAILED -> PulledDot(statusColor(ServerStatus.FAILED), reveal = null, pullProgress)
            Mark.DONE -> PulledDot(color, reveal = null, pullProgress)
            // Shown only as far as a pull has come.
            Mark.NONE -> PulledDot(color, reveal = pullProgress, pullProgress)
        }
    }
}

@Composable
private fun PulledDot(color: Color, reveal: State<Float>?, pullProgress: State<Float>) {
    Dot(color, reveal)
    PullRing(color, pullProgress)
}

/**
 * The dot, whole, or with [reveal] only as far as that pull has come: read in the draw, so a
 * pull repaints without recomposing.
 */
@Composable
private fun Dot(color: Color, reveal: State<Float>? = null) {
    Canvas(Modifier.fillMaxSize()) {
        val alpha = reveal?.let { pullReveal(it.value) } ?: 1f
        if (alpha > 0f) drawCircle(color, radius = DOT_SIZE.toPx() / 2f, alpha = alpha)
    }
}

/** How much of a hidden dot a pull at [progress] shows: none before its ring starts, all at the threshold. */
internal fun pullReveal(progress: Float): Float = if (progress < PULL_RING_MIN) 0f else progress.coerceAtMost(1f)

/** What is left of the wait after a refresh one too many, running out counterclockwise, a second at a time. */
@Composable
private fun WaitRing(untilMs: Long?) {
    val limit = LocalRefreshLimit.current ?: return
    // The wait as it was, while the ring fades out.
    val until = remember { untilMs } ?: return
    val left by produceState(limit.heldFraction(until), until) {
        while (true) {
            delay(SECOND_MS)
            value = limit.heldFraction(until)
        }
    }
    val drawn = animateFloatAsState(left, tween(SECOND_MS.toInt(), easing = LinearEasing), label = "refresh_wait")
    PullRing(WAIT_RING_COLOR, drawn)
}

@Composable
private fun SpinningRing(color: Color) {
    val transition = rememberInfiniteTransition(label = "sync_ring")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(RING_SPIN_MS, easing = LinearEasing)),
        label = "sync_ring_angle",
    )
    Canvas(Modifier.fillMaxSize()) {
        val strokePx = SPINNER_STROKE.toPx()
        val radius = SPINNER_SIZE.toPx() / 2f - strokePx / 2f
        drawArc(
            color = color,
            // Matches iOS's trim(from: 0.2): a gap is what reads as motion on
            // a ring this small, and a full circle would look static.
            startAngle = angle,
            sweepAngle = 288f,
            useCenter = false,
            topLeft = Offset(center.x - radius, center.y - radius),
            size = Size(radius * 2f, radius * 2f),
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )
    }
}

/**
 * The pull-to-refresh gesture, drawn as an arc closing clockwise around the
 * dot. Full circle lands exactly where releasing would start a refresh, so
 * the ring is the answer to "have I pulled far enough yet".
 */
@Composable
private fun PullRing(color: Color, progress: State<Float>) {
    Canvas(Modifier.fillMaxSize()) {
        val fraction = progress.value
        if (fraction < PULL_RING_MIN) return@Canvas
        val strokePx = PULL_RING_STROKE.toPx()
        val radius = PULL_RING_SIZE.toPx() / 2f - strokePx / 2f
        drawArc(
            color = color,
            // Twelve o'clock, then clockwise — the direction the finger went.
            startAngle = -90f,
            sweepAngle = 360f * fraction,
            useCenter = false,
            topLeft = Offset(center.x - radius, center.y - radius),
            size = Size(radius * 2f, radius * 2f),
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )
    }
}
