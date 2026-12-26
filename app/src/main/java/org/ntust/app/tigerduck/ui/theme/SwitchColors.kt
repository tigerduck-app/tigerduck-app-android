package org.ntust.app.tigerduck.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// The default M3 unchecked thumb is `outline`, which collapses to near-invisible
// dark gray on the dark track in dark mode — so we force a white thumb and a
// neutral track. The dark unchecked track has to be noticeably darker than the
// card surface (#3A3A3C) so the off-state still reads as a control; using
// #39393D made it disappear into the card. The checked thumb is onPrimary,
// white on every swatch, and the wallpaper's own pair for its colors, whose
// dark primary is too light for a white thumb to stand out on.
private val SwitchUncheckedTrackLight = Color(0xFFD1D1D6)
private val SwitchUncheckedTrackDark = Color(0xFF1C1C1E)

@Composable
fun tigerDuckSwitchColors(): SwitchColors {
    val isDark = TigerDuckTheme.isDarkMode
    return SwitchDefaults.colors(
        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
        checkedTrackColor = MaterialTheme.colorScheme.primary,
        checkedBorderColor = Color.Transparent,
        uncheckedThumbColor = Color.White,
        uncheckedTrackColor = if (isDark) SwitchUncheckedTrackDark else SwitchUncheckedTrackLight,
        uncheckedBorderColor = Color.Transparent,
    )
}
