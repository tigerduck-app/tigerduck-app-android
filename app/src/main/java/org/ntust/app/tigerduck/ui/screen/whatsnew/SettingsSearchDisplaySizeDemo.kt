package org.ntust.app.tigerduck.ui.screen.whatsnew

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.shared.time.TimeRange

// Where the Settings search demo ends: the page its result leads to, as Settings shows it, at the
// sizes it starts at.

/**
 * Display and text size, each string read through [label], as the Settings it opens from: its
 * preview, then the app's sliders and the widgets', each at 100%.
 */
@Composable
internal fun SettingsSearchDemoDisplaySize(label: (Int) -> String, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.fillMaxSize().background(colors.surfaceContainerLow).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            MockText(label(R.string.settings_display_size_title), size = 12.sp, weight = FontWeight.Bold)
        }
        Panel(Modifier.padding(8.dp)) {
            MockText(label(R.string.widget_next_class), size = 9.sp, weight = FontWeight.SemiBold, color = colors.primary)
            MockText(label(R.string.settings_font_size_preview_course_name), size = 12.sp, weight = FontWeight.SemiBold)
            MockText(TimeRange.text("08:10", "09:00"), size = 9.sp, color = colors.onSurfaceVariant)
        }
        SectionName(label(R.string.settings_display_size_app_section))
        Sliders(label)
        SectionName(label(R.string.settings_display_size_widget_section))
        Sliders(label)
    }
}

// The sliders' ranges, as in Settings: display 75–130%, text 80–150%; both start at 100%.
private const val DISPLAY_AT = (100f - 75f) / (130f - 75f)
private const val TEXT_AT = (100f - 80f) / (150f - 80f)

@Composable
private fun Sliders(label: (Int) -> String) {
    Panel(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
        Slider(label(R.string.settings_display_size_ui), DISPLAY_AT)
        Slider(label(R.string.settings_display_size_text), TEXT_AT)
    }
}

@Composable
private fun SectionName(text: String) {
    MockText(text, Modifier.padding(start = 4.dp), size = 9.sp, weight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun Panel(padding: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surface).then(padding),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        content = content,
    )
}

/** A slider at 100%: its label and percentage over its track, the thumb [at] that far along. */
@Composable
private fun Slider(label: String, at: Float) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(vertical = 2.dp)) {
        Row {
            MockText(label, Modifier.weight(1f), size = 10.sp)
            MockText("100%", size = 10.sp, color = colors.onSurfaceVariant)
        }
        Box(
            Modifier.fillMaxWidth().height(12.dp).drawBehind {
                val y = size.height / 2
                val track = 4.dp.toPx()
                val x = at * size.width
                drawRoundRect(colors.surfaceContainerHighest, Offset(0f, y - track / 2), Size(size.width, track), CornerRadius(track / 2))
                drawRoundRect(colors.primary, Offset(0f, y - track / 2), Size(x, track), CornerRadius(track / 2))
                drawCircle(colors.primary, radius = 5.dp.toPx(), center = Offset(x, y))
            },
        )
    }
}
