// The one status mark in a page header.
//
// Replaces SyncIndicator + ServerStatusIcons, which between them put a
// spinner and three coloured glyphs in every header — four marks competing
// with the page title, three of which meant nothing to a reader who did not
// already know which icon was Moodle and which was the backend.
//
// It shows only what asks for attention (#882): the spinner while a fetch
// runs or a failed request is being retried, and red once every attempt has
// failed. All well, or nothing known yet, leaves the slot empty — its 28dp
// stay, so nothing beside it moves — and says nothing to TalkBack. Red is the
// worst known state of the sources the page depends on, and grey never wins:
// a server nobody has called must not paint the header as though Moodle were
// down. Tapping the red dot lists every source with its own state, which is
// where the detail the three icons used to carry now lives (SyncStatusDetails).
//
// Signed out there is no dot at all — nothing is syncing, so there is no
// state to report.
//
// On a screen that pulls to refresh, the dot also carries that gesture's
// progress: a ring closes around it as the finger travels, completing
// exactly where a release would trigger the refresh, and handing over to
// the spinning ring once one is running. A hidden dot fades in with the pull,
// and out again with it. What the slot draws, and how a mark leaving it fades
// out, is SyncStatusMark's.
//
// Ported from iOS SharedUI/SyncStatusDot.swift (a46c27b, ab2261f, 8b7b3195).

package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import kotlinx.coroutines.delay
import org.ntust.app.tigerduck.R

/** A quiet second with the popover closed dims the red dot. */
private const val IDLE_DELAY_MS = 1_000L

/**
 * Low enough to read as "background", high enough that red vs green still
 * tells apart at a glance.
 */
private const val IDLE_ALPHA = 0.5f

/** The dot's 28dp slot, which stays in the header whether or not anything shows in it. */
internal const val SYNC_STATUS_DOT_TAG = "sync_status_dot"

/**
 * @param isLoading drives the ring. Pass the page's own refresh state; the
 *   dot does not infer it, because "the page is fetching" and "a server last
 *   answered badly" are different questions and only the page knows the first.
 * @param syncedAtMs when the data the page shows was last fetched (epoch ms,
 *   0 for never), for a "Last updated" row under the sources. Null leaves the
 *   row out, for a page whose data has no such age.
 */
@Composable
fun SyncStatusDot(
    servers: List<ServerKind>,
    isLoading: Boolean,
    modifier: Modifier = Modifier,
    syncedAtMs: Long? = null,
) {
    val signedIn by ServerStatusTracker.signedIn.collectAsState()
    // Nothing is syncing without an account, so the header carries no mark
    // at all rather than a grey one that has to explain itself. Four of the
    // five screens that draw this already replace their whole content with
    // "Not signed in"; a dot beside that says nothing the page hasn't. The
    // fifth is bulletins, which are public and refresh signed out — it
    // loses the pull ring the dot draws, but keeps the refreshing message.
    //
    // Only this overload is account-gated. The page-local one below tracks
    // something the page signed into itself, which has its own answer to
    // "signed in" and nothing to do with the NTUST account.
    if (!signedIn) return

    val statuses by ServerStatusTracker.statuses.collectAsState()
    val cloudSyncEnabled by ServerStatusTracker.cloudSyncEnabled.collectAsState()
    val sources = servers.map { server ->
        /*
         * Sync switched off changes the *word* beside TigerSync, never its
         * colour, and never suppresses its state. The academic calendar —
         * semester dates and holidays — and the bulletin feed are public GETs
         * that carry no account and are fetched regardless of the setting, so
         * the backend is doing work for this device either way and always has
         * a real answer: reachable, or not. Pinning the row grey said the
         * opposite, that there was nothing to know, and hid a backend that
         * was genuinely down from anyone who had turned sync off.
         *
         * So: green "Minimal" when the public part is answering, green "OK"
         * when a full sync is, red "Failed" when neither is. Grey is left to
         * mean only what it means everywhere else on this dot — nothing has
         * reported yet.
         */
        val minimal = server == ServerKind.BACKEND && !cloudSyncEnabled
        val status = statuses[server] ?: ServerStatus.UNKNOWN
        DotSource(
            status = status,
            icon = server.icon,
            name = stringResource(server.labelRes),
            text = if (minimal && status == ServerStatus.OK) {
                stringResource(R.string.sync_status_minimal)
            } else {
                statusText(status)
            },
        )
    }
    val notes by ServerStatusTracker.notes.collectAsState()
    // Why a source failed, where the state alone would mislead (Moodle's maintenance mode).
    val note = servers.firstNotNullOfOrNull { notes[it] }?.let { stringResource(it) }
    // A source being retried counts as loading, whichever page's request it is (#882).
    val retrying by ServerStatusTracker.retrying.collectAsState()
    SyncStatusDotBody(sources, isLoading || servers.any { it in retrying }, modifier, syncedAtMs, note)
}

/**
 * One page-local source the page tracks itself — the library session, say,
 * which is a separate login with a separate server and has no bearing on
 * whether the NTUST account is signed in.
 *
 * Mirrors iOS `SyncStatusDot.init(status:label:icon:text:isLoading:)`. Drawing
 * it through the same component is the point: the library page used to
 * hand-roll a coloured circle and spell the state out beside it, which meant a
 * mark that looked like the others but could not be tapped for detail, faded
 * on no schedule, drew no pull ring and answered to nobody when the status
 * vocabulary changed.
 *
 * Deliberately not account-gated: this dot reports something the page owns.
 *
 * @param syncedAtMs as on the overload above: when the page's data was
 *   fetched, or null to leave the "Last updated" row out.
 */
@Composable
fun SyncStatusDot(
    status: ServerStatus,
    label: String,
    icon: ImageVector,
    text: String,
    isLoading: Boolean,
    modifier: Modifier = Modifier,
    syncedAtMs: Long? = null,
) {
    SyncStatusDotBody(
        sources = listOf(DotSource(status = status, icon = icon, name = label, text = text)),
        isLoading = isLoading,
        modifier = modifier,
        syncedAtMs = syncedAtMs,
    )
}

/**
 * [server] as the page's own fetch from it went, rather than as the server last answered any page:
 * a Moodle course page's dot spins for that page's refresh and turns red for its failure alone, and
 * another page's error stays off it. Ported from iOS `SyncStatusDot.init(moodle:pull:)` (d50feeee).
 *
 * Not account-gated, as the overload above: the page reports what it fetched itself.
 */
@Composable
fun SyncStatusDot(
    server: ServerKind,
    status: ServerStatus,
    isLoading: Boolean,
    modifier: Modifier = Modifier,
) {
    SyncStatusDot(
        status = status,
        label = stringResource(server.labelRes),
        icon = server.icon,
        text = statusText(status),
        isLoading = isLoading,
        modifier = modifier,
    )
}

@Composable
private fun SyncStatusDotBody(
    sources: List<DotSource>,
    isLoading: Boolean,
    modifier: Modifier = Modifier,
    syncedAtMs: Long? = null,
    note: String? = null,
) {
    val summary = summarize(sources.map { it.status })
    // Red is the one state shown at rest; OK and grey leave the slot empty.
    val failed = summary == ServerStatus.FAILED
    val showsRed = failed && !isLoading

    var showDetails by remember { mutableStateOf(false) }
    var dimmed by remember { mutableStateOf(false) }

    val pullProgress = LocalPullProgress.current
    // Only the crossing matters up here — the arc reads the float in its own
    // draw scope, so a pull repaints without recomposing anything.
    val pulling by remember(pullProgress) {
        derivedStateOf { pullProgress.value >= PULL_RING_MIN }
    }

    // Any change or interaction brings the dot back to full strength. A
    // running fetch never fades — the ring is the progress indicator, and a
    // half-faded spinner reads as a rendering bug. Nor does a pull in
    // progress, which the ring is drawn around.
    LaunchedEffect(summary, isLoading, showDetails, pulling) {
        dimmed = false
        if (showDetails || isLoading || pulling) return@LaunchedEffect
        delay(IDLE_DELAY_MS)
        dimmed = true
    }

    val heldUntilMs = heldUntil()
    val heldLabel = stringResource(R.string.refresh_too_often_message)
    val syncingLabel = stringResource(R.string.sync_status_syncing)
    val failedLabel = statusText(ServerStatus.FAILED)
    val color = statusColor(summary)

    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .testTag(SYNC_STATUS_DOT_TAG)
                .clip(CircleShape)
                // The details open from the red dot alone; the empty slot takes no taps.
                .then(if (showsRed) Modifier.clickable { showDetails = true } else Modifier)
                .alpha(if (dimmed && showsRed && heldUntilMs == null) IDLE_ALPHA else 1f)
                // Always attach the semantics node so TalkBack sees an
                // existing live-region whose contentDescription changes —
                // node creation alone does not reliably announce. A hidden
                // dot has none, so it says nothing.
                .semantics(mergeDescendants = true) {
                    liveRegion = LiveRegionMode.Polite
                    if (isLoading) contentDescription = syncingLabel
                    else if (heldUntilMs != null) contentDescription = heldLabel
                    else if (failed) contentDescription = failedLabel
                },
            contentAlignment = Alignment.Center,
        ) {
            SyncStatusMark(isLoading = isLoading, failed = failed, color = color, pullProgress = pullProgress, heldUntilMs = heldUntilMs)
        }

        SyncStatusDetails(
            expanded = showDetails,
            onDismiss = { showDetails = false },
            sources = sources,
            isLoading = isLoading,
            syncedAtMs = syncedAtMs,
            note = note,
        )
    }
}

/** The end of the wait after a refresh one too many, null once it is over ([RefreshLimit]). */
@Composable
private fun heldUntil(): Long? {
    val limit = LocalRefreshLimit.current ?: return null
    val until by limit.heldUntilMs.collectAsState()
    LaunchedEffect(until) {
        val end = until ?: return@LaunchedEffect
        delay((limit.heldFraction(end) * RefreshLimit.WINDOW_MS).toLong())
        limit.holdEnded(end)
    }
    return until
}

/**
 * Worst-of reduction, ignoring UNKNOWN unless nothing else is known.
 *
 * Internal and pure so the rule is testable: "grey never wins" is the part
 * that stops a switched-off backend or a not-yet-contacted server from
 * painting the header as if something had failed.
 */
internal fun summarize(statuses: List<ServerStatus>): ServerStatus = when {
    ServerStatus.FAILED in statuses -> ServerStatus.FAILED
    ServerStatus.OK in statuses -> ServerStatus.OK
    else -> ServerStatus.UNKNOWN
}

/**
 * The one status vocabulary this dot speaks, shared so a page-local source reads the same as a
 * TigerSync row rather than inventing its own words for the same three states. Internal rather
 * than private for exactly that reason: School Mail used to put the student ID here, which is an
 * identity, not a state, and said nothing about whether the mail server was answering.
 *
 * A page whose source has a genuinely different vocabulary (the library's signed-in / not
 * signed-in) still passes its own `text`; this is the default, not a requirement.
 */
@Composable
internal fun statusText(status: ServerStatus): String = stringResource(
    when (status) {
        ServerStatus.OK -> R.string.sync_status_ok
        ServerStatus.FAILED -> R.string.sync_status_failed
        ServerStatus.UNKNOWN -> R.string.bulletin_push_status_unknown
    }
)

internal fun statusColor(status: ServerStatus): Color = when (status) {
    ServerStatus.UNKNOWN -> Color.Gray
    ServerStatus.OK -> Color(0xFF34C759)
    ServerStatus.FAILED -> Color(0xFFFF3B30)
}

private val ServerKind.icon: ImageVector
    get() = when (this) {
        ServerKind.MOODLE -> Icons.Filled.School
        ServerKind.COURSE_SELECTION -> Icons.Outlined.Checklist
        // The score page's own tab icon.
        ServerKind.SCORE_SYSTEM -> Icons.Filled.BarChart
        ServerKind.BACKEND -> Icons.Filled.Cloud
        ServerKind.LIBRARY -> Icons.AutoMirrored.Filled.MenuBook
    }

private val ServerKind.labelRes: Int
    get() = when (this) {
        ServerKind.MOODLE -> R.string.calendar_source_moodle
        ServerKind.COURSE_SELECTION -> R.string.feature_course_selection
        ServerKind.SCORE_SYSTEM -> R.string.sync_status_score_system
        ServerKind.BACKEND -> R.string.cloud_sync_title
        ServerKind.LIBRARY -> R.string.feature_library
    }
