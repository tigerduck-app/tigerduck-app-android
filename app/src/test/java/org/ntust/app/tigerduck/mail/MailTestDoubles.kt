package org.ntust.app.tigerduck.mail

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.mail.imap.SpecialFolder
import org.ntust.app.tigerduck.mail.model.MailAddress
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.model.MailFlags
import org.ntust.app.tigerduck.mail.model.MailSummary
import org.ntust.app.tigerduck.mail.notify.MailNotifier
import org.ntust.app.tigerduck.mail.store.MailCredentialStore
import org.ntust.app.tigerduck.mail.sync.MailBackgroundScheduler
import org.ntust.app.tigerduck.mail.sync.PendingSeenScheduler
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInSeries
import java.util.Collections
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/**
 * Stands in for the app-wide `@ApplicationScope`: the only thing [MailAccount]
 * runs there is sign-out's cache wipe, so a plain supervised scope is enough.
 * A test that asserts on that work waits for it (it lands on [Dispatchers.IO]).
 */
fun testApplicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/**
 * Stops what a test left running on a [testApplicationScope] and waits for it
 * to end. Sign-out's cache wipe would otherwise outlive the test and race
 * TemporaryFolder deleting the same folder, and what it throws then fails a
 * later runTest, in any class, as UncaughtExceptionsBeforeTest. Call it from
 * an @After, which runs before rules such as TemporaryFolder clean up. Gives
 * up after ten seconds, failing that test, rather than hang the suite on work
 * that never ends.
 */
fun CoroutineScope.cancelAndJoinBlocking() {
    // Read here: inside runBlocking, coroutineContext is runBlocking's own.
    val job = coroutineContext.job
    runBlocking { withTimeout(10_000) { job.cancelAndJoin() } }
}

/**
 * [cancelAndJoinBlocking] for several scopes, none of which keeps another running: all are
 * cancelled first, then [afterCancel] runs (to run a test scheduler the cancellations queued work
 * on), then each is waited for, [timeoutMs] each. Every scope is waited for whatever the others
 * did; after that, one that did not end, or a wait that failed, fails the test, naming them all.
 */
fun cancelAndJoinAllBlocking(scopes: List<CoroutineScope>, timeoutMs: Long = 10_000, afterCancel: () -> Unit = {}) {
    val jobs = scopes.map { it.coroutineContext.job }
    jobs.forEach { it.cancel() }
    val failures = mutableListOf<Throwable>()
    runCatching(afterCancel).onFailure { failures += it }
    jobs.forEachIndexed { index, job ->
        runCatching { runBlocking { withTimeout(timeoutMs) { job.join() } } }
            .onFailure { failures += AssertionError("scope $index of ${jobs.size} did not end: $job", it) }
    }
    if (failures.isNotEmpty()) {
        throw AssertionError("${failures.size} scope(s) did not end cleanly").apply { failures.forEach(::addSuppressed) }
    }
}

/**
 * Holds a worker thread that changes this state, until [until]: the change shows in
 * [StateFlow.value], yet no page that began to listen after this call hears of it. In the app a
 * view model's state changes on the main thread alone, so nothing can come between the two; in a
 * test, [MainDispatcherRule]'s default dispatcher resumes it on the worker that answered it. A test
 * that waits for the value and then acts on the page fails under this every time, rather than now
 * and then. Started with no dispatcher, which would put the listener behind the page's.
 */
fun StateFlow<*>.holdWorkersChangingIt(until: CountDownLatch) {
    val testThread = Thread.currentThread()
    val listen: suspend () -> Unit = { collect { if (Thread.currentThread() !== testThread) until.await() } }
    listen.startCoroutine(Continuation(EmptyCoroutineContext) { it.getOrThrow() })
}

/** The sign-in a test acts under, read as the layers that start account work read it. */
@OptIn(StartsAccountWork::class)
val MailAccount.signInNow: SignIn get() = currentSignIn

/**
 * Waits for the send the repository's last mark-read started in the background, its read-back or
 * its folder told to read again included: a mark changes the phone at once and goes to the server
 * on its own (#840).
 */
suspend fun MailRepository.lastMarkSent() {
    seenSync.sending?.join()
}

/** An open sign-in of no account's, for a store test that is not about whose it is. */
fun openSignIn(): SignIn = SignInSeries().current

class InMemoryMailDevServerStore(
    override var settings: MailDevServerSettings = MailDevServerSettings.OFF,
) : MailDevServerStore

/** A [MailSite] with no developer override stored: the school server, as everything but the override screen sees it. */
fun schoolMailSite(): MailSite = MailSite(InMemoryMailDevServerStore())

class InMemoryCredentialStore : MailCredentialStore {
    /** The thread of every read of the student ID: the real store decrypts it, so never on the main thread. */
    val idReaders = ConcurrentLinkedQueue<Thread>()

    override var mailStudentId: String? = null
        get() {
            idReaders += Thread.currentThread()
            return field
        }

    /** Fires on every [mailPassword] read, which the real store decrypts: a test checks which thread it ran on. */
    var onPasswordRead: (() -> Unit)? = null
    override var mailPassword: String? = null
        get() = field.also { onPasswordRead?.invoke() }

    /** Fires inside [clearMailCredentials], before anything is removed: lets a test act mid-sign-out. */
    var beforeClear: (() -> Unit)? = null
    override fun clearMailCredentials() {
        beforeClear?.invoke()
        mailStudentId = null
        mailPassword = null
    }
}

class RecordingScheduler : MailBackgroundScheduler {
    var scheduled = 0
    var cancelled = 0

    /** Every schedule and cancel, in order, from whatever thread. */
    val events: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** Fires inside [cancel], before it takes: a test acts while a cancel is under way. */
    @Volatile var onCancel: (() -> Unit)? = null

    override fun schedule() {
        scheduled++
        events += "schedule"
    }

    override fun cancel() {
        onCancel?.invoke()
        cancelled++
        events += "cancel"
    }
}

/** Counts the runs asked for to send the queued read changes once the network is back, and their cancels. */
class RecordingSeenScheduler : PendingSeenScheduler {
    @Volatile var requests = 0
        private set

    @Volatile var cancels = 0
        private set

    @Synchronized
    override fun request() {
        requests++
    }

    @Synchronized
    override fun cancel() {
        cancels++
    }
}

class RecordingNotifier : MailNotifier {
    val posted = mutableListOf<List<MailSummary>>()
    var authFailures = 0
    /** Read by the test's thread while the one that cancels adds to it. */
    val cancelledUids: MutableList<Long> = CopyOnWriteArrayList()
    var cancelledAll = 0

    /** Fires inside [postNewMail] -- lets a test act at the exact point the check notifies. */
    var onPostNewMail: (() -> Unit)? = null
    override fun postNewMail(folder: String, messages: List<MailSummary>) {
        posted += messages
        onPostNewMail?.invoke()
    }
    override fun postAuthFailure() { authFailures++ }
    var authFailuresCancelled = 0
    override fun cancelAuthFailure() { authFailuresCancelled++ }
    /** Fires inside [cancelMessage], before it is recorded -- lets a test hold it back. */
    var onCancelMessage: (() -> Unit)? = null
    override fun cancelMessage(uid: Long) {
        onCancelMessage?.invoke()
        cancelledUids += uid
    }
    val cancelledPosted = mutableListOf<List<MailSummary>>()
    override fun cancelPosted(messages: List<MailSummary>) { cancelledPosted += messages }
    /** Fires inside [cancelAll] -- lets a test wait for sign-out's own cleanup, which runs on its own. */
    var onCancelAll: (() -> Unit)? = null
    override fun cancelAll() {
        cancelledAll++
        onCancelAll?.invoke()
    }
}

class FakeDemoGate : MailDemoGate {
    var box = DemoMailbox(
        studentId = "B10000099", password = "demo", displayName = "示範同學",
        messages = listOf(
            DemoMail(
                MailSummary(1001, MailAddress("教務處", "office@mail.ntust.edu.tw"), emptyList(), emptyList(), emptyList(),
                    "期中考時間公告", null, null, MailFlags.NONE, 100, false, "<d1@x>", null, null),
                MailBody("<p>期中考</p>", "期中考", emptyList(), emptyMap()),
            ),
            DemoMail(
                MailSummary(1002, MailAddress("示範同學", "b10000099@mail.ntust.edu.tw"), emptyList(),
                    listOf(MailAddress("系辦公室", "office2@mail.ntust.edu.tw")), emptyList(),
                    "詢問事項", null, null, MailFlags.NONE.copy(seen = true, draft = true), 50, false, "<d2@x>", null, null),
                MailBody(null, "詢問內容", emptyList(), emptyMap()),
                folder = SpecialFolder.DRAFTS,
            ),
            DemoMail(
                MailSummary(1003, MailAddress("示範同學", "b10000099@mail.ntust.edu.tw"), emptyList(),
                    listOf(MailAddress("教務處", "office@mail.ntust.edu.tw")), emptyList(),
                    "Re: 期中考時間公告", null, null, MailFlags.NONE.copy(seen = true), 50, false, "<d3@x>", null, null),
                MailBody(null, "收到，謝謝", emptyList(), emptyMap()),
                folder = SpecialFolder.SENT,
            ),
        ),
    )
    override fun matches(studentId: String, password: String) = box.matches(studentId, password)
    override fun mailbox() = box
}

/**
 * Signs [studentId] in again on [account], on a thread of its own, from inside a step of the
 * account's mark of a refusal ([during]), and lets that step go on once the sign-in has got as far
 * as the mark lets it: to the account's lock while the step holds it, or all the way otherwise.
 *
 * Nothing here throws into the step, which can be a view model's coroutine whose failure would
 * outlive the test: what went wrong is kept for [join], which the test calls once it is done.
 */
class SignInAgain(private val account: MailAccount, private val studentId: String, private val password: String) {
    @Volatile private var signIn: Thread? = null
    @Volatile private var failure: Throwable? = null
    @Volatile private var timedOut = false

    /** Call from inside the step. */
    fun during() {
        if (signIn != null) return
        val reached = CountDownLatch(1)
        account.onLockWait = { reached.countDown() }
        // Asked here, on the step's own thread, before the sign-in can take the lock itself.
        val held = account.holdsLock()
        val started = thread(isDaemon = true) {
            try {
                runBlocking { account.signIn(studentId, password) }
            } catch (t: Throwable) {
                failure = t
            } finally {
                reached.countDown()
            }
        }
        signIn = started
        // A long safety timeout only: each wait ends as soon as what it waits for happens.
        val arrived = if (held) reached.await(30, TimeUnit.SECONDS) else started.join30()
        if (!arrived) timedOut = true
        account.onLockWait = null
    }

    /** Waits for the sign-in to end, and fails the test for anything that went wrong on the way. */
    fun join() {
        val started = checkNotNull(signIn) { "the step never ran" }
        started.join(30_000)
        check(!started.isAlive) { "the sign-in never ended" }
        check(!timedOut) { "the sign-in never got as far as the step lets it" }
        failure?.let { throw AssertionError("the sign-in failed", it) }
    }

    private fun Thread.join30(): Boolean {
        join(30_000)
        return !isAlive
    }
}

/** [SignInAgain] from inside the account's mark of a refusal: as [state]'s authFailed is about to turn true. */
fun signInDuringRefusal(account: MailAccount, state: InMemoryMailStateStore, studentId: String, password: String): SignInAgain {
    val again = SignInAgain(account, studentId, password)
    state.onAuthFailedSet = { failed ->
        if (failed) {
            state.onAuthFailedSet = null
            again.during()
        }
    }
    return again
}
