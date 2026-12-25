package org.ntust.app.tigerduck.ui.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.shared.timeline.ClassSlot
import org.ntust.app.tigerduck.shared.timeline.CourseChangeWords
import org.ntust.app.tigerduck.ui.theme.TigerDuckTheme
import org.ntust.app.tigerduck.ui.theme.VisualStylePolicy

/** The color a school's course change is drawn in, light and dark, as the iPhone's `changeInk`. */
val CourseChangeInkLight = Color(0xFF7C2D12)
val CourseChangeInkDark = Color(0xFFFDBA74)

/**
 * [CourseChangeInkDark] on a dark surface, else [CourseChangeInkLight]. [onDark] is the surface's
 * own, not the theme's: a pastel is light in either ([VisualStylePolicy.courseCardFillIsDark]).
 */
fun courseChangeInk(onDark: Boolean): Color = if (onDark) CourseChangeInkDark else CourseChangeInkLight

/** [courseChangeInk] on the app's own page or sheet, which is as dark as its theme. */
fun pageChangeInk(): Color = courseChangeInk(TigerDuckTheme.isDarkMode)

/** The words the course detail's 課程異動 list writes, in the app's language. */
@Composable
fun courseChangeWords(): CourseChangeWords = CourseChangeWords(
    cancelled = stringResource(R.string.course_card_cancelled),
    assessment = stringResource(R.string.course_change_assessment),
    online = stringResource(R.string.course_change_online),
)

/**
 * A cancelled class's line on a card, in place of its room: 停課 (`course_card_cancelled`) in
 * semibold, and after it the note the school gave the cancellation, as `停課 · 錄影授課`, cut to
 * one line.
 */
@Composable
fun CancelledLine(meeting: ClassSlot, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    Text(
        text = meeting.cancelledText(stringResource(R.string.course_card_cancelled), LocalConfiguration.current.locales[0]),
        style = style,
        color = color,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}
