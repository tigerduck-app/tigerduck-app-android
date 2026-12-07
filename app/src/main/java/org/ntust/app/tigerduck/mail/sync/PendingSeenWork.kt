package org.ntust.app.tigerduck.mail.sync

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import org.ntust.app.tigerduck.mail.SchoolMailRepository
import org.ntust.app.tigerduck.mail.store.MailStateStore
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Sends the read and unread changes queued on the phone once the network is back (#840). Thunderbird
 * sends its pending commands at the next sync or action, and on a connectivity change only through
 * its push reconnect (PushController). This run does it for every account: a mark made with no
 * network asks for it, and the run sends whatever is queued by the time it starts.
 */
interface PendingSeenScheduler {
    /**
     * A run once the phone is online that reads the queue after now: one waiting to start, or one
     * after the run under way, which may be past its look at the queue. Not for the main thread.
     */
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

@Singleton
class WorkManagerPendingSeenScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : PendingSeenScheduler {
    /**
     * Decided from WorkManager's own record of the run, read and acted on in one hold here, so two
     * marks of this process never both append: a run waiting to start reads the queue as it starts,
     * and is enough; one under way may be past its look at the queue, so one run goes after it, which
     * the next request finds waiting; with none waiting or under way, a run of its own. So there is
     * at most one run under way and one waiting. A request from another process that comes between
     * the read and the enqueue costs one run more at most, which finds the queue empty and ends.
     */
    @Synchronized
    override fun request() {
        val workManager = WorkManager.getInstance(context)
        val states = workManager.getWorkInfosForUniqueWork(NAME).get().map { it.state }
        if (states.any { it == WorkInfo.State.ENQUEUED || it == WorkInfo.State.BLOCKED }) return
        val policy = if (WorkInfo.State.RUNNING in states) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE
        val run = OneTimeWorkRequestBuilder<PendingSeenWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        workManager.enqueueUniqueWork(NAME, policy, run)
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
    private val state: MailStateStore,
) : CoroutineWorker(context, params) {
    /**
     * Never FAILED, which would leave the queue with no run to send it, nor stop a run appended
     * after this one: a send that throws, whatever it throws, tries again while anything is queued.
     * The send's last step is its own look at the queue: left with anything in it, the run tries
     * again too. Over when nothing is queued.
     */
    override suspend fun doWork(): Result {
        val left = try {
            repository.sendPendingSeen()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Only the class: a message here can carry account detail.
            Log.w(TAG, "send failed: ${e.javaClass.simpleName}")
            state.pendingSeen().isNotEmpty()
        }
        return if (left) Result.retry() else Result.success()
    }

    private companion object {
        const val TAG = "PendingSeenWorker"
    }
}
