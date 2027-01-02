package org.ntust.app.tigerduck.ui.screen.penpals

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.People
import androidx.compose.material3.Badge
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.ui.component.EmptyStateView
import org.ntust.app.tigerduck.ui.component.FieldShape
import org.ntust.app.tigerduck.ui.component.PageDefaults
import org.ntust.app.tigerduck.ui.component.PageHeaderPosition
import org.ntust.app.tigerduck.ui.component.PageMenu
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.ServerKind
import org.ntust.app.tigerduck.ui.component.SyncStatusDot
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import org.ntust.app.tigerduck.ui.component.TigerDuckTextField
import org.ntust.app.tigerduck.ui.component.TigerPullToRefresh
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalFailureDialog
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.copyPenPalLink

/** Where the pen pals page leads. */
class PenPalsNavigation(
    val openPenPal: (id: String) -> Unit,
    val openRequests: () -> Unit,
    val openBlocked: () -> Unit,
    /** The student's own QR code. */
    val showCode: () -> Unit,
    val scan: () -> Unit,
    val openSignIn: () -> Unit,
)

/**
 * The pen pals page (iOS PenPalsView.swift): each pen pal with the class they are in or have next
 * today. A tap opens their page, holding one moves them, and a swipe to the start ends the pairing,
 * asked first. The header holds the requests that wait, the ways to a new pen pal, and the rest
 * under ⋮.
 */
@Composable
fun PenPalsScreen(
    navigation: PenPalsNavigation,
    viewModel: PenPalsViewModel = hiltViewModel(),
    removal: PenPalEndViewModel = hiltViewModel(),
    pictures: PenPalListPicturesViewModel = hiltViewModel(),
) {
    val signedIn by viewModel.signedIn.collectAsStateWithLifecycle()
    val penPals by viewModel.penPals.collectAsStateWithLifecycle()
    val waiting by viewModel.waiting.collectAsStateWithLifecycle()
    val pausesPenPals by viewModel.pausesPenPals.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val failure by viewModel.failure.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf<ImportedPerson?>(null) }
    var asksForStudentId by rememberSaveable { mutableStateOf(false) }
    var asksToReset by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val list = rememberLazyListState()
    val openRequests by rememberUpdatedState(navigation.openRequests)
    LifecycleStartEffect(viewModel, signedIn) {
        viewModel.appear()
        onStopOrDispose {}
    }
    LaunchedEffect(viewModel) { viewModel.sent.collect { openRequests() } }
    PageScaffold(
        title = stringResource(R.string.feature_pen_pals),
        headerPosition = PageHeaderPosition.InContent,
        syncDot = { SyncStatusDot(servers = listOf(ServerKind.BACKEND), isLoading = refreshing) },
        actions = {
            if (signedIn) {
                if (waiting > 0) RequestsButton(waiting, navigation.openRequests)
                AddPenPalButton(
                    onShowCode = navigation.showCode,
                    onScan = navigation.scan,
                    onAskForStudentId = { asksForStudentId = true },
                    onCopyLink = { val _ = viewModel.copyLink { copyPenPalLink(context, it) } },
                )
            }
        },
        menu = if (signedIn) penPalsMenu(navigation, onReset = { asksToReset = true }) else null,
    ) { padding ->
        TigerPullToRefresh(
            isRefreshing = refreshing,
            onRefresh = { if (signedIn) viewModel.refresh() },
            modifier = Modifier.fillMaxSize().padding(padding),
            refreshingMessage = stringResource(R.string.refreshing_message),
        ) {
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 32.dp)) {
                item { Header() }
                when {
                    !signedIn -> item { SignedOut(navigation.openSignIn) }
                    penPals.isEmpty() -> item {
                        EmptyStateView(
                            icon = Icons.Outlined.People, title = stringResource(R.string.pen_pal_list_empty), message = null,
                            modifier = Modifier.padding(top = 32.dp),
                        )
                    }
                    else -> item(key = CARDS) {
                        PenPalCards(
                            penPals = penPals,
                            isPaused = { it.isPaused(pausesPenPals) },
                            classOf = viewModel::classOf,
                            actions = PenPalCardActions(
                                open = { navigation.openPenPal(it.id) }, remove = { removing = it }, reorder = viewModel::reorder,
                            ),
                            pictures = pictures,
                            list = list,
                            itemKey = CARDS,
                        )
                    }
                }
            }
        }
    }
    PersonRemovalPrompts(removing, onDelete = {}, onDone = { removing = null }, viewModel = removal)
    if (asksForStudentId) {
        StudentIdDialog(onSend = { asksForStudentId = false; val _ = viewModel.askByStudentId(it) }, onDismiss = { asksForStudentId = false })
    }
    if (asksToReset) ResetLinkDialog(onReset = { asksToReset = false; val _ = viewModel.resetLink() }, onDismiss = { asksToReset = false })
    failure?.let { PenPalsFailureDialog(it, viewModel::dismissFailure) }
}

/** The cards' item in the list. */
private const val CARDS = "cards"

@Composable
private fun SignedOut(onSignIn: () -> Unit) {
    EmptyStateView(
        icon = Icons.Filled.Lock,
        title = stringResource(R.string.common_not_signed_in),
        message = stringResource(R.string.common_sign_in_required_feature),
        modifier = Modifier.padding(top = 32.dp),
        actionLabel = stringResource(R.string.onboarding_sign_in_button),
        onAction = onSignIn,
    )
}

/** The requests page, with a dot for the ones that wait, whose number TalkBack reads. */
@Composable
private fun RequestsButton(waiting: Int, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.semantics { stateDescription = waiting.toString() }) {
        Box {
            Icon(Icons.Outlined.Inbox, contentDescription = stringResource(R.string.pen_pal_requests_title))
            Badge(Modifier.align(Alignment.TopEnd).offset(x = 2.dp, y = (-2).dp).size(8.dp).clearAndSetSemantics {})
        }
    }
}

/** The ways to a new pen pal. */
@Composable
private fun AddPenPalButton(onShowCode: () -> Unit, onScan: () -> Unit, onAskForStudentId: () -> Unit, onCopyLink: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Filled.PersonAdd, contentDescription = stringResource(R.string.pen_pal_add_title))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, shape = PageDefaults.MenuShape) {
            MenuItem(R.string.pen_pal_my_code, Icons.Filled.QrCode) { expanded = false; onShowCode() }
            MenuItem(R.string.action_scan, Icons.Filled.QrCodeScanner) { expanded = false; onScan() }
            MenuItem(R.string.pen_pal_add_by_student_id, Icons.Filled.Badge) { expanded = false; onAskForStudentId() }
            MenuItem(R.string.pen_pal_link_copy, Icons.Filled.Link) { expanded = false; onCopyLink() }
        }
    }
}

@Composable
private fun penPalsMenu(navigation: PenPalsNavigation, onReset: () -> Unit) = PageMenu(
    label = stringResource(R.string.action_more_actions),
) { close ->
    MenuItem(R.string.pen_pal_requests_title, Icons.Outlined.Inbox) { close(); navigation.openRequests() }
    MenuItem(R.string.pen_pal_blocked_title, Icons.Filled.Block) { close(); navigation.openBlocked() }
    HorizontalDivider()
    MenuItem(R.string.pen_pal_link_reset, Icons.Filled.Autorenew, isDestructive = true) { close(); onReset() }
}

/** A menu's item, in the error color when it [isDestructive]. */
@Composable
internal fun MenuItem(label: Int, icon: ImageVector, isDestructive: Boolean = false, onClick: () -> Unit) {
    val color = if (isDestructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    DropdownMenuItem(
        text = { Text(stringResource(label), color = color) },
        leadingIcon = { Icon(icon, contentDescription = null, tint = if (isDestructive) color else MaterialTheme.colorScheme.onSurfaceVariant) },
        onClick = onClick,
    )
}

/** Asks for the student ID of someone to ask. */
@Composable
private fun StudentIdDialog(onSend: (String) -> Unit, onDismiss: () -> Unit) {
    var typed by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    TigerDuckDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.pen_pal_add_by_student_id_title),
        confirmText = stringResource(R.string.action_send),
        confirmEnabled = typed.isNotBlank(),
        onConfirm = { onSend(typed) },
        dismissText = stringResource(R.string.action_cancel),
    ) {
        TigerDuckTextField(
            value = typed,
            onValueChange = { typed = it },
            label = { Text(stringResource(R.string.sign_in_student_id)) },
            singleLine = true,
            shape = FieldShape,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Send,
            ),
            keyboardActions = KeyboardActions(onSend = { if (typed.isNotBlank()) onSend(typed) }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        LaunchedEffect(focus) { focus.requestFocus() }
    }
}

@Composable
private fun ResetLinkDialog(onReset: () -> Unit, onDismiss: () -> Unit) {
    TigerDuckDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.pen_pal_link_reset_confirm_title),
        message = stringResource(R.string.pen_pal_link_reset_confirm_message),
        confirmText = stringResource(R.string.pen_pal_link_reset_confirm),
        confirmColors = errorButtonColors(),
        onConfirm = onReset,
        dismissText = stringResource(R.string.action_cancel),
    )
}

@Composable
private fun PenPalsFailureDialog(failure: PenPalsViewModel.Failure, onDismiss: () -> Unit) {
    val title = when (failure) {
        is PenPalsViewModel.Failure.Pairing -> return PenPalFailureDialog(failure.failure, onDismiss)
        PenPalsViewModel.Failure.NotAStudentId -> R.string.pen_pal_student_id_invalid
        PenPalsViewModel.Failure.OwnStudentId -> R.string.pen_pal_student_id_own
    }
    TigerDuckDialog(onDismissRequest = onDismiss, title = stringResource(title), confirmText = stringResource(R.string.action_got_it))
}
