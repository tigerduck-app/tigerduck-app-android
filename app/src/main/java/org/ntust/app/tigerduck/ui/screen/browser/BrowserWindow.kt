package org.ntust.app.tigerduck.ui.screen.browser

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.graphics.toArgb
import org.ntust.app.tigerduck.ui.theme.DarkColorScheme
import org.ntust.app.tigerduck.ui.theme.LightColorScheme

/**
 * The system bars' icons and the window behind Compose, light or [dark] as the browser's bars are
 * ([org.ntust.app.tigerduck.browser.BrowserColors.barsDark]). The status bar runs over the top bar,
 * whose color reaches under it, so its icons follow the browser's Appearance, not the app's theme.
 */
internal fun ComponentActivity.paintBrowserWindow(dark: Boolean) {
    val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    window.setBackgroundDrawable(ColorDrawable((if (dark) DarkColorScheme else LightColorScheme).surface.toArgb()))
}
