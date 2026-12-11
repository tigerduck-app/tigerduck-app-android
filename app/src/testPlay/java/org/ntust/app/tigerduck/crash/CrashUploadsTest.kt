package org.ntust.app.tigerduck.crash

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.auth.NotSignedInException
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.util.testSignIn
import java.io.File
import java.io.IOException

/**
 * Sending the reports kept on the phone, as iOS's `CrashReportUploads`: none before onboarding;
 * signed in with the session, each naming the account of its launch; signed out with the device's
 * anonymous registration, naming none, and not at all without a secret. Only a body the backend
 * cannot read (413, 422) drops them; every other failure keeps them for the next try.
 */
class CrashUploadsTest {

    @get:Rule
    val folder = TemporaryFolder()

    private var now = NOW
    private val store by lazy { PendingCrashReports(File(folder.root, "crash_reports")) { now } }
    private val signIn = testSignIn()

    private var onboarded = true
    private var signedIn = true
    private var secret: String? = FAKE_SECRET

    private val sent = mutableListOf<Upload>()
    private var answer: () -> Int = { 204 }

    private data class Upload(val signIn: SignIn?, val deviceId: String?, val secret: String?, val reports: List<CrashReport>)

    private val sender = object : CrashSender {
        override suspend fun signedIn(reports: List<CrashReport>, signIn: SignIn): Int {
            sent += Upload(signIn, null, null, reports)
            return answer()
        }

        override suspend fun anonymous(deviceId: String, secret: String, reports: List<CrashReport>): Int {
            sent += Upload(null, deviceId, secret, reports)
            return answer()
        }
    }

    private fun uploads(sender: CrashSender = this.sender) =
        CrashUploads(store, sender, { onboarded }, { signedIn }, { DEVICE_ID }, { secret })

    private val facts = DeviceFacts(appVersion = "4.1.1", appBuild = "32", osVersion = "14", model = "Google Pixel 8")

    private fun report(id: Int, at: Long = NOW, userId: String? = USER) = CrashReport.of(
        id = "report-%04d".format(id),
        userId = userId,
        source = CrashReport.Source.UNCAUGHT_HANDLER,
        facts = facts,
        exceptionType = "java.lang.IllegalStateException",
        occurredAtMs = at,
        frames = listOf(CrashFrame("a.B", "c")),
    )!!

    @Test
    fun `nothing is sent before onboarding, and all of it after`() = runTest {
        store.add(listOf(report(1)))
        onboarded = false

        uploads().send(signIn)
        assertTrue(sent.isEmpty())
        assertEquals(1, store.pending().size)

        onboarded = true
        uploads().send(signIn)
        assertEquals(listOf(report(1)), sent.single().reports)
    }

    @Test
    fun `signed in, they go with the session, each naming its account, and are forgotten once taken`() = runTest {
        store.add(listOf(report(1), report(2)))

        uploads().send(signIn)

        val upload = sent.single()
        assertTrue(upload.signIn === signIn)
        assertEquals(listOf(USER, USER), upload.reports.map { it.userId })
        assertTrue(store.pending().isEmpty())
    }

    @Test
    fun `signed out, they go with the device's id and secret and name no account`() = runTest {
        signedIn = false
        store.add(listOf(report(1, userId = null)))

        uploads().send(signIn)

        val upload = sent.single()
        assertEquals(DEVICE_ID, upload.deviceId)
        assertEquals(FAKE_SECRET, upload.secret)
        assertEquals(listOf(null), upload.reports.map { it.userId })
        assertTrue(store.pending().isEmpty())
    }

    @Test
    fun `a report naming an account goes only with a session, never with the device's secret`() = runTest {
        // As between a sign-out and its clearing of them: the departing account's stay behind.
        signedIn = false
        store.add(listOf(report(1), report(2, userId = null)))

        uploads().send(signIn)

        assertEquals(listOf(report(2, userId = null)), sent.single().reports)
        assertEquals(listOf(report(1)), store.pending())

        signedIn = true
        uploads().send(signIn)
        assertEquals(listOf(report(1)), sent.last().reports)
        assertTrue(store.pending().isEmpty())
    }

    @Test
    fun `signed out with no secret bound, nothing is sent and they stay`() = runTest {
        signedIn = false
        secret = null
        store.add(listOf(report(1, userId = null)))

        uploads().send(signIn)

        assertTrue(sent.isEmpty())
        assertEquals(1, store.pending().size)
    }

    @Test
    fun `a secret that cannot be read sends nothing and keeps them`() = runTest {
        signedIn = false
        store.add(listOf(report(1, userId = null)))
        val unreadable = CrashUploads(store, sender, { true }, { false }, { DEVICE_ID }, { throw IllegalStateException("keystore") })

        unreadable.send(signIn)

        assertTrue(sent.isEmpty())
        assertEquals(1, store.pending().size)
    }

    @Test
    fun `only a body the backend cannot read drops them`() = runTest {
        for (status in listOf(400, 401, 403, 404, 410, 429, 500, 503)) {
            store.add(listOf(report(status)))
            answer = { status }
            uploads().send(signIn)
            assertEquals("kept after $status", 1, store.pending().size)
            store.clear()
        }
        for (status in listOf(413, 422)) {
            store.add(listOf(report(status)))
            answer = { status }
            uploads().send(signIn)
            assertTrue("dropped after $status", store.pending().isEmpty())
        }
    }

    @Test
    fun `no answer, or no session to send with, keeps them`() = runTest {
        store.add(listOf(report(1)))
        answer = { throw IOException("offline") }
        uploads().send(signIn)
        assertEquals(1, store.pending().size)

        answer = { throw NotSignedInException() }
        uploads().send(signIn)
        assertEquals(1, store.pending().size)
    }

    @Test
    fun `one upload a send, and none with nothing waiting`() = runTest {
        uploads().send(signIn)
        assertTrue(sent.isEmpty())

        store.add(listOf(report(1)))
        answer = { 500 }
        uploads().send(signIn)
        assertEquals("a failure is not tried again at once", 1, sent.size)
    }

    @Test
    fun `reports kept while one upload is out go in the next, in the same send`() = runTest {
        store.add(listOf(report(1)))
        val uploads = uploads(object : CrashSender by sender {
            override suspend fun signedIn(reports: List<CrashReport>, signIn: SignIn): Int {
                if (sent.isEmpty()) store.add(listOf(report(2)))
                return sender.signedIn(reports, signIn)
            }
        })

        uploads.send(signIn)

        assertEquals(listOf(listOf(report(1)), listOf(report(2))), sent.map { it.reports })
        assertTrue(store.pending().isEmpty())
    }

    @Test
    fun `a second send while one is out sends nothing of its own`() = runTest {
        store.add(listOf(report(1)))
        val release = CompletableDeferred<Unit>()
        val uploads = uploads(object : CrashSender by sender {
            override suspend fun signedIn(reports: List<CrashReport>, signIn: SignIn): Int {
                release.await()
                return sender.signedIn(reports, signIn)
            }
        })

        val first = async { uploads.send(signIn) }
        testScheduler.runCurrent()
        uploads.send(signIn)
        release.complete(Unit)
        first.await()

        assertEquals(1, sent.size)
    }

    /**
     * The store's next write of its list fails, as on a full disk: a folder where the write's
     * temporary file goes. Taken away by [unblock].
     */
    private fun blockWrites() = assertTrue(File(folder.root, "crash_reports/pending.json.tmp").mkdirs())

    private fun unblock() = assertTrue(File(folder.root, "crash_reports/pending.json.tmp").deleteRecursively())

    @Test
    fun `a store that cannot forget what was taken keeps it for the next send, and the send does not throw`() = runTest {
        // Signed out, the account's report stays and the anonymous one goes: forgetting it rewrites the list.
        signedIn = false
        store.add(listOf(report(1), report(2, userId = null)))
        blockWrites()

        uploads().send(signIn)

        assertEquals(listOf(report(2, userId = null)), sent.single().reports)
        unblock()
        assertEquals("kept for the next send", listOf(report(1), report(2, userId = null)), store.pending())
    }

    @Test
    fun `a store that cannot drop a report past the backend's year sends nothing this time, and the send does not throw`() = runTest {
        store.add(listOf(report(1, at = NOW - 364 * DAY), report(2)))
        now = NOW + 2 * DAY
        blockWrites()

        uploads().send(signIn)

        assertTrue(sent.isEmpty())
        unblock()
        uploads().send(signIn)
        assertEquals(listOf(report(2)), sent.single().reports)
    }

    private companion object {
        const val NOW = 1_796_169_600_000L
        const val DAY = 24 * 60 * 60 * 1000L
        const val USER = "3f2504e0-4f89-11d3-9a0c-0305e82c3301"
        const val DEVICE_ID = "00000000-0000-5000-8000-000000000000"

        /** Not a secret: the shape the backend takes, 43 base64url characters, and nothing more. */
        const val FAKE_SECRET = "FAKE-device-secret-for-tests-only-xxxxxxxxx"
    }
}
