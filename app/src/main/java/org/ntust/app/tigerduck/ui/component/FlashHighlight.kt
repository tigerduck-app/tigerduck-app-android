// The flash that shows the eye where it was sent: two short pulses of a row's background in the
// accent at a low alpha, about a second in all, and none while the system's animations are off.
// Every flash in the app is this one: a row asked to flash by a flag (Settings' sign-in row) and a
// row that shows a label a screen was sent to (FlashRequests, Settings' search) alike.

package org.ntust.app.tigerduck.ui.component

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

object FlashHighlight {
    /** How long the two pulses take together. */
    const val MILLIS = 1_000

    /** The accent's alpha at a pulse's height: low, so the row's text stays as it reads. */
    const val PEAK_ALPHA = 0.24f

    /**
     * How lit the flash is [fraction] of the way through (0 to 1): two pulses, each rising from
     * nothing and falling back, lit fully at a quarter and at three quarters of the way.
     */
    fun pulse(fraction: Float): Float {
        if (fraction <= 0f || fraction >= 1f) return 0f
        val wave = sin(2 * PI * fraction).toFloat()
        return wave * wave
    }

    /** Whether the system plays animations: none with Remove animations on, or an animator scale of 0. */
    fun animationsOn(context: Context): Boolean =
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
}

/** Set on a node while it flashes, which tests read; nothing reads it aloud. */
val Flashing = SemanticsPropertyKey<Boolean>("Flashing")
private var SemanticsPropertyReceiver.flashing by Flashing

/**
 * Flashes the background behind what follows each time [trigger] turns to a new value that is not
 * null ([FlashHighlight]), then calls [onDone]; with the system's animations off it calls it at
 * once and flashes nothing. The flash fills [shape], [outset] past the bounds on every side, so a
 * thing that fills its own shape, as an accent swatch, shows it as a halo around it.
 */
fun Modifier.flashHighlight(
    trigger: Any?,
    shape: Shape = RectangleShape,
    outset: Dp = 0.dp,
    onDone: () -> Unit = {},
): Modifier = composed {
    val context = LocalContext.current
    val accent = MaterialTheme.colorScheme.primary
    val done by rememberUpdatedState(onDone)
    val progress = remember { Animatable(0f) }
    var lit by remember { mutableStateOf(false) }
    LaunchedEffect(trigger) {
        if (trigger == null) return@LaunchedEffect
        if (FlashHighlight.animationsOn(context)) {
            lit = true
            try {
                progress.snapTo(0f)
                progress.animateTo(1f, tween(FlashHighlight.MILLIS, easing = LinearEasing))
            } finally {
                lit = false
            }
        }
        done()
    }
    if (!lit) return@composed this
    this
        .semantics { flashing = true }
        .drawBehind {
            val grow = outset.toPx()
            val outline = shape.createOutline(Size(size.width + 2 * grow, size.height + 2 * grow), layoutDirection, this)
            val color = accent.copy(alpha = FlashHighlight.PEAK_ALPHA * FlashHighlight.pulse(progress.value))
            translate(-grow, -grow) { drawOutline(outline, color) }
        }
}

/**
 * What a screen was sent to, such as by Settings' search: a row's label, and the part of the page
 * it is in where the page shows the same label twice ([FlashScope]). The first row with
 * [flashOnRequest] that shows it in that part within [WINDOW_MILLIS] of the [request] comes into
 * view and flashes. One that comes later finds it gone, so a row sent to and never shown does not
 * flash on some other screen afterwards.
 */
object FlashRequests {
    const val WINDOW_MILLIS = 3_000L

    /** The clock the window is read on; a test's own in tests. */
    internal var clock: () -> Long = SystemClock::uptimeMillis

    internal class Request(val label: String, val scope: Any?, val at: Long)

    private var pending by mutableStateOf<Request?>(null)

    /** Asks the next row that shows [label], in the part [scope] names (none: outside every part), to flash. */
    fun request(label: String, scope: Any? = null) {
        pending = Request(label, scope, clock())
    }

    /** The request for [label] in [scope], while it waits and is new enough. */
    internal fun pendingFor(label: String, scope: Any?): Request? =
        waiting()?.takeIf { it.label == label && it.scope == scope }

    /** What waits for a row, while it is new enough. */
    internal fun waiting(): Request? = pending?.takeIf { clock() - it.at <= WINDOW_MILLIS }

    /** Whether [request] still waits for its row. */
    internal fun waits(request: Request): Boolean = pending === request

    /** Drops what waits, so a test's request does not reach the next test's rows. */
    internal fun clear() {
        pending = null
    }

    /** Takes [request] for one row; false when another took it first. */
    internal fun claim(request: Request): Boolean {
        if (pending !== request) return false
        pending = null
        return true
    }
}

/**
 * The part of a page [content] is: a row in it answers only a [FlashRequests.request] for that
 * part, so a page that shows a label twice, as display size's in-app and widget sliders, flashes
 * the one the request names.
 */
@Composable
fun FlashScope(scope: Any, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalFlashScope provides scope, content = content)
}

private val LocalFlashScope = compositionLocalOf<Any?> { null }

/**
 * The row that shows [label], in [scope] (by default the [FlashScope] it is in): asked by
 * [FlashRequests] to, it comes into view and flashes ([flashHighlight]) in [shape], [outset] past
 * its bounds.
 */
fun Modifier.flashOnRequest(label: String, scope: Any? = null, shape: Shape = RectangleShape, outset: Dp = 0.dp): Modifier = composed {
    val request = FlashRequests.pendingFor(label, scope ?: LocalFlashScope.current)
    val requester = remember { BringIntoViewRequester() }
    var claimed by remember { mutableStateOf<Any?>(null) }
    var flash by remember { mutableStateOf<Any?>(null) }
    LaunchedEffect(request) {
        if (request != null && FlashRequests.claim(request)) claimed = request
    }
    LaunchedEffect(claimed) {
        val taken = claimed ?: return@LaunchedEffect
        requester.bringIntoView()
        flash = taken
    }
    bringIntoViewRequester(requester).flashHighlight(flash, shape, outset)
}
