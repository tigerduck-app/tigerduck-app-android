package org.ntust.app.tigerduck.ui.screen.emptyclassroom

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.activity.compose.LocalActivity
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.emptyclassroom.ClassroomUsageService
import org.ntust.app.tigerduck.emptyclassroom.EmptyClassroomSchedule
import org.ntust.app.tigerduck.emptyclassroom.RoomPlace
import org.ntust.app.tigerduck.emptyclassroom.RoomSuggestion
import org.ntust.app.tigerduck.emptyclassroom.RoomUsage
import org.ntust.app.tigerduck.ui.component.EmptyStateView
import org.ntust.app.tigerduck.ui.component.PageHeaderPosition
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.SyncStatusDot
import org.ntust.app.tigerduck.ui.component.TigerPullToRefresh
import org.ntust.app.tigerduck.ui.component.countedRefresh
import org.ntust.app.tigerduck.ui.component.pageWebMenu
import org.ntust.app.tigerduck.ui.component.statusText

/**
 * More's empty-classroom finder: free rooms on the main campus for a day and period, with a room
 * to wait in between the user's classes.
 */
@Composable
fun EmptyClassroomScreen(
    onOpenSignInSettings: () -> Unit,
    /** Opens a page on the school's site: the ⋮'s Open in Browser, for the room site's. */
    onOpenWebPage: (String) -> Unit = {},
    viewModel: EmptyClassroomViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val signedIn by viewModel.signedIn.collectAsStateWithLifecycle()

    val activity = LocalActivity.current
    // Back in the foreground the screen reads again, which sends nothing while the day is fresh
    // and joins a read still running. Only a real trip to the background counts: a dark-mode or
    // text-size change rebuilds the activity, which is no visit of its own.
    LifecycleStartEffect(viewModel) {
        viewModel.appear()
        onStopOrDispose { if (activity?.isChangingConfigurations != true) viewModel.disappear() }
    }

    PageScaffold(
        title = stringResource(R.string.feature_empty_classroom),
        headerPosition = PageHeaderPosition.InContent,
        syncDot = { if (signedIn) RoomSiteSyncDot(state) },
        // Signed out too, as on the iPhone: the room site has its own sign-in.
        menu = if (state.opensWebPage) pageWebMenu { onOpenWebPage(ClassroomUsageService.QUERY_URL) } else null,
    ) { padding ->
        TigerPullToRefresh(
            isRefreshing = state.isRefreshing,
            onRefresh = { if (signedIn) viewModel.refresh() },
            modifier = Modifier.fillMaxSize().padding(padding),
            refreshingMessage = stringResource(R.string.refreshing_message),
        ) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
                item { Header() }
                if (!signedIn) {
                    item {
                        EmptyStateView(
                            icon = Icons.Filled.Lock,
                            title = stringResource(R.string.common_not_signed_in),
                            message = stringResource(R.string.common_sign_in_required_feature),
                            modifier = Modifier.padding(top = 32.dp),
                        )
                    }
                    item {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            FilledTonalButton(onClick = onOpenSignInSettings) {
                                Text(stringResource(R.string.onboarding_sign_in_button))
                            }
                        }
                    }
                } else {
                    finderContent(state, viewModel, onRoom = viewModel::open)
                }
            }
        }
    }

    // Looked up in the rooms on screen, so a read that lands while the sheet is open reaches it;
    // another day, an account change, or rooms without it close the sheet.
    val room = state.openRoom
    if (room != null) {
        val siteNames = state.usage?.buildingNames.orEmpty()
        val place = RoomPlace.of(room.room)
        val placeText = place?.let { "${buildingName(it.building, siteNames)} ${it.floorLabel}" } ?: room.room
        RoomDaySheet(
            room = room,
            place = placeText,
            day = state.selectedDay,
            period = state.selectedPeriod,
            ended = state.endedPeriods,
            nowPeriod = state.currentPeriod,
            onDismiss = viewModel::closeRoom,
        )
    }
}

/**
 * The room booking site is a source of its own, which none of the shared dot's servers stand for,
 * so the page reports how it last answered.
 */
@Composable
private fun RoomSiteSyncDot(state: FinderState) {
    SyncStatusDot(
        status = state.siteStatus,
        label = stringResource(R.string.feature_empty_classroom),
        icon = Icons.Filled.Business,
        text = statusText(state.siteStatus),
        isLoading = state.isReading,
        syncedAtMs = state.syncedAtMs,
    )
}

private fun androidx.compose.foundation.lazy.LazyListScope.finderContent(
    state: FinderState,
    viewModel: EmptyClassroomViewModel,
    onRoom: (RoomUsage) -> Unit,
) {
    item {
        ClassroomTimeBar(
            days = state.days,
            today = state.today,
            selectedDay = state.selectedDay,
            period = state.selectedPeriod,
            onSelect = viewModel::select,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
    item {
        PeriodChipRow(
            selected = state.selectedPeriod,
            current = state.currentPeriod,
            ended = state.endedPeriods,
            onSelect = viewModel::select,
        )
    }
    item {
        Box(Modifier.fillMaxWidth().height(4.dp).padding(horizontal = 16.dp)) {
            androidx.compose.animation.AnimatedVisibility(
                visible = state.isReading && !state.isRefreshing && state.content != FinderContent.Loading,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
    when (val content = state.content) {
        FinderContent.Loading -> item {
            ClassroomSkeleton(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp))
        }
        is FinderContent.Failed -> item {
            LoadFailedCard(content.offline, viewModel, Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp))
        }
        FinderContent.NoData -> item {
            ClassroomStateCard(
                icon = Icons.Filled.EventBusy,
                title = stringResource(R.string.empty_classroom_no_data),
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp),
            ) {
                state.nextWeekday?.let { NextWeekdayButton(it, viewModel::select) }
            }
        }
        is FinderContent.Rooms -> rooms(state, content, viewModel, onRoom)
    }
}

@Composable
private fun LoadFailedCard(offline: Boolean, viewModel: EmptyClassroomViewModel, modifier: Modifier) {
    ClassroomStateCard(
        icon = if (offline) Icons.Filled.CloudOff else Icons.Filled.WarningAmber,
        title = stringResource(R.string.empty_classroom_load_failed),
        modifier = modifier,
    ) {
        FilledTonalButton(onClick = countedRefresh(viewModel::retry)) { Text(stringResource(R.string.action_retry)) }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.rooms(
    state: FinderState,
    content: FinderContent.Rooms,
    viewModel: EmptyClassroomViewModel,
    onRoom: (RoomUsage) -> Unit,
) {
    val period = state.selectedPeriod
    val suggestion = RoomSuggestion.make(content.usage.rooms, period, state.classes)
    val directory = state.directory ?: return
    val isComplete = content.usage.isComplete
    // Of the pages read so far it may not be the best yet, so it only holds its place until all are.
    if (suggestion != null && (isComplete || state.isReading)) {
        item(key = "suggestion") {
            SuggestionSection(
                suggestion = suggestion,
                ended = state.endedPeriods,
                onRoom = { if (isComplete) onRoom(it) },
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp).then(if (isComplete) Modifier else Modifier.blankedOut()),
            )
        }
    }
    val shown = state.shownBuilding(directory) ?: return
    item(key = "buildings") {
        Box(Modifier.padding(top = 28.dp)) {
            BuildingSection(
                directory = directory,
                shown = shown,
                siteNames = content.usage.buildingNames,
                period = period,
                ended = state.endedPeriods,
                onPick = viewModel::pick,
                onReorder = viewModel::reorder,
                onNextPeriod = if (period + 1 < EmptyClassroomSchedule.periodIds.size) {
                    { viewModel.select(period + 1) }
                } else {
                    null
                },
                onRoom = onRoom,
                unread = { modifier ->
                    if (state.isReading) ClassroomSkeleton(modifier) else LoadFailedCard(state.isOffline, viewModel, modifier)
                },
            )
        }
    }
}

/** As large as it is, but a plain card: no text of it shows or is read out. */
@Composable
private fun Modifier.blankedOut(): Modifier {
    val card = MaterialTheme.colorScheme.surface
    return clearAndSetSemantics {}
        .drawWithContent { drawRoundRect(card, cornerRadius = CornerRadius(12.dp.toPx())) }
}
