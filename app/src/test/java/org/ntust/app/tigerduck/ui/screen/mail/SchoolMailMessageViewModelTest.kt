package org.ntust.app.tigerduck.ui.screen.mail

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.mail.FakeDemoGate
import org.ntust.app.tigerduck.mail.FakeMailServer
import org.ntust.app.tigerduck.mail.FakeSchoolMailRepository
import org.ntust.app.tigerduck.mail.InMemoryCredentialStore
import org.ntust.app.tigerduck.mail.InMemoryMailStateStore
import org.ntust.app.tigerduck.mail.MailAccount
import org.ntust.app.tigerduck.mail.MailBodyImages
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.MailLimits
import org.ntust.app.tigerduck.mail.MarkFlag
import org.ntust.app.tigerduck.mail.SentCopyNotice
import org.ntust.app.tigerduck.mail.SentCopyNotices
import org.ntust.app.tigerduck.mail.SentCopyOrigin
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.mail.RecordingNotifier
import org.ntust.app.tigerduck.mail.RecordingScheduler
import org.ntust.app.tigerduck.mail.cancelAndJoinBlocking
import org.ntust.app.tigerduck.mail.imap.ResolvedFolders
import org.ntust.app.tigerduck.mail.imap.SpecialFolder
import org.ntust.app.tigerduck.mail.mailSummary
import org.ntust.app.tigerduck.mail.model.MailAddress
import org.ntust.app.tigerduck.mail.model.MailAttachment
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.sanitize.MailLink
import org.ntust.app.tigerduck.mail.signInNow
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.testApplicationScope
import org.ntust.app.tigerduck.mail.warning.MailWarning
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailMessageViewModel.AttachmentAction
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailMessageViewModel.Content
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailMessageViewModel.PendingAttachment
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailMessageViewModel.ViewMode
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlin.coroutines.CoroutineContext
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.ntust.app.tigerduck.mail.schoolMailSite
import org.ntust.app.tigerduck.util.JvmContext

/**
 * Stands in for the injected `@IoDispatcher` and holds everything handed to it until [drain].
 * That makes a `withContext(io)` hop directly observable: whatever has not happened while this
 * queue is still held is, by definition, not running on the caller's (Main) dispatcher.
 */
internal class HeldDispatcher : CoroutineDispatcher() {
    private val queued = ArrayDeque<Runnable>()

    val pending: Int get() = queued.size

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        queued.addLast(block)
    }

    fun drain() {
        while (queued.isNotEmpty()) queued.removeFirst().run()
    }

    /** Runs one block, so what happens between two hops can be seen. */
    fun runNext() = queued.removeFirst().run()
}

@OptIn(ExperimentalCoroutinesApi::class)
class SchoolMailMessageViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()

    // What the account and the notices launch, joined before TemporaryFolder deletes the cache
    // a sign-out may still be wiping there.
    private val appScope = testApplicationScope()

    @After
    fun stopTheAppScope() = appScope.cancelAndJoinBlocking()

    private val repo = FakeSchoolMailRepository()
    private val notifier = RecordingNotifier()
    private val credentials = InMemoryCredentialStore()
    private lateinit var account: MailAccount
    private lateinit var cache: MailCache
    private lateinit var notices: SentCopyNotices

    @Before
    fun setUp() {
        cache = MailCache(tmp.newFolder("cache"))
        account = MailAccount(credentials, InMemoryMailStateStore(), FakeMailServer().factory(), cache,
            FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope)
        notices = SentCopyNotices(account, appScope)
    }

    // The same TestDispatcher backs both Dispatchers.Main and the injected @IoDispatcher, so a
    // withContext(io) hop stays synchronous under the test the way every other action already is.
    // Pass a [HeldDispatcher] as [io] instead to make a hop off Main observable.
    private fun vm(
        folder: String = "INBOX",
        uid: Long = 5,
        io: CoroutineDispatcher = main.dispatcher,
        saved: SavedStateHandle = SavedStateHandle(mapOf("folder" to folder, "uid" to uid)),
    ) = SchoolMailMessageViewModel(
        saved, repo, account, notifier, cache, schoolMailSite(), notices, io,
        // No fetch: a remote image's are MailBodyImagesTest's.
        MailBodyImages({ error("no fetch here") }, cache, io),
        AppPreferences(JvmContext()).mailTextSize,
    )

    private fun ready(vm: SchoolMailMessageViewModel) = vm.state.value.content as Content.Ready

    @Test
    fun `an unread HTML mail opens formatted with warnings, is marked seen and its notification cleared`() {
        repo.add("INBOX", mailSummary(5, from = MailAddress(null, "x@evil.example")))
        repo.bodies[5] = MailBody("""<p>hi <img src="https://t.example/p.gif"></p>""", null, emptyList(), emptyMap())
        val vm = vm()
        vm.load()
        assertEquals(ViewMode.FORMATTED, vm.state.value.mode)
        assertEquals(1, ready(vm).html!!.blockedRemoteImages)
        assertEquals("hi", ready(vm).plain)
        assertTrue(ready(vm).warnings.any { it is MailWarning.ExternalSender })
        assertEquals(listOf(Triple("INBOX", 5L, true)), repo.seenCalls)
        assertEquals(listOf(5L), notifier.cancelledUids)

        vm.loadRemoteImages()
        assertTrue(vm.state.value.remoteImagesAllowed)
        assertEquals(0, ready(vm).html!!.blockedRemoteImages)
    }

    // --- none of the parsing happens on the main thread --------------------------------------

    /** The header's To and Cc lines pick it out; it comes out of the encrypted credential store. */
    @Test
    fun `the student's own address is read off the main thread, without holding up the mail`() {
        credentials.mailStudentId = "B10000001"
        credentials.mailPassword = "pw"
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "hi", emptyList(), emptyMap())
        val io = HeldDispatcher()
        val vm = vm(io = io)
        vm.load()
        assertEquals(null, vm.state.value.selfAddress)
        // The header is already up.
        assertTrue(vm.state.value.content is Content.LoadingBody)

        io.drain()
        assertEquals("b10000001@mail.ntust.edu.tw", vm.state.value.selfAddress)
    }

    @Test
    fun `sanitizing, the document build and the plain-text pass all wait on the IO dispatcher`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody("""<p>hi <img src="https://t.example/p.gif"></p>""", null, emptyList(), emptyMap())
        val io = HeldDispatcher()
        val vm = vm(io = io)
        vm.load()
        // The body is already in hand, and still nothing has been parsed: that whole pass --
        // jsoup, the Cleaner, the CSS filter, the Base64 inlining -- is parked on io.
        assertTrue(vm.state.value.content is Content.LoadingBody)

        io.drain()
        assertTrue(vm.state.value.content is Content.Ready)
        assertEquals(1, ready(vm).html!!.blockedRemoteImages)
        assertEquals("hi", ready(vm).plain)
    }

    @Test
    fun `loading remote images waits on the IO dispatcher and shows progress while it does`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody("""<p><img src="https://t.example/p.gif"></p>""", null, emptyList(), emptyMap())
        val io = HeldDispatcher()
        val vm = vm(io = io)
        vm.load()
        io.drain()

        vm.loadRemoteImages()
        assertTrue(vm.state.value.loadingRemoteImages)
        assertFalse(vm.state.value.remoteImagesAllowed)
        assertEquals(1, ready(vm).html!!.blockedRemoteImages)
        // A second tap while that pass is still running does not start another one.
        vm.loadRemoteImages()
        assertEquals(1, io.pending)

        io.drain()
        assertFalse(vm.state.value.loadingRemoteImages)
        assertTrue(vm.state.value.remoteImagesAllowed)
        assertEquals(0, ready(vm).html!!.blockedRemoteImages)
    }

    /**
     * The mail goes out ahead of the background download: its summary and its body are asked for
     * in one ahead block, so the download's next batch does not get in between the two.
     */
    @Test
    fun `a mail's summary and body are asked for ahead of the background download`() {
        repo.add("INBOX", mailSummary(5, seen = true))
        repo.bodies[5] = MailBody(null, "hello", emptyList(), emptyMap())
        val vm = vm()
        vm.load()
        assertTrue(vm.state.value.content is Content.Ready)
        assertEquals(listOf("summary", "body"), repo.askedAhead)
    }

    @Test
    fun `a plain-text mail opens as text and a read mail is not marked again`() {
        repo.add("INBOX", mailSummary(5, seen = true))
        repo.bodies[5] = MailBody(null, "hello", emptyList(), emptyMap())
        val vm = vm()
        vm.load()
        assertEquals(ViewMode.PLAIN, vm.state.value.mode)
        assertNull(ready(vm).html)
        assertTrue(repo.seenCalls.isEmpty())
    }

    @Test
    fun `the source loads straight away, however large the mail, and is asked for only once`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "hello", emptyList(), emptyMap())
        val vm = vm()
        vm.load()
        vm.selectMode(ViewMode.SOURCE)
        assertEquals(repo.raw, vm.state.value.source)
        assertEquals(1, repo.rawSourceCalls)

        // Switching away and back reuses what is already in state; across visits the repository's
        // own cache covers it (see MailRepositoryTest). Nothing asks the user first any more.
        vm.selectMode(ViewMode.PLAIN)
        vm.selectMode(ViewMode.SOURCE)
        assertEquals(1, repo.rawSourceCalls)
    }

    @Test
    fun `a source that fails to load says so in place, and Retry loads it`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "hello", emptyList(), emptyMap())
        repo.rawSourceError = MailError.Network()
        val vm = vm()
        vm.load()
        vm.selectMode(ViewMode.SOURCE)
        assertNull(vm.state.value.source)
        assertFalse(vm.state.value.sourceLoading)
        // Where the source would be, not a toast that leaves a blank view behind it.
        assertTrue(vm.state.value.sourceError is MailError.Network)
        assertNull(vm.state.value.actionError)

        repo.rawSourceError = null
        vm.retrySource()
        assertEquals(repo.raw, vm.state.value.source)
        assertNull(vm.state.value.sourceError)
    }

    // A rejection that comes back after a sign-out, or another sign-in, is the account's that
    // left: the repository records the refusal for the sign-in that sent the login, and the screen
    // must not then mark the one signed in now as refused (spec §7.4).

    @Test
    fun `a mail refused after its account left leaves the next sign-in alone`() {
        repo.add("INBOX", mailSummary(5))
        repo.onBody = { account.signOut(SignOutReason.MAIL) }
        repo.bodyError = MailError.AuthFailed()

        vm().load()

        assertFalse(account.authFailed.value)
    }

    @Test
    fun `a source refused after its account left leaves the next sign-in alone`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "hello", emptyList(), emptyMap())
        repo.onRawSource = { account.signOut(SignOutReason.MAIL) }
        repo.rawSourceError = MailError.AuthFailed()
        val vm = vm()
        vm.load()

        vm.selectMode(ViewMode.SOURCE)

        assertFalse(account.authFailed.value)
    }

    @Test
    fun `a delete refused after its account left leaves the next sign-in alone`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "hello", emptyList(), emptyMap())
        repo.onDelete = { account.signOut(SignOutReason.MAIL) }
        repo.deleteError = MailError.AuthFailed()
        val vm = vm()
        vm.load()

        vm.delete()

        assertFalse(account.authFailed.value)
    }

    @Test
    fun `a source refused for a rejected password still reaches the account`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "hello", emptyList(), emptyMap())
        repo.rawSourceError = MailError.AuthFailed()
        val vm = vm()
        vm.load()
        vm.selectMode(ViewMode.SOURCE)
        assertTrue(account.authFailed.value)
    }

    @Test
    fun `a body that fails to load is loaded again by Retry`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodyError = MailError.Network()
        val vm = vm()
        vm.load()
        assertTrue(vm.state.value.content is Content.Failed)
        repo.bodyError = null
        repo.bodies[5] = MailBody(null, "hello", emptyList(), emptyMap())
        vm.load()
        assertEquals("hello", ready(vm).plain)
    }

    @Test
    fun `a body that cannot be parsed falls back to the source`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodyError = MailError.Protocol("bad mime")
        val vm = vm()
        vm.load()
        assertTrue(vm.state.value.parseFailed)
        assertEquals(ViewMode.SOURCE, vm.state.value.mode)
        assertEquals(repo.raw, vm.state.value.source)
    }

    // --- the header-known-before-body-loads state -------------------------------------------

    @Test
    fun `the header's summary is available as LoadingBody while the body is still being fetched`() {
        val summary = mailSummary(5, from = MailAddress("Someone", "someone@ntust.edu.tw"))
        repo.add("INBOX", summary)
        repo.bodies[5] = MailBody(null, "hello", emptyList(), emptyMap())
        val vm = vm()
        var seenDuringBody: Content.LoadingBody? = null
        repo.onBody = { seenDuringBody = vm.state.value.content as? Content.LoadingBody }
        vm.load()
        assertEquals(summary, seenDuringBody?.summary)
        // ...and once the body arrives, it moves on to Ready rather than staying stuck there.
        assertTrue(vm.state.value.content is Content.Ready)
    }

    @Test
    fun `a body that fails to parse still passes through LoadingBody on its way to the source fallback`() {
        val summary = mailSummary(5)
        repo.add("INBOX", summary)
        repo.bodyError = MailError.Protocol("bad mime")
        val vm = vm()
        var seenDuringBody: Content.LoadingBody? = null
        repo.onBody = { seenDuringBody = vm.state.value.content as? Content.LoadingBody }
        vm.load()
        assertEquals(summary, seenDuringBody?.summary)
        assertTrue(vm.state.value.content is Content.Ready)
        assertTrue(vm.state.value.parseFailed)
    }

    @Test
    fun `a message that is gone lands in Failed instead of leaving a header with a spinner forever`() {
        // No repo.add(...): summary() returns null for this uid.
        val vm = vm()
        vm.load()
        assertTrue(vm.state.value.content is Content.Failed)
    }

    // --- load() idempotency ---------------------------------------------------------------

    @Test
    fun `re-entering after loading remote images keeps them loaded instead of resetting`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody("""<p><img src="https://t.example/p.gif"></p>""", null, emptyList(), emptyMap())
        val vm = vm()
        vm.load()
        vm.loadRemoteImages()
        assertTrue(vm.state.value.remoteImagesAllowed)
        assertEquals(0, ready(vm).html!!.blockedRemoteImages)

        // e.g. LaunchedEffect(Unit) { load() } rerunning after Reply-and-back or a config change.
        vm.load()
        assertTrue(vm.state.value.remoteImagesAllowed)
        assertEquals(0, ready(vm).html!!.blockedRemoteImages)
        assertEquals(ViewMode.FORMATTED, vm.state.value.mode)
        // Marked seen once, not flashed through Loading and marked again.
        assertEquals(listOf(Triple("INBOX", 5L, true)), repo.seenCalls)
    }

    @Test
    fun `a retry after a failed load still reloads`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodyError = MailError.Network()
        val vm = vm()
        vm.load()
        assertTrue(vm.state.value.content is Content.Failed)

        repo.bodyError = null
        repo.bodies[5] = MailBody(null, "hello", emptyList(), emptyMap())
        vm.load()
        assertTrue(vm.state.value.content is Content.Ready)
    }

    @Test
    fun `a delete outside the trash moves the mail there at once, and one inside it asks first`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "x", emptyList(), emptyMap())
        val inbox = vm()
        inbox.load()
        inbox.delete()
        assertFalse(inbox.state.value.confirmDeleteForever)
        assertEquals(listOf("INBOX" to 5L), repo.deleted)
        assertTrue(inbox.state.value.closed)

        repo.add("回收筒", mailSummary(9))
        repo.bodies[9] = MailBody(null, "x", emptyList(), emptyMap())
        val trash = vm("回收筒", 9)
        trash.load()
        trash.delete()
        assertTrue(trash.state.value.confirmDeleteForever)
        assertEquals(1, repo.deleted.size)
        trash.confirmDeleteForever(true)
        assertEquals("回收筒" to 9L, repo.deleted.last())
        assertTrue(trash.state.value.closed)
    }

    @Test
    fun `a second tap on delete, or on the question's yes, deletes once`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "x", emptyList(), emptyMap())
        val gate = CompletableDeferred<Unit>()
        repo.writeGate = gate
        val inbox = vm()
        inbox.load()
        repeat(2) { inbox.delete() }
        gate.complete(Unit)
        repo.writeGate = null
        main.dispatcher.scheduler.runCurrent()
        assertEquals(listOf("INBOX" to 5L), repo.deleted)

        repo.add("回收筒", mailSummary(9))
        repo.bodies[9] = MailBody(null, "x", emptyList(), emptyMap())
        val trash = vm("回收筒", 9)
        trash.load()
        trash.delete()
        repeat(2) { trash.confirmDeleteForever(true) }
        assertEquals(listOf("INBOX" to 5L, "回收筒" to 9L), repo.deleted)
    }

    @Test
    fun `a yes to destroying a mail, the student having signed in again since it was asked, does nothing`() {
        runBlocking { account.signIn("b10000001", "pw") }
        repo.add("回收筒", mailSummary(9))
        repo.bodies[9] = MailBody(null, "x", emptyList(), emptyMap())
        val vm = vm("回收筒", 9)
        vm.load()
        vm.delete()
        assertTrue(vm.state.value.confirmDeleteForever)
        runBlocking { account.signIn("b10000001", "pw") }

        vm.confirmDeleteForever(true)

        assertTrue(repo.deleted.isEmpty())
        assertFalse(vm.state.value.confirmDeleteForever)
        assertFalse(vm.state.value.closed)
        // Asked anew, it is this sign-in's.
        vm.delete()
        vm.confirmDeleteForever(true)
        assertEquals(listOf("回收筒" to 9L), repo.deleted)
    }

    @Test
    fun `a delete whose account left while the server said where it goes is not made`() {
        runBlocking { account.signIn("b10000001", "pw") }
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "x", emptyList(), emptyMap())
        val gate = CompletableDeferred<Unit>()
        repo.trashGate = gate
        val vm = vm()
        vm.load()
        vm.delete()
        account.signOut(SignOutReason.MAIL)
        gate.complete(Unit)
        main.dispatcher.scheduler.runCurrent()
        assertTrue(repo.deleted.isEmpty())
        assertNull(vm.state.value.actionError)
    }

    /**
     * An account whose trash folder is missing and could not be created still asks before it
     * destroys anything: the repository reports the delete as permanent, and the screen shows
     * the permanent-delete confirmation rather than deleting silently.
     */
    @Test
    fun `an account with no trash folder still gets the permanent-delete confirmation`() {
        repo.resolved = ResolvedFolders(
            SpecialFolder.entries.filter { it != SpecialFolder.TRASH }.associateWith { it.decodedName }, emptyList(),
        )
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "x", emptyList(), emptyMap())
        val vm = vm()
        vm.load()
        vm.delete()
        assertTrue(vm.state.value.confirmDeleteForever)
        assertTrue(repo.deleted.isEmpty())
        vm.confirmDeleteForever(true)
        assertEquals(listOf("INBOX" to 5L), repo.deleted)
    }

    @Test
    fun `declining to destroy the mail leaves it open and deletes nothing`() {
        repo.add("回收筒", mailSummary(9))
        repo.bodies[9] = MailBody(null, "x", emptyList(), emptyMap())
        val vm = vm("回收筒", 9)
        vm.load()
        vm.delete()
        assertTrue(vm.state.value.confirmDeleteForever)
        vm.confirmDeleteForever(false)
        assertFalse(vm.state.value.confirmDeleteForever)
        assertTrue(repo.deleted.isEmpty())
        assertFalse(vm.state.value.closed)
    }

    @Test
    fun `move targets skip the current folder and moving closes the mail`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "x", emptyList(), emptyMap())
        val vm = vm()
        vm.load()
        assertEquals(listOf("寄件備份匣", "草稿匣", "廣告信匣", "回收筒", "Moodle 課程討論區"), vm.moveTargets())
        vm.moveTo("回收筒")
        assertEquals(Triple("INBOX", 5L, "回收筒"), repo.moved.single())
        assertTrue(vm.state.value.closed)
    }

    // --- mail theme: a genuine change rebuilds the already-loaded document -------------------

    @Test
    fun `a theme change while a mail is open rebuilds the document with the new colors, preserving remote-image state`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody("""<p><img src="https://t.example/p.gif"></p>""", null, emptyList(), emptyMap())
        val vm = vm()
        vm.load()
        vm.loadRemoteImages()
        assertTrue(vm.state.value.remoteImagesAllowed)

        val dark = MailHtmlTheme(background = "#121212", foreground = "#e6e6e6", isDark = true)
        vm.setMailTheme(dark)
        val document = ready(vm).document!!
        assertTrue(document.html, document.html.contains("background:#121212"))
        assertTrue(document.html, document.html.contains("color:#e6e6e6"))
        assertTrue(document.html, document.html.contains("color-scheme:dark"))
        // The rebuild reads allowRemoteImages back off state rather than hardcoding false, so
        // remote images already allowed before the theme changed are not silently re-blocked.
        assertTrue(document.html, document.html.contains("img-src data: https: http:"))
    }

    @Test
    fun `view in light mode redraws an open mail on white paper, and turning it off redraws it dark`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody("<p>hi</p>", null, emptyList(), emptyMap())
        val vm = vm()
        vm.load()
        val dark = MailHtmlTheme(background = "#121212", foreground = "#e6e6e6", isDark = true)
        vm.setMailTheme(dark)

        vm.setViewInLight(true)
        assertTrue(vm.state.value.viewInLight)
        val light = ready(vm).document!!.html
        assertTrue(light, light.contains("background:#ffffff;color:#000000"))
        assertTrue(light, light.contains("color-scheme:light"))

        vm.setViewInLight(false)
        assertFalse(vm.state.value.viewInLight)
        val back = ready(vm).document!!.html
        assertTrue(back, back.contains("background:#121212;color:#e6e6e6"))
        assertTrue(back, back.contains("color-scheme:dark"))
    }

    @Test
    fun `setting the same theme twice does not rebuild the document`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody("<p>hi</p>", null, emptyList(), emptyMap())
        val vm = vm()
        vm.load()
        val dark = MailHtmlTheme(background = "#121212", foreground = "#e6e6e6", isDark = true)
        vm.setMailTheme(dark)
        val document = ready(vm).document

        vm.setMailTheme(dark)
        assertSame(document, ready(vm).document)
    }

    @Test
    fun `a theme change on a plain-text mail does nothing -- there is no document to rebuild`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "hello", emptyList(), emptyMap())
        val vm = vm()
        vm.load()
        vm.setMailTheme(MailHtmlTheme(background = "#121212", foreground = "#e6e6e6", isDark = true))
        assertNull(ready(vm).document)
    }

    // --- the page a mail opens on: white paper for one that sets colors of its own -----------

    private val darkApp = MailHtmlTheme(background = "#121212", foreground = "#e6e6e6", isDark = true)

    private val colored = """<table bgcolor="#ffffff"><tr><td>Notice</td></tr></table>"""

    private fun open(
        html: String,
        io: CoroutineDispatcher = main.dispatcher,
        app: MailHtmlTheme = darkApp,
        saved: SavedStateHandle = SavedStateHandle(mapOf("folder" to "INBOX", "uid" to 5L)),
    ): SchoolMailMessageViewModel {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(html, null, emptyList(), emptyMap())
        return vm(io = io, saved = saved).apply {
            setMailTheme(app)
            load()
        }
    }

    private fun SchoolMailMessageViewModel.page() = ready(this).document!!.html

    @Test
    fun `a mail that sets colors of its own opens on white paper in a dark app, built once`() {
        val io = HeldDispatcher()
        val vm = open(colored, io)
        // Step by step, so a document shown dark and then rebuilt would be seen in between.
        val shown = mutableListOf<LinkedHtml>()
        while (io.pending > 0) {
            io.runNext()
            (vm.state.value.content as? Content.Ready)?.document?.let { if (shown.lastOrNull() !== it) shown += it }
        }
        assertTrue(vm.state.value.viewInLight)
        assertEquals("one document, built once", 1, shown.size)
        assertTrue(shown.single().html, shown.single().html.contains("background:#ffffff;color:#000000"))
    }

    @Test
    fun `the reader's choice of page sticks through theme changes and a process restore`() {
        val saved = SavedStateHandle(mapOf("folder" to "INBOX", "uid" to 5L))
        val vm = open(colored, saved = saved)
        vm.setViewInLight(false)
        assertFalse(vm.state.value.viewInLight)
        assertTrue(vm.page(), vm.page().contains("background:#121212;color:#e6e6e6"))

        vm.setMailTheme(MailHtmlTheme(background = "#f2f2f7", foreground = "#1c1c1e", isDark = false))
        vm.setMailTheme(darkApp)
        assertFalse(vm.state.value.viewInLight)
        assertTrue(vm.page(), vm.page().contains("background:#121212;color:#e6e6e6"))

        // The same saved state, as Android hands it to the view model made again after a process death.
        val restored = vm(saved = saved).apply {
            setMailTheme(darkApp)
            load()
        }
        assertFalse(restored.state.value.viewInLight)
        assertTrue(restored.page(), restored.page().contains("background:#121212;color:#e6e6e6"))
    }

    @Test
    fun `a light app keeps its own page, and white paper comes back when it turns dark`() {
        val lightApp = MailHtmlTheme(background = "#f2f2f7", foreground = "#1c1c1e", isDark = false)
        val vm = open(colored, app = lightApp)
        assertTrue(vm.state.value.viewInLight)
        assertTrue(vm.page(), vm.page().contains("background:#f2f2f7;color:#1c1c1e"))

        vm.setMailTheme(darkApp)
        assertTrue(vm.page(), vm.page().contains("background:#ffffff;color:#000000"))
    }

    @Test
    fun `a mail whose colors show nothing stays on the app's page`() {
        val mails = listOf(
            """<p>Read <a href="https://a.example" style="color: inherit">more</a></p>""",
            """<p><span style="background-color: transparent">Pasted</span></p>""",
            """<table><tr><td bgcolor="transparent">Cell</td></tr></table>""",
            "<p>hi</p>",
        )
        for (mail in mails) {
            val vm = open(mail)
            val document = ready(vm).document!!.html
            assertTrue("$mail -> $document", document.contains("background:#121212;color:#e6e6e6"))
        }
    }

    // --- attachments: share -----------------------------------------------------------------

    @Test
    fun `sharing downloads the attachment for the share sheet, asking first for a risky one`() {
        val risky = MailAttachment("2", "invoice.pdf.exe", "application/octet-stream", 10, null)
        val safe = MailAttachment("3", "notes.txt", "text/plain", 5, null)
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodies[5] = MailBody(null, "see attached", listOf(risky, safe), emptyMap())
        val vm = vm()
        vm.load()

        vm.requestShare(safe)
        val shared = vm.state.value.shareRequest!!
        assertEquals("notes.txt", shared.file.name)
        assertEquals("text/plain", shared.contentType)
        assertEquals("attachment 3", shared.file.readText())
        assertTrue(shared.file.canonicalPath.startsWith(cache.attachmentsDir.canonicalPath))
        assertNull("sharing is not opening", vm.state.value.openRequest)
        vm.consumeShareRequest()
        assertNull(vm.state.value.shareRequest)

        vm.requestShare(risky)
        assertEquals(PendingAttachment(risky, AttachmentAction.SHARE), vm.state.value.confirmAttachment)
        assertNull(vm.state.value.shareRequest)
        vm.confirmAttachment(true)
        assertEquals("invoice.pdf.exe", vm.state.value.shareRequest!!.file.name)
    }

    // --- attachments: open ------------------------------------------------------------------

    @Test
    fun `risky attachments ask before opening, safe ones open at once`() {
        val risky = MailAttachment("2", "invoice.pdf.exe", "application/octet-stream", 10, null)
        val safe = MailAttachment("3", "notes.txt", "text/plain", 5, null)
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodies[5] = MailBody(null, "see attached", listOf(risky, safe), emptyMap())
        val vm = vm()
        vm.load()

        vm.requestOpen(risky)
        assertEquals(PendingAttachment(risky, AttachmentAction.OPEN), vm.state.value.confirmAttachment)
        assertNull(vm.state.value.openRequest)
        vm.confirmAttachment(true)
        val file = vm.state.value.openRequest!!.file
        assertEquals("invoice.pdf.exe", file.name)
        assertEquals("attachment 2", file.readText())
        assertTrue(file.canonicalPath.startsWith(cache.attachmentsDir.canonicalPath))
        vm.consumeOpenRequest()

        vm.requestOpen(safe)
        assertNull(vm.state.value.confirmAttachment)
        assertEquals("notes.txt", vm.state.value.openRequest!!.file.name)
    }

    @Test
    fun `a failed download deletes the partial cache slot instead of leaving it behind`() {
        val att = MailAttachment("2", "a.pdf", "application/pdf", 10, null)
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodies[5] = MailBody(null, "x", listOf(att), emptyMap())
        repo.writeAttachmentError = MailError.Network()
        val vm = vm()
        vm.load()
        vm.requestOpen(att)
        assertTrue(vm.state.value.actionError is MailError.Network)
        assertNull(vm.state.value.openRequest)
        assertTrue(vm.state.value.downloading.isEmpty())
        assertTrue(cache.attachmentsDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `an attachment refused at the size ceiling leaves no half-written file in the cache`() {
        // The ceiling is only reached mid-stream -- the declared size says 10 bytes -- so the
        // download has already put bytes in the cache slot by the time it fails.
        val att = MailAttachment("2", "a.pdf", "application/pdf", 10, null)
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodies[5] = MailBody(null, "x", listOf(att), emptyMap())
        repo.writeAttachmentPartial = "the first megabytes of it"
        repo.writeAttachmentError = MailError.TooLarge(MailLimits.ATTACHMENT_BYTES + 1, MailLimits.ATTACHMENT_BYTES)
        val vm = vm()
        vm.load()
        vm.requestOpen(att)
        assertTrue(vm.state.value.actionError is MailError.TooLarge)
        assertNull(vm.state.value.openRequest)
        assertTrue(vm.state.value.downloading.isEmpty())
        assertTrue(cache.attachmentsDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `a save refused at the size ceiling cleans up rather than leaving a truncated file`() {
        val att = MailAttachment("2", "a.pdf", "application/pdf", 10, null)
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodies[5] = MailBody(null, "x", listOf(att), emptyMap())
        repo.writeAttachmentPartial = "the first megabytes of it"
        repo.writeAttachmentError = MailError.TooLarge(MailLimits.ATTACHMENT_BYTES + 1, MailLimits.ATTACHMENT_BYTES)
        val vm = vm()
        vm.load()
        var cleanedUp = false
        vm.saveAttachment(att, open = { ByteArrayOutputStream() }, onFailure = { cleanedUp = true })
        // A stream was opened and written to, so the document the picker created is deleted: a
        // file short by an unknown amount reads as a successful save.
        assertTrue(cleanedUp)
        assertTrue(vm.state.value.actionError is MailError.TooLarge)
        assertEquals(0, vm.state.value.savedCount)
        assertTrue(vm.state.value.downloading.isEmpty())
    }

    @Test
    fun `a second open request for an attachment already downloading is ignored`() {
        val att = MailAttachment("2", "a.pdf", "application/pdf", 10, null)
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodies[5] = MailBody(null, "x", listOf(att), emptyMap())
        val vm = vm()
        vm.load()

        var writes = 0
        repo.onWriteAttachment = {
            writes++
            if (writes == 1) vm.requestOpen(att)
        }
        vm.requestOpen(att)
        assertEquals(1, writes)
        assertTrue(vm.state.value.downloading.isEmpty())
    }

    // --- attachments: save (spec lines 416/653 -- confirm before opening OR saving) ---------

    @Test
    fun `saving a risky attachment asks first, a safe one goes straight to the document picker`() {
        val risky = MailAttachment("2", "invoice.pdf.exe", "application/octet-stream", 10, null)
        val safe = MailAttachment("3", "notes.txt", "text/plain", 5, null)
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodies[5] = MailBody(null, "see attached", listOf(risky, safe), emptyMap())
        val vm = vm()
        vm.load()

        vm.requestSave(risky)
        assertEquals(PendingAttachment(risky, AttachmentAction.SAVE), vm.state.value.confirmAttachment)
        assertNull(vm.state.value.saveRequest)
        vm.confirmAttachment(true)
        assertEquals(risky, vm.state.value.saveRequest)
        vm.consumeSaveRequest()
        assertNull(vm.state.value.saveRequest)

        vm.requestSave(safe)
        assertNull(vm.state.value.confirmAttachment)
        assertEquals(safe, vm.state.value.saveRequest)
    }

    @Test
    fun `declining the confirmation neither opens nor requests saving`() {
        val risky = MailAttachment("2", "invoice.pdf.exe", "application/octet-stream", 10, null)
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodies[5] = MailBody(null, "x", listOf(risky), emptyMap())
        val vm = vm()
        vm.load()
        vm.requestSave(risky)
        vm.confirmAttachment(false)
        assertNull(vm.state.value.confirmAttachment)
        assertNull(vm.state.value.saveRequest)
        assertNull(vm.state.value.openRequest)
    }

    @Test
    fun `saving writes the attachment to the chosen document`() {
        val att = MailAttachment("2", "a.pdf", "application/pdf", 10, null)
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodies[5] = MailBody(null, "x", listOf(att), emptyMap())
        val vm = vm()
        vm.load()
        val out = ByteArrayOutputStream()
        vm.saveAttachment(att, open = { out })
        assertEquals("attachment 2", out.toString())
        assertEquals(1, vm.state.value.savedCount)
    }

    @Test
    fun `a save the picker answered before the body loaded still writes once it has`() {
        // The process died while the SAF picker was foregrounded: the screen gets its remembered
        // part ID back, the view model has nothing loaded yet, and the result lands first.
        val att = MailAttachment("2", "a.pdf", "application/pdf", 10, null)
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodies[5] = MailBody(null, "x", listOf(att), emptyMap())
        val vm = vm()
        val out = ByteArrayOutputStream()
        vm.saveToPart("2", open = { out })
        assertEquals("", out.toString())

        vm.load()
        assertEquals("attachment 2", out.toString())
        assertEquals(1, vm.state.value.savedCount)
        assertNull(vm.state.value.actionError)
    }

    @Test
    fun `a save for a part the loaded mail does not have says so instead of doing nothing`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "x", emptyList(), emptyMap())
        val vm = vm()
        vm.load()
        var cleanedUp = false
        vm.saveToPart("2", open = { ByteArrayOutputStream() }, onFailure = { cleanedUp = true })

        assertTrue(vm.state.value.actionError is MailError.Protocol)
        assertEquals(0, vm.state.value.savedCount)
        // Nothing was written through the document the picker created, so nothing is deleted --
        // the user may have pointed it at a file they still want.
        assertFalse(cleanedUp)
    }

    @Test
    fun `a save whose part ID the screen lost is reported rather than dropped`() {
        val att = MailAttachment("2", "a.pdf", "application/pdf", 10, null)
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodies[5] = MailBody(null, "x", listOf(att), emptyMap())
        val vm = vm()
        vm.load()
        vm.saveToPart(null, open = { ByteArrayOutputStream() })
        assertTrue(vm.state.value.actionError is MailError.Protocol)
        assertEquals(0, vm.state.value.savedCount)
    }

    @Test
    fun `a save answered while the mail itself fails to load is reported, not dropped`() {
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodyError = MailError.Network()
        val vm = vm()
        vm.saveToPart("2", open = { ByteArrayOutputStream() })
        vm.load()
        assertTrue(vm.state.value.content is Content.Failed)
        assertTrue(vm.state.value.actionError is MailError.Protocol)
    }

    @Test
    fun `a write that fails after a stream was opened runs the cleanup callback`() {
        val att = MailAttachment("2", "a.pdf", "application/pdf", 10, null)
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodies[5] = MailBody(null, "x", listOf(att), emptyMap())
        repo.writeAttachmentError = MailError.Network()
        val vm = vm()
        vm.load()
        val out = ByteArrayOutputStream()
        var cleanedUp = false
        vm.saveAttachment(att, open = { out }, onFailure = { cleanedUp = true })
        assertTrue(cleanedUp)
        assertTrue(vm.state.value.actionError is MailError.Network)
        assertEquals(0, vm.state.value.savedCount)
        assertTrue(vm.state.value.downloading.isEmpty())
    }

    @Test
    fun `open() returning null never runs the cleanup callback`() {
        // ACTION_CREATE_DOCUMENT can hand back a Uri the user picked to overwrite an existing
        // file; if the provider then fails to open it (open() returns null here), nothing was
        // ever touched, so deleting would destroy a file the user never asked to lose.
        val att = MailAttachment("2", "a.pdf", "application/pdf", 10, null)
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodies[5] = MailBody(null, "x", listOf(att), emptyMap())
        val vm = vm()
        vm.load()
        var cleanedUp = false
        vm.saveAttachment(att, open = { null }, onFailure = { cleanedUp = true })
        assertFalse(cleanedUp)
        assertTrue(vm.state.value.actionError is MailError.Protocol)
        assertEquals(0, vm.state.value.savedCount)
    }

    @Test
    fun `open() throwing never runs the cleanup callback`() {
        val att = MailAttachment("2", "a.pdf", "application/pdf", 10, null)
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodies[5] = MailBody(null, "x", listOf(att), emptyMap())
        val vm = vm()
        vm.load()
        var cleanedUp = false
        vm.saveAttachment(att, open = { throw MailError.Protocol("provider unavailable") }, onFailure = { cleanedUp = true })
        assertFalse(cleanedUp)
        assertTrue(vm.state.value.actionError is MailError.Protocol)
        assertEquals(0, vm.state.value.savedCount)
    }

    // --- read / unread ----------------------------------------------------------------------

    @Test
    fun `Mark unread keeps the mail open, and Mark read takes it back`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "hello", emptyList(), emptyMap())
        val vm = vm()
        vm.load()
        // Opening it read it, and the menu has to know that to offer Mark unread.
        assertTrue(ready(vm).summary.flags.seen)

        vm.toggle(MarkFlag.SEEN)
        assertEquals(Triple("INBOX", 5L, false), repo.seenCalls.last())
        assertFalse(ready(vm).summary.flags.seen)
        assertFalse(vm.state.value.closed)

        vm.toggle(MarkFlag.SEEN)
        assertEquals(Triple("INBOX", 5L, true), repo.seenCalls.last())
        assertTrue(ready(vm).summary.flags.seen)
        assertFalse(vm.state.value.closed)
    }

    /** #860: Flag and Unflag go the way read does, and the mail stays open; only where its folder keeps `\Flagged`. */
    @Test
    fun `Flag and Unflag keep the mail open, and leave it read`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "hello", emptyList(), emptyMap())
        val vm = vm()
        vm.load()
        assertTrue(vm.canFlag.value)

        vm.toggle(MarkFlag.FLAGGED)
        assertEquals(Triple("INBOX", 5L, true), repo.flagCalls.last())
        assertTrue(ready(vm).summary.flags.flagged)
        assertTrue(ready(vm).summary.flags.seen)
        assertFalse(vm.state.value.closed)

        vm.toggle(MarkFlag.FLAGGED)
        assertEquals(Triple("INBOX", 5L, false), repo.flagCalls.last())
        assertFalse(ready(vm).summary.flags.flagged)
    }

    /** Codex round 1 on #860: opened offline, the folder's check failed; once the mail loads, it is asked again. */
    @Test
    fun `a flag check that failed is asked again once the mail loads`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "hello", emptyList(), emptyMap())
        repo.bodyError = MailError.Network()
        repo.storesFlaggedError = MailError.Network()
        val vm = vm()
        vm.load()
        assertTrue(vm.state.value.content is SchoolMailMessageViewModel.Content.Failed)
        assertFalse(vm.canFlag.value)

        repo.bodyError = null
        repo.storesFlaggedError = null
        vm.load()

        assertTrue(vm.canFlag.value)
    }

    /**
     * Codex round 2 on #860: a mail the phone has, opened offline, loads with the folder's check
     * failed. Nothing loads again, so the check tries again on its own while the server is out of
     * reach, and Flag shows once it answers.
     */
    @Test
    fun `a flag check that failed on a loaded mail tries again while the server is out of reach`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "hello", emptyList(), emptyMap())
        repo.storesFlaggedError = MailError.Network()
        val vm = vm()
        vm.load()
        assertTrue(vm.state.value.content is SchoolMailMessageViewModel.Content.Ready)
        assertFalse(vm.canFlag.value)

        repo.storesFlaggedError = null
        main.dispatcher.scheduler.advanceTimeBy(5 * 60_000L)
        main.dispatcher.scheduler.runCurrent()

        assertTrue(vm.canFlag.value)
    }

    @Test
    fun `a mail in a folder that keeps no Flagged is offered no flag`() {
        repo.foldersWithoutFlagged += "INBOX"
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "hello", emptyList(), emptyMap())
        val vm = vm()
        vm.load()

        assertFalse(vm.canFlag.value)
    }

    @Test
    fun `a read toggle the server refuses leaves the flag as it was`() {
        repo.add("INBOX", mailSummary(5, seen = true))
        repo.bodies[5] = MailBody(null, "hello", emptyList(), emptyMap())
        val vm = vm()
        vm.load()
        repo.seenError = MailError.ServerBusy()
        vm.toggle(MarkFlag.SEEN)
        assertTrue(ready(vm).summary.flags.seen)
        assertTrue(vm.state.value.actionError is MailError.ServerBusy)
    }

    // --- links in a plain-text mail ------------------------------------------------------------

    @Test
    fun `a plain-text mail's URLs and addresses are links that go through the same check`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "Hours: https://www.lib.ntust.edu.tw/hours\nAsk library@mail.ntust.edu.tw", emptyList(), emptyMap())
        val vm = vm()
        vm.load()

        val content = ready(vm)
        assertEquals(ViewMode.PLAIN, vm.state.value.mode)
        assertEquals(
            listOf("https://www.lib.ntust.edu.tw/hours", "library@mail.ntust.edu.tw"),
            content.plainLinks.map { content.plain.substring(it.start, it.end) },
        )
        val web = vm.plainLinkTarget(0)!!
        assertEquals("https://www.lib.ntust.edu.tw/hours", web.href)
        assertEquals("www.lib.ntust.edu.tw", web.verdict.host)
        assertTrue(web.canOpen)
        val mail = vm.plainLinkTarget(1)!!
        assertEquals("mailto:library@mail.ntust.edu.tw", mail.href)
        assertTrue(mail.canOpen)
        assertNull(vm.plainLinkTarget(2))
    }

    // --- link target: addressed by index into the rewritten document's links -----------------

    @Test
    fun `linkTarget addresses a link by index, reading its own text and href`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(
            """<p><a href="HTTP://Evil.EXAMPLE">bank.example.com</a></p>""",
            null,
            emptyList(),
            emptyMap(),
        )
        val vm = vm()
        vm.load()

        val verdict = vm.linkTarget(0)!!.verdict
        assertTrue(verdict.mismatch)
        assertEquals("bank.example.com", verdict.shownHost)
        assertEquals("evil.example", verdict.host)
    }

    @Test
    fun `a decoy link sharing an href with an innocuous one is flagged only by its own index`() {
        // spec A.4.2: link 0 is innocuous (text matches where it goes); link 1 shares the same
        // href but claims to be ntust.edu.tw. Addressing by index means link 1's mismatch is
        // never hidden behind link 0's clean verdict, and link 0 is never wrongly flagged either
        // -- there is no href-based lookup left that a decoy could exploit.
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(
            """<p><a href="http://evil.example">evil.example</a> <a href="http://evil.example">ntust.edu.tw</a></p>""",
            null,
            emptyList(),
            emptyMap(),
        )
        val vm = vm()
        vm.load()

        assertFalse(vm.linkTarget(0)!!.verdict.mismatch)
        assertTrue(vm.linkTarget(1)!!.verdict.mismatch)
        assertEquals("ntust.edu.tw", vm.linkTarget(1)!!.verdict.shownHost)
        assertEquals("evil.example", vm.linkTarget(1)!!.verdict.host)
    }

    @Test
    fun `duplicate hrefs with different texts each map to their own index`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(
            """<p><a href="https://ntust.edu.tw">first</a> <a href="https://ntust.edu.tw">second</a></p>""",
            null,
            emptyList(),
            emptyMap(),
        )
        val vm = vm()
        vm.load()

        assertFalse(vm.linkTarget(0)!!.verdict.mismatch)
        assertFalse(vm.linkTarget(1)!!.verdict.mismatch)
        assertEquals("ntust.edu.tw", vm.linkTarget(0)!!.verdict.host)
        assertEquals("ntust.edu.tw", vm.linkTarget(1)!!.verdict.host)
    }

    @Test
    fun `Open is offered for exactly the schemes the app can launch`() {
        // The sanitizer's own a[href] allowlist is http/https/mailto, so a tel: href never
        // actually reaches a mail's link dialog -- but Open used to be enabled for every
        // non-http(s) scheme while openLink handled only these three, so the dialog's button
        // and what it does now read one shared list and cannot drift apart.
        assertFalse(SchoolMailMessageViewModel.targetOf(MailLink("call us", "tel:+886212345678")).canOpen)
        assertFalse(SchoolMailMessageViewModel.targetOf(MailLink("open", "intent://x#Intent;end")).canOpen)
        assertTrue(SchoolMailMessageViewModel.targetOf(MailLink("mail us", "mailto:x@ntust.edu.tw")).canOpen)
        assertTrue(SchoolMailMessageViewModel.targetOf(MailLink("MAIL US", "MAILTO:x@ntust.edu.tw")).canOpen)
        assertTrue(SchoolMailMessageViewModel.targetOf(MailLink("site", "https://ntust.edu.tw")).canOpen)
        // Unchanged: an http(s) href a browser-like parser rejects still cannot be opened.
        assertFalse(SchoolMailMessageViewModel.targetOf(MailLink("broken", "https://")).canOpen)
    }

    @Test
    fun `linkTarget on an out-of-range index is null instead of crashing`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody("""<p><a href="https://ntust.edu.tw">ntust.edu.tw</a></p>""", null, emptyList(), emptyMap())
        val vm = vm()
        vm.load()

        assertNull(vm.linkTarget(5))
    }

    // --- the link list is the rewritten document's own ---------------------------------------

    @Test
    fun `an anchor the parser clones out of a dropped element is judged by its own text and href`() {
        // The Cleaner drops <marquee> but keeps the <p> inside it -- a tree the HTML parser never
        // builds -- so parsing the sanitized markup again clones the <a> around "ntust.edu.tw": the
        // WebView shows four anchors where the sanitizer counted two. Tapping the visible
        // "ntust.edu.tw" must judge that anchor (a.example), not the sanitizer's second link.
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(
            """<p><a href="https://a.example">A<marquee><p>ntust.edu.tw</p></marquee>C</a></p><a href="https://evil.example"></a>""",
            null,
            emptyList(),
            emptyMap(),
        )
        val vm = vm()
        vm.load()

        assertEquals(2, ready(vm).html!!.links.size)
        assertEquals(4, ready(vm).document!!.links.size)
        val tapped = vm.linkTarget(1)!!.verdict
        assertEquals("a.example", tapped.host)
        assertEquals("ntust.edu.tw", tapped.shownHost)
        assertTrue(tapped.mismatch)
        assertEquals("evil.example", vm.linkTarget(3)!!.verdict.host)
    }

    // --- http(s) hrefs are judged, shown and opened the way a browser parses them -------------

    private fun loadLink(href: String, text: String): SchoolMailMessageViewModel {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody("""<p><a href="$href">$text</a></p>""", null, emptyList(), emptyMap())
        return vm().also { it.load() }
    }

    @Test
    fun `a backslash before an at sign ends the host the way a browser reads it`() {
        val target = loadLink("""https://evil.example\@ntust.edu.tw""", "ntust.edu.tw").linkTarget(0)!!
        assertEquals("evil.example", target.verdict.host)
        assertTrue(target.verdict.mismatch)
        // The string shown and opened is the one judged.
        assertEquals("https://evil.example/@ntust.edu.tw", target.href)
        assertTrue(target.canOpen)
    }

    @Test
    fun `a backslash before a school suffix does not pass the suffix check`() {
        val target = loadLink("""https://evil.example\.ntust.edu.tw""", "ntust.edu.tw").linkTarget(0)!!
        assertEquals("evil.example", target.verdict.host)
        assertTrue(target.verdict.mismatch)
        assertEquals("https://evil.example/.ntust.edu.tw", target.href)
        assertTrue(target.canOpen)
    }

    @Test
    fun `the last at sign ends the userinfo the way a browser reads it`() {
        val target = loadLink("https://x@a.ntust.edu.tw:pw@evil.example", "ntust.edu.tw").linkTarget(0)!!
        assertEquals("evil.example", target.verdict.host)
        assertTrue(target.verdict.mismatch)
        assertEquals("https://x%40a.ntust.edu.tw:pw@evil.example/", target.href)
        assertTrue(target.canOpen)
    }

    @Test
    fun `an http href a browser-like parser rejects is shown without an Open action`() {
        val target = loadLink("https://ntust.edu.tw:99999/", "ntust.edu.tw").linkTarget(0)!!
        assertFalse(target.canOpen)
        assertEquals("https://ntust.edu.tw:99999/", target.href)
        // It claims no host: the dialog falls back to showing the href itself.
        assertEquals("", target.verdict.host)
    }

    @Test
    fun `a mailto href is judged, shown and opened as written`() {
        val target = loadLink("mailto:Someone@Evil.example", "someone@ntust.edu.tw").linkTarget(0)!!
        assertEquals("mailto:Someone@Evil.example", target.href)
        assertEquals("Someone@Evil.example", target.verdict.host)
        assertTrue(target.verdict.mismatch)
        assertTrue(target.canOpen)
    }

    // --- normalizedHref: linear time (this stays only for the remote-image allowlist) -------

    @Test
    fun `normalizedHref stays linear-time on a line separator in a long fragment`() {
        // U+2028 is a line terminator to java.util.regex: without DOT_MATCHES_ALL `.` stops at it
        // and the engine backtracks through every optional group -- quadratic in the host length.
        // A plain space would not exercise that at all.
        val hostile = "https://" + "a".repeat(32_000) + "#\u2028x"
        val elapsed = measureTimeMillis { SchoolMailMessageViewModel.normalizedHref(hostile) }
        assertTrue("normalizedHref took ${elapsed}ms on a 32k-char hostile fragment", elapsed < 1000)
    }

    // --- FolderChanged on move/delete ----------------------------------------------------

    @Test
    fun `a folder-changed error while moving surfaces as an action error instead of closing the mail`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "x", emptyList(), emptyMap())
        repo.moveError = MailError.FolderChanged()
        val vm = vm()
        vm.load()
        vm.moveTo("回收筒")
        assertTrue(vm.state.value.actionError is MailError.FolderChanged)
        assertFalse(vm.state.value.closed)
    }

    @Test
    fun `a folder-changed error while deleting surfaces as an action error instead of closing the mail`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "x", emptyList(), emptyMap())
        repo.deleteError = MailError.FolderChanged()
        val vm = vm()
        vm.load()
        vm.delete()
        assertTrue(vm.state.value.actionError is MailError.FolderChanged)
        assertFalse(vm.state.value.closed)
    }

    // --- writes that outlive the account ------------------------------------------------

    @Test
    fun `a move the repository let go unsent is no failure to show`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "x", emptyList(), emptyMap())
        // Another student signed in over this one while the move waited for the session.
        repo.moveError = MailError.Abandoned()
        val vm = vm()
        vm.load()
        vm.moveTo("回收筒")
        assertNull("a write nobody wanted any more was shown as a failure", vm.state.value.actionError)
        assertFalse(vm.state.value.closed)
    }

    @Test
    fun `a delete whose password is rejected after the student signed in again is not theirs to see`() {
        runBlocking { account.signIn("b10000001", "pw") }
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody(null, "x", emptyList(), emptyMap())
        // The delete is on the connection when the student signs in again with a new password.
        val gate = CompletableDeferred<Unit>()
        repo.writeGate = gate
        repo.deleteError = MailError.AuthFailed()
        val vm = vm()
        vm.load()
        vm.delete()
        runBlocking { account.signIn("b10000001", "pw") }
        repo.writeGate = null
        gate.complete(Unit)
        main.dispatcher.scheduler.runCurrent()
        assertNull(vm.state.value.actionError)
        assertFalse("the old password's rejection marked the new sign-in rejected", account.authFailed.value)
    }

    // --- normalizedHref: direct asserts for the image-URL allowlist (MailWebView) -----------

    @Test
    fun `normalizedHref matches Chromium's form for an uppercase host`() {
        assertEquals(
            SchoolMailMessageViewModel.normalizedHref("http://example.com/"),
            SchoolMailMessageViewModel.normalizedHref("HTTP://Example.COM"),
        )
    }

    @Test
    fun `normalizedHref matches Chromium's form for an empty path`() {
        assertEquals(
            SchoolMailMessageViewModel.normalizedHref("https://example.com/"),
            SchoolMailMessageViewModel.normalizedHref("https://example.com"),
        )
    }

    @Test
    fun `normalizedHref matches Chromium's percent-encoded form for a non-ASCII path`() {
        assertEquals(
            SchoolMailMessageViewModel.normalizedHref("https://example.com/caf%C3%A9"),
            SchoolMailMessageViewModel.normalizedHref("https://example.com/café"),
        )
    }

    @Test
    fun `normalizedHref matches Chromium's percent-encoded form for a space in the path`() {
        assertEquals(
            SchoolMailMessageViewModel.normalizedHref("https://example.com/a%20b"),
            SchoolMailMessageViewModel.normalizedHref("https://example.com/a b"),
        )
    }

    @Test
    fun `a tapped image of the body opens as an attachment does, and only a picture`() {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = MailBody("<p>hi</p>", null, emptyList(), emptyMap())
        val vm = vm()
        vm.load()
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0)

        vm.previewImage("data:image/png;base64," + Base64.getEncoder().encodeToString(png))
        val request = vm.state.value.openRequest!!
        assertEquals("image/png", request.contentType)
        assertEquals("image.png", request.file.name)
        assertTrue(vm.state.value.downloading.isEmpty())
        vm.consumeOpenRequest()

        vm.previewImage("data:image/png;base64," + Base64.getEncoder().encodeToString("<svg onload=x>".toByteArray()))
        assertNull(vm.state.value.openRequest)
        assertNull(vm.state.value.actionError)
    }

    @Test
    fun `a sent-copy notice shows on the mail it was a reply to, and on no other`() {
        val vm = vm("INBOX", 5)
        notices.report(SentCopyNotice.NoFolder, SentCopyOrigin.Message("INBOX", 5), account.signInNow)
        assertEquals(SentCopyNotice.NoFolder, vm.sentCopyNotice.value)
        val other = vm("INBOX", 6)
        assertNull(other.sentCopyNotice.value)
        // A new mail from the list is the list's to say.
        notices.report(SentCopyNotice.Unknown, SentCopyOrigin.List, account.signInNow)
        assertNull(vm.sentCopyNotice.value)
    }
}
