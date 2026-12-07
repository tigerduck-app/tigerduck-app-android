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
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Sends the read and unread changes queued on the phone once the network is back (#840), as
 * Thunderbird retries its pending commands when connectivity returns: a mark made with no network
 * asks for it, and the run sends whatever is queued by the time it starts.
 */
interface PendingSeenScheduler {
    /**
     * A run once the phone is online that reads the queue after now: one waiting to start, or one
     * after the run under way, which may be past its look at the queue. Not for the main thread.
     */
    fun request()

    /** A run has started: what it reads of the queue is what any request before now asked for. */
    fun runStarted()

    /** No run any more, for a sign-out: the queue it would send went with it. */
    fun cancel()

    companion object {
        /** Asks for nothing, for a repository or an account in a test that is not about it. */
        val NONE: PendingSeenScheduler = object : PendingSeenScheduler {
            override fun request() = Unit

            override fun runStarted() = Unit

            override fun cancel() = Unit
        }
    }
}

@Singleton
class WorkManagerPendingSeenScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : PendingSeenScheduler {
    /**
     * Whether a run that reads the queue after the last request is queued already: one waiting to
     * start, or one appended after the run under way. Cleared as each run starts ([runStarted]), so
     * the requests made while it runs append one run after it, not one each.
     */
    private val asked = AtomicBoolean(false)

    override fun request() {
        if (!asked.compareAndSet(false, true)) return
        val run = OneTimeWorkRequestBuilder<PendingSeenWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        // APPEND_OR_REPLACE: after a run under way, which may be past its look at the queue and end
        // with a mark made meanwhile left in it; in place of one that failed or was cancelled; a new
        // run otherwise.
        try {
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, run)
        } catch (e: RuntimeException) {
            asked.set(false)
            throw e
        }
    }

    override fun runStarted() = asked.set(false)

    override fun cancel() {
        asked.set(false)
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
    private val scheduler: PendingSeenScheduler,
) : CoroutineWorker(context, params) {
    /**
     * A request from here on appends a run after this one. The send's last step is its look at the
     * queue: left with anything in it, the run tries again.
     */
    override suspend fun doWork(): Result {
        scheduler.runStarted()
        return if (repository.sendPendingSeen()) Result.retry() else Result.success()
    }
}
