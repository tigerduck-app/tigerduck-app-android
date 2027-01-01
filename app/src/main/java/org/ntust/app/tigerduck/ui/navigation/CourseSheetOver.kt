// The course sheet's place in the app: over every page and the bottom bar, in the app's own window.
// A page the sheet opens looks as if it slides in over the sheet, though it is under it: the sheet
// moves with the page it is on and is cut off where the opened page begins. So going back shows it
// where it was left, a back gesture held or called off included, as it all follows the one move the
// app's navigation makes between the two pages.
//
// Material's sheet is a window of its own, over whatever page opens; what that window gave is done
// here: the pages behind are out of reach of touch, TalkBack and the keyboard, and the system bars'
// icons go by the sheet's color.

package org.ntust.app.tigerduck.ui.navigation

import android.view.View
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.snapTo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.toSize
import androidx.core.view.WindowCompat
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import org.ntust.app.tigerduck.ui.component.DetentSheetLayer
import org.ntust.app.tigerduck.ui.component.DetentSheetState
import org.ntust.app.tigerduck.ui.component.DetentSheetValue
import org.ntust.app.tigerduck.ui.component.rememberDetentSheetState

/** What the course sheet does as the app's navigation moves. */
internal object CourseDetailSheetRules {
    /**
     * Where an opened page [covered] of the way in begins, from the window's leading edge: the pages
     * are [pagesWidth] wide and start at [pagesStart], beside the bar or cutout there. Once in whole
     * it leaves nothing of the sheet, under that bar either.
     */
    fun cutAt(pagesStart: Float, pagesWidth: Float, covered: Float): Float =
        if (covered >= 1f) 0f else pagesStart + pagesWidth * (1f - covered)

    /** How far towards the leading edge the sheet has moved: as far as the page it is on, [pagesWidth] wide. */
    fun drift(pagesWidth: Float, covered: Float): Float = pagesWidth * covered / UNDER_DRIFT

    /**
     * Where a sheet a page now covers is to be on the way back, [goingTo] being where it would have
     * come to rest: there, with no move seen, or nowhere if it was on its way out, let go for it or
     * not. Null for one that hasn't opened ([hasShown]), which has yet to rise.
     */
    fun leftAt(hasShown: Boolean, goingTo: DetentSheetValue): DetentSheetValue? = goingTo.takeIf { hasShown }
}

/** Whether the course sheet is up over its page, for what must not start over a sheet: it holds no window focus to ask of. */
internal object CourseSheetPresence {
    var isUp: Boolean by mutableStateOf(false)
        internal set
}

/** Links the pages that show the course sheet to the one sheet over them all ([CourseSheetOver]). */
@Stable
internal class CourseSheet {
    /** The page the sheet is on, while any of it shows; null once an opened page has covered it whole. */
    var page: Page? by mutableStateOf(null)
        internal set

    /** Where the navigation shows its pages, in the root's px: less than the window beside a side bar or a cutout. */
    var pages: Rect? by mutableStateOf(null)
        internal set

    /** Lets go of the course it shows, for a tab or a link that leaves its page. */
    var close: () -> Unit = {}
        internal set

    /** [covered]: how far a page opened over [entry]'s has come in, in percent. */
    class Page(val entry: NavBackStackEntry, val covered: State<Float>)
}

/** On the navigation whose pages open over [sheet]: tells it where they are, which a rotation or a fold changes. */
internal fun Modifier.pagesUnder(sheet: CourseSheet): Modifier = onGloballyPositioned {
    sheet.pages = Rect(it.positionInRoot(), it.size.toSize())
}

/**
 * Shows [sheet] over [entry]'s page while [picked]. The page tells how far another covers it, by
 * the very transition the navigation moves the two with.
 */
@Composable
internal fun AnimatedVisibilityScope.CourseSheetPage(sheet: CourseSheet, entry: NavBackStackEntry, picked: Boolean) {
    // Only with a course: the transition of a page without a sheet is left as it is.
    if (!picked) return
    val covered = coveredPercent()
    DisposableEffect(sheet, entry, covered) {
        val shown = CourseSheet.Page(entry, covered)
        sheet.page = shown
        onDispose { if (sheet.page === shown) sheet.page = null }
    }
}

/**
 * The course sheet as the user has it: its navigation, which holds its page's view models, its
 * height and how far it was scrolled. Outlives the sheet's content while an opened page covers it.
 */
@Stable
internal class CourseSheetPlace(
    val navController: NavHostController,
    val scroll: ScrollState,
    val sheet: DetentSheetState,
)

@Composable
private fun rememberCourseSheetPlace(): CourseSheetPlace {
    val navController = rememberNavController()
    val scroll = rememberScrollState()
    val sheet = rememberDetentSheetState()
    return remember(navController, scroll, sheet) { CourseSheetPlace(navController, scroll, sheet) }
}

/**
 * [content], the whole app, with the course sheet over it while [course] names one: another course
 * starts afresh. The sheet shows on the page that calls [CourseSheetPage]; [onClosed] runs once it
 * has closed, or once a page has covered one on its way out. [sheetContent] opens a page over the
 * page the sheet is on, and only one: what still shows of the sheet as that comes in opens no other.
 */
@Composable
internal fun CourseSheetOver(
    navController: NavController,
    course: String?,
    onClosed: () -> Unit,
    sheetContent: @Composable (CourseSheetPlace, openPage: (String) -> Unit) -> Unit,
    content: @Composable (CourseSheet) -> Unit,
) {
    val sheet = remember { CourseSheet() }
    val latestOnClosed by rememberUpdatedState(onClosed)
    remember(sheet) { sheet.close = { latestOnClosed() } }
    val page = sheet.page
    val onTop = page != null && navController.isOnTop(page.entry)
    val isUp = course != null && onTop
    DisposableEffect(isUp) {
        CourseSheetPresence.isUp = isUp
        onDispose { CourseSheetPresence.isUp = false }
    }
    Box(Modifier.fillMaxSize(), propagateMinConstraints = true) {
        // Out of TalkBack's reach while the sheet is up, as behind a window.
        Box(if (isUp) Modifier.clearAndSetSemantics {} else Modifier, propagateMinConstraints = true) { content(sheet) }
        if (course != null) {
            key(course) {
                val place = rememberCourseSheetPlace()
                CoveredEffect(place.sheet, covered = page == null, onClosed)
                // The summary opened, the dialog up: kept with the place, as the content goes while covered.
                val kept = rememberSaveableStateHolder()
                if (page != null) {
                    val openPage = remember(page.entry) {
                        { route: String -> if (navController.currentBackStackEntry?.id == page.entry.id) navController.navigate(route) }
                    }
                    SheetWindow(page.covered, pages = { sheet.pages }, onTop) {
                        DetentSheetLayer(
                            state = place.sheet,
                            onDismissed = onClosed,
                            halfHeight = true,
                            // The full height whatever the page, so the sheet opens at half the screen as iOS's
                            // medium detent does, and a short page doesn't shrink it.
                            fillHeight = true,
                            containerColor = MaterialTheme.colorScheme.background,
                            // Under an opened page, Back is that page's.
                            dismissOnBack = onTop,
                        ) {
                            kept.SaveableStateProvider(SHEET_CONTENT) { sheetContent(place, openPage) }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Once a page has [covered] [sheet] whole, puts it where it was going, or closes it for good if that
 * was out of sight ([CourseDetailSheetRules.leftAt]).
 */
@Composable
private fun CoveredEffect(sheet: DetentSheetState, covered: Boolean, onClosed: () -> Unit) {
    // Read as the sheet's content is about to go, and with it whatever move it is in.
    val leftAt = remember(covered) {
        if (!covered) null else Snapshot.withoutReadObservation { CourseDetailSheetRules.leftAt(sheet.hasShown, sheet.goingTo()) }
    }
    LaunchedEffect(leftAt) {
        when (leftAt) {
            null -> Unit
            DetentSheetValue.Hidden -> onClosed()
            else -> if (!sheet.offset.isNaN()) sheet.draggable.snapTo(leftAt)
        }
    }
}

/** The height the sheet comes to rest at if left alone: the end of its move, or where a finger on it would leave it. */
internal fun DetentSheetState.goingTo(): DetentSheetValue = when {
    offset.isNaN() -> currentValue
    draggable.isAnimationRunning -> targetValue
    else -> targetFor(offset, velocity = 0f)
}

/** What Material's window gave the sheet, for [content] in the app's own; [covered] in percent, by one of [pages], and [onTop] with no page over it. */
@Composable
private fun SheetWindow(covered: State<Float>, pages: () -> Rect?, onTop: Boolean, content: @Composable () -> Unit) {
    val container = MaterialTheme.colorScheme.background
    val contentColor = contentColorFor(container)
    val focus = remember { FocusRequester() }
    val modal by rememberUpdatedState(onTop)
    // The keyboard starts within the sheet and stays there; what had the focus behind lets go of it.
    LaunchedEffect(onTop) { if (onTop) focus.requestFocus() }
    if (onTop) SystemBarIcons(dark = contentColor.luminance() <= 0.5f)
    // Material's name for a sheet, already translated.
    val title = stringResource(androidx.compose.material3.R.string.m3c_bottom_sheet_pane_title)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .underOpenedPage(covered, pages, LocalLayoutDirection.current)
            .testTag(COURSE_SHEET_TAG)
            // A sheet on its way out lets no touch through to the page behind either.
            .pointerInput(Unit) {}
            .then(
                if (onTop) {
                    Modifier.semantics {
                        isTraversalGroup = true
                        paneTitle = title
                    }
                } else {
                    Modifier.clearAndSetSemantics {}
                },
            )
            .focusRequester(focus)
            .focusProperties { onExit = { if (modal) cancelFocusChange() } }
            .focusTarget(),
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor, content = content)
    }
}

/**
 * Moves the sheet with its page as another comes in over it, and cuts it off where that one begins:
 * out of sight and out of touch there. Read while drawing, so a move doesn't recompose the sheet.
 */
private fun Modifier.underOpenedPage(covered: State<Float>, pages: () -> Rect?, direction: LayoutDirection): Modifier = graphicsLayer {
    val ltr = direction == LayoutDirection.Ltr
    val at = pages() ?: Rect(Offset.Zero, size)
    val fraction = covered.value / FULLY_COVERED
    if (fraction <= 0f) return@graphicsLayer
    val drift = CourseDetailSheetRules.drift(at.width, fraction)
    // The layer moves what it cuts, so the cut moves back by as much.
    val end = CourseDetailSheetRules.cutAt(if (ltr) at.left else size.width - at.right, at.width, fraction) + drift
    translationX = if (ltr) -drift else drift
    clip = true
    shape = LeadingStrip(end)
}

/** The first [width] px across, from the leading edge. */
private data class LeadingStrip(private val width: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = Outline.Rectangle(
        if (layoutDirection == LayoutDirection.Ltr) Rect(0f, 0f, width, size.height)
        else Rect(size.width - width, 0f, size.width, size.height),
    )
}

/** The status and navigation bars' icons, [dark] or light, while this is shown; then as they were. */
@Composable
private fun SystemBarIcons(dark: Boolean) {
    val window: Window = LocalActivity.current?.window ?: return
    val view: View = LocalView.current
    DisposableEffect(window, view, dark) {
        val bars = WindowCompat.getInsetsController(window, view)
        val statusBefore = bars.isAppearanceLightStatusBars
        val navigationBefore = bars.isAppearanceLightNavigationBars
        bars.isAppearanceLightStatusBars = dark
        bars.isAppearanceLightNavigationBars = dark
        onDispose {
            bars.isAppearanceLightStatusBars = statusBefore
            bars.isAppearanceLightNavigationBars = navigationBefore
        }
    }
}

/** On the sheet with its scrim, for the tests. */
internal const val COURSE_SHEET_TAG = "course_sheet"

private const val SHEET_CONTENT = "content"
