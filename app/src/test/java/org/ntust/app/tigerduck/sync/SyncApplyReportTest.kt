package org.ntust.app.tigerduck.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.push.PushApiException
import org.ntust.app.tigerduck.push.UnreadableSyncAnswerException
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.json.JSONException
import java.io.IOException

/**
 * What the backend hears of each sync answer (`POST /v4/sync/applied`), as iOS's
 * `SyncApplyReport`: the codes the portal groups both apps by, and the 10-minute hold on the
 * same result again, per sign-in.
 */
class SyncApplyReportTest {

    private val school = SignInSeries()
    private var clock = 1_000_000L

    /** Each report sent, as its code (null for applied) and the sign-in it went under. */
    private val posted = mutableListOf<Pair<String?, SignIn>>()
    private var postFails: Exception? = null

    /** When set, the next POST goes out (it is in [posted]) and lands only once this completes. */
    private var stall: CompletableDeferred<Unit>? = null

    private val report = SyncApplyReport(
        post = { code, signIn ->
            posted += code to signIn
            stall?.let {
                stall = null
                it.await()
            }
            postFails?.let { throw it }
        },
        // Runs each report at once, up to its first suspension.
        scope = CoroutineScope(Dispatchers.Unconfined),
        now = { clock },
    )

    private val codes get() = posted.map { it.first }

    @Test
    fun `an answer applied is reported with no code`() {
        report.applied(school.current)

        assertEquals(listOf<String?>(null), codes)
        assertEquals(school.current, posted.single().second)
    }

    @Test
    fun `the codes are iOS's`() {
        val unreadable = UnreadableSyncAnswerException(JSONException("made up"))
        assertEquals("decode", SyncApplyReport.code(unreadable, afterRead = false))
        assertEquals("decode", SyncApplyReport.code(unreadable, afterRead = true))
        assertEquals("apply", SyncApplyReport.code(IllegalStateException("made up"), afterRead = true))
        assertEquals("apply", SyncApplyReport.code(PushApiException("made up", 500), afterRead = true))
        // A lost connection after the read, and any failure before one, is the next sync's to retry.
        assertNull(SyncApplyReport.code(IOException("reset"), afterRead = true))
        assertNull(SyncApplyReport.code(IOException("reset"), afterRead = false))
        assertNull(SyncApplyReport.code(PushApiException("made up", 500), afterRead = false))
        assertNull(SyncApplyReport.code(NotSignedInException(), afterRead = false))
        for (code in listOf("decode", "apply", "settings")) {
            assertTrue(code, Regex("[a-z0-9_.-]{1,64}").matches(code))
        }
    }

    @Test
    fun `a failure is reported by its code, and one with none is not reported`() {
        report.failed(UnreadableSyncAnswerException(JSONException("made up")), afterRead = false, school.current)
        report.failed(IOException("reset"), afterRead = true, school.current)
        report.failed(PushApiException("made up", 503), afterRead = false, school.current)

        assertEquals(listOf<String?>("decode"), codes)
    }

    @Test
    fun `the same result again within ten minutes is not sent, and after them it is`() {
        report.applied(school.current)
        clock += SyncApplyReport.REPEAT_AFTER_MS - 1
        report.applied(school.current)
        assertEquals(1, posted.size)

        clock += 1
        report.applied(school.current)
        assertEquals(2, posted.size)
    }

    @Test
    fun `another result goes at once, and the hold follows the last one sent`() {
        report.applied(school.current)
        report.failed(IllegalStateException("made up"), afterRead = true, school.current)
        report.applied(school.current)

        assertEquals(listOf(null, "apply", null), codes)
    }

    @Test
    fun `a report refused or lost is dropped, never sent again within the hold`() {
        postFails = PushApiException("too_many_sync_reports", 429)
        report.applied(school.current)
        postFails = null
        report.applied(school.current)

        assertEquals(1, posted.size)
    }

    @Test
    fun `the hold is the sign-in's, and the next one reports at once`() {
        report.applied(school.current)
        school.end()
        school.open()
        report.applied(school.current)

        assertEquals(2, posted.size)
        assertEquals(school.current, posted.last().second)
    }

    @Test
    fun `nothing is reported for a sign-in that has ended`() {
        val departed = school.current
        school.end()

        report.applied(departed)
        report.failed(IllegalStateException("made up"), afterRead = true, departed)
        report.afterSettings(report.reserve(departed)) { true }

        assertEquals(emptyList<String?>(), codes)
    }

    @Test
    fun `after a snapshot, the report waits for the settings, and says settings when they were not taken`() {
        val settled = CompletableDeferred<Boolean>()
        report.afterSettings(report.reserve(school.current)) { settled.await() }
        assertEquals("nothing before the settings settle", emptyList<String?>(), codes)

        settled.complete(false)
        assertEquals(listOf<String?>("settings"), codes)

        report.afterSettings(report.reserve(school.current)) { true }
        assertEquals(listOf("settings", null), codes)
    }

    /**
     * One POST at a time, in the order the reports were made: a `decode` whose POST stalls, then a
     * full sync that recovered, reach the backend in that order, as nothing on the wire orders them.
     */
    @Test
    fun `a report waits for the one ahead of it, so a stale failure never lands after a recovery`() {
        val landed = CompletableDeferred<Unit>()
        stall = landed
        report.failed(UnreadableSyncAnswerException(JSONException("made up")), afterRead = false, school.current)
        report.applied(school.current)
        assertEquals("the applied report waits for the stalled one", listOf<String?>("decode"), codes)

        landed.complete(Unit)
        assertEquals(listOf("decode", null), codes)
    }

    /**
     * A snapshot's report takes its place when the snapshot is applied, not when its settings
     * settle: a newer answer that failed meanwhile is the latest, and the portal keeps showing it.
     */
    @Test
    fun `a snapshot whose settings settle after a newer failure is not reported over it`() {
        val settled = CompletableDeferred<Boolean>()
        report.afterSettings(report.reserve(school.current)) { settled.await() }
        report.failed(UnreadableSyncAnswerException(JSONException("made up")), afterRead = false, school.current)
        assertEquals(listOf<String?>("decode"), codes)

        settled.complete(true)
        assertEquals("the newer failure stays the last word", listOf<String?>("decode"), codes)
    }

    @Test
    fun `of two snapshots, the older one settling last is not reported over the newer`() {
        val older = CompletableDeferred<Boolean>()
        report.afterSettings(report.reserve(school.current)) { older.await() }
        report.afterSettings(report.reserve(school.current)) { false }
        assertEquals(listOf<String?>("settings"), codes)

        older.complete(true)
        assertEquals(listOf<String?>("settings"), codes)
    }

    @Test
    fun `a snapshot settling with nothing newer made is still reported`() {
        val settled = CompletableDeferred<Boolean>()
        report.failed(UnreadableSyncAnswerException(JSONException("made up")), afterRead = false, school.current)
        report.afterSettings(report.reserve(school.current)) { settled.await() }
        settled.complete(true)
        assertEquals(listOf("decode", null), codes)
    }

    @Test
    fun `a report queued behind a stalled one is dropped for a newer snapshot still settling`() {
        val landed = CompletableDeferred<Unit>()
        stall = landed
        report.failed(UnreadableSyncAnswerException(JSONException("made up")), afterRead = false, school.current)
        report.applied(school.current)
        val settled = CompletableDeferred<Boolean>()
        report.afterSettings(report.reserve(school.current)) { settled.await() }

        landed.complete(Unit)
        assertEquals("the queued applied is older than the snapshot settling", listOf<String?>("decode"), codes)
        settled.complete(false)
        assertEquals(listOf("decode", "settings"), codes)
    }

    @Test
    fun `a report left queued by a cancelled sender goes with the next report, even one held`() {
        val landed = CompletableDeferred<Unit>()
        stall = landed
        report.failed(UnreadableSyncAnswerException(JSONException("made up")), afterRead = false, school.current)
        report.applied(school.current)
        postFails = CancellationException("made up")
        landed.complete(Unit)
        postFails = null
        assertEquals("the applied waits, its sender gone", listOf<String?>("decode"), codes)

        report.applied(school.current)
        assertEquals("the same result again is held, and the queued one goes", listOf("decode", null), codes)
    }

    @Test
    fun `a report still waiting is dropped for a newer one of the same sign-in`() {
        val landed = CompletableDeferred<Unit>()
        stall = landed
        report.applied(school.current)
        clock += SyncApplyReport.REPEAT_AFTER_MS
        report.failed(UnreadableSyncAnswerException(JSONException("made up")), afterRead = false, school.current)
        report.failed(IllegalStateException("made up"), afterRead = true, school.current)

        landed.complete(Unit)
        assertEquals("the backend hears the first, then the latest", listOf(null, "apply"), codes)
    }

    @Test
    fun `a report of a sign-in that ended while it waited is not sent, and the next one goes`() {
        val landed = CompletableDeferred<Unit>()
        stall = landed
        report.applied(school.current)
        report.failed(IllegalStateException("made up"), afterRead = true, school.current)
        school.end()
        school.open()
        report.failed(IllegalStateException("made up"), afterRead = true, school.current)

        landed.complete(Unit)
        assertEquals(listOf(null, "apply"), codes)
        assertEquals("the second went under the next sign-in", school.current, posted.last().second)
    }

    @Test
    fun `a failed POST does not stop the ones after it`() {
        postFails = PushApiException("too_many_sync_reports", 429)
        report.applied(school.current)
        postFails = null
        report.failed(IllegalStateException("made up"), afterRead = true, school.current)

        assertEquals(listOf(null, "apply"), codes)
    }
}
