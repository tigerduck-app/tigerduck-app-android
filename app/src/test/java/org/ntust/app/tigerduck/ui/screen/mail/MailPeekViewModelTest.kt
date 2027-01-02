package org.ntust.app.tigerduck.ui.screen.mail

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.mail.FakeDemoGate
import org.ntust.app.tigerduck.mail.FakeMailServer
import org.ntust.app.tigerduck.mail.FakeSchoolMailRepository
import org.ntust.app.tigerduck.mail.InMemoryCredentialStore
import org.ntust.app.tigerduck.mail.InMemoryMailStateStore
import org.ntust.app.tigerduck.mail.MailAccount
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.mail.RecordingNotifier
import org.ntust.app.tigerduck.mail.RecordingScheduler
import org.ntust.app.tigerduck.mail.cancelAndJoinBlocking
import org.ntust.app.tigerduck.mail.mailSummary
import org.ntust.app.tigerduck.mail.model.MailAddress
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.model.MailRow
import org.ntust.app.tigerduck.mail.schoolMailSite
import org.ntust.app.tigerduck.mail.signInNow
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.testApplicationScope
import org.ntust.app.tigerduck.mail.warning.MailWarning
import org.ntust.app.tigerduck.util.JvmContext

/** The preview over a held card's menu: what it asks the repository for, and what it leaves alone. */
@OptIn(ExperimentalCoroutinesApi::class)
class MailPeekViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()

    private val appScope = testApplicationScope()

    @After
    fun stopTheAppScope() = appScope.cancelAndJoinBlocking()

    private val repo = FakeSchoolMailRepository()
    private val notifier = RecordingNotifier()
    private val credentials = InMemoryCredentialStore()
    private lateinit var account: MailAccount

    @Before
    fun setUp() {
        account = MailAccount(
            credentials, InMemoryMailStateStore(), FakeMailServer().factory(), MailCache(tmp.newFolder("cache")),
            FakeDemoGate(), schoolMailSite(), RecordingScheduler(), notifier, appScope,
        )
    }

    private fun vm() = MailPeekViewModel(repo, account, schoolMailSite(), main.dispatcher, AppPreferences(JvmContext()).mailTextSize)

    private val row = MailRow("INBOX", mailSummary(5, from = MailAddress(null, "x@evil.example")), uidValidity = 1)

    @Test
    fun `an unread mail is shown with its warnings, and left unread with its notification up`() = runTest {
        repo.add("INBOX", row.summary)
        repo.bodies[5] = MailBody("""<p>hi <img src="https://t.example/p.gif"></p>""", null, emptyList(), emptyMap())

        val shown = vm().read(row, MailHtmlTheme.LIGHT) as MailPeek.Shown

        assertEquals("hi", shown.mail.content.plain)
        assertTrue(shown.mail.content.warnings.any { it is MailWarning.ExternalSender })
        assertEquals("no remote image is let in", 1, shown.mail.content.html!!.blockedRemoteImages)
        assertTrue(repo.seenCalls.isEmpty())
        assertFalse(repo.mail.getValue("INBOX").single().flags.seen)
        assertTrue(notifier.cancelledUids.isEmpty())
    }

    /** A tap anywhere on the preview opens the mail, so TalkBack must find no link there to open instead. */
    @Test
    fun `a mail's links are text in its preview`() = runTest {
        repo.bodies[5] = MailBody("""<p>see <a href="https://a.example/x">the page</a></p>""", null, emptyList(), emptyMap())
        val page = (vm().read(row, MailHtmlTheme.LIGHT) as MailPeek.Shown).mail.content.document!!
        assertEquals(0, page.links.size)
        val anchor = Jsoup.parse(page.html).select("a").single()
        assertEquals("the page", anchor.text())
        assertFalse(anchor.hasAttr("href"))
        assertTrue("in the color it was judged readable in", "a[${anchor.attributes().single().key}]{color:${MailHtmlTheme.LIGHT.link}}" in page.html)

        repo.bodies[5] = MailBody(null, "see https://a.example/x or write to a@a.example", emptyList(), emptyMap())
        val plain = (vm().read(row, MailHtmlTheme.LIGHT) as MailPeek.Shown).mail.content
        assertEquals("see https://a.example/x or write to a@a.example", plain.plain)
        assertEquals(0, plain.plainLinks.size)
    }

    /** The row is in hand, so the body, which the repository has from the phone first, is all there is to ask for. */
    @Test
    fun `it asks for the mail's body alone, ahead of the background's requests, under the sign-in now`() = runTest {
        repo.bodies[5] = MailBody(null, "hi", emptyList(), emptyMap())

        vm().read(row, MailHtmlTheme.LIGHT)

        assertEquals(listOf("INBOX" to 5L), repo.bodyCalls)
        assertEquals(listOf("INBOX"), repo.foldersTouched)
        assertEquals(listOf("body"), repo.askedAhead)
        assertEquals(listOf(account.signInNow), repo.readSignIns)
    }

    @Test
    fun `a mail the UID names since the folder was made anew is not shown as the row's`() = runTest {
        repo.bodies[5] = MailBody(null, "someone else's", emptyList(), emptyMap())
        repo.pageValidity = 2

        val failed = vm().read(row, MailHtmlTheme.LIGHT) as MailPeek.Failed
        assertTrue(failed.error is MailError.FolderChanged)
    }

    @Test
    fun `a body that will not parse says so, and one out of reach can be asked for again`() = runTest {
        val vm = vm()
        repo.bodyError = MailError.Protocol("damaged")
        assertEquals(MailPeek.Unreadable, vm.read(row, MailHtmlTheme.LIGHT))

        repo.bodyError = MailError.Network()
        assertTrue((vm.read(row, MailHtmlTheme.LIGHT) as MailPeek.Failed).error is MailError.Network)

        repo.bodyError = null
        repo.bodies[5] = MailBody(null, "hi", emptyList(), emptyMap())
        assertTrue(vm.read(row, MailHtmlTheme.LIGHT) is MailPeek.Shown)
    }

    @Test
    fun `a rejected password stops the account's requests, as the mail's own page has it`() = runTest {
        repo.bodyError = MailError.AuthFailed()
        vm().read(row, MailHtmlTheme.LIGHT)
        assertTrue(account.authFailed.value)
    }

    @Test
    fun `the student's own address is the header's to pick out`() = runTest {
        assertNull(vm().ownAddress())
        credentials.mailStudentId = "B10000001"
        credentials.mailPassword = "pw"
        assertEquals("b10000001@mail.ntust.edu.tw", vm().ownAddress())
    }
}
