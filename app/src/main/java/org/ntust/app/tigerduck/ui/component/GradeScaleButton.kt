// The school's grade scale, from a button in the header of the score page and of a course's Moodle
// assignments and grades (#1054): each letter with its points, as a bar where there is room, and the
// scores it stands for. As iOS's GradeScaleButton (tigerduck-app#1364).

package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.NtustGradePoints
import java.util.Locale

/** Past this font size the bars leave their room to the text. */
private const val BARS_UP_TO_FONT_SCALE = 1.3f
private val BAR_WIDTH = 80.dp

@Composable
internal fun GradeScaleButton(modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(false) }
    val label = stringResource(R.string.score_grade_scale)
    Box(modifier) {
        IconButton(onClick = { shown = true }, modifier = Modifier.semantics { contentDescription = label }) { GradeScaleGlyph() }
        DropdownMenu(expanded = shown, onDismissRequest = { shown = false }, shape = PageDefaults.MenuShape) { GradeScaleTable() }
    }
}

/** Three bars, as on iOS. */
@Composable
private fun GradeScaleGlyph() {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (height in listOf(12.dp, 18.dp, 8.dp)) {
            Box(
                Modifier.width(5.dp).height(height).clip(RoundedCornerShape(topStart = 1.5.dp, topEnd = 1.5.dp))
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
}

@Composable
internal fun GradeScaleTable() {
    val locale = LocalConfiguration.current.locales[0]
    val showsBars = LocalDensity.current.fontScale <= BARS_UP_TO_FONT_SCALE
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        NtustGradePoints.bands.forEach { GradeScaleRow(it, showsBars, locale) }
    }
}

@Composable
private fun GradeScaleRow(band: NtustGradePoints.Band, showsBars: Boolean, locale: Locale) {
    val color = gradeColor(band.letter)
    val points = String.format(locale, "%.1f", band.points)
    val scores = band.scores.let { if (it.first == it.last) "${it.first}" else "${it.first}–${it.last}" }
    Row(
        modifier = Modifier.clearAndSetSemantics { contentDescription = "${band.letter}, $points, $scores" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Cell(band.letter, 24.sp, color, FontWeight.Bold)
        if (showsBars) {
            Box(Modifier.width(BAR_WIDTH).height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth((band.points / NtustGradePoints.HIGHEST).toFloat()).clip(CircleShape).background(color))
            }
        }
        Cell(points, 26.sp, MaterialTheme.colorScheme.onSurface)
        Cell(scores, 56.sp, MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A column's text, as wide as that column's longest, so the columns line up. */
@Composable
private fun Cell(text: String, width: TextUnit, color: Color, weight: FontWeight? = null) = Text(
    text = text,
    modifier = Modifier.width(with(LocalDensity.current) { width.toDp() }),
    style = MaterialTheme.typography.bodyMedium.merge(LocalTextStyle.current.copy(fontFeatureSettings = "tnum", fontSize = 14.sp)),
    color = color,
    fontWeight = weight,
    maxLines = 1,
    softWrap = false,
)

/** The color of a letter grade, by its letter. */
internal fun gradeColor(grade: String): Color {
    val upper = grade.uppercase()
    return when {
        upper.startsWith("A") -> Color(0xFF2ECC71)
        upper.startsWith("B") -> Color(0xFF3498DB)
        upper.startsWith("C") -> Color(0xFFF1C40F)
        upper.startsWith("D") || upper.startsWith("E") || upper.startsWith("F") -> Color(0xFFFF6B6B)
        else -> Color(0xFF95A5A6)
    }
}
