package org.ntust.app.tigerduck.ui.screen.weblogin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dagger.hilt.android.EntryPointAccessors
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.PageDefaults
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableImportModel.ScanAnswer
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.QrScannerCamera
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ScannerTorch
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.TorchToggle
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.ntust.app.tigerduck.weblogin.WebLoginEntryPoint
import org.ntust.app.tigerduck.weblogin.WebLoginRequests

/** The camera the scanner draws, which tests replace. */
internal typealias WebLoginCamera = @Composable (onScanned: (String) -> ScanAnswer, torch: ScannerTorch, modifier: Modifier) -> Unit

/**
 * Presents the sign-in [viewModel] holds, over whichever page is showing, as the class table
 * import is. [onOpenTigerSync] is the not-signed-in page's way to Settings › TigerSync, which it
 * closes for.
 */
@Composable
fun WebLoginHost(viewModel: WebLoginViewModel, onOpenTigerSync: () -> Unit) {
    // Requests open only while this activity is on screen; another, stopped behind another app's,
    // leaves them to the one that is.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(viewModel, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.takeRequests() }
    }
    val model = viewModel.session.collectAsStateWithLifecycle().value ?: return
    // Keyed by the sign-in: the page of a request that takes the place of another starts afresh.
    key(model) {
        WebLoginPage(
            model = model,
            onClose = viewModel::end,
            onOpenTigerSync = {
                viewModel.end()
                onOpenTigerSync()
            },
        )
    }
}

/** [model]'s page: the scanner while it scans, and the sign-in's own page from its code on. */
@Composable
internal fun WebLoginPage(
    model: WebLoginModel,
    onClose: () -> Unit,
    onOpenTigerSync: () -> Unit,
    camera: WebLoginCamera = { onScanned, torch, modifier -> QrScannerCamera(onScanned = onScanned, torch = torch, modifier = modifier) },
) {
    val state by model.state.collectAsStateWithLifecycle()
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        if (state.step == WebLoginStep.Scanning) {
            WebLoginScanner(model, state, onClose, camera)
        } else {
            WebLoginDecisionPage(model, state, onClose, onOpenTigerSync)
        }
    }
}

/**
 * The scanner, dark whatever the app's theme, as the class table import's: the camera, the
 * flashlight and what to scan. A code that is no sign-in's says so, over the camera.
 */
@Composable
private fun WebLoginScanner(model: WebLoginModel, state: WebLoginState, onClose: () -> Unit, camera: WebLoginCamera) {
    val torch = remember { ScannerTorch() }
    TigerDuckAppTheme(
        darkTheme = true,
        accentColor = MaterialTheme.colorScheme.primary,
        onAccentColor = MaterialTheme.colorScheme.onPrimary,
    ) {
        PageScaffold(
            title = stringResource(R.string.web_login_scanner_title),
            actions = {
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_close)) }
            },
            barColors = PageDefaults.barColors(containerColor = Color.Black),
            // A full-screen dialog, so no host has padded the page.
            barWindowInsets = PageDefaults.systemBarWindowInsets,
            containerColor = Color.Black,
            contentColor = Color.White,
            bottomBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        stringResource(R.string.web_login_scanner_hint),
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                    )
                    if (torch.isAvailable) TorchToggle(isOn = torch.isOn, onToggle = torch::toggle)
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                camera(model::scanned, torch, Modifier.fillMaxSize())
            }
        }
    }
    state.notice?.let { notice ->
        TigerDuckDialog(
            onDismissRequest = model::dismissNotice,
            message = stringResource(
                when (notice) {
                    ScannerNotice.NOT_WEB_LOGIN -> R.string.web_login_not_web_login_code
                    ScannerNotice.INVALID_CODE -> R.string.web_login_invalid_code
                },
            ),
            confirmText = stringResource(R.string.action_ok),
        )
    }
}

/** Settings' row opens the scanner through this, from a composable Hilt does not inject. */
@Composable
internal fun rememberWebLoginRequests(): WebLoginRequests {
    val context = LocalContext.current.applicationContext
    return remember(context) { EntryPointAccessors.fromApplication(context, WebLoginEntryPoint::class.java).webLoginRequests() }
}
