package org.ntust.app.tigerduck.ui.screen.whatsnew

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.ntust.app.tigerduck.R
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val midterm = WhatsNewText(en = "Midterm exam", zhHant = "期中考")

/** The exam's day, the Wednesday the demo's week starts on, and the class held online a week on. */
private val examDay = LocalDate.of(2026, 12, 2)
private val onlineDay = examDay.plusWeeks(1)

/**
 * The course with the exam's sheet, as the course detail draws it: its title over a bar in its
 * color, the 教室 and 時間 cards and a few rows, then 課程異動, a line a day dated `M/d (EEEEE)`,
 * `評量 · 期中考` and `線上` as the sheet writes them.
 */
@Composable
internal fun CourseChangesSheet(modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val locale = LocalConfiguration.current.locales[0]
    val dayFormat = DateTimeFormatter.ofPattern("M/d (EEEEE)", locale)
    Column(
        modifier
            .fillMaxWidth()
            .height(MockScreenHeight - 16.dp)
            .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
            .background(colors.surfaceContainerLow)
            .padding(horizontal = 12.dp),
    ) {
        Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.width(28.dp).height(4.dp).clip(CircleShape).background(colors.onSurfaceVariant.copy(alpha = 0.4f)))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            MockText(changedClassExam.name.resolve(), Modifier.weight(1f), size = 15.sp, weight = FontWeight.Bold)
            Icon(Icons.Filled.Edit, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(8.dp))
            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, tint = colors.primary, modifier = Modifier.size(14.dp))
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(changedClassThemeColor(changedClassExam.color)))
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ValueCard(stringResource(R.string.course_detail_classroom_label), changedClassExam.room, Modifier.weight(1f))
            ValueCard(stringResource(R.string.course_detail_time_label), "08:10 - 10:00", Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LabelRow(stringResource(R.string.course_detail_instructor_label))
            LabelRow(stringResource(R.string.course_detail_code_label))
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant))
        Spacer(Modifier.height(6.dp))
        MockText(stringResource(R.string.course_detail_changes), size = 12.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            ChangeRow(examDay.format(dayFormat), "${stringResource(R.string.course_change_assessment)} · ${midterm.resolve()}")
            ChangeRow(onlineDay.format(dayFormat), stringResource(R.string.course_change_online))
        }
    }
}

/** One of the sheet's two big cards: its label small, its value large. */
@Composable
private fun ValueCard(label: String, value: String, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surface).padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        MockText(label, size = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        MockText(value, size = 11.sp, weight = FontWeight.SemiBold)
    }
}

/** A label and value row, its value a grey line. */
@Composable
private fun LabelRow(label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        MockText(label, Modifier.weight(1f), size = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { TextLine(0.6f, strong = true) }
    }
}

/** A day of 課程異動: its date, then what changes. */
@Composable
private fun ChangeRow(day: String, summary: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        MockText(day, size = 10.sp, weight = FontWeight.Normal, color = MaterialTheme.colorScheme.onSurfaceVariant)
        MockText(summary, size = 10.sp, weight = FontWeight.Normal)
    }
}
