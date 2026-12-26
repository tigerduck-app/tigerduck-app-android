package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import org.ntust.app.tigerduck.util.replaceIosArg
import javax.inject.Inject

/** [course]'s delete, asked while [term] was on screen under [signIn]. */
internal data class CourseDeletion(val course: Course, val term: String, val signIn: SignIn) {
    /** Whether a yes still means this course: the same sign-in, and its term still the one shown. */
    fun stands(shownTerm: String): Boolean = signIn.isCurrent && term == shownTerm
}

/**
 * The question before a course is deleted from the user's own class table, as the iPhone's
 * `startDelete` and `confirmDelete`. It waits here, not on the page, so a page drawn anew keeps it.
 */
@OptIn(StartsAccountWork::class)
@HiltViewModel
class CourseDeletionViewModel internal constructor(private val school: AccountSession) : ViewModel() {
    @Inject
    constructor(sessions: AccountSessions) : this(sessions.school)

    private val _asked = MutableStateFlow<CourseDeletion?>(null)
    internal val asked: StateFlow<CourseDeletion?> = _asked.asStateFlow()

    fun ask(course: Course, term: String) {
        _asked.value = CourseDeletion(course, term, school.current)
    }

    fun dismiss() {
        _asked.value = null
    }

    /** The yes: [delete] of the course asked about, once, and only while the question [CourseDeletion.stands]. */
    fun confirm(shownTerm: String, delete: (courseNo: String) -> Unit) {
        val deletion = _asked.value ?: return
        _asked.value = null
        if (deletion.stands(shownTerm)) delete(deletion.course.courseNo)
    }
}

/**
 * The question on screen, [shownTerm] being the term the page shows, or null while it shows no table
 * of the user's own: signed out, or someone else's. One that no longer stands is taken away.
 */
@Composable
internal fun CourseDeletionDialog(viewModel: CourseDeletionViewModel, shownTerm: String?, onDelete: (courseNo: String) -> Unit) {
    val asked by viewModel.asked.collectAsStateWithLifecycle()
    val deletion = asked ?: return
    if (shownTerm == null || !deletion.stands(shownTerm)) {
        LaunchedEffect(deletion) { viewModel.dismiss() }
        return
    }
    TigerDuckDialog(
        onDismissRequest = viewModel::dismiss,
        title = stringResource(R.string.class_table_delete_confirm).replaceIosArg(1, deletion.course.displayName),
        confirmText = stringResource(R.string.class_table_delete),
        onConfirm = { viewModel.confirm(shownTerm, onDelete) },
        dismissText = stringResource(R.string.action_cancel),
        confirmColors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        ),
    )
}
