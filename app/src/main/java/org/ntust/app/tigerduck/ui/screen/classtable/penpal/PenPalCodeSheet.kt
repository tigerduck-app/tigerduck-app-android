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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.appicon.AppIcon
import org.ntust.app.tigerduck.penpal.PenPalCodeModel
import org.ntust.app.tigerduck.penpal.PenPalPairingFailure
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.ui.component.CopyLinkButton
import org.ntust.app.tigerduck.ui.component.DetentSheet
import org.ntust.app.tigerduck.ui.component.DetentSheetState
import org.ntust.app.tigerduck.ui.component.DetentSheetValue
import org.ntust.app.tigerduck.ui.component.rememberDetentSheetState
import org.ntust.app.tigerduck.ui.theme.ContentAlpha
import java.time.Duration
import java.time.Instant
import java.util.Locale

/** The code's side, as the share sheet's and iOS's (PenPalCodeSheet.swift:9). */
private val CODE_SIDE = 260.dp

/** The header's icon buttons, a whole touch target each. */
private val HEADER_BUTTON_SIZE = 48.dp

/**
 * How often a pairing is read while the app is in the foreground: the code's state on its sheet
 * and a requester's wait, as iOS polls both (PenPalCodeSheet.swift:53-58, PenPalPrompts.swift:156-161).
 */
internal const val POLL_MILLIS = 2_000L

/** Why the sheet closes: Done or an answer, the scanner, or TigerSync's page, which opens after it. */
private enum class Leaving { DONE, SCAN, SETTINGS }

/**
 * The pairing code of [model], as iOS's sheet shows it (PenPalCodeSheet.swift): the QR code at
 * level H with the launcher's [icon] in its center, its owner's name and student ID, and the time
 * left until the backend ends it. Its header holds the scanner at the start, which [onScan] opens
 * once the sheet has closed, and Copy link beside Done at the end. The code's state is read every
 * 2 s while the app is in the foreground; going to the background stops the reads and keeps the
 * code, which only the sheet's dismissal ([onDismiss]) takes back.
 *
 * The prompts stand over it. [onAnswer] says whether an answer closes the sheet; Go to settings
 * opens TigerSync's page ([onOpenSyncSettings]) once it has.
 */
@Composable
internal fun PenPalCodeSheet(
    model: PenPalCodeModel,
    icon: AppIcon,
    onAnswer: (PenPalAnswer) -> Boolean,
    onDismiss: () -> Unit,
    onScan: () -> Unit,
    onOpenSyncSettings: () -> Unit,
    clock: () -> Instant = AppClock::instant,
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
    // Made again while it was closing, as a rotation during the hide: the close finishes at once.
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
                // Caught on its way down and pulled back up: a later Done only closes it.
                if (!sheetState.isClosed) leaving = null
            }
        }
    }
    PollsWhileStarted(model)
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
            CodeHeader(link = state.code?.link, onScan = { leave(Leaving.SCAN) }, onDone = { leave(Leaving.DONE) })
            Spacer(Modifier.height(16.dp))
            CodeBody(state, icon, clock)
        }
        val answer by rememberUpdatedState(onAnswer)
        PenPalPrompts(state.prompt, busy = state.isAnswering) { picked ->
            if (answer(picked)) leave(if (picked == PenPalAnswer.OpenSyncSettings) Leaving.SETTINGS else Leaving.DONE)
        }
    }
}

/**
 * Reads [model]'s code every [PenPalCodeModel.pollDelayMillis] while the activity is in the
 * foreground, by the activity's lifecycle, read here, outside the sheet's own window.
 */
@Composable
private fun PollsWhileStarted(model: PenPalCodeModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(model, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                model.poll()
                delay(model.pollDelayMillis)
            }
        }
    }
}

/**
 * Keeps a close the student starts, by Back, a tap outside or a swipe let go, as Done's is kept,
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

/** The scanner at the start, the title, then Copy link beside Done at the end, as the share sheet's. */
@Composable
private fun CodeHeader(link: String?, onScan: () -> Unit, onDone: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onScan, modifier = Modifier.size(HEADER_BUTTON_SIZE)) {
            Icon(Icons.Filled.QrCodeScanner, contentDescription = stringResource(R.string.action_scan))
        }
        Text(
            text = stringResource(R.string.class_table_share),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        // The code is a secret for its 10 minutes.
        CopyLinkButton(link = link, secret = true)
        TextButton(onClick = onDone) { Text(stringResource(R.string.action_done)) }
    }
}

/** The code, or no answer while there is none, its owner, and the time it has left. */
@Composable
private fun CodeBody(state: PenPalCodeModel.State, icon: AppIcon, clock: () -> Instant) {
    val link = state.code?.link
    val code = remember(link) { link?.let(PenPalQrCode::bitmap) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = CODE_SIDE)
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(8.dp))
                // White in dark mode too: a scanner wants dark modules on light.
                .background(Color.White),
            contentAlignment = Alignment.Center,
        ) {
            when {
                code != null -> PenPalQrImage(code, icon, stringResource(R.string.a11y_pen_pal_code_qr), Modifier.fillMaxSize())
                state.failure == PenPalPairingFailure.UNREACHABLE -> Text(
                    text = stringResource(R.string.error_network_unavailable),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.DarkGray,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(16.dp),
                )
                else -> CircularProgressIndicator()
            }
        }
        state.owner?.let { owner ->
            Text(
                text = owner.label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
        }
        state.code?.let { CodeTimeLeft(it.expiresAt, clock) }
    }
}

/** The time left until [expiresAt], `m:ss`, read again each second (iOS PenPalCodeTime). */
@Composable
private fun CodeTimeLeft(expiresAt: Instant, clock: () -> Instant) {
    var now by remember { mutableStateOf(clock()) }
    LaunchedEffect(expiresAt) {
        while (true) {
            now = clock()
            delay(1_000)
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.semantics(mergeDescendants = true) {},
    ) {
        Icon(
            Icons.Outlined.Schedule,
            contentDescription = stringResource(R.string.a11y_pen_pal_code_time),
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = timeLeft(expiresAt, now),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
        )
    }
}

/** `m:ss` until [expiresAt], whole seconds rounded up, never below 0:00. */
internal fun timeLeft(expiresAt: Instant, now: Instant): String {
    val millis = Duration.between(now, expiresAt).toMillis().coerceAtLeast(0)
    val seconds = (millis + 999) / 1_000
    return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}
