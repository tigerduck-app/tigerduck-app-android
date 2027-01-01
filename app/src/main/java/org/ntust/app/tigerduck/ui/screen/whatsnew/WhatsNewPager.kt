package org.ntust.app.tigerduck.ui.screen.whatsnew

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch

/** The pages' own node, for tests to swipe on. */
internal const val WHATS_NEW_PAGES_TAG = "whats new pages"

/**
 * [WhatsNewFlow.steps] as pages that turn with a swipe either way or with their buttons, under a row
 * with the way back and the page dots; the last page's button runs [onFinish]. The system back
 * gesture goes a page back, and on the first page does nothing: the last page's button is the only
 * way out of an update's flow. One looked back at from Settings closes there ([WhatsNewFlow.isHistory]).
 *
 * A question ([holdsSwipe]) holds the swipe forward until it is answered in this run: the pages after
 * it are not there to swipe to. Once answered, going back and swiping on past it is fine.
 */
@Composable
internal fun WhatsNewFlowContent(
    flow: WhatsNewFlow,
    animate: Boolean,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lastIndex = flow.stepCount - 1
    // The steps whose own button was pressed in this run, kept across a recreation.
    var answered by rememberSaveable { mutableStateOf(intArrayOf()) }
    // Read again only when an answer comes, which is also when an earlier answer can take a later
    // question away (an OptIn's instead).
    val reachable by remember(flow) {
        derivedStateOf {
            (0..lastIndex).firstOrNull { it !in answered && flow.steps[it].holdsSwipe() } ?: lastIndex
        }
    }
    val pager = rememberPagerState(initialPage = flow.firstStep) { reachable + 1 }
    val scope = rememberCoroutineScope()
    val go: (Int) -> Unit = { page ->
        scope.launch {
            // A frame first: an answer that has just let the pages go further is measured by then,
            // and a scroll before it stops at the page that was last.
            withFrameNanos { }
            if (animate) pager.animateScrollToPage(page) else pager.scrollToPage(page)
        }
    }
    val current = pager.currentPage
    BackHandler {
        when {
            current > 0 -> go(current - 1)
            flow.isHistory -> onFinish()
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        WhatsNewTopBar(flow, current, onBack = { go(current - 1) })

        HorizontalPager(
            state = pager,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag(WHATS_NEW_PAGES_TAG),
            verticalAlignment = Alignment.Top,
        ) { step ->
            val advance: () -> Unit = {
                if (step !in answered) answered += step
                if (step >= lastIndex) onFinish() else go(step + 1)
            }
            val label = stringResource(flow.advanceLabel(step))
            when (val shown = flow.steps[step]) {
                is WhatsNewStep.Page -> PageStep(page = shown.page, primaryLabel = label, animate = animate, advance = advance)
                is WhatsNewStep.Summary -> SummaryStep(summary = shown.summary, primaryLabel = label, advance = advance)
            }
        }
    }
}

/**
 * Whether the step asks something only its own buttons answer: a question still offered, a
 * permission, or a page of its own that moves on by itself.
 */
private fun WhatsNewStep.holdsSwipe(): Boolean = when (this) {
    is WhatsNewStep.Summary -> false
    is WhatsNewStep.Page -> when (val page = page) {
        is WhatsNewPage.OptIn -> page.instead() == null
        is WhatsNewPage.Permission -> true
        is WhatsNewPage.Custom -> !page.showsNextButton
        is WhatsNewPage.Feature, is WhatsNewPage.Choice, is WhatsNewPage.Toggle -> false
    }
}
