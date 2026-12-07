package org.ntust.app.tigerduck.mail.sync

import android.app.Application
import android.content.Context
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.mail.FakeSchoolMailRepository
import org.ntust.app.tigerduck.mail.InMemoryMailStateStore
import org.ntust.app.tigerduck.mail.PendingSeenQueue
import org.ntust.app.tigerduck.mail.SchoolMailRepository
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The run that sends the read changes queued on the phone once the network is back (#840). */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
class PendingSeenWorkTest {
    private lateinit var context: Application
    private lateinit var workManager: WorkManager

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        workManager = WorkManager.getInstance(context)
    }

    private fun runs(): List<WorkInfo> = workManager.getWorkInfosForUniqueWork(WorkManagerPendingSeenScheduler.NAME).get()

    @Test
    fun `a run waits for the network, and marks made offline queue one at most`() {
        val scheduler = WorkManagerPendingSeenScheduler(context)

        repeat(3) { scheduler.request() }

        // One run asked for, and none after it until it starts: no chain of runs that find the queue empty.
        val live = runs().filter { it.state != WorkInfo.State.CANCELLED }
        assertEquals(listOf(WorkInfo.State.ENQUEUED), live.map { it.state })
        assertEquals(NetworkType.CONNECTED, live.single().constraints.requiredNetworkType)
    }

    @Test
    fun `a sign-out's cancel leaves no run waiting`() {
        val scheduler = WorkManagerPendingSeenScheduler(context)
        scheduler.request()

        scheduler.cancel()

        assertEquals(emptyList<WorkInfo.State>(), runs().map { it.state }.filter { it != WorkInfo.State.CANCELLED })
    }

    /** [left]: what the repository says of the queue after its try. */
    private fun worker(left: Boolean) = TestListenableWorkerBuilder<PendingSeenWorker>(context)
        .setWorkerFactory(object : WorkerFactory() {
            override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker {
                val repository = object : SchoolMailRepository by FakeSchoolMailRepository() {
                    override suspend fun sendPendingSeen() = left
                }
                return PendingSeenWorker(appContext, workerParameters, repository, InMemoryMailStateStore())
            }
        })
        .build()

    @Test
    fun `a run that left changes for a later try tries again, and one that did not ends`() = runBlocking {
        assertEquals(ListenableWorker.Result.retry(), worker(left = true).doWork())
        assertEquals(ListenableWorker.Result.success(), worker(left = false).doWork())
    }

    /**
     * A run whose send throws something no mail error describes, over [state]: never FAILED, which
     * would leave the queue with no run.
     */
    private fun throwingWorker(state: InMemoryMailStateStore) = TestListenableWorkerBuilder<PendingSeenWorker>(context)
        .setWorkerFactory(object : WorkerFactory() {
            override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker {
                val repository = object : SchoolMailRepository by FakeSchoolMailRepository() {
                    override suspend fun sendPendingSeen(): Boolean = throw IllegalStateException("not a mail error")
                }
                return PendingSeenWorker(appContext, workerParameters, repository, state)
            }
        })
        .build()

    @Test
    fun `a run whose send throws tries again while anything is queued, and ends when nothing is`() = runBlocking {
        val queued = InMemoryMailStateStore()
        PendingSeenQueue(queued).add("b10000001@mail.ntust.edu.tw", queued.clears, "INBOX", 1, listOf(1L), seen = true)

        assertEquals(ListenableWorker.Result.retry(), runCatching { throwingWorker(queued).doWork() }.getOrNull())
        assertEquals(ListenableWorker.Result.success(), runCatching { throwingWorker(InMemoryMailStateStore()).doWork() }.getOrNull())
    }

    @Test
    fun `a request after a sign-out's cancel schedules a fresh run`() {
        val scheduler = WorkManagerPendingSeenScheduler(context)
        scheduler.request()
        scheduler.cancel()

        scheduler.request()

        assertEquals(listOf(WorkInfo.State.ENQUEUED), runs().map { it.state }.filter { it != WorkInfo.State.CANCELLED })
    }
}
