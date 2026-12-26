package org.ntust.app.tigerduck.ui.screen.evaluation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.evaluation.CourseEvaluations
import org.ntust.app.tigerduck.evaluation.EvaluationCourse
import org.ntust.app.tigerduck.evaluation.EvaluationSection
import org.ntust.app.tigerduck.ui.component.EmptyStateView
import org.ntust.app.tigerduck.ui.component.PageHeaderPosition
import org.ntust.app.tigerduck.ui.component.PageMenu
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.ServerStatus
import org.ntust.app.tigerduck.ui.component.SyncStatusDot
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import org.ntust.app.tigerduck.ui.component.TigerPullToRefresh
import org.ntust.app.tigerduck.ui.component.statusText
import org.ntust.app.tigerduck.ui.navigation.icon
import org.ntust.app.tigerduck.ui.theme.ContentAlpha
import org.ntust.app.tigerduck.util.replaceIosArg

/**
 * 教學評量: the term's courses by section, each course's state, one tap per section, and each
 * course's form opened over the list ([CourseEvaluationFormPage]). As the iPhone's
 * `CourseEvaluationView`. [onOpenWeb] opens the school's own page in the TigerDuck browser.
 */
@Composable
fun CourseEvaluationScreen(
    onOpenWeb: () -> Unit,
    onOpenSignInSettings: () -> Unit,
    viewModel: CourseEvaluationViewModel = hiltViewModel(),
) {
    LaunchedEffect(Unit) { viewModel.load() }
    DisposableEffect(viewModel) {
        viewModel.appeared()
        onDispose { viewModel.disappeared() }
    }
    val draft by viewModel.draft.collectAsStateWithLifecycle()
    val prompt by viewModel.model.codeRequest.prompt.collectAsStateWithLifecycle()
    val renewing by viewModel.model.codeRequest.renewing.collectAsStateWithLifecycle()
    val code by viewModel.model.codeRequest.code.collectAsStateWithLifecycle()
    val current = draft
    if (current != null) {
        BackHandler { viewModel.close() }
        CourseEvaluationFormPage(
            draft = current,
            showsWebMenu = !viewModel.model.inDemo,
            onOpenWeb = onOpenWeb,
            onBack = viewModel::close,
            onSend = { viewModel.send(current) },
            onNewImage = { viewModel.newCaptchaImage(current) },
            onRetry = { viewModel.load(current) },
        )
    } else {
        EvaluationList(viewModel, onOpenWeb, onOpenSignInSettings)
    }
    prompt?.let { image ->
        val request = viewModel.model.codeRequest
        CaptchaPromptDialog(
            image = image, code = code, renewing = renewing, onCode = request::type, onNewImage = viewModel::newPromptImage,
            onSend = request::send, onCancel = { request.reply(null) },
        )
    }
}

@Composable
private fun EvaluationList(viewModel: CourseEvaluationViewModel, onOpenWeb: () -> Unit, onOpenSignInSettings: () -> Unit) {
    val state by viewModel.model.state.collectAsStateWithLifecycle()
    val isLoggedIn by viewModel.isLoggedIn.collectAsStateWithLifecycle()
    val isReading by viewModel.isReading.collectAsStateWithLifecycle()
    val readFailed by viewModel.readFailed.collectAsStateWithLifecycle()
    val check by viewModel.check.collectAsStateWithLifecycle()
    // Read so a row's state follows each post, this page's and any other's.
    val claimed by viewModel.claimed.collectAsStateWithLifecycle()
    var confirming by remember { mutableStateOf<EvaluationSection?>(null) }
    val title = stringResource(R.string.feature_course_evaluation)

    PageScaffold(
        title = title,
        headerPosition = PageHeaderPosition.InContent,
        syncDot = {
            if (isLoggedIn) {
                val status = if (readFailed) ServerStatus.FAILED else if (check == null) ServerStatus.UNKNOWN else ServerStatus.OK
                SyncStatusDot(
                    status = status, label = title, icon = AppFeature.COURSE_EVALUATION.icon, text = statusText(status),
                    isLoading = isReading, syncedAtMs = check?.readStartedAtMs,
                )
            }
        },
        menu = webMenu(show = !viewModel.model.inDemo, onOpenWeb = onOpenWeb),
    ) { padding ->
        TigerPullToRefresh(
            isRefreshing = isReading,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(padding),
            refreshingMessage = stringResource(R.string.refreshing_message),
        ) {
            LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
                item { Header() }
                if (!isLoggedIn) {
                    item {
                        EmptyStateView(
                            icon = Icons.Filled.Lock,
                            title = stringResource(R.string.common_not_signed_in),
                            message = stringResource(R.string.common_sign_in_required_feature),
                            modifier = Modifier.padding(top = 32.dp),
                            actionLabel = stringResource(R.string.onboarding_sign_in_button),
                            onAction = onOpenSignInSettings,
                        )
                    }
                } else {
                    content(state, viewModel.model, claimed, onFillAll = { confirming = it }, onOpen = viewModel::open, onRetry = viewModel::refresh)
                }
            }
        }
    }
    Dialogs(viewModel, state, confirming, onConfirmed = { confirming = null })
}

/** The page's menu: the school's own page in the TigerDuck browser; none in the demo. */
@Composable
internal fun webMenu(show: Boolean, onOpenWeb: () -> Unit): PageMenu? {
    if (!show) return null
    val label = stringResource(R.string.action_open_in_browser)
    return PageMenu(label = label) { close ->
        DropdownMenuItem(text = { Text(label) }, onClick = {
            close()
            onOpenWeb()
        })
    }
}

private fun LazyListScope.content(
    state: CourseEvaluations.State,
    model: CourseEvaluations,
    /** The courses a post is under way for, which every row's state and every button follows. */
    claimed: Set<String>,
    onFillAll: (EvaluationSection) -> Unit,
    onOpen: (EvaluationCourse) -> Unit,
    onRetry: () -> Unit,
) {
    val busy = claimed.isNotEmpty()
    when (val phase = state.phase) {
        CourseEvaluations.Phase.Idle, CourseEvaluations.Phase.Loading -> Unit
        CourseEvaluations.Phase.Closed -> item { Empty(R.string.course_evaluation_empty) }
        CourseEvaluations.Phase.Failed -> item { LoadFailed(onRetry) }
        is CourseEvaluations.Phase.Open -> {
            if (phase.list.courses.isEmpty()) item { Empty(R.string.course_evaluation_empty) }
            for (section in EvaluationSection.entries) {
                val courses = model.courses(section)
                if (courses.isEmpty()) continue
                val fillable = model.fillable(section).isNotEmpty()
                val states = courses.associate { it.courseNo to model.state(it) }
                item(key = "header-$section") {
                    SectionHeader(section, fillable = fillable, busy = busy) { onFillAll(section) }
                }
                items(courses, key = { it.courseNo }) { course ->
                    CourseRow(course, states.getValue(course.courseNo), enabled = !busy) { onOpen(course) }
                }
            }
        }
    }
}

@Composable
private fun Empty(title: Int) {
    EmptyStateView(
        icon = AppFeature.COURSE_EVALUATION.icon,
        title = stringResource(title),
        message = null,
        modifier = Modifier.padding(top = 32.dp),
    )
}

/** A list or a form that could not be read, with a way to ask for it again. */
@Composable
internal fun LoadFailed(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    EmptyStateView(
        icon = AppFeature.COURSE_EVALUATION.icon,
        title = stringResource(R.string.course_evaluation_load_failed),
        message = null,
        modifier = modifier.padding(top = 32.dp),
        actionLabel = stringResource(R.string.action_retry),
        onAction = onRetry,
    )
}

@Composable
private fun SectionHeader(section: EvaluationSection, fillable: Boolean, busy: Boolean, onFillAll: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(section.titleRes),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.weight(1f),
        )
        if (fillable) {
            TextButton(onClick = onFillAll, enabled = !busy) {
                Text(stringResource(R.string.course_evaluation_fill_all), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

internal val EvaluationSection.titleRes: Int
    get() = when (this) {
        EvaluationSection.GENERAL -> R.string.course_evaluation_section_general
        EvaluationSection.LECTURE -> R.string.course_evaluation_section_lecture
        EvaluationSection.PROJECT -> R.string.course_evaluation_section_project
        EvaluationSection.INTERNSHIP -> R.string.course_evaluation_section_internship
    }

@Composable
private fun CourseRow(course: EvaluationCourse, state: CourseEvaluations.RowState, enabled: Boolean, onOpen: () -> Unit) {
    val opens = state == CourseEvaluations.RowState.PENDING || state == CourseEvaluations.RowState.NEEDS_HAND
    val dimmed = state == CourseEvaluations.RowState.WITHDRAWN
    val stateLabel = when (state) {
        CourseEvaluations.RowState.DONE -> stringResource(R.string.a11y_course_evaluation_done)
        CourseEvaluations.RowState.PENDING -> stringResource(R.string.a11y_course_evaluation_pending)
        CourseEvaluations.RowState.NEEDS_HAND -> stringResource(R.string.a11y_course_evaluation_fill_yourself)
        CourseEvaluations.RowState.SENDING -> stringResource(R.string.a11y_course_evaluation_sending)
        CourseEvaluations.RowState.WITHDRAWN -> ""
    }
    Surface(
        onClick = onOpen,
        enabled = opens && enabled,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp).semantics { stateDescription = stateLabel },
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val primary = MaterialTheme.colorScheme.onSurface
                val secondary = MaterialTheme.colorScheme.onSurfaceVariant
                Text(course.name, style = MaterialTheme.typography.bodyLarge, color = if (dimmed) secondary.copy(alpha = ContentAlpha.DISABLED) else primary)
                Text(
                    "${course.courseNo}・${course.teacher}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (dimmed) secondary.copy(alpha = ContentAlpha.DISABLED) else secondary,
                )
            }
            when (state) {
                CourseEvaluations.RowState.DONE -> Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = DONE_GREEN)
                CourseEvaluations.RowState.SENDING -> CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                CourseEvaluations.RowState.NEEDS_HAND -> Icon(Icons.Filled.Error, contentDescription = null, tint = NEEDS_HAND_ORANGE)
                CourseEvaluations.RowState.PENDING, CourseEvaluations.RowState.WITHDRAWN -> Unit
            }
        }
    }
}

@Composable
private fun Dialogs(viewModel: CourseEvaluationViewModel, state: CourseEvaluations.State, confirming: EvaluationSection?, onConfirmed: () -> Unit) {
    confirming?.let { section ->
        TigerDuckDialog(
            onDismissRequest = onConfirmed,
            title = stringResource(R.string.course_evaluation_fill_all),
            message = stringResource(R.string.course_evaluation_fill_all_message)
                .replaceIosArg(1, viewModel.model.fillable(section).size.toLong()),
            confirmText = stringResource(R.string.action_send),
            onConfirm = {
                onConfirmed()
                viewModel.fillAll(section)
            },
            dismissText = stringResource(R.string.action_cancel),
        )
    }
    state.batchSent?.let { sent ->
        TigerDuckDialog(
            onDismissRequest = viewModel.model::dismissBatchResult,
            title = stringResource(R.string.course_evaluation_sent_count).replaceIosArg(1, sent.toLong()),
            message = stringResource(R.string.course_evaluation_fill_rest_yourself),
            confirmText = stringResource(R.string.action_got_it),
        )
    }
    if (state.notSent) NotSentDialog(onDismiss = viewModel.model::dismissNotSent)
}

/** A post that never left: this phone's storage refused the course's unsure mark, so nothing was sent. */
@Composable
internal fun NotSentDialog(onDismiss: () -> Unit) {
    TigerDuckDialog(
        onDismissRequest = onDismiss,
        message = stringResource(R.string.course_evaluation_not_sent),
        confirmText = stringResource(R.string.action_got_it),
    )
}

private val DONE_GREEN = Color(0xFF34C759)
private val NEEDS_HAND_ORANGE = Color(0xFFFF9500)
