package org.ntust.app.tigerduck.ui.screen.home.snow

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp

/**
 * The snow bank along Home's bottom, as the iPhone's `SnowBank`: the back ridge, then the front
 * mounds over it ([SnowBankShape]), each lit at its crest and shaded below, with its shadow
 * ([SnowBankLook]), [dark] or light. [SnowBankShape.HEIGHT_DP] tall, with room above it for the
 * crests' shadows, which rise. Drawn once into its own offscreen layer, as the iPhone's
 * `drawingGroup`, so the snow falling over it does not blur its shadows again each frame.
 */
@Composable
internal fun SnowBank(dark: Boolean, modifier: Modifier = Modifier) {
    val look = SnowBankLook.of(dark)
    Spacer(
        modifier
            .fillMaxWidth()
            .height(SnowBankShape.HEIGHT_DP.dp + ShadowRoom)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val top = ShadowRoom.toPx()
                val back = drift(SnowBankShape.BACK_RIDGE, look.back, top)
                val front = drift(SnowBankShape.FRONT_MOUNDS, look.front, top)
                onDrawBehind {
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawPath(back.first, back.second)
                        canvas.nativeCanvas.drawPath(front.first, front.second)
                    }
                }
            },
    )
}

/** A drift's outline in the bank below [top], and the paint that fills it and casts its shadow. */
private fun CacheDrawScope.drift(crests: List<Crest>, look: DriftLook, top: Float): Pair<Path, Paint> {
    val band = size.height - top
    val path = Path()
    for (step in SnowBankShape.outline(crests, size.width, band)) {
        when (step) {
            is DriftStep.MoveTo -> path.moveTo(step.x, top + step.y)
            is DriftStep.LineTo -> path.lineTo(step.x, top + step.y)
            is DriftStep.QuadTo -> path.quadTo(step.controlX, top + step.controlY, step.x, top + step.y)
            DriftStep.Close -> path.close()
        }
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, top + look.from * band, 0f, top + look.to * band,
            look.stops.map { it.second.toArgb() }.toIntArray(),
            look.stops.map { it.first }.toFloatArray(),
            Shader.TileMode.CLAMP,
        )
        val shadow = look.shadow
        setShadowLayer(shadowLayerRadius(shadow.radiusDp.dp.toPx()), 0f, shadow.dyDp.dp.toPx(), shadow.color.toArgb())
    }
    return path to paint
}

/**
 * Android's shadow radius for a SwiftUI shadow [radius] pixels: SwiftUI's blurs with a deviation
 * of about its radius (a CSS blur of twice it), Android's with 0.57735 of its radius plus half a
 * pixel (Skia's `ConvertRadiusToSigma`).
 */
internal fun shadowLayerRadius(radius: Float): Float = ((radius - 0.5f) / 0.57735f).coerceAtLeast(0.5f)

/** Room above the bank for the back ridge's shadow, which rises past its crests. */
private val ShadowRoom = 24.dp
