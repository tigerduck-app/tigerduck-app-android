package org.ntust.app.tigerduck.ui.screen.classtable.clubs

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.emptyFlow
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.clubs.ClubEdits
import org.ntust.app.tigerduck.clubs.ClubFeeds
import org.ntust.app.tigerduck.clubs.CountedClubStores
import org.ntust.app.tigerduck.data.preferences.UiLanguageMonitor
import org.ntust.app.tigerduck.push.ClubSubscriptionsSyncer
import org.ntust.app.tigerduck.util.bare
import org.ntust.app.tigerduck.util.set
import org.ntust.app.tigerduck.util.testSession

/** The class table's clubs over [counted]'s stores, signed in, with TigerSync off: an edit is kept and nothing is sent. */
internal fun testClubsViewModel(counted: CountedClubStores, scope: CoroutineScope): ClassTableClubsViewModel {
    val feeds = ClubFeeds(counted.stores, counted.io)
    val syncer = ClubSubscriptionsSyncer({ error("TigerSync is off") }, { counted.stores.subscriptions() }, { false }, scope)
    val sessions = bare<AccountSessions>().also { it.set("school", testSession()) }
    return ClassTableClubsViewModel(
        counted.stores, ClubEdits(counted.stores, syncer, feeds, scope), feeds, sessions, UiLanguageMonitor(emptyFlow(), 33),
    )
}
