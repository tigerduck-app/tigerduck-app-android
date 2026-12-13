package org.ntust.app.tigerduck.mail

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.mail.compose.MessageBuilder
import org.ntust.app.tigerduck.mail.imap.MailSession
import org.ntust.app.tigerduck.mail.imap.MailSessionFactory
import org.ntust.app.tigerduck.mail.index.InMemoryMailSearchIndex
import org.ntust.app.tigerduck.mail.index.RecordingIndexScheduler
import org.ntust.app.tigerduck.mail.smtp.MailSender
import org.ntust.app.tigerduck.mail.smtp.MailTransport
import org.ntust.app.tigerduck.mail.store.MailCache
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * What a request of the student who leaves writes once it lands, after another student has signed
 * in over them: it lands nowhere, and the next student's phone has none of it -- a page, a body or a
 * source of the first student's mail under the second one's account.
 */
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

    private val sessions = MailSessionFactory { creds ->
        val session = server.factory().open(creds)
        object : MailSession by session {
            override fun writeRawSource(folder: String, uid: Long, out: OutputStream) {
                session.writeRawSource(folder, uid, out)
                onRawSource?.invoke()
            }
        }
    }

    // Built once the temporary folder is there.
    private val cache by lazy { MailCache(tmp.root) }
    private val account by lazy {
        MailAccount(credentials, state, server.factory(), cache, FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope)
    }
    private val repo by lazy {
        MailRepository(
            account, sessions, cache, state, MailSender(MessageBuilder(), MailTransport { _, _ -> }, pause = {}),
            MessageBuilder(), FakeDemoGate(), InMemoryMailSearchIndex(), RecordingIndexScheduler(), appScope,
        )
    }

    private fun signInTheNextStudent() = runBlocking { account.signIn("b10000002", "pw") }

    @Test
    fun `a page that lands after another student signed in over this one is kept for nobody`() {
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
        assertTrue(out.await(5, TimeUnit.SECONDS))
        // The second student signs in over the first, and the page lands just before they are put in
        // place: after the first student's mail is cleared.
        account.onLockWait = {
            account.onLockWait = null
            answer.countDown()
            loading.join(5_000)
        }
        signInTheNextStudent()

        assertNull(cache.loadFolder("INBOX"))
        assertNull(runBlocking { repo.cachedPage("INBOX") })
    }

    @Test
    fun `a body that lands after another student signed in over this one is kept for nobody`() {
        runBlocking { account.signIn("b10000001", "pw") }
        val uid = server.deliver("the first student's mail")
        server.onFetchBody = {
            server.onFetchBody = null
            signInTheNextStudent()
        }

        runCatching { runBlocking { repo.body("INBOX", uid) } }

        assertNull(cache.loadBody("INBOX", uid, server.uidValidity))
    }

    @Test
    fun `a source that lands after another student signed in over this one is kept for nobody`() {
        runBlocking { account.signIn("b10000001", "pw") }
        val uid = server.deliver("the first student's mail")
        onRawSource = {
            onRawSource = null
            signInTheNextStudent()
        }

        runCatching { runBlocking { repo.rawSource("INBOX", uid) } }

        assertNull(cache.loadSource("INBOX", uid, server.uidValidity))
    }
}
