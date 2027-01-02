package org.ntust.app.tigerduck.ui.screen.announcements

import androidx.lifecycle.SavedStateHandle
import org.ntust.app.tigerduck.data.RefreshPolicy

/**
 * When the announcement list fetches on its own — see [RefreshPolicy]. The
 * default: on the first visit after launch only. Bulletins arrive a few a
 * day, and the ones a user subscribes to are pushed.
 */
internal val AnnouncementsRefreshPolicy = RefreshPolicy()

/** The ids saved under [key], but only those still [known]; none while that is not loaded yet. */
internal fun SavedStateHandle.ids(key: String, known: List<String>?): Set<String> {
    if (known == null) return emptySet()
    val saved = get<Array<String>>(key) ?: return emptySet()
    return saved.toSet() intersect known.toSet()
}
