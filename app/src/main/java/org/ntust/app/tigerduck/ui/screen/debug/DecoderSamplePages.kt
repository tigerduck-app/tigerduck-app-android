package org.ntust.app.tigerduck.ui.screen.debug

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import org.ntust.app.tigerduck.files.DecoderInstaller
import org.ntust.app.tigerduck.files.DecoderInstaller.Step
import org.ntust.app.tigerduck.files.DecoderModule
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.screen.files.DecoderDownload
import org.ntust.app.tigerduck.ui.screen.files.DecoderNotice
import org.ntust.app.tigerduck.ui.screen.files.DecoderPage
import org.ntust.app.tigerduck.ui.screen.files.DecoderState
import org.ntust.app.tigerduck.ui.screen.files.SoftwarePlayback

/** The file viewer's page for fetching its decoder, held in one [state] to look at, or, with none, live. */
internal enum class DecoderSample(val title: String, val about: String, val state: DecoderState?, val overPlayer: Boolean = false) {
    LIVE("Decoder download, live", "Asks Google Play; fails in a build Play did not install", null),
    CHECKING("Decoder download: checking", "Design only", DecoderState.Looking),
    ASKING("Decoder download: asking", "Design only", DecoderState.Asking(DecoderDownload.ABOUT_BYTES)),
    CONSENT("Decoder download: Play's question", "Design only; Play shows its own over it", DecoderState.Consent),
    DOWNLOADING("Decoder download: downloading", "Design only", DecoderState.Downloading(9_000_000, DecoderDownload.ABOUT_BYTES)),
    FAILED("Decoder download: failed", "Design only", DecoderState.Failed),
    PARTLY("Decoder download: file played in part", "Design only", DecoderState.Asking(DecoderDownload.ABOUT_BYTES), overPlayer = true),
    PARTLY_DOWNLOADING("Decoder download: in part, downloading", "Design only", DecoderState.Downloading(9_000_000, DecoderDownload.ABOUT_BYTES), overPlayer = true),
    PARTLY_FAILED("Decoder download: in part, failed", "Design only", DecoderState.Failed, overPlayer = true),
}

/** One row a state. F-Droid's build has the design too, and no live one, having no store to ask. */
internal fun LazyListScope.decoderSampleRows(onOpen: (DecoderSample) -> Unit) {
    item(key = "group:decoder") { SampleGroup("Extra decoder") }
    items(DecoderSample.entries.filter { it.state != null || DecoderModule.FROM_STORE }, key = { it.name }) { sample ->
        SampleRow(sample.title, sample.about) { onOpen(sample) }
    }
}

@Composable
internal fun DecoderSamplePage(sample: DecoderSample, installerOf: (Context) -> DecoderInstaller, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    PageScaffold(title = sample.title, onBack = onBack) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (sample.state != null && sample.overPlayer) {
                var closed by rememberSaveable { mutableStateOf(false) }
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    if (!closed) DecoderNotice(sample.state, onDownload = {}, onCancel = {}, onClose = { closed = true })
                }
            } else if (sample.state != null) {
                DecoderPage(sample.state, onDownload = {}, onCancel = {}, onOpenElsewhere = {})
            } else {
                LiveDownload(installerOf)
            }
        }
    }
}

/** As on a phone without libVLC until the download has ended, though every build but one from Play's bundle has it inside. */
@Composable
private fun LiveDownload(installerOf: (Context) -> DecoderInstaller) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val installer = remember { installerOf(context) }
    val download = remember {
        DecoderDownload(installer, scope, available = { installer.download.value == Step.Installed && SoftwarePlayback.available })
    }
    LaunchedEffect(download) { download.look() }
    val state by download.state.collectAsStateWithLifecycle()
    if (state == DecoderState.Ready) {
        Text("Installed, and libVLC loads. A file would play now.", Modifier.padding(16.dp))
    } else {
        DecoderPage(download, state, installer, onOpenElsewhere = null)
    }
}

internal fun decoderInstaller(context: Context): DecoderInstaller =
    EntryPointAccessors.fromApplication(context.applicationContext, DecoderEntryPoint::class.java).decoderModule()

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface DecoderEntryPoint {
    fun decoderModule(): DecoderModule
}
