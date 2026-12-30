package org.ntust.app.tigerduck.ui.screen.score

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.CourseGrade
import org.ntust.app.tigerduck.data.model.ManualGrade
import org.ntust.app.tigerduck.ui.component.PageDefaults

@Composable
internal fun manualGradeLabel(grade: ManualGrade): String =
    if (grade == ManualGrade.WITHDREW) stringResource(R.string.score_grade_withdrew) else grade.raw

/**
 * A pending course's grade, [content], as a button of its own whose menu picks the grade it is
 * counted with until the school's comes, or takes the pick back. TalkBack names it after the course
 * and still says the grade is pending.
 */
@Composable
internal fun ManualGradeMenu(course: CourseGrade, onPick: (ManualGrade?) -> Unit, content: @Composable () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val name = "${course.name}, ${stringResource(R.string.desktop_score_grade_column)}"
    val pending = stringResource(R.string.score_grade_pending)
    val state = listOfNotNull(pending, course.manualGrade?.let { manualGradeLabel(it) }).joinToString(", ")
    Box {
        Box(
            modifier = Modifier
                .clickable(role = Role.DropdownList) { expanded = true }
                .semantics {
                    contentDescription = name
                    stateDescription = state
                }
                .minimumInteractiveComponentSize(),
            contentAlignment = Alignment.Center,
        ) { content() }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, shape = PageDefaults.MenuShape) {
            (listOf(null) + ManualGrade.entries).forEach { grade ->
                val isPicked = grade == course.manualGrade
                DropdownMenuItem(
                    text = { Text(grade?.let { manualGradeLabel(it) } ?: pending) },
                    onClick = {
                        expanded = false
                        onPick(grade)
                    },
                    modifier = Modifier.semantics { selected = isPicked },
                    trailingIcon = if (isPicked) ({ Icon(Icons.Filled.Check, contentDescription = null) }) else null,
                )
            }
        }
    }
}
