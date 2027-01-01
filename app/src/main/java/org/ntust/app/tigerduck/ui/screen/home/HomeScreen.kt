// The Home tab: greeting, the reorderable section list, and the dialog
// it owns. Section bodies are in HomeSections.kt and the assignment list
// in HomeAssignmentList.kt. A course on the time slider opens the class
// table's course detail.

package org.ntust.app.tigerduck.ui.screen.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.model.HomeSection
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.ui.AppState
import org.ntust.app.tigerduck.ui.component.ComingSoonDialog
import org.ntust.app.tigerduck.ui.component.TigerPullToRefresh
import org.ntust.app.tigerduck.ui.component.rememberAppClockVersion
import org.ntust.app.tigerduck.ui.component.reorderHaptic
import org.ntust.app.tigerduck.ui.screen.home.snow.homeSnowing
import org.ntust.app.tigerduck.ui.screen.inbox.HomeInboxButton
import org.ntust.app.tigerduck.ui.screen.inbox.InboxLinksViewModel
import org.ntust.app.tigerduck.ui.screen.signin.AutoSignInFailedBanner
import org.ntust.app.tigerduck.ui.screen.signin.NtustSignInViewModel
import org.ntust.app.tigerduck.ui.screen.signin.bannerRejection
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    appState: AppState,
    viewModel: HomeViewModel = hiltViewModel(),
    onOpenSignInSettings: () -> Unit = {},
    /** Opens an assignment's page in the app; the page's own button is what opens Moodle. */
    onOpenAssignment: (Assignment) -> Unit = {},
    /** A course tapped on the time slider: the class table's course detail, as iOS opens it from Home. */
    onOpenCourseDetail: (CourseDetailSelection) -> Unit = {},
    /** A shipped feature's shortcut card tapped: its page, over Home, as iOS pushes it inside Home. */
    onOpenFeature: (AppFeature) -> Unit = {},
    onOpenInbox: () -> Unit = {},
    inbox: InboxLinksViewModel = hiltViewModel(),
) {
    val resources = LocalResources.current
    val sections by viewModel.sections.collectAsStateWithLifecycle()
    // Slow pulse (60s, plus every debug-clock flip) so the term gate below
    // flips on its own when wall-clock time crosses a term boundary
    // while Home stays mounted. Both boundaries land at midnight, so a minute
    // of latency is ample.
    val termClockVersion by rememberAppClockVersion()
    // The add-section dialog still sees the full list, so a hidden section can't be added twice.
    // Held here rather than in the time slider: arranged, Home draws its outline in its place, and
    // a time the user picked would go with it. Out of term it stays while a club has an activity.
    val timeSlider = rememberTimeSliderViewModel()
    val isEditing = viewModel.editing.isEditing
    val visibleSections = remember(sections, isEditing, termClockVersion, timeSlider.clubsRevision) {
        HomeSectionLayout.shown(sections, isEditing) {
            viewModel.isTermInSession() || timeSlider.hasClubActivities(Date(AppClock.nowMillis()))
        }
    }
    // Re-read on the same pulse, so a holiday published or switched on another
    // device reaches the time slider while Home stays open. An equal read keeps
    // the old value, so the sections are not redrawn every minute.
    var quietDays by remember { mutableStateOf(viewModel.quietDays()) }
    LaunchedEffect(termClockVersion) { quietDays = viewModel.quietDays() }
    val allCourses by viewModel.allCourses.collectAsStateWithLifecycle()
    val courseChanges by viewModel.courseChanges.collectAsStateWithLifecycle()
    // The tab shown, its list, the rows ignored with their course and 已忽略, from one ordering: they agree.
    val shown by viewModel.shownAssignments.collectAsStateWithLifecycle()
    val ignoredAssignmentIds by viewModel.ignoredAssignmentIds.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    // The dot and the pull: a refresh, from its ask to its end, its wait for the network included.
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val schoolDataSyncedAtMs by viewModel.schoolDataSyncedAtMs.collectAsStateWithLifecycle()
    val initialLoadComplete by viewModel.initialLoadComplete.collectAsStateWithLifecycle()
    val isLoggedIn by viewModel.isLoggedIn.collectAsStateWithLifecycle()
    // 翹課 — see HomeViewModel._skippedDates. Lands after add-friend.
    // val skippedDates by viewModel.skippedDates.collectAsStateWithLifecycle()
    val syncConflicts by viewModel.syncConflicts.collectAsStateWithLifecycle()
    var showComingSoon by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val signInViewModel: NtustSignInViewModel = hiltViewModel()
    val passwordRejection by signInViewModel.rejection.collectAsStateWithLifecycle()
    val signedInForBanner by signInViewModel.signedIn.collectAsStateWithLifecycle()

    val editing = viewModel.editing
    var showAddSectionDialog by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    HomeEditingLeaveEffect(editing, listState)

    // Intercept the system back gesture while editing — exit edit mode
    // instead of navigating away. This matches Android-native expectations
    // for any screen with a distinct modal edit state.
    BackHandler(enabled = isEditing, onBack = editing::finish)

    HomePageEffects(viewModel)
    NoNetworkSnackbar(viewModel, snackbarHostState)

    // Stable lambda reference: a fresh `viewModel::hasUnfinishedAssignment`
    // bound-method allocation per recomposition would defeat skipping for
    // every HomeSectionContent below.
    val hasUnfinishedAssignment = remember(viewModel) {
        { id: String -> viewModel.hasUnfinishedAssignment(id) }
    }

    HomeShell(
        greeting = homeGreeting(termClockVersion, hiltViewModel()),
        snowing = homeSnowing(termClockVersion, hiltViewModel()),
        isEditing = isEditing, isLoading = isRefreshing,
        syncedAtMs = schoolDataSyncedAtMs,
        onAdd = { showAddSectionDialog = true }, onDone = editing::finish,
        inbox = { HomeInboxButton(isLoggedIn, inbox, onOpenInbox) },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        menu = rememberHomeMenu(onEdit = editing::start),
    ) { padding ->
        HomePage(
            sections = visibleSections,
            isEditing = isEditing,
            onStartEditing = editing::start,
            isRefreshing = isRefreshing,
            onRefresh = { viewModel.refresh(); inbox.homePulled() },
            onMoveSection = viewModel::moveSections,
            onRemoveSection = viewModel::removeSection,
            onRemoveWidget = viewModel::removeWidget,
            onMoveWidget = viewModel::moveWidget,
            onStep = viewModel::step,
            onAddQuickFeature = { showAddSectionDialog = true },
            listState = listState,
            header = { Header() },
            banner = if (bannerRejection(passwordRejection, signInViewModel.dismissedRejection, signedInForBanner) != null) {
                { AutoSignInFailedBanner(viewModel = signInViewModel) }
            } else {
                null
            },
            modifier = Modifier.padding(padding),
        ) { section ->
            ProvideHomeGrades {
                HomeSectionContent(
                    section = section,
                    allCourses = allCourses,
                    timeSlider = timeSlider,
                    quietDays = quietDays,
                    courseChanges = courseChanges,
                    upcomingAssignments = shown.list,
                    assignmentFilter = shown.filter,
                    showIgnoredTab = shown.ignoredTabShown,
                    ignoredAssignmentIds = ignoredAssignmentIds,
                    courseIgnoredIds = shown.courseIgnoredIds,
                    isLoggedIn = isLoggedIn,
                    isLoading = isLoading,
                    initialLoadComplete = initialLoadComplete,
                    hasUnfinishedAssignment = hasUnfinishedAssignment,
                    invertDirection = appState.invertSliderDirection,
                    // Composed only while browsing (HomePage draws an arranged
                    // section as its outline), so none of these checks for editing.
                    onCourseClick = { slot -> onOpenCourseDetail(slot.detailSelection) },
                    assignmentActions = rememberAssignmentActions(viewModel, onOpenAssignment),
                    onSelectFilter = { viewModel.setAssignmentFilter(it) },
                    // onSkipCourse = { course, date -> viewModel.toggleSkip(course, date) },
                    onOpenFeature = { feature ->
                        // A stored layout may still hold a shortcut to a
                        // feature that has not shipped (the first default
                        // had four); it says so, as the More page does.
                        if (feature.isImplemented) onOpenFeature(feature) else showComingSoon = true
                    },
                    onAddQuickFeature = { showAddSectionDialog = true },
                    onOpenSignInSettings = onOpenSignInSettings,
                )
            }
        }
    }

    if (showAddSectionDialog) {
        AddSectionDialog(
            existingSections = sections,
            onAddBuiltin = { type ->
                viewModel.addSection(type, resources.getString(type.defaultTitleRes))
                showAddSectionDialog = false
            },
            onAddCustom = { title ->
                viewModel.addSection(HomeSection.HomeSectionType.CUSTOM, title)
                showAddSectionDialog = false
            },
            onAddQuickFeature = { feature ->
                viewModel.addQuickFeature(
                    feature,
                    resources.getString(HomeSection.HomeSectionType.QUICK_WIDGETS.defaultTitleRes),
                )
                showAddSectionDialog = false
            },
            onDismiss = { showAddSectionDialog = false },
        )
    }

    if (showComingSoon) ComingSoonDialog(onDismiss = { showComingSoon = false })

    if (syncConflicts.isNotEmpty()) {
        SyncConflictDialog(
            conflicts = syncConflicts,
            onKeepLocal = { viewModel.resolveSyncConflicts(keepLocal = true) },
            onKeepServer = { viewModel.resolveSyncConflicts(keepLocal = false) },
        )
    }
}
/**
 * Home's page under its pull to refresh: [header], [banner] when there is one, and [sections],
 * each drawn by [sectionContent]. A long press on a section starts editing, which makes the page
 * a layout editor, as iOS's is (tigerduck-app/tigerduck-app#852): each section is an
 * [EditableSection] outline whose handle moves it among the others, nothing else on the page
 * responds but [header], and the page still scrolls, so a section below the screen can be reached.
 */
@Composable
internal fun HomePage(
    sections: List<HomeSection>,
    isEditing: Boolean,
    onStartEditing: () -> Unit,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onMoveSection: (fromId: String, toId: String) -> Unit,
    onRemoveSection: (sectionId: String) -> Unit,
    onRemoveWidget: (sectionId: String, widgetId: String) -> Unit,
    onMoveWidget: (sectionId: String, widgetId: String, toIndex: Int) -> Unit,
    /** TalkBack's Move up or Move down, for a section or a card: HomeViewModel.step. */
    onStep: (LayoutStep) -> HomeSectionLayout.Step?,
    /** An arranged shortcut section's empty-grid button: the Add dialog. */
    onAddQuickFeature: () -> Unit,
    header: @Composable () -> Unit,
    banner: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    /** What a lifted section or card, and each place it takes, is felt as. */
    haptic: () -> Unit = reorderHaptic(),
    sectionContent: @Composable (HomeSection) -> Unit,
) {
    val order = sections.map { it.id }
    val edges = rememberEdgeScroll(listState)
    val drag = rememberSectionDrag(edges, order, onMoveSection, haptic)
    edges.Scrolls()

    // Editing that ends in the middle of a drag ends the drag too.
    LaunchedEffect(isEditing) { if (!isEditing) drag.letGo() }

    KeepPlaceEffect(order, isEditing, isDragging = { drag.id != null }, listState)

    TigerPullToRefresh(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
        refreshingMessage = stringResource(R.string.refreshing_message),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { edges.page = it.boundsInRoot() }
                // While arranging, a pull past the top stops here, short of
                // the refresh around the list: iOS refreshes only the page
                // being browsed, and nothing an outline shows would change.
                .then(if (isEditing) Modifier.nestedScroll(KeepPullDown) else Modifier),
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(SectionGap),
        ) {
            item(key = "header") { header() }

            // As its own item only while shown: an empty one would still
            // take the list's spacing. Not while arranging, where its buttons
            // would be the one live thing left on the page.
            if (banner != null && !isEditing) {
                item(key = "autoSignInFailed") { banner() }
            }

            itemsIndexed(
                items = sections,
                key = { _, s -> s.id },
            ) { _, section ->
                if (!isEditing) {
                    BrowsedSection(section = section, onStartEditing = onStartEditing) {
                        sectionContent(section)
                    }
                    return@itemsIndexed
                }
                EditableSection(
                    section = section,
                    shown = order,
                    drag = drag,
                    edges = edges,
                    haptic = haptic,
                    onRemove = { onRemoveSection(section.id) },
                    onRemoveWidget = { onRemoveWidget(section.id, it) },
                    onMoveWidget = { widgetId, toIndex -> onMoveWidget(section.id, widgetId, toIndex) },
                    onStep = onStep,
                    onAddQuickFeature = onAddQuickFeature,
                )
            }
        }
    }
}

@Composable
private fun rememberSectionDrag(
    edges: EdgeScroll,
    order: List<String>,
    onMove: (fromId: String, toId: String) -> Unit,
    haptic: () -> Unit,
): SectionDrag {
    val latestOrder by rememberUpdatedState(order)
    val latestOnMove by rememberUpdatedState(onMove)
    val latestHaptic by rememberUpdatedState(haptic)
    val gap = with(LocalDensity.current) { SectionGap.toPx() }
    return remember(edges, gap) { SectionDrag(edges, gap, { latestOrder }, { from, to -> latestOnMove(from, to) }, { latestHaptic() }) }
}

/** Between the page's items, sections and header alike. */
private val SectionGap = 16.dp

/**
 * Takes what is left of a pull down past the top, the one thing the refresh around the list acts
 * on, so it never gets there. Whatever else is left over still stretches the list's own edge.
 */
private object KeepPullDown : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        Offset(0f, available.y.coerceAtLeast(0f))

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        Velocity(0f, available.y.coerceAtLeast(0f))
}
