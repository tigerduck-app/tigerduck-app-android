package org.ntust.app.tigerduck.push

import kotlinx.coroutines.CoroutineScope
import org.ntust.app.tigerduck.clubs.ClubFeeds
import org.ntust.app.tigerduck.clubs.ClubStores
import org.ntust.app.tigerduck.clubs.ClubSubscriptions
import org.ntust.app.tigerduck.clubs.ClubSubscriptionsDocument
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.SyncPolicies
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Runs the club document's sync for a sign-in while TigerSync is on, as iOS's
 * `ClubSubscriptionsSyncer`: the stamped document's syncer ([StampedDocumentSyncer]) over the club
 * subscriptions. The club subscriptions have no 同步內容 switch of their own, as on iOS:
 * [SyncPolicies]' master switch alone gates them, which is off on fdroid.
 *
 * The store is asked for on the syncer's scope alone, where it is built off the main thread ([ClubStores]).
 */
@Singleton
class ClubSubscriptionsSyncer private constructor(
    syncer: StampedDocumentSyncer<ClubSubscriptionsDocument>,
) : StampedDocumentSyncing by syncer {
    internal constructor(
        /** The document's requests, each carrying the sign-in given here. */
        documents: (SignIn) -> SettingsDocumentTransport,
        /** The store, built the first time a run or a check on [scope] asks for it. */
        subscriptions: suspend () -> ClubSubscriptions,
        tigerSyncOn: () -> Boolean,
        scope: CoroutineScope,
        /** Runs when a run adopts the account's first subscribed club, made on another device. */
        firstSubscription: suspend (SignIn) -> Unit = {},
    ) : this(
        StampedDocumentSyncer(documents, ClubSubscriptionsCodec, { subscriptions().stamped() }, tigerSyncOn, scope, firstSubscription),
    )

    @Inject constructor(
        client: SettingsDocumentApiClient,
        stores: ClubStores,
        policies: SyncPolicies,
        feeds: ClubFeeds,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        documents = settingsDocuments(client, CLUB_SUBSCRIPTIONS_NAMESPACE),
        subscriptions = { stores.subscriptions() },
        tigerSyncOn = { policies.current.tigerSyncOn },
        scope = scope,
        firstSubscription = feeds::refresh,
    )
}

/** The club store as its syncer reads and updates it; an adopt that makes the first subscription is followed. */
private fun ClubSubscriptions.stamped() = object : StampedDocumentStore<ClubSubscriptionsDocument> {
    override val hasUnsentChanges: Boolean get() = this@stamped.hasUnsentChanges

    override fun toSend(): ClubSubscriptionsDocument = document.value

    override suspend fun adopt(synced: ClubSubscriptionsDocument, signIn: SignIn): Boolean = this@stamped.adopt(synced, signIn)
}
