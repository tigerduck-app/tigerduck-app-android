package org.ntust.app.tigerduck.wear.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.remote.interactions.RemoteActivityHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.shared.LibraryApi
import org.ntust.app.tigerduck.wear.R
import org.ntust.app.tigerduck.wear.data.LibraryQRController
import org.ntust.app.tigerduck.wear.data.SchedulePersistence
import org.ntust.app.tigerduck.wear.data.SchedulePersistenceHolder
import org.ntust.app.tigerduck.wear.data.WatchLibraryCredentialStore
import org.ntust.app.tigerduck.wear.data.WatchLibraryServiceHolder
import org.ntust.app.tigerduck.wear.ui.theme.LocalAccentColor
import org.ntust.app.tigerduck.wear.ui.theme.LocalAccentGradient
import org.ntust.app.tigerduck.wear.ui.theme.LocalScreenPadding

@Composable
fun LibraryQRScreen() {
    val context = LocalContext.current
    val store = remember(context) { WatchLibraryCredentialStore.get(context) }
    val snapshot by store.state.collectAsState(
        initial = WatchLibraryCredentialStore.LibrarySnapshot(null, null, 0L)
    )

    if (!snapshot.isLoggedIn) {
        ScreenScaffold {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = LocalScreenPadding.current),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ListHeader { Text(stringResource(R.string.library_virtual_pass_title)) }
                NotLoggedInState()
            }
        }
    } else {
        LoggedInState(username = snapshot.username)
    }
}

@Composable
private fun NotLoggedInState() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val helper = remember(context) { RemoteActivityHelper(context) }
    Column(
        modifier = Modifier
            .padding(horizontal = 8.dp)
            .clickable {
                scope.launch {
                    val intent = Intent(Intent.ACTION_VIEW)
                        .addCategory(Intent.CATEGORY_BROWSABLE)
                        .setData(Uri.parse("market://details?id=org.ntust.app.tigerduck"))
                    helper.startRemoteActivity(intent, null)
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(R.string.library_sign_in_qr_prompt),
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = stringResource(R.string.watch_open_phone_to_sync),
            color = Color.Gray,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LoggedInState(username: String?) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val config = LocalConfiguration.current

    var isFullscreen by remember { mutableStateOf(false) }

    val qrPaddingRepo = remember(context) { SchedulePersistenceHolder.get(context) }
    val qrPaddingDp by qrPaddingRepo.qrPaddingDpFlow.collectAsState(
        initial = SchedulePersistence.DEFAULT_QR_PADDING_DP
    )
    val minSideDp = minOf(config.screenWidthDp, config.screenHeightDp)
    val qrSideDp = if (isFullscreen) {
        qrFullscreenSideDp(minSideDp, qrPaddingDp, config.isScreenRound)
    } else {
        (minSideDp * 0.55f).coerceIn(96f, 160f)
    }
    val qrSidePx = with(density) { qrSideDp.dp.roundToPx() }

    val store = remember(context) { WatchLibraryCredentialStore.get(context) }
    // The process's one: a sign-in still out from the last time the page was open is joined.
    val service = remember(context) { WatchLibraryServiceHolder.get(context) }
    val scope = rememberCoroutineScope()
    val accountChanged = stringResource(R.string.watch_open_phone_to_sync)
    val controller = remember(service, accountChanged) {
        LibraryQRController(service::generateQRCode, scope, accountChanged)
    }
    val accounts = remember(store) { store.state.map { it.username } }

    val bitmap by controller.qrBitmap.collectAsState()
    val patternBounds by controller.qrPatternBounds.collectAsState()
    val countdown by controller.countdown.collectAsState()
    val isLoading by controller.isLoading.collectAsState()
    val error by controller.error.collectAsState()

    RunWhileResumed(controller, qrSidePx, accounts)
    val retry = { controller.start(qrSidePx, accounts) }

    // Hold the screen at full brightness while a QR is visible on either
    // mode — librarians' scanners read poorly through the dim default.
    KeepScreenBright(active = bitmap != null)

    // Keep the QR — a credential-equivalent token — out of screenshots and
    // screen recordings the whole time the logged-in page is on screen
    // (issue #88).
    SecureScreen()

    if (isFullscreen) {
        FullscreenQR(
            bitmap = bitmap,
            patternBounds = patternBounds,
            error = error,
            qrSideDp = qrSideDp.dp,
            onRetry = retry,
            onExit = { isFullscreen = false },
        )
    } else {
        ScreenScaffold {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = LocalScreenPadding.current),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ListHeader { Text(stringResource(R.string.library_virtual_pass_title)) }
                NormalQR(
                    bitmap = bitmap,
                    isLoading = isLoading,
                    error = error,
                    qrSideDp = qrSideDp.dp,
                    onRetry = retry,
                    onDoubleTap = { isFullscreen = true },
                )
                Spacer(Modifier.height(6.dp))
                if (countdown > 0 && !isLoading) {
                    CountdownRow(countdown)
                }
                if (!username.isNullOrEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = username,
                        color = Color.Gray,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Keeps [controller]'s code fresh only while the app is in use, as the phone's page does, and
 * starts again on return. A new [qrSidePx], as full screen takes, draws the code again at that
 * size: the small one scaled up is mushy under a scanner.
 */
@Composable
internal fun RunWhileResumed(
    controller: LibraryQRController,
    qrSidePx: Int,
    accounts: Flow<String?>,
    lifecycleOwner: LifecycleOwner = (LocalActivity.current as? LifecycleOwner) ?: LocalLifecycleOwner.current,
) {
    LifecycleResumeEffect(controller, qrSidePx, accounts, lifecycleOwner = lifecycleOwner) {
        controller.start(qrSidePx, accounts)
        onPauseOrDispose { controller.stop() }
    }
}

@Composable
private fun CountdownRow(countdown: Int) {
    val target = countdown.coerceIn(0, LibraryApi.QR_VALID_SECONDS).toFloat() /
            LibraryApi.QR_VALID_SECONDS
    val progress by animateFloatAsState(
        targetValue = target,
        animationSpec = tween(
            durationMillis = if (countdown > 0) 1000 else 0,
            easing = LinearEasing,
        ),
        label = "library_qr_countdown_progress",
    )
    val accent = LocalAccentColor.current
    val gradient = LocalAccentGradient.current
    // One brush while the ring turns; see CountdownRingBrush.
    val ring = remember { CountdownRingBrush() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Canvas(modifier = Modifier.size(16.dp)) {
            drawCountdownRing(progress, ring.of(accent, gradient, Rect(Offset.Zero, size)), strokePx = 2.dp.toPx())
        }
        Spacer(Modifier.width(6.dp))
        Text(
            text = countdown.toString(),
            color = Color.Gray,
        )
    }
}

@Composable
private fun KeepScreenBright(active: Boolean) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    DisposableEffect(activity, active) {
        val window = activity?.window
        if (window == null || !active) {
            onDispose { }
        } else {
            val previous = window.attributes.screenBrightness
            window.attributes = window.attributes.apply { screenBrightness = 1.0f }
            onDispose {
                window.attributes = window.attributes.apply { screenBrightness = previous }
            }
        }
    }
}

@Composable
private fun SecureScreen() {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    // Mirror of the phone's Settings → Developer → Disable screen-capture
    // protection toggle, delivered via the Wear Data Layer (see
    // WearProtocol.Schedule.KEY_DISABLE_SCREEN_CAPTURE_PROTECTION). The phone
    // only ever publishes `true` from a DEBUG build, so a release-paired
    // watch reads false here under normal operation.
    val repo = remember(context) { SchedulePersistenceHolder.get(context) }
    val disabled by repo.disableScreenCaptureProtectionFlow.collectAsState(initial = false)
    DisposableEffect(activity, disabled) {
        val window = activity?.window
        // Snapshot whether the window was already secure (set by another owner
        // or earlier). Only clear FLAG_SECURE on dispose if this composable is
        // the one that added it — otherwise leaving the logged-in page would
        // strip protection this helper never owned.
        val alreadySecure = window != null && (window.attributes.flags and
                WindowManager.LayoutParams.FLAG_SECURE) != 0
        val shouldAdd = window != null && !alreadySecure && !disabled
        if (shouldAdd) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            if (shouldAdd) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * The fullscreen QR's square side (in dp): the largest square the chassis shows
 * whole, pulled in by the user's QR padding on each side.
 *
 * On a round face that square is `diameter / √2` — pushing past it even with
 * zero padding would clip the corners through the round mask. The padding
 * insets from it, not from the screen's edge: measured from the edge, any
 * padding up to the setting's 24 dp left the side at the round cap, so the
 * setting did nothing on a round watch. Never under 96 dp, which a scanner
 * still reads.
 *
 * Shared by [LoggedInState]'s fullscreen rendering and by
 * `QRPaddingSettingsScreen`'s corner-bracket preview so both show the exact
 * same square.
 */
internal fun qrFullscreenSideDp(
    minScreenSideDp: Int,
    qrPaddingDp: Int,
    isScreenRound: Boolean,
): Float {
    val chassisLimit =
        if (isScreenRound) minScreenSideDp / 1.41421356f else minScreenSideDp.toFloat()
    return (chassisLimit - 2 * qrPaddingDp).coerceAtLeast(96f)
}
