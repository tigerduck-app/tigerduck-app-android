package org.ntust.app.tigerduck.ui.screen.penpals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.penpal.PenPalPairingFailure
import org.ntust.app.tigerduck.penpal.PenPalRequestLists
import org.ntust.app.tigerduck.penpal.PenPalRequestStore
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.time.DateText
import org.ntust.app.tigerduck.ui.component.ContentCard
import org.ntust.app.tigerduck.ui.component.EmptyStateView
import org.ntust.app.tigerduck.ui.component.PageDefaults
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.ServerKind
import org.ntust.app.tigerduck.ui.component.SpokenDates
import org.ntust.app.tigerduck.ui.component.SyncStatusDot
import org.ntust.app.tigerduck.ui.component.TigerPullToRefresh
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalFailureDialog
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.title
import org.ntust.app.tigerduck.ui.screen.settings.SettingsSectionTitle

/** What the rows of the requests page do. */
internal class PenPalRequestActions(
    val accept: (PenPalRequestLists.Received) -> Unit,
    /** Refuses, or clears a withdrawn one, blocking the student too or not. */
    val refuse: (PenPalRequestLists.Received, blocking: Boolean) -> Unit,
    val report: (PenPalStudent) -> Unit,
    val withdraw: (PenPalRequestLists.Sent) -> Unit,
)

/** The requests page (iOS PenPalRequestsView.swift): the received ones to answer, and the sent ones to withdraw. */
@Composable
fun PenPalRequestsScreen(
    onBack: () -> Unit,
    onReport: (studentId: String, name: String?) -> Unit,
    viewModel: PenPalRequestsViewModel = hiltViewModel(),
    pictures: PenPalListPicturesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val unread by viewModel.unread.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val failure by viewModel.failure.collectAsStateWithLifecycle()
    LifecycleStartEffect(viewModel) {
        val _ = viewModel.load()
        onStopOrDispose {}
    }
    ClosesAtSignOut(viewModel.signedIn, onBack)
    PageScaffold(
        title = stringResource(R.string.pen_pal_requests_title),
        onBack = onBack,
        syncDot = { SyncStatusDot(servers = listOf(ServerKind.BACKEND), isLoading = refreshing) },
    ) { padding ->
        TigerPullToRefresh(
            isRefreshing = refreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(padding),
            refreshingMessage = stringResource(R.string.refreshing_message),
        ) {
            PenPalRequestList(
                state, unread,
                PenPalRequestActions(
                    accept = { val _ = viewModel.accept(it) },
                    refuse = { request, blocking -> val _ = viewModel.refuse(request, blocking) },
                    report = { onReport(it.studentId, it.name) },
                    withdraw = { val _ = viewModel.withdraw(it) },
                ),
                pictures,
            )
        }
    }
    failure?.let { PenPalFailureDialog(it, viewModel::dismissFailure) }
}

/** The lists of [state], or that there are none, or why they could not be read ([unread]). */
@Composable
internal fun PenPalRequestList(
    state: PenPalRequestStore.State,
    unread: PenPalPairingFailure?,
    actions: PenPalRequestActions,
    pictures: PenPalListPicturesViewModel,
) {
    val received = state.requests?.received.orEmpty()
    val sent = state.requests?.sent.orEmpty()
    val now = AppClock.instant()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp)) {
        if (received.isEmpty() && sent.isEmpty()) item { NoRequests(isRead = state.requests != null, unread) }
        if (received.isNotEmpty()) {
            item(key = "received") { SettingsSectionTitle(stringResource(R.string.pen_pal_requests_received)) }
            items(received, key = { "received-${it.id}" }) { request ->
                ContentCard { ReceivedRow(request, now, enabled = request.student.studentId !in state.answering, actions, pictures) }
            }
        }
        if (sent.isNotEmpty()) {
            item(key = "sent") { SettingsSectionTitle(stringResource(R.string.pen_pal_requests_sent), Modifier.padding(top = 12.dp)) }
            items(sent, key = { "sent-${it.student.studentId}" }) { request ->
                ContentCard { SentRow(request, now, enabled = request.student.studentId !in state.answering, pictures) { actions.withdraw(request) } }
            }
        }
    }
}

@Composable
private fun LazyItemScope.NoRequests(isRead: Boolean, unread: PenPalPairingFailure?) = InPageMiddle(Modifier.fillParentMaxSize()) {
    when {
        isRead -> EmptyStateView(Icons.Outlined.Inbox, stringResource(R.string.pen_pal_requests_empty), message = null)
        unread != null -> EmptyStateView(
            if (unread == PenPalPairingFailure.NEEDS_SYNC) Icons.Filled.Sync else Icons.Filled.CloudOff,
            stringResource(unread.title), message = null,
        )
        else -> CircularProgressIndicator()
    }
}

/** [student]'s ID where a name stands over it, and [at], drawn and spoken. */
@Composable
private fun detail(student: PenPalStudent, at: Instant, now: Instant): Pair<String, String> {
    val id = student.name?.let { student.studentId }
    val spoken = SpokenDates.listDate(at, now, LocalConfiguration.current.locales[0])
    return listOfNotNull(id, DateText.listDate(at, now)).joinToString(" · ") to listOfNotNull(id, spoken).joinToString(" · ")
}

@Composable
private fun ReceivedRow(
    request: PenPalRequestLists.Received,
    now: Instant,
    enabled: Boolean,
    actions: PenPalRequestActions,
    pictures: PenPalListPicturesViewModel,
) {
    val student = request.student
    val withdrawn = stringResource(R.string.pen_pal_request_withdrawn)
    val (drawn, spoken) = if (request.withdrawn) {
        listOfNotNull(student.name?.let { student.studentId }, withdrawn).joinToString(" · ").let { it to it }
    } else {
        detail(student, request.receivedAt, now)
    }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StudentRow(student.studentId, student.name, drawn, spokenDetail = spoken, moodleUserId = student.moodleUserId, pictures = pictures) {
            if (request.withdrawn) WithdrawnMenu(request, enabled, actions)
        }
        if (!request.withdrawn) Answers(request, enabled, actions)
    }
}

/** Accept, Refuse with Refuse and block under it, and Report; one under another at the largest text sizes. */
@Composable
private fun Answers(request: PenPalRequestLists.Received, enabled: Boolean, actions: PenPalRequestActions) {
    val accept: @Composable (Modifier) -> Unit = { m ->
        Button(onClick = { actions.accept(request) }, enabled = enabled, modifier = m) {
            Text(stringResource(R.string.pen_pal_accept), textAlign = TextAlign.Center)
        }
    }
    val refuse: @Composable (Modifier) -> Unit = { m ->
        OutlinedButton(onClick = { actions.refuse(request, false) }, enabled = enabled, modifier = m) {
            Text(stringResource(R.string.pen_pal_refuse), textAlign = TextAlign.Center)
        }
    }
    val more: @Composable () -> Unit = {
        RequestMenu(enabled) { close ->
            MenuItem(R.string.pen_pal_report, Icons.Outlined.Flag) { close(); actions.report(request.student) }
            MenuItem(R.string.pen_pal_refuse_and_block, Icons.Filled.Block, isDestructive = true) { close(); actions.refuse(request, true) }
        }
    }
    if (stacksRows()) {
        Column(Modifier.fillMaxWidth()) {
            accept(Modifier.fillMaxWidth())
            refuse(Modifier.fillMaxWidth())
            more()
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            accept(Modifier.weight(1f))
            refuse(Modifier.weight(1f))
            more()
        }
    }
}

/** What is left to do with a request its sender took back. */
@Composable
private fun WithdrawnMenu(request: PenPalRequestLists.Received, enabled: Boolean, actions: PenPalRequestActions) = RequestMenu(enabled) { close ->
    MenuItem(R.string.pen_pal_request_clear, Icons.Filled.Close) { close(); actions.refuse(request, false) }
    MenuItem(R.string.pen_pal_report, Icons.Outlined.Flag) { close(); actions.report(request.student) }
    MenuItem(R.string.pen_pal_block, Icons.Filled.Block, isDestructive = true) { close(); actions.refuse(request, true) }
}

@Composable
private fun RequestMenu(enabled: Boolean, items: @Composable (close: () -> Unit) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled) {
            Icon(
                Icons.Filled.MoreVert, contentDescription = stringResource(R.string.action_more_actions),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, shape = PageDefaults.MenuShape) {
            items { expanded = false }
        }
    }
}

@Composable
private fun SentRow(
    request: PenPalRequestLists.Sent,
    now: Instant,
    enabled: Boolean,
    pictures: PenPalListPicturesViewModel,
    onWithdraw: () -> Unit,
) {
    val student = request.student
    val (drawn, spoken) = detail(student, request.sentAt, now)
    StudentRow(
        student.studentId, student.name, drawn, Modifier.padding(16.dp),
        spokenDetail = spoken, moodleUserId = student.moodleUserId, pictures = pictures,
    ) { RowButton(R.string.pen_pal_request_withdraw, enabled, onWithdraw) }
}
