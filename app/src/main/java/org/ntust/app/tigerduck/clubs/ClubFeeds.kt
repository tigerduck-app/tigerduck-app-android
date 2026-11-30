package org.ntust.app.tigerduck.clubs

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.di.IoDispatcher
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The club fetches, as iOS's `SchoolRefresh.clubActivities`: the activity feed and the directory
 * the class table names the clubs from, together, and only while the account has subscriptions.
 * The app starts it on every return to the foreground and when the account's first club is
 * subscribed, here or on another device. Both are cheap when nothing changed: the feed is a
 * conditional GET, and the directory waits out its `max-age`.
 *
 * The app's start holds it, so it holds no store itself ([ClubStores]); a refresh runs on [io],
 * whoever asks, where the stores are built and a new feed is decoded.
 */
@Singleton
class ClubFeeds @Inject constructor(
    private val stores: ClubStores,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    suspend fun refresh(signIn: SignIn): Unit = withContext(io) {
        if (!stores.subscriptions().hasSubscriptions || !signIn.isCurrent) return@withContext
        launch { stores.activities().refresh(signIn) }
        stores.directory().refresh()
    }
}
