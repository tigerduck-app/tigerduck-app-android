package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.ntust.app.tigerduck.appicon.AppIcon
import org.ntust.app.tigerduck.data.sharing.ClassTableShareQrCode

/**
 * The pairing code's QR code: error correction level H, as iOS draws it (PenPalCodeSheet.swift:
 * 9-12), which restores 30% of a symbol, so the app's icon may cover its center ([ICON_SHARE]).
 */
object PenPalQrCode {
    /** The share of the code's side the icon and its white backing cover: under 7% of its area. */
    const val ICON_SHARE = 0.22f

    fun matrix(link: String): BitMatrix? = ClassTableShareQrCode.matrix(link, ErrorCorrectionLevel.H)

    /** One pixel a module, for the sheet to scale up without smoothing; null for no code. */
    fun bitmap(link: String): Bitmap? = ClassTableShareQrCode.bitmap(link, ErrorCorrectionLevel.H)
}

/**
 * [code] drawn to fill its box, the launcher's [icon] over its center on a white rounded backing,
 * as the iOS sheet overlays its app icon. Only the code speaks to TalkBack, as [description].
 */
@Composable
internal fun PenPalQrImage(code: Bitmap, icon: AppIcon, description: String, modifier: Modifier = Modifier) {
    val image = remember(code) { code.asImageBitmap() }
    BoxWithConstraints(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        Image(
            bitmap = image,
            contentDescription = description,
            // Each module a crisp square, not a blur of its neighbors.
            filterQuality = FilterQuality.None,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
        val side = maxWidth * PenPalQrCode.ICON_SHARE
        val context = LocalContext.current
        val sidePx = with(LocalDensity.current) { side.roundToPx() }.coerceAtLeast(1)
        val drawn = remember(icon, sidePx) { launcherIcon(context, icon, sidePx) } ?: return@BoxWithConstraints
        Box(
            Modifier
                .size(side)
                .background(Color.White, RoundedCornerShape(side * 0.26f))
                .padding(4.dp),
        ) {
            Image(
                bitmap = drawn,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(side * 0.22f)),
            )
        }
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
