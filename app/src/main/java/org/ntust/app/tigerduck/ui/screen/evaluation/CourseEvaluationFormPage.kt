package org.ntust.app.tigerduck.ui.screen.evaluation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.evaluation.EvaluationAnswers
import org.ntust.app.tigerduck.evaluation.EvaluationDraft
import org.ntust.app.tigerduck.evaluation.EvaluationForm
import org.ntust.app.tigerduck.ui.component.MultilineFieldShape
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import org.ntust.app.tigerduck.ui.component.TigerDuckTextField
import org.ntust.app.tigerduck.ui.navigation.icon

/**
 * One course's form: each question under its group's heading, the wand that fills the best answers
 * on a form whose questions and scales the rules know (asking first when that replaces an answer the
 * student gave), and Send, which asks first: the school saves a post once and offers no way to
 * change it. As the iPhone's `CourseEvaluationFormView`.
 */
@Composable
internal fun CourseEvaluationFormPage(
    draft: EvaluationDraft,
    showsWebMenu: Boolean,
    onOpenWeb: () -> Unit,
    onBack: () -> Unit,
    onSend: () -> Unit,
    onNewImage: () -> Unit,
    onRetry: () -> Unit,
) {
    val state by draft.state.collectAsStateWithLifecycle()
    var confirming by remember { mutableStateOf(false) }
    var confirmingFill by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    ScrollToCode(listState, asked = state.captchaImage != null)
    PageScaffold(
        title = draft.course.name,
        onBack = onBack,
        oneLineTitle = true,
        menu = webMenu(show = showsWebMenu, onOpenWeb = onOpenWeb),
        bottomBar = {
            if (state.form != null) {
                val onFillBest: () -> Unit = { if (draft.state.value.fillBestReplacesAnswers) confirmingFill = true else draft.fillBest() }
                Actions(state, onFillBest = onFillBest, onSend = { confirming = true })
            }
        },
    ) { padding ->
        when (val phase = state.phase) {
            EvaluationDraft.Phase.Loading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            EvaluationDraft.Phase.Failed -> LoadFailed(onRetry, Modifier.padding(padding))
            is EvaluationDraft.Phase.Ready -> LazyColumn(
                // The keyboard covers the bottom of an edge-to-edge window: a field at the end of the form must be able to scroll clear of it.
                modifier = Modifier.fillMaxSize().padding(padding).imePadding(),
                state = listState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                questions(phase.form, state.answers, enabled = !state.isSending, answer = draft::answer)
                state.captchaImage?.let { image ->
                    item(key = "captcha") {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Heading(stringResource(R.string.course_evaluation_code))
                            // No new image and no typing while one is read, nor from Send's tap until the send is over.
                            CaptchaRow(
                                image = image, code = state.captchaCode, onCode = draft::typeCode, onNewImage = onNewImage,
                                enabled = state.captchaEditable,
                            )
                        }
                    }
                }
            }
        }
    }
    if (confirming) {
        TigerDuckDialog(
            onDismissRequest = { confirming = false },
            title = stringResource(R.string.action_send),
            message = stringResource(R.string.course_evaluation_send_message),
            confirmText = stringResource(R.string.action_send),
            onConfirm = {
                confirming = false
                onSend()
            },
            dismissText = stringResource(R.string.action_cancel),
        )
    }
    if (confirmingFill) {
        ReplaceAnswersDialog(onDismiss = { confirmingFill = false }, onReplace = {
            confirmingFill = false
            draft.fillBest()
        })
    }
    if (state.notSent) NotSentDialog(onDismiss = draft::dismissNotSent)
    state.sendFailure?.let { SendFailureDialog(it, onDismiss = draft::dismissSendFailure) }
}

/** Brings the code's field on screen as the form first asks for one: at its end, where a student who sent from the top sees none. */
@Composable
private fun ScrollToCode(listState: LazyListState, asked: Boolean) {
    var shown by rememberSaveable { mutableStateOf(asked) }
    LaunchedEffect(asked) {
        val appeared = asked && !shown
        shown = asked
        if (!appeared) return@LaunchedEffect
        // Once the list is laid out with the field in it.
        withFrameNanos {}
        listState.animateScrollToItem((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
    }
}

/** Why Send sent nothing while no captcha came: the form keeps its answers for another. */
@Composable
private fun SendFailureDialog(failure: EvaluationDraft.SendFailure, onDismiss: () -> Unit) {
    TigerDuckDialog(
        onDismissRequest = onDismiss,
        title = stringResource(
            when (failure) {
                EvaluationDraft.SendFailure.OFFLINE -> R.string.error_network_unavailable
                EvaluationDraft.SendFailure.NOT_LOADED -> R.string.course_evaluation_load_failed
            },
        ),
        confirmText = stringResource(R.string.action_got_it),
        onConfirm = onDismiss,
    )
}

/** Asked before the wand changes a choice, a checked option or text the student gave. */
@Composable
private fun ReplaceAnswersDialog(onDismiss: () -> Unit, onReplace: () -> Unit) {
    TigerDuckDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.course_evaluation_replace_answers_title),
        confirmText = stringResource(R.string.action_replace),
        confirmColors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        ),
        onConfirm = onReplace,
        dismissText = stringResource(R.string.action_cancel),
    )
}

/** The questions in their groups, a group's heading once above its first question. */
private fun LazyListScope.questions(
    form: EvaluationForm,
    answers: EvaluationAnswers,
    enabled: Boolean,
    answer: ((EvaluationAnswers) -> EvaluationAnswers) -> Unit,
) {
    var section: String? = null
    for (question in form.questions) {
        if (question.section != section) {
            section = question.section
            if (question.section.isNotEmpty()) item(key = "section-${question.index}") { Heading(question.section) }
        }
        item(key = question.index) {
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(question.title, style = MaterialTheme.typography.bodyLarge)
                    when (question.kind) {
                        EvaluationForm.Kind.SINGLE -> Choice(question, answers.choices[question.index], enabled) { position ->
                            answer { it.choosing(question.index, position) }
                        }
                        EvaluationForm.Kind.MULTIPLE -> question.options.forEachIndexed { position, option ->
                            CheckRow(option.label, answers.checked[question.index]?.contains(position) == true, enabled) {
                                answer { it.toggling(question.index, position) }
                            }
                        }
                        EvaluationForm.Kind.TEXT -> Unit
                    }
                    if (question.hasText) {
                        TigerDuckTextField(
                            value = answers.texts[question.index].orEmpty(),
                            onValueChange = { text -> answer { it.writing(question.index, text) } },
                            enabled = enabled,
                            minLines = 3,
                            maxLines = 8,
                            shape = MultilineFieldShape,
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = question.title },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.padding(top = 8.dp),
    )
}

/** A single choice as a menu, "Not selected" first, as the iPhone's picker. */
@Composable
private fun Choice(question: EvaluationForm.Question, chosen: Int?, enabled: Boolean, onChoose: (Int?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val notSelected = stringResource(R.string.course_evaluation_not_selected)
    Box {
        OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(chosen?.let { question.options.getOrNull(it)?.label } ?: notSelected)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(notSelected) }, onClick = {
                open = false
                onChoose(null)
            })
            question.options.forEachIndexed { position, option ->
                DropdownMenuItem(text = { Text(option.label) }, onClick = {
                    open = false
                    onChoose(position)
                })
            }
        }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun Actions(state: EvaluationDraft.State, onFillBest: () -> Unit, onSend: () -> Unit) {
    Surface(tonalElevation = 3.dp) {
        Row(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.canFillBest) {
                FilledTonalIconButton(onClick = onFillBest, enabled = !state.isSending, modifier = Modifier.size(50.dp)) {
                    Icon(Icons.Filled.AutoFixHigh, contentDescription = stringResource(R.string.a11y_course_evaluation_fill_best))
                }
            }
            Button(onClick = onSend, enabled = state.canSend, modifier = Modifier.weight(1f).heightIn(min = 50.dp)) {
                if (state.isSending) {
                    val sending = stringResource(R.string.a11y_course_evaluation_sending)
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp).semantics { contentDescription = sending },
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    Text(stringResource(R.string.action_send))
                }
            }
        }
    }
}
