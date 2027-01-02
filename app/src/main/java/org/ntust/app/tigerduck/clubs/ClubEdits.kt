package org.ntust.app.tigerduck.clubs

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.push.ClubSubscriptionsSyncer
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The user's edits of their club subscriptions, each under the sign-in the screen read: saved in
 * [ClubSubscriptions], then sent ([ClubSubscriptionsSyncer.requestSync]); the account's first
 * subscription also starts the club fetches ([ClubFeeds]), which run only while there is one.
 *
 * The store comes from [ClubStores], built off the main thread. An edit is saved at once on the
 * caller's thread once it is in, as the page that shows the clubs has built it; one made before
 * waits for it, on [scope], so leaving the page drops none. One at a time, in the order they were made.
 */
@Singleton
class ClubEdits @Inject constructor(
    private val stores: ClubStores,
    private val syncer: ClubSubscriptionsSyncer,
    private val feeds: ClubFeeds,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val order = Mutex()

    fun subscribe(id: Int, signIn: SignIn) = edit(signIn) { it.subscribe(id, signIn) }

    fun unsubscribe(id: Int, signIn: SignIn) = edit(signIn) { it.unsubscribe(id, signIn) }

    /** [ids] is the subscribed clubs in their new priority order. */
    fun reorder(ids: List<Int>, signIn: SignIn) = edit(signIn) { it.reorder(ids, signIn) }

    fun setColor(color: Int, id: Int, signIn: SignIn) = edit(signIn) { it.setColor(color, id, signIn) }

    /** Ignores [occurrence] on its day, or stops. */
    fun setIgnored(ignore: Boolean, occurrence: ClubOccurrence, signIn: SignIn) =
        edit(signIn) { it.setIgnored(ignore, occurrence.id, occurrence.day, signIn) }

    private fun edit(signIn: SignIn, make: (ClubSubscriptions) -> ClubSubscriptions.Change) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val change = order.withLock { make(stores.subscriptions()) }
            if (!change.changed) return@launch
            syncer.requestSync(signIn)
            if (change.firstSubscription) feeds.refresh(signIn)
        }
    }
}
