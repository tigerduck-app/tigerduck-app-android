package org.ntust.app.tigerduck.mail.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import org.ntust.app.tigerduck.mail.SchoolMailRepository
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * Sends the read and unread changes queued on the phone once the network is back (#840), as
 * Thunderbird retries its pending commands when connectivity returns: a mark made with no network
 * asks for it, and the run sends whatever is queued by the time it starts.
 */
interface PendingSeenScheduler {
    /** A run once the phone is online, unless one is waiting or under way. Not for the main thread. */
    fun request()

    /** No run any more, for a sign-out: the queue it would send went with it. */
    fun cancel()

    companion object {
        /** Asks for nothing, for a repository or an account in a test that is not about it. */
        val NONE: PendingSeenScheduler = object : PendingSeenScheduler {
            override fun request() = Unit

            override fun cancel() = Unit
        }
    }
}

class WorkManagerPendingSeenScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : PendingSeenScheduler {
    override fun request() {
        val run = OneTimeWorkRequestBuilder<PendingSeenWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        // KEEP: one run at most, which reads the queue as it starts. Every mark asks, before any
        // send of it; a run that finds a mark made as it went tries again ([PendingSeenWorker]).
        WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, run)
    }

    override fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(NAME)
    }

    internal companion object {
        const val NAME = "school_mail_pending_seen"
    }
}

/**
 * One try at the queue, [SchoolMailRepository.sendPendingSeen]; again later while the server is out
 * of reach, or a mark made as it went is left. Over at once when nothing is queued.
 */
@HiltWorker
class PendingSeenWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val repository: SchoolMailRepository,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = if (repository.sendPendingSeen()) Result.retry() else Result.success()
}
