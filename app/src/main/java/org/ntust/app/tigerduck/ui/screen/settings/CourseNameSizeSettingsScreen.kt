package org.ntust.app.tigerduck.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import kotlin.math.roundToInt
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.CourseNameScale
import org.ntust.app.tigerduck.ui.screen.classtable.classTableCellHeight
import org.ntust.app.tigerduck.ui.screen.classtable.classTableNameFontSize
import org.ntust.app.tigerduck.ui.screen.classtable.classTableNameLineHeight
import org.ntust.app.tigerduck.ui.component.ContentCard
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.SectionHeader
import org.ntust.app.tigerduck.ui.component.flashOnRequest
import org.ntust.app.tigerduck.ui.component.rememberFlashListState
import org.ntust.app.tigerduck.ui.component.rememberHeldSliderState
import org.ntust.app.tigerduck.ui.haptics.Haptics
import org.ntust.app.tigerduck.ui.theme.ContentAlpha
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CourseNameSizeSettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    CourseNameSizeContent(
        persistedScale = viewModel.appState.courseNameScale,
        onCommit = { viewModel.appState.courseNameScale = it },
        // The lead-time slider's tick, as the iPhone ticks every 0.05x step.
        onStep = { Haptics.sliderStep(context) },
        onBack = onBack,
    )
}

/**
 * [CourseNameSizeSettingsScreen] without its view model. [onCommit] stores a
 * scale; [onStep] runs each time the slider moves onto another step.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CourseNameSizeContent(
    persistedScale: Float,
    onCommit: (Float) -> Unit,
    onStep: () -> Unit,
    onBack: () -> Unit,
) {
    // Drag-local mirror so onValueChange can drive the preview at 60fps
    // without firing a SharedPreferences write + widget rebuild on every
    // frame. The persisted value is only updated on onValueChangeFinished
    // (release) and on the reset row. Reset persistedScale when the source
    // of truth changes from elsewhere (e.g. reset row, full-reset flow).
    var dragScale by remember(persistedScale) { mutableFloatStateOf(persistedScale) }
    val scale = dragScale
    // The step the last tick was for. Slider reports every pointer move, many
    // of them within one step, so only a move onto another step ticks.
    var lastStep by remember(persistedScale) { mutableFloatStateOf(CourseNameScale.normalize(persistedScale)) }
    // Compose Slider's `steps` is the count of discrete values *between*
    // the two endpoints. For 0.8…1.6 at 0.05 we have 17 stops total →
    // 15 in between.
    val stepCount = ((CourseNameScale.MAX - CourseNameScale.MIN) / CourseNameScale.STEP).roundToInt() - 1
    val name = stringResource(R.string.settings_font_size_title)
    val percent = scaleLabel(scale)

    PageScaffold(
        title = stringResource(R.string.settings_font_size_title),
        onBack = onBack,
    ) { scaffoldPadding ->
        LazyColumn(
            state = rememberFlashListState(),
            modifier = Modifier.fillMaxSize().padding(scaffoldPadding),
            contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp),
        ) {
            item {
                SectionHeader(stringResource(R.string.settings_font_size_preview_section))
            }
            item {
                ContentCard {
                    Column(modifier = Modifier.padding(12.dp)) {
                        PreviewRow(scale = scale)
                    }
                }
            }
            item {
                Text(
                    stringResource(R.string.settings_font_size_preview_footer),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface
                        .copy(alpha = ContentAlpha.SECONDARY),
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
            }

            item {
                SectionHeader(stringResource(R.string.settings_font_size_picker_section))
            }
            item {
                ContentCard {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "A",
                                fontSize = MaterialTheme.typography.labelSmall.fontSize,
                                color = MaterialTheme.colorScheme.onSurface
                                    .copy(alpha = ContentAlpha.SECONDARY),
                            )
                            Spacer(Modifier.width(8.dp))
                            Slider(
                                state = rememberHeldSliderState(scale, stepCount, CourseNameScale.MIN..CourseNameScale.MAX),
                                onValueChange = {
                                    dragScale = it
                                    val step = CourseNameScale.normalize(it)
                                    if (step != lastStep) {
                                        lastStep = step
                                        onStep()
                                    }
                                },
                                onValueChangeFinished = {
                                    // Commit once on release — avoids ~17
                                    // prefs writes + widget rebuilds per
                                    // slider sweep. The AppState setter
                                    // re-normalises and dedups internally.
                                    onCommit(dragScale)
                                },
                                modifier = Modifier.weight(1f).semantics { contentDescription = name; stateDescription = percent },
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "A",
                                fontSize = MaterialTheme.typography.titleLarge.fontSize,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                                    .copy(alpha = ContentAlpha.SECONDARY),
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = percent,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                                .copy(alpha = ContentAlpha.SECONDARY),
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth().flashOnRequest(stringResource(R.string.settings_font_size_reset_button))
                                .heightIn(min = SettingRowHeight)
                                .clickable(enabled = scale != CourseNameScale.DEFAULT) {
                                    dragScale = CourseNameScale.DEFAULT
                                    onCommit(CourseNameScale.DEFAULT)
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            val isDefault = scale == CourseNameScale.DEFAULT
                            Text(
                                stringResource(R.string.settings_font_size_reset_button),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                                    .copy(alpha = if (isDefault) ContentAlpha.DISABLED else 1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Three mock cards approximating the timetable's solo cell + 2-course
 * conflict cluster from the iOS preview. Uses inline colors so the
 * preview doesn't depend on having a real `Course` to render.
 */
@Composable
private fun PreviewRow(scale: Float) {
    // As tall as the table's rows at this scale, so a two-line name shows as it will there.
    val cellHeight = classTableCellHeight(scale)
    val rowSpacing = 3.dp
    val cornerRadius = 8.dp
    // The class table's own size and line height, so the preview wraps as the table will.
    val scaledFontSize = classTableNameFontSize(scale)
    val scaledLineHeight = classTableNameLineHeight(scale)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(rowSpacing),
    ) {
        PreviewCell(
            name = stringResource(R.string.settings_font_size_preview_course_name),
            color = MaterialTheme.colorScheme.primary,
            fontSize = scaledFontSize,
            lineHeight = scaledLineHeight,
            modifier = Modifier
                .weight(1f)
                .height(cellHeight),
            cornerRadius = cornerRadius,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(rowSpacing),
        ) {
            PreviewCell(
                name = stringResource(R.string.settings_font_size_preview_course_name_alt_1),
                color = Color(0xFF34C759),
                fontSize = scaledFontSize,
                lineHeight = scaledLineHeight,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(cellHeight),
                cornerRadius = cornerRadius,
            )
            PreviewCell(
                name = stringResource(R.string.settings_font_size_preview_course_name_alt_2),
                color = Color(0xFFFF9500),
                fontSize = scaledFontSize,
                lineHeight = scaledLineHeight,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(cellHeight),
                cornerRadius = cornerRadius,
            )
        }
    }
}

@Composable
private fun PreviewCell(
    name: String,
    color: Color,
    fontSize: androidx.compose.ui.unit.TextUnit,
    lineHeight: androidx.compose.ui.unit.TextUnit,
    modifier: Modifier,
    cornerRadius: androidx.compose.ui.unit.Dp,
) {
    val surface = MaterialTheme.colorScheme.surface
    val lightAlpha = 0.50f
    val darkAlpha = 0.55f
    val cellColor = if (TigerDuckTheme.isDarkMode) {
        color.copy(alpha = darkAlpha).compositeOver(surface)
    } else {
        color.copy(alpha = lightAlpha)
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(cellColor)
            .padding(4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = name,
            fontSize = fontSize,
            lineHeight = lineHeight,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** Format `1.20×` with two decimals so the trailing-zero digit doesn't shift the column. */
internal fun scaleLabel(scale: Float): String =
    "%.2f×".format(CourseNameScale.normalize(scale))
