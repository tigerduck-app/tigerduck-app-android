package org.ntust.app.tigerduck.wear.ui

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.Text
import org.ntust.app.tigerduck.wear.R
import kotlin.math.abs

@Composable
internal fun NormalQR(
    bitmap: Bitmap?,
    isLoading: Boolean,
    error: String?,
    qrSideDp: Dp,
    onRetry: () -> Unit,
    onDoubleTap: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(qrSideDp)
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { onDoubleTap() })
            },
        contentAlignment = Alignment.Center,
    ) {
        when {
            bitmap != null -> Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = stringResource(R.string.library_qr_content_description),
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(6.dp)),
                contentScale = ContentScale.Fit,
                filterQuality = FilterQuality.None,
            )

            isLoading -> CircularProgressIndicator()

            error != null -> QRError(error, Color.Gray, onRetry)

            else -> Text(
                text = stringResource(R.string.library_qr_not_generated),
                textAlign = TextAlign.Center,
                color = Color.Gray,
            )
        }
    }
}

@Composable
internal fun FullscreenQR(
    bitmap: Bitmap?,
    patternBounds: Rect?,
    error: String?,
    qrSideDp: Dp,
    onRetry: () -> Unit,
    onExit: () -> Unit,
) {
    // Plain Box (no ScreenScaffold) so the QR can fill the entire watch face
    // when held up to a scanner. Background turns white because most readers
    // cope better with a high-contrast surround than the system dark theme.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White)
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { onExit() })
            }
            .pointerInput(Unit) {
                // A small vertical flick — up or down — drops back to the
                // normal view. Threshold is generous so a stray finger
                // tremor doesn't bounce the user out mid-scan.
                var accumulated = 0f
                detectVerticalDragGestures(
                    onDragStart = { accumulated = 0f },
                    onDragEnd = { accumulated = 0f },
                    onDragCancel = { accumulated = 0f },
                    onVerticalDrag = { _, dy ->
                        accumulated += dy
                        if (abs(accumulated) > 24f) onExit()
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            // Draw only the pattern bounding box at qrSideDp so the rendered
            // QR's edge matches what the QR-padding settings preview shows.
            // The bitmap also contains a white quiet zone / floor-rounding
            // border around the pattern; cropping via BitmapPainter's
            // srcOffset/srcSize keeps that out of the displayed square. The
            // surrounding white background still gives scanners a quiet zone.
            val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
            val rect = patternBounds
            val painter = remember(imageBitmap, rect) {
                if (rect == null || rect.isEmpty) {
                    BitmapPainter(
                        image = imageBitmap,
                        filterQuality = FilterQuality.None,
                    )
                } else {
                    BitmapPainter(
                        image = imageBitmap,
                        srcOffset = IntOffset(rect.left, rect.top),
                        srcSize = IntSize(rect.width(), rect.height()),
                        filterQuality = FilterQuality.None,
                    )
                }
            }
            Image(
                painter = painter,
                contentDescription = stringResource(R.string.library_qr_content_description),
                modifier = Modifier.size(qrSideDp),
                contentScale = ContentScale.Fit,
            )
        } else if (error != null) {
            // Dark, for the white surround.
            QRError(error, Color.DarkGray, onRetry, Modifier.width(qrSideDp))
        } else {
            CircularProgressIndicator()
        }
    }
}

/** A failed fetch and its reason; a tap tries again. */
@Composable
private fun QRError(error: String, color: Color, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .clickable(role = Role.Button, onClick = onRetry)
            .padding(horizontal = 4.dp, vertical = 8.dp),
    ) {
        Text(
            text = stringResource(R.string.library_qr_generate_failed),
            textAlign = TextAlign.Center,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // Empty when the failure gave no reason; the line above says enough.
        if (error.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = error,
                textAlign = TextAlign.Center,
                color = color,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
