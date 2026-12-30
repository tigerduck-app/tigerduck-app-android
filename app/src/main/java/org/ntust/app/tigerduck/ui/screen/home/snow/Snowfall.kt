// The falling snow, as the iPhone's Snowfall (Snowfall.swift): SpriteKit draws the iPhone's flakes,
// a Canvas these. SnowField moves them on both.

package org.ntust.app.tigerduck.ui.screen.home.snow

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.PowerManager
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.core.graphics.withTranslation
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.PI
import kotlin.random.Random
import android.graphics.Canvas as BitmapCanvas

/** Where the fall's flakes take their chance from: the default's, but a test's seeded one, so its pixels repeat. */
internal val LocalSnowRandom = staticCompositionLocalOf<Random> { Random.Default }

/**
 * Snow falling over what is under it, [dark] or light, in three depths ([SnowField]), along a
 * gravity the wind, a gust and the phone's tilt ([TiltSensor]) turn. It starts at the top while
 * [emitting]; once not, the flakes in the air fall out, and [onEmpty] is called as the last leaves,
 * for the caller to take it away. It runs only while the lifecycle is started, on screen with the
 * app in the foreground, and picks up where it stood. Battery saver halves the flakes and the
 * frames. It draws in its own layer, from a state only the draw phase reads, so a frame neither
 * recomposes nor redraws the page under it, and allocates nothing in its drawing. It takes no
 * touches: nothing in it handles a pointer.
 */
@Composable
internal fun Snowfall(emitting: Boolean, dark: Boolean, onEmpty: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val view = LocalView.current
    val density = LocalDensity.current.density
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val random = LocalSnowRandom.current
    val field = remember { SnowField(random) }
    val flakes = remember(dark) { flakes(dark) }
    val looks = remember(dark) { Snow.looks(dark) }
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    val part = remember { Rect() }
    val rect = remember { RectF() }
    val frame = remember { mutableLongStateOf(0L) }
    val latestOnEmpty by rememberUpdatedState(onEmpty)

    // As the composition applies, before the next frame's step: a fall turned on again as its last
    // flake leaves is not called empty.
    SideEffect { field.emitting = emitting }
    // The fall, its sensor and its receiver follow the lifecycle alone, so a new size, a new mode or
    // the fall's stop leaves them be.
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { fall(context, view, field, frame) { latestOnEmpty() } }
    }
    Canvas(
        modifier
            .onSizeChanged { field.resize(it.width / density, it.height / density) }
            .graphicsLayer { clip = true },
    ) {
        // The one state read per frame, here in the draw phase alone.
        val _ = frame.longValue
        drawFlakes(field, looks, flakes, paint, part, rect)
    }
}

/**
 * One start's fall: watching the tilt and battery saver, stepped and redrawn each frame it is due
 * until the lifecycle stops it, or the caller takes it away on [onEmpty].
 */
private suspend fun fall(context: Context, view: View, field: SnowField, frame: MutableLongState, onEmpty: () -> Unit) {
    val pacer = FramePacer()
    val saver = watchPowerSave(context) { saving ->
        field.thickness = if (saving) Snow.POWER_SAVE_SHARE else 1f
        pacer.framesPerSecond = if (saving) Snow.POWER_SAVE_FRAMES_PER_SECOND else Snow.FRAMES_PER_SECOND
    }
    val tilt = TiltSensor(context)
    tilt.start(view.display)
    try {
        var last = 0L
        // One lambda for every frame.
        val onFrame: (Long) -> Unit = { now ->
            if (pacer.due(now)) {
                if (last != 0L) field.step((now - last) / NANOS_A_SECOND.toFloat(), Snow.gravity(now / NANOS_A_SECOND, tilt.tilt))
                last = now
                frame.longValue = now
                if (!field.emitting && field.isEmpty) onEmpty()
            }
        }
        while (true) withFrameNanos(onFrame)
    } finally {
        tilt.stop()
        context.unregisterReceiver(saver)
    }
}

private fun DrawScope.drawFlakes(field: SnowField, looks: Array<SnowLook>, flakes: Bitmap, paint: Paint, part: Rect, rect: RectF) {
    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        for (i in 0 until field.count) {
            val look = looks[field.depth[i]]
            val x = field.x[i] * density
            val y = field.y[i] * density
            val radius = Snow.FLAKE_DP / 2 * look.scale * field.sizeFactor[i] * density
            // Turned, its corners reach out by half as much again.
            val reach = radius * 1.5f
            if (x < -reach || x > size.width + reach || y < -reach || y > size.height + reach) continue
            part.set(field.shape[i] * FLAKE_PX, 0, (field.shape[i] + 1) * FLAKE_PX, FLAKE_PX)
            rect.set(-radius, -radius, radius, radius)
            paint.alpha = (Snow.alpha(look, field.alphaOffset[i]) * 255).toInt()
            native.withTranslation(x, y) {
                rotate(field.rotation(i) * DEGREES)
                drawBitmap(flakes, part, rect, paint)
            }
        }
    }
}

/**
 * Hands [onChange] whether battery saver is on, now and at each switch, until the returned receiver
 * is unregistered. The receiver goes in first and the state is read after, so a switch between the
 * two is not missed.
 */
internal fun watchPowerSave(context: Context, onChange: (Boolean) -> Unit): BroadcastReceiver {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(received: Context, intent: Intent) = onChange(powerSave(context))
    }
    ContextCompat.registerReceiver(
        context,
        receiver,
        IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
        ContextCompat.RECEIVER_NOT_EXPORTED,
    )
    onChange(powerSave(context))
    return receiver
}

private fun powerSave(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true

/** Every one of [Snow.SHAPES] side by side, [FLAKE_PX] px each, drawn once per mode: one image for all flakes. */
private fun flakes(dark: Boolean): Bitmap {
    val sheet = Bitmap.createBitmap(FLAKE_PX * Snow.SHAPES.size, FLAKE_PX, Bitmap.Config.ARGB_8888)
    val canvas = BitmapCanvas(sheet)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Snow.flakeColor(dark).toArgb()
        // Skia blurs a mask by 0.57735 times its radius and a half.
        maskFilter = BlurMaskFilter((Snow.EDGE_DP - 0.5f) / 0.57735f, BlurMaskFilter.Blur.NORMAL)
    }
    Snow.SHAPES.forEachIndexed { index, grains ->
        // One path, so where two grains meet is no denser than the rest.
        val lump = Path()
        for (grain in grains) {
            val left = (index + grain.x - grain.a) * FLAKE_PX
            val top = (grain.y - grain.b) * FLAKE_PX
            lump.addOval(left, top, left + 2 * grain.a * FLAKE_PX, top + 2 * grain.b * FLAKE_PX, Path.Direction.CW)
        }
        canvas.drawPath(lump, paint)
    }
    return sheet
}

private const val FLAKE_PX = 48
private const val DEGREES = (180 / PI).toFloat()
private const val NANOS_A_SECOND = 1_000_000_000.0
