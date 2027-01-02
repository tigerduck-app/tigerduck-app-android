package org.ntust.app.tigerduck.ui.screen.penpals

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.penpal.PenPalPairingFailure
import org.ntust.app.tigerduck.penpal.PenPalReport
import org.ntust.app.tigerduck.penpal.PenPalReportReason
import org.ntust.app.tigerduck.penpal.PenPalRequestStore
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.ui.component.ContentCard
import org.ntust.app.tigerduck.ui.component.MultilineFieldShape
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import org.ntust.app.tigerduck.ui.component.TigerDuckTextField
import org.ntust.app.tigerduck.ui.component.rememberEditorClose
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalFailureDialog
import org.ntust.app.tigerduck.ui.screen.settings.SettingsSectionTitle
import org.ntust.app.tigerduck.ui.screen.settings.SettingsToggleRow
import org.ntust.app.tigerduck.ui.theme.ContentAlpha
import javax.inject.Inject

/** Sends the report of one student ([PenPalRequestStore.report]), under the sign-in its page opened with. */
@HiltViewModel
class PenPalReportViewModel internal constructor(
    val studentId: String,
    val name: String?,
    private val store: PenPalRequestStore,
    val signedIn: StateFlow<Boolean>,
    private val signIn: SignIn,
    private val scope: CoroutineScope,
) : ViewModel() {
    @OptIn(StartsAccountWork::class)
    @Inject constructor(
        savedState: SavedStateHandle,
        store: PenPalRequestStore,
        authService: AuthService,
        sessions: AccountSessions,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        savedState.get<String>(PenPalRoutes.ARG_STUDENT_ID).orEmpty(), savedState[PenPalRoutes.ARG_NAME],
        store, authService.authState, sessions.school.current, scope,
    )

    sealed interface State {
        data object Writing : State
        data object Sending : State
        data object Sent : State
        data class Failed(val failure: PenPalPairingFailure) : State
    }

    private val _state = MutableStateFlow<State>(State.Writing)
    val state: StateFlow<State> = _state.asStateFlow()

    /** Null, with nothing sent, while one is on its way. */
    fun send(reason: PenPalReportReason, details: String, block: Boolean): Job? {
        if (_state.value == State.Sending) return null
        _state.value = State.Sending
        val report = PenPalReport(studentId, reason, details.trim(), block)
        return scope.launch(Dispatchers.Main.immediate) {
            _state.value = store.report(report, signIn)?.let(State::Failed) ?: State.Sent
        }
    }

    fun dismissFailure() {
        _state.value = State.Writing
    }
}

/**
 * The report of a student to TigerDuck's administrators (iOS PenPalReportView.swift): the reason, what
 * happened, and whether to block them too, as it does unless turned off. With any of them
 * changed, leaving asks first ([rememberEditorClose]).
 */
@Composable
fun PenPalReportScreen(onBack: () -> Unit, viewModel: PenPalReportViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var reason by rememberSaveable { mutableStateOf(PenPalReportReason.HARASSMENT) }
    var details by rememberSaveable { mutableStateOf("") }
    var blocks by rememberSaveable { mutableStateOf(true) }
    val enabled = state != PenPalReportViewModel.State.Sending
    // Nothing to lose once it is on its way: it is sent whether this page stays or not.
    val changed = reason != PenPalReportReason.HARASSMENT || details.isNotEmpty() || !blocks
    val close = rememberEditorClose(hasChanges = changed && enabled && state != PenPalReportViewModel.State.Sent, onBack)
    ClosesAtSignOut(viewModel.signedIn, onBack)
    PageScaffold(
        title = stringResource(R.string.pen_pal_report),
        onBack = close,
        actions = {
            TextButton(onClick = { val _ = viewModel.send(reason, details, blocks) }, enabled = enabled) {
                Text(stringResource(R.string.action_send))
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 32.dp)) {
            ContentCard {
                StudentRow(viewModel.studentId, viewModel.name, viewModel.name?.let { viewModel.studentId }, Modifier.padding(16.dp)) {}
            }
            Reasons(reason, enabled) { reason = it }
            SettingsSectionTitle(stringResource(R.string.pen_pal_report_details), Modifier.padding(top = 12.dp))
            TigerDuckTextField(
                value = details,
                onValueChange = { details = PenPalReport.limited(it) },
                enabled = enabled,
                label = { Text(stringResource(R.string.pen_pal_report_details)) },
                placeholder = { Text(stringResource(R.string.pen_pal_report_details_hint)) },
                minLines = 4,
                maxLines = 8,
                shape = MultilineFieldShape,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            )
            ContentCard(Modifier.padding(top = 12.dp)) {
                SettingsToggleRow(stringResource(R.string.pen_pal_report_block), blocks, enabled = enabled) { blocks = it }
            }
            Text(
                stringResource(R.string.pen_pal_report_footer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 4.dp),
            )
        }
    }
    when (val now = state) {
        is PenPalReportViewModel.State.Failed -> PenPalFailureDialog(now.failure, viewModel::dismissFailure)
        PenPalReportViewModel.State.Sent -> TigerDuckDialog(
            onDismissRequest = onBack,
            title = stringResource(R.string.pen_pal_report_sent),
            confirmText = stringResource(R.string.action_got_it),
        )
        else -> Unit
    }
}

@Composable
private fun Reasons(picked: PenPalReportReason, enabled: Boolean, onPick: (PenPalReportReason) -> Unit) {
    SettingsSectionTitle(stringResource(R.string.pen_pal_report_reason), Modifier.padding(top = 12.dp))
    ContentCard {
        Column(Modifier.selectableGroup()) {
            PenPalReportReason.entries.forEach { reason ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .selectable(selected = reason == picked, enabled = enabled, role = Role.RadioButton) { onPick(reason) }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(reason.label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    RadioButton(selected = reason == picked, onClick = null, enabled = enabled)
                }
            }
        }
    }
}

private val PenPalReportReason.label: Int
    get() = when (this) {
        PenPalReportReason.HARASSMENT -> R.string.pen_pal_report_harassment
        PenPalReportReason.IMPERSONATION -> R.string.pen_pal_report_impersonation
        PenPalReportReason.OTHER -> R.string.pen_pal_report_other
    }
