package org.ntust.app.tigerduck.ui.screen.files

import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.ui.AppScale
import org.ntust.app.tigerduck.files.DecoderModule
import org.ntust.app.tigerduck.files.FileViewer
import org.ntust.app.tigerduck.files.ViewerKind
import org.ntust.app.tigerduck.ui.AppState
import org.ntust.app.tigerduck.ui.screen.update.closesForRequiredUpdate
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import javax.inject.Inject

/**
 * The app's own viewer for a downloaded file ([FileViewer]): a PDF, a picture, a video or sound,
 * text, a Word or PowerPoint document, or an archive, with Share or Save and Open in another app
 * above it.
 * Kept through rotation and resizing rather than recreated, so a video plays on and a PDF keeps
 * its place.
 */
@AndroidEntryPoint
class FileViewerActivity : AppCompatActivity() {

    @Inject lateinit var appState: AppState
    @Inject lateinit var preferences: AppPreferences
    @Inject lateinit var decoderModule: DecoderModule

    private var appScale = AppScale.DEFAULT
    private var attachedConfiguration: Configuration? = null

    // The sizes picked on the Display and text size page, as every screen of the app has them.
    override fun attachBaseContext(newBase: Context) {
        appScale = AppScale.stored(newBase)
        attachedConfiguration = Configuration(newBase.resources.configuration)
        super.attachBaseContext(appScale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (closesForRequiredUpdate()) return
        val uri: Uri? = intent.data
        val type = intent.type
        val name = intent.getStringExtra(FileViewer.EXTRA_NAME)
        val kind = intent.getStringExtra(FileViewer.EXTRA_KIND)?.let { k -> ViewerKind.entries.firstOrNull { it.name == k } }
        if (uri == null || type == null || name == null || kind == null) {
            finish()
            return
        }
        enableEdgeToEdge()
        val opened = ViewedFile(uri, type, name, kind)
        val files = FilesBeside.read(intent, opened)
        setContent { FilePager(files, opened) { file, isShown -> FilePage(file, isShown, isOneOfSeveral = files.size > 1) } }
    }

    @Composable
    private fun FilePage(file: ViewedFile, isShown: Boolean, isOneOfSeveral: Boolean) {
        val appIsDark = when (appState.themeMode) {
            "dark" -> true
            "light" -> false
            else -> isSystemInDarkTheme()
        }
        val isPlain = file.kind == ViewerKind.TEXT
        val choices by preferences.textFile.flow(isPlain).collectAsStateWithLifecycle()
        val textOptions = choices.options(isPlain, appIsDark)
        // Text may have a theme of its own, bars and all.
        val dark = if (file.kind.isText) textOptions.darkTheme else appIsDark
        if (isShown && (file.kind.isText || isOneOfSeveral)) SideEffect { showBarIcons(onLight = !dark) }
        TigerDuckAppTheme(
            darkTheme = dark,
            accentColor = appState.accentColor(dark),
            onAccentColor = appState.accentOnColor(dark),
            accentGradient = appState.accentGradient(dark),
            useDynamicColor = appState.usesWallpaperColors,
            visualPreset = appState.visualPreset,
        ) {
            FileViewerScreen(
                file = file,
                browserPreference = appState.browserPreference,
                onBack = ::finish,
                onShare = { start(FileViewer.shareIntent(file.uri, file.mimeType, file.name)) },
                onOpenElsewhere = { start(FileViewer.leavingIntent(file.uri, file.mimeType, file.name)) },
                textOptions = textOptions,
                onTextOptions = { preferences.textFile.change(isPlain, from = textOptions, to = it) },
                isShown = isShown,
                onUnreadable = {
                    start(FileViewer.leavingIntent(file.uri, file.mimeType, file.name))
                    finish()
                },
                decoderInstaller = decoderModule,
            )
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // A new font scale or density: the stored sizes apply over it again.
        if (attachedConfiguration?.let { appScale.isStale(it, newConfig) } == true) recreate()
    }

    /** Dark icons in the system's bars over a light page, light ones over a dark page. */
    private fun showBarIcons(onLight: Boolean) = WindowCompat.getInsetsController(window, window.decorView).run {
        isAppearanceLightStatusBars = onLight
        isAppearanceLightNavigationBars = onLight
    }

    private fun start(intent: android.content.Intent) {
        if (runCatching { startActivity(intent) }.isFailure) {
            Toast.makeText(this, R.string.browser_download_no_app, Toast.LENGTH_SHORT).show()
        }
    }
}

/** The file a [FileViewerActivity] shows. */
data class ViewedFile(val uri: Uri, val mimeType: String, val name: String, val kind: ViewerKind)
