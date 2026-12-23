@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.mail

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.auth.session.Account
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.mail.compose.MessageBuilder
import org.ntust.app.tigerduck.mail.imap.MailSessionFactory
import org.ntust.app.tigerduck.mail.imap.SpecialFolder
import org.ntust.app.tigerduck.mail.index.InMemoryMailSearchIndex
import org.ntust.app.tigerduck.mail.index.RecordingIndexScheduler
import org.ntust.app.tigerduck.mail.smtp.MailSender
import org.ntust.app.tigerduck.mail.smtp.MailTransport
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.shared.account.SignInSeries
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The folders a LIST resolved, kept on the phone with the account's other mail so that the next run
 * of the app can show them before the server answers, as Thunderbird keeps an account's folders in
 * that account's own store. Only ever the signed-in account's: a sign-out takes them with the rest
 * of the mail, and another student's never stand in for theirs.
 */
class MailStoredFoldersTest {
    @get:Rule val tmp = TemporaryFolder()

    private val appScope = testApplicationScope()

    @After
    fun stopTheAppScope() = appScope.cancelAndJoinBlocking()

    private val server = FakeMailServer().apply { passwords["B10000002"] = "pw" }
    private val state = InMemoryMailStateStore()
    private val credentials = InMemoryCredentialStore()

    /** The school's session, which mail counts as the demo with, as on the phone: it outlives one run of the mail screens. */
    private val school = AccountSession(SignInSeries(), appScope)

    /** No network while true: a new connection fails. */
    @Volatile private var offline = false

    private val sessions = MailSessionFactory { creds ->
        if (offline) throw MailError.Network()
        server.factory().open(creds)
    }

    /** One run of the app: its account and repository, over the phone's credentials, state and cache, which outlive it. */
    /** Where the phone keeps its mail, under cacheDir in the app. */
    private val mailDir get() = File(tmp.root, "mail")

    private inner class Phone {
        val cache = MailCache(mailDir)
        val account = MailAccount(
            credentials, state, server.factory(), cache, FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope,
            session = AccountSession(SignInSeries(), appScope, alsoDemoWhile = school, account = Account.MAIL),
        )
        val repo = MailRepository(
            account, sessions, cache, state, MailSender(MessageBuilder(), MailTransport { _, _ -> }, pause = {}),
            MessageBuilder(), FakeDemoGate(), InMemoryMailSearchIndex(), RecordingIndexScheduler(), appScope,
        )

        fun signedIn(studentId: String = "b10000001"): MailRepository {
            runBlocking { account.signIn(studentId, "pw") }
            return repo
        }
    }

    private fun stored(repo: MailRepository) = runBlocking { repo.storedFolders() }

    /** The first student's folders in the phone's files, which a repository that listed them itself never reads. */
    private fun storedOnDisk() = MailCache(mailDir).loadFolderList("b10000001@mail.ntust.edu.tw")

    /**
     * Signs [phone] out and waits for the cleanup it starts on the app's scope to end. Not by looking
     * at the files until they are gone: a walk that meets a folder deleted under it fails.
     */
    private fun signOutAndAwaitCleanup(phone: Phone) = runBlocking {
        val job = appScope.coroutineContext.job
        val before = job.children.toSet()
        phone.account.signOut(SignOutReason.MAIL)
        withTimeout(10_000) { (job.children.toSet() - before).joinAll() }
        assertFalse("the mail was never emptied", mailDir.walkTopDown().any { it.isFile })
    }

    @Test
    fun `the folders a LIST resolved are on the phone for the next run of the app, read with no network`() {
        val first = Phone().signedIn()
        assertNull("a first run has none", stored(first))
        val listed = runBlocking { first.folders() }
        assertEquals(listed, stored(first))

        offline = true
        val lists = server.listCalls
        val next = Phone().repo
        assertEquals(listed, stored(next))
        assertEquals("read from the phone, not the server", lists, server.listCalls)
        // The server's own answer still has to be asked for, and cannot be without the network.
        assertTrue(runCatching { runBlocking { next.folders() } }.exceptionOrNull() is MailError.Network)
    }

    @Test
    fun `a folder created on demand is on the phone with the rest`() {
        server.folders.remove("回收筒")
        val repo = Phone().signedIn()
        runBlocking { repo.folders() }
        // A delete creates the trash it moves mail to.
        assertFalse(runBlocking { repo.deletesPermanently("INBOX") })

        offline = true
        assertEquals("回收筒", stored(Phone().repo)?.nameOf(SpecialFolder.TRASH))
    }

    @Test
    fun `a sign-out takes the stored folders with the rest of the mail`() {
        val phone = Phone()
        runBlocking { phone.signedIn().folders() }
        assertNotNull(storedOnDisk())

        signOutAndAwaitCleanup(phone)

        // The same student back, on the next run of the app, before any LIST: nothing kept.
        assertNull(stored(Phone().signedIn()))
    }

    @Test
    fun `the folders of a student who left are never read as the next one's`() {
        val phone = Phone()
        runBlocking { phone.signedIn().folders() }
        assertNotNull(storedOnDisk())
        // What the first student's files would be on the phone if their clear lost a race with a
        // write of theirs: copied aside, and put back once the next student has signed in.
        val aside = tmp.newFolder("aside")
        mailDir.copyRecursively(aside, overwrite = true)

        runBlocking { phone.account.signIn("b10000002", "pw") }
        aside.copyRecursively(mailDir, overwrite = true)

        assertNull(stored(phone.repo))
        offline = true
        assertNull("nor on the next run of the app", stored(Phone().repo))
    }

    @Test
    fun `a LIST that comes back after another student signed in over this one is kept for nobody`() {
        val phone = Phone()
        val repo = phone.signedIn()
        val first = phone.account.signInNow
        server.onListFolders = {
            server.onListFolders = null
            runBlocking { phone.account.signIn("b10000002", "pw") }
        }
        // The first student's LIST was sent, and comes back for nobody: its caller is let go.
        assertTrue(runCatching { runBlocking { repo.folders() } }.exceptionOrNull() is MailError.Abandoned)
        assertFalse(first.isCurrent)

        assertNull(stored(repo))
        assertNull("nor on the next run of the app", stored(Phone().repo))
        // The second student's own LIST is theirs to keep.
        val theirs = runBlocking { repo.folders() }
        assertEquals(theirs, stored(Phone().repo))
    }

    @Test
    fun `under the app-wide demo the folders on the phone are the demo's, never the student's`() {
        server.folders["私人資料夾"] = mutableListOf()
        val phone = Phone()
        runBlocking { phone.signedIn().folders() }
        assertTrue("私人資料夾" in stored(phone.repo)!!.others)

        school.signIns.startDemo()

        assertEquals(runBlocking { phone.repo.folders() }, stored(phone.repo))
        assertFalse("私人資料夾" in stored(phone.repo)!!.others)
        assertFalse("nor on the next run of the app", "私人資料夾" in stored(Phone().repo)!!.others)
    }

    /**
     * Two LISTs whose answers reach the phone in the other order than the server gave them: the
     * later answer is the folders as they are, and the earlier one must not stand in for it, here
     * or on the next run of the app.
     */
    @Test
    fun `a LIST answered before a later CREATE and LIST does not replace what that one found`() {
        server.folders.remove("回收筒")
        val phone = Phone()
        val repo = phone.signedIn()
        // Whether each LIST from here on found the trash, in the order the server answered them.
        val foundTrash = CopyOnWriteArrayList<Boolean>()
        val firstOut = CountDownLatch(1)
        // Answered at once, the first LIST could come back within the runCurrent that sent it.
        val firstMayAnswer = CountDownLatch(1)
        server.onListFolders = {
            foundTrash += "回收筒" in server.folders
            firstOut.countDown()
            firstMayAnswer.await()
        }
        // The first LIST's answer, held on its way back to the caller until this scheduler runs.
        val paused = StandardTestDispatcher()
        val scope = CoroutineScope(paused)
        try {
            val first = scope.async { repo.folders() }
            paused.scheduler.runCurrent()
            assertTrue("the first LIST never went out", firstOut.await(10, TimeUnit.SECONDS))
            firstMayAnswer.countDown()
            // A delete creates the trash, and lists the folders again. It waits for the connection
            // the first LIST holds, so the server has answered that one.
            assertFalse(runBlocking { repo.deletesPermanently("INBOX") })
            assertEquals("the first LIST came before the trash", false, foundTrash.first())
            assertEquals("the last one after it", true, foundTrash.last())
            assertFalse("the first LIST's answer is still held", first.isCompleted)

            val deadline = System.currentTimeMillis() + 10_000
            while (!first.isCompleted) {
                check(System.currentTimeMillis() < deadline) { "the first LIST never came back" }
                paused.scheduler.runCurrent()
                Thread.sleep(5)
            }
            assertEquals("回收筒", runBlocking { first.await() }.nameOf(SpecialFolder.TRASH))
        } finally {
            firstMayAnswer.countDown()
            scope.cancel()
            paused.scheduler.runCurrent()
        }

        assertEquals("回收筒", stored(repo)?.nameOf(SpecialFolder.TRASH))
        offline = true
        assertEquals("回收筒", stored(Phone().repo)?.nameOf(SpecialFolder.TRASH))
    }
}
