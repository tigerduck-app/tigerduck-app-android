package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.appicon.AppIcon
import org.ntust.app.tigerduck.penpal.PenPalLinkModel
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.ntust.app.tigerduck.ui.component.BrightScreenForCode
import org.ntust.app.tigerduck.ui.component.CenteredTitleRow
import org.ntust.app.tigerduck.ui.component.DetentSheet
import org.ntust.app.tigerduck.ui.component.DetentSheetState
import org.ntust.app.tigerduck.ui.component.DetentSheetValue
import org.ntust.app.tigerduck.ui.component.PageDefaults
import org.ntust.app.tigerduck.ui.component.RoundedQrCode
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import org.ntust.app.tigerduck.ui.component.rememberDetentSheetState
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

/** The code's card: iOS's 236 points of code, with the light margin around it. */
private val CARD_SIDE = 296.dp

/** The sheet's icon buttons, a whole touch target each. */
private val HEADER_BUTTON_SIZE = 48.dp

/** How long after a read that may pass by itself failed the next one goes, as on the iPhone. */
internal const val RETRY_MILLIS = 5_000L

/** How long the save button shows that the picture was saved. */
private const val SAVED_MILLIS = 2_000L

/** Why the sheet closes: Close or an answer, the scanner, or TigerSync's page, which opens after it. */
private enum class Leaving { DONE, SCAN, SETTINGS }

/**
 * The student's own pairing link, as iOS's page shows it (PenPalCodeView.swift): the QR code at
 * level H with the launcher's [icon] in its center over its owner's name and student ID. The
 * scanner is at the header's start, which [onScan] opens once the sheet has closed, and Close at
 * its end; under the code are the link to copy or share, and the picture to save ([onSave], which
 * answers whether it was saved). A read that failed for a reason that may pass is told in the
 * code's place and made again; any other closes the sheet once dismissed, and TigerSync off offers
 * its page ([onOpenSyncSettings]), whose way back opens the sheet again.
 */
@Composable
internal fun PenPalCodeSheet(
    model: PenPalLinkModel,
    icon: AppIcon,
    onDismiss: () -> Unit,
    onScan: () -> Unit,
    onOpenSyncSettings: () -> Unit,
    onSave: suspend (link: String, owner: PenPalStudent?) -> Boolean,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val sheetState = rememberDetentSheetState()
    val scope = rememberCoroutineScope()
    // Why the sheet is closing, kept across the activity being made again: what opens once it is
    // gone, the scanner or TigerSync's page, as iOS opens either after it.
    var leaving by rememberSaveable { mutableStateOf<Leaving?>(null) }
    val left = { why: Leaving? ->
        onDismiss()
        when (why) {
            Leaving.SCAN -> onScan()
            Leaving.SETTINGS -> onOpenSyncSettings()
            Leaving.DONE, null -> Unit
        }
    }
    // Made again while it was closing, as a change of font size during the hide: the close finishes at once.
    if (remember { leaving != null }) {
        LaunchedEffect(Unit) { left(leaving) }
        return
    }
    KeepsGestureClose(sheetState, { leaving }) { leaving = it }
    fun leave(why: Leaving) {
        // Once: a second request would cancel the first's close, whose clean-up would then clear both.
        if (leaving != null) return
        leaving = why
        scope.launch {
            try {
                sheetState.hide()
            } finally {
                // Caught on its way down and pulled back up: a later Close only closes it. One cut off
                // with the activity keeps why, which the next one finds.
                if (isActive && !sheetState.isClosed) leaving = null
            }
        }
    }
    ReadsWhileStarted(model)
    BrightScreenForCode(state.link != null)
    DetentSheet(
        // Not for a sheet gone meanwhile, as a link closes it: it never comes to rest closed.
        onDismissed = { left(leaving) },
        state = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            CodeHeader(onScan = { leave(Leaving.SCAN) }, onClose = { leave(Leaving.DONE) })
            Spacer(Modifier.height(16.dp))
            CodeBody(state, icon)
            Spacer(Modifier.height(20.dp))
            CodeActions(state, onSave)
        }
        PenPalPrompts(state.failure?.takeUnless { it.mayPassByItself }?.let(PenPalPrompt::Failed), busy = false) { answer ->
            leave(if (answer == PenPalAnswer.OpenSyncSettings) Leaving.SETTINGS else Leaving.DONE)
        }
    }
}

/**
 * Reads [model]'s link each time the activity comes to the foreground, by the activity's lifecycle,
 * read here, outside the sheet's own window; again every [RETRY_MILLIS] while there is none to
 * show for a reason that may pass.
 */
@Composable
private fun ReadsWhileStarted(model: PenPalLinkModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(model, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.load()
            while (model.state.value.let { it.link == null && it.failure?.mayPassByItself == true }) {
                delay(RETRY_MILLIS)
                model.load()
            }
        }
    }
}

/**
 * Keeps a close the student starts, by Back, a tap outside or a swipe let go, as Close's is kept,
 * so a rotation during its hide still closes the sheet; one pulled back up before it closed is let
 * go again.
 */
@Composable
private fun KeepsGestureClose(sheetState: DetentSheetState, leaving: () -> Leaving?, setLeaving: (Leaving?) -> Unit) {
    var byGesture by remember { mutableStateOf(false) }
    LaunchedEffect(sheetState) {
        // Once let go: a finger still holding the sheet past halfway has closed nothing yet.
        snapshotFlow {
            sheetState.hasShown && sheetState.targetValue == DetentSheetValue.Hidden && sheetState.draggable.isAnimationRunning
        }.collect { hiding ->
            if (hiding && leaving() == null) {
                setLeaving(Leaving.DONE)
                byGesture = true
            } else if (!hiding && byGesture) {
                setLeaving(null)
                byGesture = false
            }
        }
    }
}

/** The scanner at the start, the title, and Close at the end. */
@Composable
private fun CodeHeader(onScan: () -> Unit, onClose: () -> Unit) {
    CenteredTitleRow(
        title = stringResource(R.string.pen_pal_my_code),
        start = {
            IconButton(onClick = onScan, modifier = Modifier.size(HEADER_BUTTON_SIZE)) {
                Icon(Icons.Filled.QrCodeScanner, contentDescription = stringResource(R.string.a11y_pen_pal_scan_code))
            }
        },
    ) {
        IconButton(onClick = onClose, modifier = Modifier.size(HEADER_BUTTON_SIZE)) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_close))
        }
    }
}

/** The code, or why there is none yet, and its owner. */
@Composable
private fun CodeBody(state: PenPalLinkModel.State, icon: AppIcon) {
    val code = remember(state.link) { state.link?.let(PenPalQrCode::of) }
    val failure = state.failure?.takeIf { it.mayPassByItself }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = CARD_SIDE)
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedQrCode.CardShape)
                // White in dark mode too: a scanner wants dark modules on light.
                .background(Color.White),
            contentAlignment = Alignment.Center,
        ) {
            when {
                code != null -> PenPalQrImage(code, icon, stringResource(R.string.a11y_pen_pal_code_qr), Modifier.fillMaxSize())
                failure != null -> Text(
                    text = stringResource(failure.title),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.DarkGray,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(16.dp),
                )
                else -> CircularProgressIndicator()
            }
        }
        state.owner?.let { CodeOwner(it) }
    }
}

@Composable
private fun CodeOwner(owner: PenPalStudent) {
    Column(Modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
        owner.name?.let {
            Text(it, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        }
        Text(
            owner.studentId,
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
        )
    }
}

/** The link's menu at the start, and the picture to save at the end. */
@Composable
private fun CodeActions(state: PenPalLinkModel.State, onSave: suspend (String, PenPalStudent?) -> Boolean) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var sharing by remember { mutableStateOf(false) }
    var saved by remember { mutableIntStateOf(0) }
    var showsSaved by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    val link = state.link
    LaunchedEffect(saved) {
        if (saved == 0) return@LaunchedEffect
        showsSaved = true
        delay(SAVED_MILLIS)
        showsSaved = false
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Box {
            IconButton(onClick = { sharing = true }, enabled = link != null, modifier = Modifier.size(HEADER_BUTTON_SIZE)) {
                Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.pen_pal_link_share))
            }
            DropdownMenu(expanded = sharing, onDismissRequest = { sharing = false }, shape = PageDefaults.MenuShape) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.pen_pal_link_copy)) },
                    leadingIcon = { Icon(Icons.Filled.Link, contentDescription = null) },
                    onClick = { sharing = false; link?.let { copyPenPalLink(context, it) } },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.pen_pal_link_share)) },
                    leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                    onClick = { sharing = false; link?.let { sharePenPalLink(context, it) } },
                )
            }
        }
        val savedText = stringResource(R.string.pen_pal_code_saved)
        IconButton(
            onClick = {
                if (link == null) return@IconButton
                scope.launch {
                    if (onSave(link, state.owner)) {
                        saved++
                        // The checkmark is invisible to TalkBack.
                        @Suppress("DEPRECATION")
                        view.announceForAccessibility(savedText)
                    } else {
                        saveFailed = true
                    }
                }
            },
            enabled = link != null,
            modifier = Modifier.size(HEADER_BUTTON_SIZE),
        ) {
            Icon(
                if (showsSaved) Icons.Filled.Check else Icons.Filled.Download,
                contentDescription = if (showsSaved) savedText else stringResource(R.string.a11y_pen_pal_code_save),
            )
        }
    }
    if (saveFailed) {
        TigerDuckDialog(
            onDismissRequest = { saveFailed = false },
            title = stringResource(R.string.pen_pal_code_save_failed),
            confirmText = stringResource(R.string.action_got_it),
        )
    }
}
