package org.ntust.app.tigerduck.clubs

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.di.IoDispatcher
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The club stores, each built on [io] the first time it is asked for. Built, a store reads and
 * decodes its stored copy: the subscriptions, the whole school's activity feed, and the directory
 * with its sort. So nothing on the way to the first frame builds one on the main thread: not the
 * app's start, which holds [ClubFeeds], nor Home's sync and time machine. The school's sign-out and
 * the demo reach them through `dagger.Lazy` as well ([org.ntust.app.tigerduck.auth.session.SchoolStores]).
 */
@Singleton
class ClubStores @Inject constructor(
    private val subscriptions: dagger.Lazy<ClubSubscriptions>,
    private val activities: dagger.Lazy<ClubActivities>,
    private val directory: dagger.Lazy<ClubDirectory>,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    suspend fun subscriptions(): ClubSubscriptions = withContext(io) { subscriptions.get() }

    suspend fun activities(): ClubActivities = withContext(io) { activities.get() }

    suspend fun directory(): ClubDirectory = withContext(io) { directory.get() }
}
