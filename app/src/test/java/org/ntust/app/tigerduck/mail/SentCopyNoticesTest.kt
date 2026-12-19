package org.ntust.app.tigerduck.mail

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.auth.session.Account
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.shared.account.SignInSeries

class SentCopyNoticesTest {
    @get:Rule val tmp = TemporaryFolder()

    // What the account and the notices launch, joined before TemporaryFolder deletes the cache
    // a sign-out may still be wiping there.
    private val appScope = testApplicationScope()

    @After
    fun stopTheAppScope() = appScope.cancelAndJoinBlocking()

    private val server = FakeMailServer().apply { passwords["B10000002"] = "pw2" }
    private lateinit var account: MailAccount
    private lateinit var notices: SentCopyNotices

    @Before
    fun setUp() {
        account = MailAccount(InMemoryCredentialStore(), InMemoryMailStateStore(), server.factory(), MailCache(tmp.root),
            FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope)
        runBlocking { account.signIn("b10000001", "pw") }
        // Unconfined, so a sign-out's cleanup has run by the time the call that caused it returns.
        notices = SentCopyNotices(account, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
    }

    private fun report(origin: SentCopyOrigin = SentCopyOrigin.List) =
        notices.report(SentCopyNotice.NoFolder, origin, account.signInNow)

    @Test
    fun `a notice carries where the mail was sent from`() {
        report(SentCopyOrigin.Message("INBOX", 5))
        assertEquals(PostedSentCopyNotice(SentCopyNotice.NoFolder, SentCopyOrigin.Message("INBOX", 5)), notices.posted)
    }

    @Test
    fun `signing out takes the notice with it`() {
        report()
        account.signOut(SignOutReason.MAIL)
        assertNull(notices.posted)
    }

    @Test
    fun `a sign-out and a sign-in landing before it first runs are both seen`() {
        val late = StandardTestDispatcher()
        val notices = SentCopyNotices(account, CoroutineScope(late))
        notices.report(SentCopyNotice.NoFolder, SentCopyOrigin.List, account.signInNow)

        account.signOut(SignOutReason.MAIL)
        runBlocking { account.signIn("b10000001", "pw") }
        late.scheduler.runCurrent()

        assertNull(notices.posted)
    }

    @Test
    fun `another student signing in takes the notice with it`() {
        report()
        // Over the first student's account without a sign-out in between, as the sign-in sheet
        // shown after a rejected password allows.
        runBlocking { account.signIn("b10000002", "pw2") }
        assertNull(notices.posted)
    }

    @Test
    fun `the same student signing in again keeps it`() {
        report()
        runBlocking { account.signIn("b10000001", "pw") }
        assertEquals(SentCopyNotice.NoFolder, notices.posted?.notice)
    }

    @Test
    fun `a send that began under an account that has left reports nothing`() {
        val signIn = account.signInNow
        account.signOut(SignOutReason.MAIL)
        notices.report(SentCopyNotice.Unknown, SentCopyOrigin.List, signIn)
        assertNull(notices.posted)
    }

    @Test
    fun `a send that outlives a password typed again still reports, its student being here`() {
        val signIn = account.signInNow
        runBlocking { account.signIn("b10000001", "pw") }
        notices.report(SentCopyNotice.Unknown, SentCopyOrigin.List, signIn)
        assertEquals(SentCopyNotice.Unknown, notices.posted?.notice)
    }

    /** A student change is told before the next sign-in moves in: a report can land in between. */
    @Test
    fun `a report that lands between a student change and the next sign-in posts nothing`() {
        val signIn = account.signInNow
        account.onLockWait = {
            account.onLockWait = null
            notices.report(SentCopyNotice.Unknown, SentCopyOrigin.List, signIn)
        }
        runBlocking { account.signIn("b10000002", "pw2") }
        assertNull(notices.posted)
    }

    @Test
    fun `a student change that lands while a notice is being published takes that notice with it too`() {
        notices.onReportChecked = {
            notices.onReportChecked = null
            runBlocking { account.signIn("b10000002", "pw2") }
        }
        report()
        assertNull(notices.posted)
    }

    @Test
    fun `a sign-out that lands while a notice is being published takes that notice with it too`() {
        // In the app the cleanup runs on another dispatcher, so it can land between report's check
        // of the account and its publication. Here it is made to land exactly there: the account
        // was still the sender's when checked, and has left by the time the notice is published --
        // which must not leave that notice on the next student's screens.
        notices.onReportChecked = {
            notices.onReportChecked = null
            account.signOut(SignOutReason.MAIL)
        }
        report()
        assertNull(notices.posted)
    }

    /** The school's demo beginning or ending: a notice of one side is not shown on the other's screens. */
    @OptIn(StartsAccountWork::class)
    @Test
    fun `the school's demo moving takes the notice with it`() {
        val school = AccountSession(SignInSeries(), appScope)
        val account = MailAccount(InMemoryCredentialStore(), InMemoryMailStateStore(), server.factory(), MailCache(tmp.newFolder("demo")),
            FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope,
            session = AccountSession(SignInSeries(), appScope, alsoDemoWhile = school, account = Account.MAIL))
        runBlocking { account.signIn("b10000001", "pw") }
        val notices = SentCopyNotices(account, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        notices.report(SentCopyNotice.NoFolder, SentCopyOrigin.List, account.signInNow)
        assertNotNull(notices.posted)

        school.startDemo(school.current) {}

        assertNull(notices.posted)
    }

    /** A send begun before the school's demo moved mail elsewhere posts nothing on the other side's screens. */
    @OptIn(StartsAccountWork::class)
    @Test
    fun `a send begun before the school's demo moved posts no notice after`() {
        val school = AccountSession(SignInSeries(), appScope)
        val account = MailAccount(InMemoryCredentialStore(), InMemoryMailStateStore(), server.factory(), MailCache(tmp.newFolder("moved")),
            FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope,
            session = AccountSession(SignInSeries(), appScope, alsoDemoWhile = school, account = Account.MAIL))
        runBlocking { account.signIn("b10000001", "pw") }
        val notices = SentCopyNotices(account, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val sentUnder = account.signInNow

        school.startDemo(school.current) {}
        notices.report(SentCopyNotice.NoFolder, SentCopyOrigin.List, sentUnder)

        assertNull(notices.posted)
    }
}
