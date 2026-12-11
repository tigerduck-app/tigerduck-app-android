package org.ntust.app.tigerduck.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.push.BackendSyncResult
import org.ntust.app.tigerduck.push.PushApiException
import org.ntust.app.tigerduck.push.UnreadableSyncAnswerException
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.sync.reconcile.Reconciler
import java.io.IOException

/**
 * What a full sync tells the backend of its snapshot (`POST /v4/sync/applied`), in either mode:
 * applied once the settings after it settle, `settings` when they were not taken, `decode` for a
 * snapshot that could not be read, `apply` for one read and not applied, and nothing for a lost
 * connection, a pass that did not run, or one past its sign-in.
 */
class SynchronizerApplyReportTest {

    private val school = SignInSeries()
    private val policy = SyncPolicy(
        cloudSync = true, flavorSyncs = true, switchedOn = SyncCategory.entries.toSet(), held = emptySet(),
    )
    private val result = BackendSyncResult(
        ignoredIds = emptySet(), completedIds = emptySet(), courseOverrides = emptyList(), serverCourseNos = emptySet(), currentRevision = 1,
    )

    private var mayRun = true
    private var fetchThrows: Exception? = null
    private var stepThrows: Exception? = null

    /** Runs inside the fetch, as its answer comes back: a sign-out mid-pass. */
    private var duringFetch: () -> Unit = {}
    private var settingsTaken = true
    private val log = mutableListOf<String>()

    /** Each report sent, as its code: null for applied. */
    private val posted = mutableListOf<String?>()

    private val report = SyncApplyReport(
        post = { code, _ -> posted += code },
        scope = CoroutineScope(Dispatchers.Unconfined),
        now = { 0L },
    )

    private inner class Steps : PassSteps {
        override suspend fun mayRun() = mayRun
        override fun beginCourseSync() = DataCache.CourseSync(0L) { 0L }
        override fun endCourseSync(courseSync: DataCache.CourseSync) = Unit
        override suspend fun stampDeletes() = 0L
        override suspend fun fetch(signIn: SignIn, courseSync: DataCache.CourseSync): BackendSyncResult {
            duringFetch()
            fetchThrows?.let { throw it }
            return result
        }
        override suspend fun listed(result: BackendSyncResult, signIn: SignIn) = Unit
        override fun policy() = policy
        override fun recordTaken(pass: SyncPass, took: Set<String>) = Unit
        override fun noteRevision(pass: SyncPass) = Unit
        override fun notePull(pass: SyncPass) = Unit
        override fun synced() = Unit
        override fun afterSync(pass: SyncPass): suspend () -> Boolean {
            log += "after-steps"
            return {
                log += "settings settled"
                settingsTaken
            }
        }
        override fun failed() = Unit
    }

    private val step = object : Reconciler {
        override suspend fun reconcile(pass: SyncPass): Boolean {
            stepThrows?.let { throw it }
            return true
        }
    }

    private val synchronizer = Synchronizer(
        drain = {},
        foreground = Steps(),
        background = Steps(),
        marks = step,
        ignores = step,
        overrides = step,
        holidays = step,
        roster = step,
        report = report,
    )

    private fun sync(mode: SyncMode = SyncMode.FOREGROUND, afterSync: suspend (SyncPass) -> Unit = {}) = runBlocking {
        synchronizer.sync(mode, school.current, afterSync = afterSync)
    }

    @Test
    fun `a pass that lands reports applied once the steps after it, the caller's too, and the settings are done`() {
        for (mode in SyncMode.entries) {
            log.clear()
            posted.clear()
            // Past the hold on the same result again: each mode's pass reports.
            school.end()
            school.open()

            assertEquals(SyncOutcome.SYNCED, sync(mode) { log += "caller's after-steps" })
            assertEquals(listOf<String?>(null), posted)
            assertEquals(listOf("after-steps", "caller's after-steps", "settings settled"), log)
        }
    }

    /**
     * A pass lets the next one start as it lands, before its caller's steps after it and its
     * settings: a newer pass that fails meanwhile is the latest, and the older pass's report, which
     * took its place as it landed, is not sent over it.
     */
    @Test
    fun `a pass whose steps after it outlast a newer failed pass is not reported over it`() = runBlocking {
        val callerDone = CompletableDeferred<Unit>()
        val older = launch(start = CoroutineStart.UNDISPATCHED) {
            synchronizer.sync(SyncMode.BACKGROUND, school.current, afterSync = { callerDone.await() })
        }
        fetchThrows = UnreadableSyncAnswerException(JSONException("made up"))
        assertEquals(SyncOutcome.FAILED, synchronizer.sync(SyncMode.FOREGROUND, school.current))
        assertEquals(listOf<String?>("decode"), posted)

        callerDone.complete(Unit)
        older.join()
        assertEquals("the newer failure stays the last word", listOf<String?>("decode"), posted)
    }

    @Test
    fun `settings that were not taken report settings`() {
        settingsTaken = false

        assertEquals(SyncOutcome.SYNCED, sync())
        assertEquals(listOf<String?>("settings"), posted)
    }

    @Test
    fun `a snapshot that could not be read reports decode`() {
        fetchThrows = UnreadableSyncAnswerException(JSONException("made up"))

        assertEquals(SyncOutcome.FAILED, sync())
        assertEquals(listOf<String?>("decode"), posted)
    }

    @Test
    fun `a snapshot read and not applied reports apply, in either mode`() {
        stepThrows = IllegalStateException("made up")

        assertEquals(SyncOutcome.FAILED, sync())
        school.end()
        school.open()
        assertEquals(SyncOutcome.FAILED, sync(SyncMode.BACKGROUND))
        assertEquals(listOf("apply", "apply"), posted)
    }

    @Test
    fun `the caller's steps failing after the snapshot report apply`() {
        assertEquals(SyncOutcome.FAILED, sync(SyncMode.BACKGROUND) { throw IllegalStateException("made up") })
        assertEquals(listOf<String?>("apply"), posted)
    }

    @Test
    fun `a failure before the snapshot was read, or a lost connection after, reports nothing`() {
        fetchThrows = IOException("reset")
        assertEquals(SyncOutcome.FAILED, sync())
        fetchThrows = PushApiException("sync/full failed: HTTP 503", 503)
        assertEquals(SyncOutcome.FAILED, sync())
        fetchThrows = null
        stepThrows = IOException("reset")
        assertEquals(SyncOutcome.FAILED, sync())

        assertEquals(emptyList<String?>(), posted)
    }

    @Test
    fun `a pass that may not run, one past its sign-in, and one cut short report nothing`() {
        mayRun = false
        assertEquals(SyncOutcome.SKIPPED, sync())

        mayRun = true
        stepThrows = IllegalStateException("made up")
        val signIn = school.current
        fetchThrows = null
        val departed = runBlocking {
            synchronizer.sync(SyncMode.FOREGROUND, signIn.also { school.end() })
        }
        assertEquals(SyncOutcome.SKIPPED, departed)

        school.open()
        stepThrows = CancellationException("left Home")
        val _ = runCatching { sync() }

        assertEquals(emptyList<String?>(), posted)
    }

    /**
     * A sign-out while the pass runs, its sign-in current when the pass began: whatever the pass
     * came to says nothing of the next account's device, so nothing is reported, in either mode.
     */
    @Test
    fun `a sign-out mid-pass reports nothing, whether the pass then fails or lands`() {
        duringFetch = { school.end() }
        for (mode in SyncMode.entries) {
            school.open()
            // Read, then not applied: apply, but for the sign-in that left.
            stepThrows = IllegalStateException("made up")
            assertEquals(SyncOutcome.SKIPPED, sync(mode))

            // Not read: decode, but for the sign-in that left.
            school.open()
            stepThrows = null
            fetchThrows = UnreadableSyncAnswerException(JSONException("made up"))
            assertEquals(SyncOutcome.SKIPPED, sync(mode))

            // Landed: applied, but its sign-in has left by the time its settings settle.
            school.open()
            fetchThrows = null
            sync(mode)
        }

        assertEquals(emptyList<String?>(), posted)
    }
}
