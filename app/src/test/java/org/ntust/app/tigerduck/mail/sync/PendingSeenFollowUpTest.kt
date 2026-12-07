package org.ntust.app.tigerduck.mail.sync

import android.app.Application
import android.content.Context
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.mail.FakeSchoolMailRepository
import org.ntust.app.tigerduck.mail.InMemoryMailStateStore
import org.ntust.app.tigerduck.mail.SchoolMailRepository
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * A mark made while the run that sends the queue is under way, past its look at the queue, whose
 * own send then fails, still gets a run once the network is back (#840).
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
class PendingSeenFollowUpTest {
    private lateinit var context: Application
    private lateinit var workManager: WorkManager
    private lateinit var scheduler: WorkManagerPendingSeenScheduler

    private val runThread = Executors.newSingleThreadExecutor()
    private val pastItsLook = CountDownLatch(1)
    private val finish = CompletableDeferred<Unit>()

    /** Set, the first run's send throws, once let end, something no mail error describes. */
    @Volatile private var firstThrows = false
    private val sends = AtomicInteger()

    /** A queue whose first send has looked and found nothing, and holds until the test lets it end; later ones end at once. */
    private val repository = object : SchoolMailRepository by FakeSchoolMailRepository() {
        override suspend fun sendPendingSeen(): Boolean {
            if (sends.incrementAndGet() > 1) return false
            pastItsLook.countDown()
            finish.await()
            if (firstThrows) throw IllegalStateException("not a mail error")
            return false
        }
    }

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        scheduler = WorkManagerPendingSeenScheduler(context)
        val factory = object : WorkerFactory() {
            override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker =
                PendingSeenWorker(appContext, workerParameters, repository, InMemoryMailStateStore())
        }
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(runThread).setWorkerFactory(factory).build())
        workManager = WorkManager.getInstance(context)
    }

    @After
    fun tearDown() {
        finish.complete(Unit)
        runThread.shutdown()
    }

    private fun runs(): List<WorkInfo> = workManager.getWorkInfosForUniqueWork(WorkManagerPendingSeenScheduler.NAME).get()

    @Test
    fun `a mark whose send fails as the run ends gets a run after it`() {
        scheduler.request()
        val first = runs().single().id
        WorkManagerTestInitHelper.getTestDriver(context)!!.setAllConstraintsMet(first)
        assertTrue("the run never started", pastItsLook.await(30, TimeUnit.SECONDS))

        // A mark comes, and its own send fails: it asks again. So does another's: one run after it is enough.
        scheduler.request()
        scheduler.request()
        finish.complete(Unit)

        val deadline = System.currentTimeMillis() + 30_000
        while (runs().single { it.id == first }.state != WorkInfo.State.SUCCEEDED && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertTrue(runs().single { it.id == first }.state == WorkInfo.State.SUCCEEDED)
        assertEquals(
            "one run is waiting to send the marks",
            1, runs().count { it.id != first && (it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED) },
        )
    }

    /**
     * A run under way whose send throws, with a run already appended after it for a mark: however
     * the two end, a request after them leaves a run waiting to send the queue.
     */
    @Test
    fun `a request after a run whose send threw leaves a run waiting`() {
        scheduler.request()
        val first = runs().single().id
        WorkManagerTestInitHelper.getTestDriver(context)!!.setAllConstraintsMet(first)
        assertTrue("the run never started", pastItsLook.await(30, TimeUnit.SECONDS))
        scheduler.request()
        firstThrows = true
        finish.complete(Unit)
        val deadline = System.currentTimeMillis() + 30_000
        while (!runs().single { it.id == first }.state.isFinished && System.currentTimeMillis() < deadline) Thread.sleep(20)

        scheduler.request()

        assertTrue(
            "a run is waiting to send the queue",
            runs().any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED },
        )
    }
}
