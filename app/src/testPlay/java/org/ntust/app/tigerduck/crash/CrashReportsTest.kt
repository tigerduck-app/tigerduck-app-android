package org.ntust.app.tigerduck.crash

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.util.JvmContext
import org.ntust.app.tigerduck.util.testSignIn
import java.io.File
import java.util.Base64

/**
 * The Play build's crash reports put together: the handler installed in front of the system's,
 * the account following the backend's token, what the last launches left taken up at the start,
 * sent once the wizard is done, and dropped at a sign-out.
 */
class CrashReportsTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val context = JvmContext()
    private val tokens = V3TokenStore(context.getSharedPreferences("credentials", 0))
    private val kept = mutableListOf<ByteArray?>()
    private val account = CrashAccount(DeviceFacts(appVersion = "4.1.1", appBuild = "32", osVersion = "14", model = "Google Pixel 8")) { kept += it }
    private val store by lazy { PendingCrashReports(File(folder.root, "crash_reports")) { NOW } }
    private val facts = DeviceFacts(appVersion = "4.1.1", appBuild = "32", osVersion = "14", model = "Google Pixel 8")
    private val exitPrefs = context.getSharedPreferences("crash_reports", 0)
    private var exits: List<PastExit> = emptyList()
    private var onboarded = true
    private val sent = mutableListOf<List<CrashReport>>()
    private val scope = CoroutineScope(SupervisorJob())
    private val systemHandler = Thread.getDefaultUncaughtExceptionHandler()

    private val sender = object : CrashSender {
        override suspend fun signedIn(reports: List<CrashReport>, signIn: SignIn): Int = 204.also { sent += reports }
        override suspend fun anonymous(deviceId: String, secret: String, reports: List<CrashReport>): Int = 204.also { sent += reports }
    }

    private val reports by lazy {
        CrashReports(
            tokens = tokens,
            account = account,
            store = store,
            exits = ExitInfos(exitPrefs, facts),
            uploads = CrashUploads(store, sender, { onboarded }, { true }, { "device" }, { null }),
            facts = facts,
            pastExits = { exits },
            clock = { NOW },
        )
    }

    @After
    fun tearDown() {
        Thread.setDefaultUncaughtExceptionHandler(systemHandler)
        scope.cancel()
    }

    private fun token(user: String): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        return "${encoder.encodeToString("{}".toByteArray())}.${encoder.encodeToString("""{"sub":"$user"}""".toByteArray())}.not-signed"
    }

    @Test
    fun `install puts the handler in front of the one there was`() {
        val before = Thread.UncaughtExceptionHandler { _, _ -> }
        Thread.setDefaultUncaughtExceptionHandler(before)

        reports.install()

        val installed = Thread.getDefaultUncaughtExceptionHandler()
        assertTrue(installed is UncaughtCrashHandler)
        assertSame(before, (installed as UncaughtCrashHandler).previous)
    }

    @Test
    fun `a second install adds no second handler, so a crash is recorded once`() {
        val before = Thread.UncaughtExceptionHandler { _, _ -> }
        Thread.setDefaultUncaughtExceptionHandler(before)

        reports.install()
        reports.install()

        val installed = Thread.getDefaultUncaughtExceptionHandler() as UncaughtCrashHandler
        assertSame(before, installed.previous)
        installed.uncaughtException(Thread.currentThread(), RuntimeException())
        store.takeUpUncaught()
        assertEquals(1, store.pending().size)
    }

    @Test
    fun `the account is the stored token's from install on, and follows each change`() {
        tokens.save(token(USER), "refresh", 0L)

        reports.install()
        assertEquals(USER, account.userId)

        tokens.save(token(OTHER), "refresh-2", 0L)
        assertEquals(OTHER, account.userId)
        tokens.clear()
        assertNull(account.userId)
        assertNull("the process keeps none either", CrashAccount.pastProcessOf(kept.last())!!.userId)
    }

    @Test
    fun `the start takes up what the last launches left, and sends it once the wizard is done`() = runBlocking {
        ExitInfos(exitPrefs, facts).reportsSince(emptyList())
        // The account the last launches had is still the one signed in.
        tokens.save(token(USER), "refresh", 0L)
        reports.install()
        exits = listOf(anr(USER))
        store.writeUncaught(throwableReport(RuntimeException(), facts, USER, NOW - 2000, "uncaught-0001")!!)
        onboarded = false

        reports.start(scope, testSignIn()).join()
        assertTrue("not before onboarding", sent.isEmpty())
        assertEquals(2, store.pending().size)

        onboarded = true
        reports.send(testSignIn())
        assertEquals(listOf("uncaught_handler", "exit_info"), sent.single().map { it.source.wire })
        assertTrue(store.pending().isEmpty())
    }

    /** An ANR of a past process of this build, which kept [userId] with itself. */
    private fun anr(userId: String?) = PastExit(PastExit.Kind.ANR, NOW - 1000, CrashAccount.summaryOf(facts, userId)) {
        "\"main\" prio=5\n  at a.B.c(B.java:1)\n".byteInputStream()
    }

    @Test
    fun `a sign-out drops what waits, and what the start takes up after it of the account that left`() = runBlocking {
        ExitInfos(exitPrefs, facts).reportsSince(emptyList())
        tokens.save(token(USER), "refresh", 0L)
        reports.install()
        store.writeUncaught(throwableReport(RuntimeException(), facts, USER, NOW - 2000, "uncaught-0001")!!)
        // The sign-out lands before the start takes up a past launch's ANR of the same account.
        exits = listOf(anr(USER), anr(null).let { PastExit(it.kind, NOW - 500, it.summary, it.trace) })
        tokens.clear()
        reports.forgetAccount()
        onboarded = false

        reports.start(scope, testSignIn()).join()

        assertEquals("only the signed-out launch's", listOf<String?>(null), store.pending().map { it.userId })
    }

    private companion object {
        const val NOW = 1_796_169_600_000L
        const val USER = "3f2504e0-4f89-11d3-9a0c-0305e82c3301"
        const val OTHER = "9a8b7c6d-1111-4222-8333-944455556666"
    }
}
