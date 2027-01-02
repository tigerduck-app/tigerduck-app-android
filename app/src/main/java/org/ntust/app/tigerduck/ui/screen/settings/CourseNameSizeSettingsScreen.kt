package org.ntust.app.tigerduck.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.CourseNameScale
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.TextSizeButtons
import org.ntust.app.tigerduck.ui.component.flashOnRequest
import org.ntust.app.tigerduck.ui.haptics.Haptics
import org.ntust.app.tigerduck.ui.screen.classtable.ClassTableCellLayout
import org.ntust.app.tigerduck.ui.screen.classtable.ClassTableWeek
import org.ntust.app.tigerduck.ui.screen.classtable.LocalOwnerCourseColors
import org.ntust.app.tigerduck.ui.screen.classtable.TimetableGrid
import org.ntust.app.tigerduck.ui.screen.classtable.classTableCellHeight
import org.ntust.app.tigerduck.ui.screen.classtable.classTableNameFontSize
import org.ntust.app.tigerduck.ui.screen.classtable.classTableNameLineHeight
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import org.ntust.app.tigerduck.util.PageZoom

/** Room under the class table, so its last row scrolls clear of the buttons. */
private val BUTTONS_ROOM = 96.dp

@Composable
fun CourseNameSizeSettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
    sizeViewModel: CourseNameSizeViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val appState = viewModel.appState
    val table by sizeViewModel.table.collectAsStateWithLifecycle()
    val thisWeek by sizeViewModel.thisWeek.collectAsStateWithLifecycle()
    val nowMinute by sizeViewModel.nowMinute.collectAsStateWithLifecycle()
    CourseNameSizeContent(
        scale = appState.courseNameScale,
        onPick = {
            appState.courseNameScale = it
            Haptics.sliderStep(context)
        },
        onBack = onBack,
    ) {
        // Nothing until the courses are read, rather than the sample for a moment.
        table?.let {
            SizedClassTable(
                courses = it.courses,
                withdrawn = it.withdrawn,
                colors = it.colors,
                scale = appState.courseNameScale,
                showRoomHints = appState.showClassroomInClassTable,
                outlineRequiredCourses = appState.outlineRequiredCourses,
                showAllPeriods = appState.alwaysShowAllPeriods,
                thisWeek = thisWeek,
                nowMinute = nowMinute,
            )
        }
    }
}

/**
 * [CourseNameSizeSettingsScreen] without its view models: [table] to look at, scrolled and no more,
 * with the mail's text size buttons floating over its foot, as iOS's page (tigerduck-app#1386).
 * [onPick] stores a new scale, never the one it is at.
 */
@Composable
internal fun CourseNameSizeContent(
    scale: Float,
    onPick: (Float) -> Unit,
    onBack: () -> Unit,
    table: @Composable () -> Unit,
) {
    PageScaffold(title = stringResource(R.string.settings_font_size_title), onBack = onBack) { scaffoldPadding ->
        Box(Modifier.fillMaxSize().padding(scaffoldPadding)) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = BUTTONS_ROOM)) {
                OnlyLookedAt(table)
            }
            SizeButtons(
                percent = CourseNameScale.percent(scale),
                onPick = { onPick(it / 100f) },
                modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
            )
        }
    }
}

/** [content] out of TalkBack's and the keyboard's way, a drag on it scrolling the page and a tap doing nothing. */
@Composable
private fun OnlyLookedAt(content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .clearAndSetSemantics {}
            .focusProperties { onEnter = { cancelFocusChange() } }
            .focusGroup(),
    ) {
        content()
        // Over the cells, which would take a tap or a long press; the page around still sees the drag.
        Box(Modifier.matchParentSize().pointerInput(Unit) {})
    }
}

/** The buttons in a pill of their own, which TalkBack names, and says the size of as it changes. */
@Composable
private fun SizeButtons(percent: Int, onPick: (Int) -> Unit, modifier: Modifier) {
    val size = stringResource(R.string.settings_font_size_picker_section)
    val reset = stringResource(R.string.settings_font_size_reset_button)
    val locale = LocalConfiguration.current.locales[0]
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 6.dp,
        modifier = modifier
            .semantics {
                contentDescription = size
                stateDescription = PageZoom.label(percent, locale)
                liveRegion = LiveRegionMode.Polite
            }
            .flashOnRequest(size, shape = CircleShape),
    ) {
        TextSizeButtons(
            percent = percent,
            onChange = { if (it != percent) onPick(it) },
            modifier = Modifier.padding(4.dp),
            range = CourseNameScale.PERCENT_RANGE,
            step = CourseNameScale.PERCENT_STEP,
            reset = reset,
            resetModifier = Modifier.flashOnRequest(reset, shape = ButtonDefaults.textShape),
        )
    }
}

/**
 * [courses] in their [colors] and the ones [withdrawn] from in grey, as the class table page draws
 * them, [thisWeek] and the line at [nowMinute] too, at the size it takes; a sample without any.
 */
@Composable
internal fun SizedClassTable(
    courses: List<Course>,
    withdrawn: List<Course>,
    colors: Map<String, Int>,
    scale: Float,
    showRoomHints: Boolean,
    outlineRequiredCourses: Boolean,
    showAllPeriods: Boolean,
    thisWeek: ClassTableWeek? = null,
    nowMinute: Int? = null,
) {
    // For the rows and the columns, as ShownClassTable.drawnCourses.
    val drawn = remember(courses, withdrawn) { courses + withdrawn }
    if (drawn.none { it.schedule.isNotEmpty() }) {
        Box(Modifier.padding(horizontal = 16.dp)) { PreviewRow(scale) }
        return
    }
    CompositionLocalProvider(LocalOwnerCourseColors provides colors) {
        TimetableGrid(
            courses = courses,
            withdrawn = withdrawn,
            showRoomHints = showRoomHints,
            weekdays = remember(drawn) { ClassTableCellLayout.activeWeekdays(drawn) },
            periods = remember(drawn, showAllPeriods) { ClassTableCellLayout.activePeriods(drawn, showAllPeriods) },
            courseNosWithAssignments = emptySet(),
            outlineRequiredCourses = outlineRequiredCourses,
            editable = false,
            thisWeek = thisWeek,
            nowMinute = nowMinute,
        )
    }
}

/**
 * For a class table with no courses: three mock cards approximating the
 * timetable's solo cell + 2-course conflict cluster from the iOS preview.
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
