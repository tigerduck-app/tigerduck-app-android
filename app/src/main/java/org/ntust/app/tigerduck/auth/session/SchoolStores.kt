package org.ntust.app.tigerduck.auth.session

import org.ntust.app.tigerduck.auth.StoredPasswordLatch
import org.ntust.app.tigerduck.clubs.ClubActivities
import org.ntust.app.tigerduck.clubs.ClubSubscriptions
import org.ntust.app.tigerduck.coursechanges.CourseChangeStore
import org.ntust.app.tigerduck.crash.CrashReports
import org.ntust.app.tigerduck.data.BulletinReadStateStore
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.evaluation.EvaluationMemory
import org.ntust.app.tigerduck.inbox.InboxStore
import org.ntust.app.tigerduck.penpal.PenPalLinkStore
import org.ntust.app.tigerduck.penpal.PenPalPreferences
import org.ntust.app.tigerduck.penpal.PenPalRefresh
import org.ntust.app.tigerduck.penpal.PenPalRequestStore
import org.ntust.app.tigerduck.penpal.PenPalsPageOrder
import org.ntust.app.tigerduck.sync.outbox.Outbox
import javax.inject.Inject

/**
 * The school account's stores, in the order its sign-out clears them: the one list of them. Each
 * comes through a `dagger.Lazy` and is built only when a list is read, at a sign-out, so a store
 * nothing in this process has used is cleared all the same, and a store may depend on what signs
 * out without a cycle.
 *
 * `AccountStateInventoryTest` fails on an [AccountScoped] or [LateAccountScoped] type on no list
 * here, and on a school row whose clearer nothing the school's sign-out runs reaches.
 */
class SchoolStores @Inject constructor(
    private val bulletinReadStateStore: dagger.Lazy<BulletinReadStateStore>,
    private val prefs: dagger.Lazy<AppPreferences>,
    private val storedPasswordLatch: dagger.Lazy<StoredPasswordLatch>,
    private val clubSubscriptions: dagger.Lazy<ClubSubscriptions>,
    private val clubActivities: dagger.Lazy<ClubActivities>,
    private val courseChanges: dagger.Lazy<CourseChangeStore>,
    private val penPalPreferences: dagger.Lazy<PenPalPreferences>,
    private val penPalRefresh: dagger.Lazy<PenPalRefresh>,
    private val importedClassTables: dagger.Lazy<ImportedClassTableStore>,
    private val outbox: dagger.Lazy<Outbox>,
    private val dataCache: dagger.Lazy<DataCache>,
    private val crashReports: dagger.Lazy<CrashReports>,
    private val courseEvaluations: dagger.Lazy<EvaluationMemory>,
    private val penPalsPageOrder: dagger.Lazy<PenPalsPageOrder>,
    private val penPalRequests: dagger.Lazy<PenPalRequestStore>,
    private val penPalLink: dagger.Lazy<PenPalLinkStore>,
    private val inbox: dagger.Lazy<InboxStore>,
) {
    /**
     * Cleared at once, each a step of its own, before the account shows as signed out: the club
     * subscriptions with their unsent mark, the club feed fetched for them, the course changes of
     * the account's class tables with the request out, the `pen_pals` document with its unsent mark,
     * the pen pals' assignments held in memory, and the crash reports not sent yet
     * (none on F-Droid), which the next start's owed sign-out clears before they start, and the
     * course evaluation's last check and unsure courses; then the order of the pen pals page, the
     * pen pal requests, the student's own pairing link and the notifications page's list.
     */
    val atOnce: List<AccountScoped>
        get() = listOf(bulletinReadStateStore.get(), prefs.get(), storedPasswordLatch.get(), clubSubscriptions.get(),
            clubActivities.get(), courseChanges.get(), penPalPreferences.get(), penPalRefresh.get(), crashReports.get(),
            courseEvaluations.get(), penPalsPageOrder.get(), penPalRequests.get(), penPalLink.get(), inbox.get())

    /**
     * Cleared after, one by one, on the application scope; the widgets are drawn again once they are
     * done. The outbox forgets what it holds in memory before DataCache takes the queues' files.
     */
    val late: List<LateAccountScoped>
        get() = listOf(importedClassTables.get(), outbox.get(), dataCache.get())
}
