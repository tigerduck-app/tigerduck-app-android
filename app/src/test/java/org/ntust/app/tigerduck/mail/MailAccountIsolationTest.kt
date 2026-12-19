package org.ntust.app.tigerduck.mail

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.auth.session.Account
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.mail.compose.MessageBuilder
import org.ntust.app.tigerduck.mail.imap.MailSession
import org.ntust.app.tigerduck.mail.imap.MailSessionFactory
import org.ntust.app.tigerduck.mail.index.InMemoryMailSearchIndex
import org.ntust.app.tigerduck.mail.index.MailSearchIndex
import org.ntust.app.tigerduck.mail.index.RecordingIndexScheduler
import org.ntust.app.tigerduck.mail.model.MailSummary
import org.ntust.app.tigerduck.mail.notify.MailNotifier
import org.ntust.app.tigerduck.mail.smtp.MailSender
import org.ntust.app.tigerduck.mail.smtp.MailTransport
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.shared.account.SignInSeries
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * What a request of the student who leaves writes once it lands, after another student has signed
 * in over them: it lands nowhere, and the next student's phone has none of it -- a page, a body or a
 * source of the first student's mail under the second one's account. And mail stays closed while a
 * student change clears the departing mail, whatever the app-wide demo does meanwhile.
 */
@OptIn(StartsAccountWork::class)
class MailAccountIsolationTest {
    @get:Rule val tmp = TemporaryFolder()

    private val appScope = testApplicationScope()

    @After
    fun stopTheAppScope() = appScope.cancelAndJoinBlocking()

    private val server = FakeMailServer().apply { passwords["B10000002"] = "pw" }
    private val state = InMemoryMailStateStore()
    private val credentials = InMemoryCredentialStore()

    /** Fires inside a source fetch, once the server has answered: a test acts while one is out. */
    @Volatile private var onRawSource: (() -> Unit)? = null

    /** Fires as a student change empties the search index, once the cache is cleared: a test acts after the clear. */
    @Volatile private var onCleared: (() -> Unit)? = null

    /** Fires inside a fetch of mail by UID, once the server has answered: a test acts while a summary is out. */
    @Volatile private var onFetchByUids: (() -> Unit)? = null

    /** Fires as a student change takes the departing student's notifications down, once they are told gone. */
    @Volatile private var onCancelAll: (() -> Unit)? = null

    private val notifier = object : MailNotifier by RecordingNotifier() {
        override fun cancelAll() {
            onCancelAll?.invoke()
        }
    }

    private val sessions = MailSessionFactory { creds ->
        val session = server.factory().open(creds)
        object : MailSession by session {
            override fun writeRawSource(folder: String, uid: Long, out: OutputStream) {
                session.writeRawSource(folder, uid, out)
                onRawSource?.invoke()
            }

            override fun fetchByUids(folder: String, uids: List<Long>): List<MailSummary> =
                session.fetchByUids(folder, uids).also { onFetchByUids?.invoke() }
        }
    }

    private val index = InMemoryMailSearchIndex()
    private val clearWatched = object : MailSearchIndex by index {
        override fun clearUnless(keep: (owner: String?) -> Boolean) {
            onCleared?.invoke()
            index.clearUnless(keep)
        }
    }

    /** The school's session, whose demo mail follows. */
    private val school = AccountSession(SignInSeries(), appScope)

    // Built once the temporary folder is there.
    private val cache by lazy { MailCache(tmp.root) }
    private val account by lazy {
        MailAccount(
            credentials, state, server.factory(), cache, FakeDemoGate(), schoolMailSite(), RecordingScheduler(), notifier, appScope,
            searchIndex = clearWatched, session = AccountSession(SignInSeries(), appScope, alsoDemoWhile = school, account = Account.MAIL),
        )
    }
    private val repo by lazy {
        MailRepository(
            account, sessions, cache, state, MailSender(MessageBuilder(), MailTransport { _, _ -> }, pause = {}),
            MessageBuilder(), FakeDemoGate(), InMemoryMailSearchIndex(), RecordingIndexScheduler(), appScope,
        )
    }

    private fun signInTheNextStudent() = runBlocking { account.signIn("b10000002", "pw") }

    private val next = "b10000002@mail.ntust.edu.tw"

    @Test
    fun `a page that lands once the first student's mail is cleared is kept for nobody`() {
        runBlocking { account.signIn("b10000001", "pw") }
        server.deliver("the first student's mail")
        // The first student's page, out on the server.
        val out = CountDownLatch(1)
        val answer = CountDownLatch(1)
        server.onFetchPage = {
            server.onFetchPage = null
            out.countDown()
            answer.await(5, TimeUnit.SECONDS)
        }
        val loading = thread { runCatching { runBlocking { repo.loadPage("INBOX", null) } } }
        assertTrue("the page went out", out.await(5, TimeUnit.SECONDS))
        // The second student signs in over the first, and the page lands once the first student's
        // mail is cleared, before the second is put in place.
        var landedAfterTheClear = false
        onCleared = {
            onCleared = null
            answer.countDown()
            loading.join(5_000)
            landedAfterTheClear = !loading.isAlive
        }

        assertNull(signInTheNextStudent())

        assertTrue(landedAfterTheClear)
        assertEquals(next, account.ownAddress)
        assertNull(cache.loadFolder("INBOX"))
        assertNull(runBlocking { repo.cachedPage("INBOX") })
    }

    @Test
    fun `a body that lands after another student signed in over this one is kept for nobody`() {
        runBlocking { account.signIn("b10000001", "pw") }
        val uid = server.deliver("the first student's mail")
        var replaced: MailError? = MailError.Protocol("never ran")
        server.onFetchBody = {
            server.onFetchBody = null
            replaced = signInTheNextStudent()
        }

        runCatching { runBlocking { repo.body("INBOX", uid) } }

        assertEquals("the body went out", 1, server.bodyFetches)
        assertNull("the next student signed in", replaced)
        assertEquals(next, account.ownAddress)
        assertNull(cache.loadBody("INBOX", uid, server.uidValidity))
    }

    @Test
    fun `a source that lands after another student signed in over this one is kept for nobody`() {
        runBlocking { account.signIn("b10000001", "pw") }
        val uid = server.deliver("the first student's mail")
        var replaced: MailError? = MailError.Protocol("never ran")
        onRawSource = {
            onRawSource = null
            replaced = signInTheNextStudent()
        }

        runCatching { runBlocking { repo.rawSource("INBOX", uid) } }

        assertEquals("the source went out", 1, server.rawSourceFetches)
        assertNull("the next student signed in", replaced)
        assertEquals(next, account.ownAddress)
        assertNull(cache.loadSource("INBOX", uid, server.uidValidity))
    }

    @Test
    fun `the school's demo beginning while another student replaces this one keeps mail closed until they are in place`() {
        runBlocking { account.signIn("b10000001", "pw") }
        var openDuringTheClear: Boolean? = null
        onCleared = {
            onCleared = null
            school.startDemo(school.current) {}
            openDuringTheClear = account.currentSignIn.isCurrent
        }

        assertNull(signInTheNextStudent())

        assertEquals("nothing can start under the departing student's credentials", false, openDuringTheClear)
        assertEquals(next, account.ownAddress)
        assertTrue("open once the next one is in place", account.currentSignIn.isCurrent)
    }

    @Test
    fun `the school's demo ending while the demo mailbox replaces this one keeps mail closed until it is in place`() {
        runBlocking { account.signIn("b10000001", "pw") }
        school.startDemo(school.current) {}
        var openDuringTheClear: Boolean? = null
        onCleared = {
            onCleared = null
            school.leaveDemo()
            openDuringTheClear = account.currentSignIn.isCurrent
        }

        assertNull(runBlocking { account.signIn("B10000099", "demo") })

        assertEquals(false, openDuringTheClear)
        assertTrue(account.currentSignIn.isCurrent)
    }

    @Test
    fun `mail's sign-in ends before the school's demo changes where mail goes`() {
        runBlocking { account.signIn("b10000001", "pw") }
        val before = account.signInNow
        var endedFirst: Boolean? = null

        school.startDemo(school.current) { endedFirst = !before.isCurrent }

        assertEquals(true, endedFirst)
        assertTrue("open again after", account.currentSignIn.isCurrent)
    }

    @Test
    fun `a LIST of the student who left gives their caller nothing of the next one's`() {
        runBlocking { account.signIn("b10000001", "pw") }
        val out = CountDownLatch(1)
        val answer = CountDownLatch(1)
        server.onListFolders = {
            server.onListFolders = null
            out.countDown()
            answer.await(5, TimeUnit.SECONDS)
        }
        var first: Result<Any>? = null
        val listing = thread { first = runCatching { runBlocking { repo.folders() } } }
        assertTrue(out.await(5, TimeUnit.SECONDS))
        assertNull(signInTheNextStudent())

        answer.countDown()
        listing.join(5_000)

        assertTrue("abandoned, not the next student's folders: $first", first?.exceptionOrNull() is MailError.Abandoned)
    }

    /**
     * A reader of the first student's asks for a mail by folder and UID after the next student has
     * signed in, whose phone has a mail under that same UID: nothing comes back, from the phone or the
     * server.
     */
    @Test
    fun `a summary, body or source asked under a sign-in that has ended reads nothing of the next student's`() {
        runBlocking { account.signIn("b10000001", "pw") }
        val first = account.signInNow
        assertNull(signInTheNextStudent())
        val uid = server.deliver("the next student's mail")
        runBlocking {
            repo.loadPage("INBOX", null)
            repo.body("INBOX", uid)
        }
        val fetches = server.bodyFetches

        for (read in listOf<suspend () -> Any?>(
            { repo.summary("INBOX", uid, first) },
            { repo.body("INBOX", uid, first) },
            { repo.rawSource("INBOX", uid, first) },
        )) {
            assertTrue(runCatching { runBlocking { read() } }.exceptionOrNull() is MailError.Abandoned)
        }
        assertEquals(fetches, server.bodyFetches)
        assertEquals(0, server.rawSourceFetches)
    }

    private fun typeThePasswordAgain() = assertNull(runBlocking { account.signIn("b10000001", "pw") })

    @Test
    fun `a demo start whose preparing throws leaves mail open`() {
        runBlocking { account.signIn("b10000001", "pw") }

        val failed = runCatching { school.startDemo(school.current) { throw IllegalStateException("could not prepare") } }

        assertTrue(failed.exceptionOrNull() is IllegalStateException)
        assertTrue(account.currentSignIn.isCurrent)
    }

    @Test
    fun `a demo attempt a sign-out already ended leaves mail's sign-in as it was`() {
        runBlocking { account.signIn("b10000001", "pw") }
        val before = account.signInNow
        val attempt = school.current
        // The school's sign-out came first.
        school.signIns.end()

        assertNull(school.startDemo(attempt) {})

        assertSame(before, account.signInNow)
        assertTrue(before.isCurrent)
    }

    /**
     * The demo's end begins while its start is still telling mail it may open: mail stays closed
     * until the end has moved where mail goes too. Held there by two followers of the school's demo
     * of the test's own, one told before mail and one after.
     */
    @Test
    fun `the demo's start and end overlapping keep mail closed until both are through`() {
        val entering = AtomicBoolean(true)
        val endClosing = CountDownLatch(1)
        val endGoesOn = CountDownLatch(1)
        var ending: Thread? = null
        var ended: Result<Unit>? = null
        AccountSession(SignInSeries(), appScope, alsoDemoWhile = school).followDemo(closing = {}, opening = {
            if (entering.getAndSet(false)) {
                ending = thread { ended = runCatching { school.leaveDemo() } }
                check(endClosing.await(10, TimeUnit.SECONDS)) { "the end never closed mail" }
            }
        })
        runBlocking { account.signIn("b10000001", "pw") }
        AccountSession(SignInSeries(), appScope, alsoDemoWhile = school).followDemo(closing = {
            if (!entering.get()) {
                endClosing.countDown()
                // Held here by the test alone, never let go by a timeout: one that runs out fails the end.
                check(endGoesOn.await(10, TimeUnit.SECONDS)) { "the test never let the end go on" }
            }
        }, opening = {})

        school.startDemo(school.current) {}
        val openWhileTheEndIsOut = account.currentSignIn.isCurrent
        endGoesOn.countDown()
        val end = checkNotNull(ending) { "the end never started" }
        end.join(10_000)
        check(!end.isAlive) { "the end never finished" }
        checkNotNull(ended) { "the end gave no result" }.getOrThrow()

        assertEquals(false, openWhileTheEndIsOut)
        assertTrue("open once both are through", account.currentSignIn.isCurrent)
    }

    @Test
    fun `a student change whose notification cleanup fails still puts the next student in place, and mail opens`() {
        runBlocking { account.signIn("b10000001", "pw") }
        onCancelAll = {
            onCancelAll = null
            throw IllegalStateException("notifications")
        }

        val replaced = runCatching { signInTheNextStudent() }

        assertNull(replaced.getOrThrow())
        assertEquals(next, account.ownAddress)
        assertTrue(account.currentSignIn.isCurrent)
        // Nor does a demo move afterwards find mail held closed.
        school.startDemo(school.current) {}
        assertTrue(account.currentSignIn.isCurrent)
    }

    @Test
    fun `the demo ending between a student change's telling and its clear opens no sign-in of the departing student`() {
        runBlocking { account.signIn("b10000001", "pw") }
        school.startDemo(school.current) {}
        var openInTheGap: Boolean? = null
        onCancelAll = {
            onCancelAll = null
            school.leaveDemo()
            openInTheGap = account.currentSignIn.isCurrent
        }

        assertNull(runBlocking { account.signIn("B10000099", "demo") })

        assertEquals(false, openInTheGap)
        assertTrue(account.currentSignIn.isCurrent)
    }

    @Test
    fun `a read asked under a real sign-in the demo has ended gives no demo mail`() {
        runBlocking { account.signIn("b10000001", "pw") }
        val real = account.signInNow
        school.startDemo(school.current) {}

        for (read in listOf<suspend () -> Any?>(
            { repo.summary("INBOX", 1001, real) },
            { repo.body("INBOX", 1001, real) },
            { repo.rawSource("INBOX", 1001, real) },
        )) {
            assertTrue(runCatching { runBlocking { read() } }.exceptionOrNull() is MailError.Abandoned)
        }
    }

    @Test
    fun `a read the server answers after its sign-in ended gives nothing`() {
        runBlocking { account.signIn("b10000001", "pw") }
        val uid = server.deliver("mail")
        onFetchByUids = { onFetchByUids = null; typeThePasswordAgain() }
        assertTrue(runCatching { runBlocking { repo.summary("INBOX", uid, account.signInNow) } }.exceptionOrNull() is MailError.Abandoned)

        server.onFetchBody = { server.onFetchBody = null; typeThePasswordAgain() }
        assertTrue(runCatching { runBlocking { repo.body("INBOX", uid, account.signInNow) } }.exceptionOrNull() is MailError.Abandoned)

        onRawSource = { onRawSource = null; typeThePasswordAgain() }
        assertTrue(runCatching { runBlocking { repo.rawSource("INBOX", uid, account.signInNow) } }.exceptionOrNull() is MailError.Abandoned)
    }
}
