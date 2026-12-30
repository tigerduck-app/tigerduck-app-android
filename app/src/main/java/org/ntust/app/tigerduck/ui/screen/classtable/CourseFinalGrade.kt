package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.screen.score.finalGradeLabel

/**
 * The grade the school gave the signed-in student for [courseNo] in [term], from the transcript kept
 * here, or that they withdrew; null while there is none. It follows a transcript that arrives meanwhile.
 */
@Composable
internal fun finalGradeText(viewModel: ClassTableViewModel, courseNo: String, term: String, isWithdrawn: Boolean): String? =
    key(courseNo, term) {
        val course by remember {
            viewModel.scoreService.courseGrade(viewModel.authService::storedStudentId, courseNo, term)
        }.collectAsStateWithLifecycle(initialValue = null)
        course?.let { finalGradeLabel(it) } ?: if (isWithdrawn) stringResource(R.string.score_grade_withdrew) else null
    }
