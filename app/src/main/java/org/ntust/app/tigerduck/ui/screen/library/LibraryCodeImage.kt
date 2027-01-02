package org.ntust.app.tigerduck.ui.screen.library

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.RoundedQrCode

/** About what the largest card takes in pixels, as on iOS (RoundedQRCode.cardPixels). */
private const val CARD_PIXELS = 1024

/**
 * The library's [payload] as its card, rounded as iOS draws it. The watch keeps
 * [org.ntust.app.tigerduck.shared.LibraryQRRenderer]'s square modules, as Apple's watch app does.
 */
internal fun libraryCode(payload: String): Bitmap =
    requireNotNull(RoundedQrCode.of(payload)) { "No code holds the library's answer" }
        .card(CARD_PIXELS)
        // Shown smaller, it is averaged down rather than sampled, which would roughen the modules.
        .apply { setHasMipMap(true) }

/** [card] from [libraryCode], white in dark mode too: a scanner wants dark modules on light. */
@Composable
internal fun LibraryCodeImage(card: Bitmap, modifier: Modifier = Modifier) {
    Image(
        bitmap = remember(card) { card.asImageBitmap() },
        contentDescription = stringResource(R.string.library_qr_content_description),
        modifier = modifier.clip(RoundedQrCode.CardShape),
    )
}
