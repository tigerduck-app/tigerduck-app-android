package org.ntust.app.tigerduck.ui.screen.evaluation

import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.evaluation.EvaluationCheck
import org.ntust.app.tigerduck.evaluation.EvaluationMemory
import javax.inject.Inject

/**
 * The red dot of a course evaluation left to fill, from the list's last read
 * ([org.ntust.app.tigerduck.evaluation.EvaluationCheck.showsDot]): on its card in More, and on its
 * tab, or on More's when the tab bar has no tab of its own ([dotTab]). As the iPhone's.
 */
@HiltViewModel
class EvaluationDotViewModel @Inject constructor(memory: EvaluationMemory, authService: AuthService) : ViewModel() {
    val shows: StateFlow<Boolean> = evaluationDotShows(memory.check, authService.authState, System::currentTimeMillis)
        // Collected while on screen: a wait does not count a phone's sleep, so the clock is read again on each return.
        .stateIn(
            viewModelScope, SharingStarted.WhileSubscribed(),
            authService.authState.value && memory.check.value?.showsDot(System.currentTimeMillis()) == true,
        )
}

/**
 * Whether the dot shows, with [now] as the clock: at each read and sign-in, and again as the result
 * grows too old to show ([EvaluationCheck.showsDot]), which no read may tell.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun evaluationDotShows(check: Flow<EvaluationCheck?>, signedIn: Flow<Boolean>, now: () -> Long): Flow<Boolean> =
    combine(check, signedIn) { stored, isSignedIn -> stored.takeIf { isSignedIn } }
        .transformLatest { shown ->
            while (true) {
                val left = shown?.dotTimeLeftMs(now())
                emit(left != null)
                delay(left ?: break)
            }
        }
        .distinctUntilChanged()

/** The tab the dot goes on: the evaluation's own when [tabs] has it, More otherwise. */
fun dotTab(tabs: List<AppFeature>): AppFeature =
    if (AppFeature.COURSE_EVALUATION in tabs) AppFeature.COURSE_EVALUATION else AppFeature.MORE

/** [content] with the red dot at its corner while [shows], and TalkBack told an evaluation is left. */
@Composable
fun EvaluationDotted(shows: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (!shows) {
        content()
        return
    }
    val pending = stringResource(R.string.a11y_course_evaluation_pending)
    BadgedBox(badge = { Badge() }, modifier = modifier.semantics { stateDescription = pending }) { content() }
}
