package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.runtime.Composable
import org.ntust.app.tigerduck.ui.component.ServerKind
import org.ntust.app.tigerduck.ui.component.SyncStatusDot

/**
 * The class table's status dot, of its sources, spinning for as long as the page refreshes: the
 * user's own class table's load, or on someone else's, shown when [showsPerson], the lookup a pull
 * started, [isRefreshingShownPerson]. Without it the dot stayed still through that lookup, and a
 * second pull filled its ring again rather than tell that a refresh runs (tigerduck-app 1f3543fc).
 */
@Composable
internal fun ClassTableSyncDot(
    isLoading: Boolean,
    showsPerson: Boolean,
    isRefreshingShownPerson: Boolean,
    syncedAtMs: Long?,
) {
    SyncStatusDot(
        servers = ServerKind.classTableSources,
        isLoading = isLoading || (showsPerson && isRefreshingShownPerson),
        syncedAtMs = syncedAtMs,
    )
}
