package org.ntust.app.tigerduck.ui.screen.announcements

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.EmptyStateView
import org.ntust.app.tigerduck.ui.component.countedRefresh

/**
 * The row that stands in for an empty bulletin list ([bulletinPlaceholder]). [fill] sizes it to the
 * area below the chrome overlay; it is read inside the row, so a new measurement recomposes the row
 * alone.
 */
internal fun LazyListScope.bulletinPlaceholderRow(
    placeholder: BulletinPlaceholder,
    state: AnnouncementsViewModel.State,
    fill: () -> Modifier,
    onRetry: () -> Unit,
    onSignIn: () -> Unit,
    onSearchOn: () -> Unit = {},
) {
    when (placeholder) {
        BulletinPlaceholder.EMPTY -> item(key = "empty-state") {
            val (title, message) = bulletinEmptyText(
                hasItems = state.items.isNotEmpty(),
                unreadOnly = state.unreadOnly,
                hasActiveFilter = state.hasActiveFilter,
            )
            CenteredEmptyState(
                modifier = fill(),
                title = stringResource(title),
                message = stringResource(message),
                actionLabel = if (state.searchRests) stringResource(R.string.action_continue) else null,
                onAction = onSearchOn,
            )
        }

        BulletinPlaceholder.SEARCHING -> item(key = "searching-state") {
            Box(modifier = fill().fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }

        BulletinPlaceholder.FAILED -> item(key = "failed-state") {
            CenteredEmptyState(
                modifier = fill(),
                title = stringResource(R.string.bulletin_load_failed_title),
                message = stringResource(R.string.error_network_unavailable)
                    .takeIf { (state.loadState as? AnnouncementsViewModel.LoadState.Failed)?.offline == true },
                actionLabel = stringResource(R.string.action_retry),
                onAction = countedRefresh(onRetry),
            )
        }

        BulletinPlaceholder.SIGNED_OUT, BulletinPlaceholder.UNAVAILABLE -> item(key = "closed-state") {
            ClosedFeedState(signedOut = placeholder == BulletinPlaceholder.SIGNED_OUT, onSignIn, fill())
        }
    }
}

/**
 * A feed closed to the page ([AnnouncementsViewModel.State.feedClosed]), on the list and on a
 * bulletin's page alike: signed out on Play, with the way to sign in, as the iPhone's
 * `BulletinsSignedOutRow`; or F-Droid's reads refused, said by the title alone (plan Q3).
 */
@Composable
internal fun ClosedFeedState(signedOut: Boolean, onSignIn: () -> Unit, modifier: Modifier) {
    if (signedOut) {
        CenteredEmptyState(
            modifier = modifier,
            icon = Icons.Filled.Lock,
            title = stringResource(R.string.common_not_signed_in),
            message = stringResource(R.string.bulletin_sign_in_required_message),
            actionLabel = stringResource(R.string.onboarding_sign_in_button),
            onAction = onSignIn,
        )
    } else {
        CenteredEmptyState(modifier = modifier, title = stringResource(R.string.sync_fdroid_unavailable_title), message = null)
    }
}

/**
 * Empty / failed state sized to fit exactly the area below the chrome
 * overlay, so the icon lands at the visual center of the available space
 * and the LazyColumn doesn't become scrollable past the viewport.
 */
@Composable
private fun CenteredEmptyState(
    modifier: Modifier,
    title: String,
    message: String?,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    icon: ImageVector = Icons.Filled.Campaign,
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        EmptyStateView(
            icon = icon,
            title = title,
            message = message,
            actionLabel = actionLabel,
            onAction = onAction,
        )
    }
}
