package org.ntust.app.tigerduck.clubs

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.di.IoDispatcher
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The club stores, each built on [io] the first time it is asked for, and handed back at once on
 * the caller's thread after. Built, a store reads and decodes its stored copy: the subscriptions,
 * the whole school's activity feed, and the directory with its sort. So nothing on the main thread
 * builds one: not the app's start, which holds [ClubFeeds], nor Home's sync and time machine, the
 * class table or the demo account. The school's sign-out and the demo's exit, which clear and show
 * them as one synchronous step, reach theirs through `dagger.Lazy` ([org.ntust.app.tigerduck.auth.session.SchoolStores]).
 */
@Singleton
class ClubStores @Inject constructor(
    subscriptions: dagger.Lazy<ClubSubscriptions>,
    activities: dagger.Lazy<ClubActivities>,
    directory: dagger.Lazy<ClubDirectory>,
    @IoDispatcher io: CoroutineDispatcher,
) {
    private val subscriptions = OffMain(subscriptions, io)
    private val activities = OffMain(activities, io)
    private val directory = OffMain(directory, io)

    suspend fun subscriptions(): ClubSubscriptions = subscriptions.get()

    suspend fun activities(): ClubActivities = activities.get()

    suspend fun directory(): ClubDirectory = directory.get()

    /** [store], built on [io] the first time, then handed back with no switch of thread. */
    private class OffMain<T : Any>(private val store: dagger.Lazy<T>, private val io: CoroutineDispatcher) {
        @Volatile
        private var built: T? = null

        suspend fun get(): T = built ?: withContext(io) { store.get() }.also { built = it }
    }
}
