package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import android.content.Context
import android.graphics.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.ntust.app.tigerduck.appicon.AppIcon
import org.ntust.app.tigerduck.ui.component.RoundedQrCode
import kotlin.math.roundToInt

/**
 * The pairing code's QR code, as iOS draws it (PenPalCodeView.swift): error correction level H, which
 * restores 30% of a symbol, with rounded modules and its middle left out for the app's icon.
 */
internal object PenPalQrCode {
    /** The share of the code's side left out: under 7% of its area. */
    private const val ICON_SHARE = 0.24f

    fun of(link: String): RoundedQrCode? = RoundedQrCode.of(link, ErrorCorrectionLevel.H, ICON_SHARE)
}

/**
 * [code]'s card drawn to fill its box, the launcher's [icon] in its empty middle. Only the code
 * speaks to TalkBack, as [description].
 */
@Composable
internal fun PenPalQrImage(code: RoundedQrCode, icon: AppIcon, description: String, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val cardPx = with(density) { maxWidth.roundToPx() }.coerceAtLeast(1)
        Image(
            bitmap = remember(code, cardPx) { code.card(cardPx).asImageBitmap() },
            contentDescription = description,
            modifier = Modifier.fillMaxSize(),
        )
        val context = LocalContext.current
        val iconPx = code.middleSide(cardPx.toFloat()).roundToInt().coerceAtLeast(1)
        val drawn = remember(icon, iconPx) { launcherIcon(context, icon, iconPx) } ?: return@BoxWithConstraints
        val side = with(density) { iconPx.toDp() }
        Image(
            bitmap = drawn,
            contentDescription = null,
            modifier = Modifier.size(side).clip(RoundedCornerShape(side * 0.23f)),
        )
    }
}

/** [icon] as the launcher draws it, [sizePx] square; null when it cannot be drawn. */
private fun launcherIcon(context: Context, icon: AppIcon, sizePx: Int): ImageBitmap? {
    val drawable = ContextCompat.getDrawable(context, icon.icon) ?: return null
    drawable.setBounds(0, 0, sizePx, sizePx)
    val bitmap = createBitmap(sizePx, sizePx)
    drawable.draw(Canvas(bitmap))
    return bitmap.asImageBitmap()
}
