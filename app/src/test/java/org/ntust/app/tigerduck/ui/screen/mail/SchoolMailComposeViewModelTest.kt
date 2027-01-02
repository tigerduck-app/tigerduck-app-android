@file:OptIn(ExperimentalCoroutinesApi::class)

package org.ntust.app.tigerduck.ui.screen.mail

import org.ntust.app.tigerduck.mail.imap.SpecialFolder
import org.ntust.app.tigerduck.mail.model.InlineImage
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.auth.session.Account
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.mail.ComposeMode
import org.ntust.app.tigerduck.mail.FakeDemoGate
import org.ntust.app.tigerduck.mail.FakeMailServer
import org.ntust.app.tigerduck.mail.FakeSchoolMailRepository
import org.ntust.app.tigerduck.mail.InMemoryCredentialStore
import org.ntust.app.tigerduck.mail.InMemoryMailStateStore
import org.ntust.app.tigerduck.mail.MailAccount
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.SentCopyNotice
import org.ntust.app.tigerduck.mail.SentCopyNotices
import org.ntust.app.tigerduck.mail.SentCopyOrigin
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.mail.RecordingNotifier
import org.ntust.app.tigerduck.mail.RecordingScheduler
import org.ntust.app.tigerduck.mail.cancelAndJoinBlocking
import org.ntust.app.tigerduck.mail.mailSummary
import org.ntust.app.tigerduck.mail.compose.DraftRecipients
import org.ntust.app.tigerduck.mail.model.MailAddress
import org.ntust.app.tigerduck.mail.model.MailAttachment
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.openSignIn
import org.ntust.app.tigerduck.mail.smtp.SentCopy
import org.ntust.app.tigerduck.mail.store.HeldSendStore
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.testApplicationScope
import org.ntust.app.tigerduck.shared.RequestStop
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailComposeViewModel.ComposeError
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailComposeViewModel.RecipientSlot
import java.io.ByteArrayInputStream
import java.io.File
import org.ntust.app.tigerduck.mail.schoolMailSite
import org.ntust.app.tigerduck.util.RequestStopRule

/** The To field as it hands [value] over once it has been typed and the field left: one bubble per recipient. */
private fun SchoolMailComposeViewModel.setTo(value: String) =
    updateRecipients(RecipientSlot.TO) { RecipientField.of(value) }

class SchoolMailComposeViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val stop = RequestStopRule()

    // What the account and the notices launch, joined before TemporaryFolder deletes the cache
    // a sign-out may still be wiping there.
    private val appScope = testApplicationScope()

    @After
    fun stopTheAppScope() = appScope.cancelAndJoinBlocking()

    private val repo = FakeSchoolMailRepository()
    private lateinit var account: MailAccount
    private lateinit var cache: MailCache
    private lateinit var notices: SentCopyNotices
    private lateinit var heldSends: HeldSendStore
    private val labels = ComposePrefill.Labels({ d, s -> "On $d, $s wrote:" }, "-- Forwarded --", { "From: $it" }, { "Date: $it" }, { "Subject: $it" }, { "To: $it" })
    private val noPicks = PickedAttachmentReader { null }

    @Before
    fun setUp() {
        cache = MailCache(tmp.newFolder("cache"))
        account = MailAccount(InMemoryCredentialStore(), InMemoryMailStateStore(), FakeMailServer().factory(), cache,
            FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope)
        notices = SentCopyNotices(account, appScope)
        heldSends = HeldSendStore(heldRoot)
    }

    private val heldRoot by lazy { File(tmp.root, "held") }

    // The same TestDispatcher backs both Dispatchers.Main and the injected @IoDispatcher, so a
    // withContext(io) hop stays synchronous under the test the way SchoolMailMessageViewModelTest does it.
    private fun handle(mode: ComposeMode, folder: String = "", uid: Long = -1, mailto: String = "") =
        SavedStateHandle(mapOf("mode" to mode.name, "folder" to folder, "uid" to uid, "mailto" to mailto))

    // With no hold before a send, as every test but the hold's own expects; see [heldVm].
    private fun vm(mode: ComposeMode, folder: String = "", uid: Long = -1, mailto: String = "") =
        SchoolMailComposeViewModel(handle(mode, folder, uid, mailto), repo, account, cache, noPicks, notices, main.dispatcher, heldSends)
            .also { it.sendHoldMs = 0; it.prefill(labels) }

    /** A new mail to one recipient, held before it goes out as on the phone. */
    private fun heldVm() = SchoolMailComposeViewModel(handle(ComposeMode.NEW), repo, account, cache, noPicks, notices, main.dispatcher, heldSends)
        .also { it.prefill(labels); it.setTo("amy@mail.ntust.edu.tw"); it.setSubject("Hi") }

    @Test
    fun `quoting an HTML original waits on the IO dispatcher instead of parsing on the main thread`() {
        repo.add("INBOX", mailSummary(5, subject = "期中考"))
        repo.bodies[5] = MailBody("<p>line1</p>", null, emptyList(), emptyMap())
        val io = HeldDispatcher()
        val vm = SchoolMailComposeViewModel(handle(ComposeMode.REPLY, "INBOX", 5), repo, account, cache, noPicks, notices, io, heldSends).also { it.sendHoldMs = 0 }
        vm.prefill(labels)
        // The original is already fetched, and neither jsoup pass has run: the form is still
        // loading rather than sanitizing and flattening the sender's HTML on Main.
        assertTrue(vm.state.value.loading)
        assertEquals("", vm.state.value.body)

        io.drain()
        assertFalse(vm.state.value.loading)
        assertTrue(vm.state.value.body.contains("line1"))
    }

    @Test
    fun `a prefill whose sign-in ends while its HTML is turned into text fills nothing`() {
        signedIn()
        repo.add("INBOX", mailSummary(5, subject = "期中考"))
        repo.bodies[5] = MailBody("<p>line1</p>", null, emptyList(), emptyMap())
        val io = HeldDispatcher()
        val vm = SchoolMailComposeViewModel(handle(ComposeMode.REPLY, "INBOX", 5), repo, account, cache, noPicks, notices, io, heldSends).also { it.sendHoldMs = 0 }
        vm.prefill(labels)
        assertTrue("the HTML still to turn into text", vm.state.value.loading)

        account.signOut(SignOutReason.MAIL)
        io.drain()

        assertFalse(vm.state.value.loading)
        assertNull(vm.state.value.loadError)
        assertEquals("", vm.state.value.subject)
        assertEquals("", vm.state.value.body)
    }

    @Test
    fun `a recipient field suggests the people in the mail on the phone, and a pick becomes a bubble`() {
        val teacher = MailAddress("王大明", "wang@example.com")
        repo.correspondence = listOf(mailSummary(1, from = teacher))
        val vm = vm(ComposeMode.NEW)

        vm.updateRecipients(RecipientSlot.TO) { it.typed(emptyList(), "大明") }
        assertEquals(listOf(teacher), vm.state.value.suggestions(RecipientSlot.TO))
        assertEquals("only the field typed in", emptyList<MailAddress>(), vm.state.value.suggestions(RecipientSlot.CC))

        vm.updateRecipients(RecipientSlot.TO) { it.pick(teacher) }
        assertEquals(listOf("王大明 <wang@example.com>"), vm.state.value.to.entries)
        assertEquals("", vm.state.value.to.draft)
        assertEquals(emptyList<MailAddress>(), vm.state.value.suggestions(RecipientSlot.TO))
        // On the mail already, so not suggested in another field either.
        vm.updateRecipients(RecipientSlot.CC) { it.typed(emptyList(), "wang") }
        assertEquals(emptyList<MailAddress>(), vm.state.value.suggestions(RecipientSlot.CC))
    }

    @Test
    fun `an address typed in full still suggests its contact, with the name the mail gave`() {
        val teacher = MailAddress("王大明", "wang@example.com")
        repo.correspondence = listOf(mailSummary(1, from = teacher))
        val vm = vm(ComposeMode.NEW)

        vm.updateRecipients(RecipientSlot.TO) { it.typed(emptyList(), "wang@example.com") }

        assertEquals(listOf(teacher), vm.state.value.suggestions(RecipientSlot.TO))
    }

    @Test
    fun `the suggestions go with a sign-out`() {
        repo.correspondence = listOf(mailSummary(1, from = MailAddress("王大明", "wang@example.com")))
        val vm = vm(ComposeMode.NEW)
        vm.updateRecipients(RecipientSlot.TO) { it.typed(emptyList(), "wang") }
        assertEquals(1, vm.state.value.suggestions(RecipientSlot.TO).size)

        account.signOut(SignOutReason.MAIL)

        assertEquals(emptyList<MailAddress>(), vm.state.value.suggestions(RecipientSlot.TO))
    }

    @Test
    fun `contacts read for a student another one signs in over are not suggested`() {
        val server = FakeMailServer().apply { passwords["B10000002"] = "pw" }
        val account = MailAccount(InMemoryCredentialStore(), InMemoryMailStateStore(), server.factory(), cache,
            FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope)
        assertNull(runBlocking { account.signIn("b10000001", "pw") })
        repo.correspondence = listOf(mailSummary(1, from = MailAddress("王大明", "wang@example.com")))
        val io = HeldDispatcher()
        val vm = SchoolMailComposeViewModel(handle(ComposeMode.NEW), repo, account, cache, noPicks, notices, io, heldSends).also { it.sendHoldMs = 0 }
        // The load gets its answer once the next student has left this one behind, and before their
        // sign-in moves the account on.
        account.onLockWait = { io.drain() }
        assertNull(runBlocking { account.signIn("b10000002", "pw") })
        account.onLockWait = null

        vm.updateRecipients(RecipientSlot.TO) { it.typed(emptyList(), "wang") }
        assertEquals(emptyList<MailAddress>(), vm.state.value.suggestions(RecipientSlot.TO))
    }

    @Test
    fun `a sent mail is held for five seconds before it goes out`() {
        val vm = heldVm()

        vm.send()

        assertTrue(vm.state.value.holding)
        main.dispatcher.scheduler.advanceTimeBy(SchoolMailComposeViewModel.SEND_HOLD_MS - 1)
        assertTrue("nothing goes out during the hold", repo.sent.isEmpty())
        main.dispatcher.scheduler.advanceTimeBy(1)
        main.dispatcher.scheduler.runCurrent()
        assertEquals(listOf("amy@mail.ntust.edu.tw"), repo.sent.single().first.to.map { it.address })
        assertFalse(vm.state.value.holding)
        assertTrue(vm.state.value.done)
    }

    @Test
    fun `a longer hold asked for, as accessibility settings ask, keeps the mail that long`() {
        val vm = heldVm()

        vm.send(holdMs = 20_000)
        main.dispatcher.scheduler.advanceTimeBy(SchoolMailComposeViewModel.SEND_HOLD_MS)
        main.dispatcher.scheduler.runCurrent()

        assertTrue(vm.state.value.holding)
        assertTrue(repo.sent.isEmpty())
        main.dispatcher.scheduler.advanceTimeBy(20_000)
        main.dispatcher.scheduler.runCurrent()
        assertEquals(1, repo.sent.size)
    }

    @Test
    fun `an undo once the hold has ended takes nothing back and says so`() {
        val vm = heldVm()
        vm.send()
        main.dispatcher.scheduler.advanceTimeBy(SchoolMailComposeViewModel.SEND_HOLD_MS * 2)
        main.dispatcher.scheduler.runCurrent()

        assertFalse(vm.undoSend())
        assertEquals(1, repo.sent.size)
    }

    @Test
    fun `undo during the hold sends nothing and leaves the mail in the editor`() {
        val vm = heldVm()
        vm.send()

        assertTrue(vm.undoSend())
        main.dispatcher.scheduler.advanceTimeBy(SchoolMailComposeViewModel.SEND_HOLD_MS * 2)
        main.dispatcher.scheduler.runCurrent()

        assertTrue(repo.sent.isEmpty())
        val state = vm.state.value
        assertFalse(state.holding)
        assertFalse(state.sending)
        assertFalse(state.done)
        assertTrue("the screen says the mail is back", state.undone)
        assertEquals(listOf("amy@mail.ntust.edu.tw"), state.to.entries)
        assertEquals("Hi", state.subject)
        vm.acknowledgeUndone()
        assertFalse(vm.state.value.undone)
        assertTrue("it can be sent again", vm.requestSend())
    }

    @Test
    fun `leaving the screen during the hold sends the mail at once`() {
        val vm = heldVm()
        vm.send()

        vm.sendHeldNow()

        assertEquals(1, repo.sent.size)
        assertTrue(vm.state.value.done)
        // The hold's end comes and goes with nothing left to send.
        main.dispatcher.scheduler.advanceTimeBy(SchoolMailComposeViewModel.SEND_HOLD_MS * 2)
        main.dispatcher.scheduler.runCurrent()
        assertEquals(1, repo.sent.size)
    }

    @Test
    fun `a mail held while its account signs out does not go out`() {
        val vm = heldVm()
        vm.send()

        account.signOut(SignOutReason.MAIL)
        main.dispatcher.scheduler.advanceTimeBy(SchoolMailComposeViewModel.SEND_HOLD_MS)
        main.dispatcher.scheduler.runCurrent()

        assertTrue(repo.sent.isEmpty())
        assertFalse(vm.state.value.sending)
    }

    @Test
    fun `during the hold nothing else is sent or saved, and undo after it has gone does nothing`() {
        val vm = heldVm()
        vm.send()

        assertFalse(vm.requestSend())
        vm.send()
        vm.saveDraft()
        main.dispatcher.scheduler.advanceTimeBy(SchoolMailComposeViewModel.SEND_HOLD_MS)
        main.dispatcher.scheduler.runCurrent()
        vm.undoSend()

        assertEquals(1, repo.sent.size)
        assertTrue(repo.drafts.isEmpty())
        assertFalse(vm.state.value.undone)
    }

    @Test
    fun `a new message opened for someone starts addressed to them and is not dirty`() {
        val vm = SchoolMailComposeViewModel(
            SavedStateHandle(mapOf("mode" to "NEW", "folder" to "", "uid" to -1L, "to" to "amy@mail.ntust.edu.tw")),
            repo, account, cache, noPicks, notices, main.dispatcher, heldSends,
        ).also { it.prefill(labels) }

        assertEquals(listOf("amy@mail.ntust.edu.tw"), vm.state.value.to.entries)
        assertFalse("backing out untouched asks nothing about a draft", vm.state.value.dirty)
        vm.setBody("Hello")
        assertTrue(vm.state.value.dirty)
    }

    @Test
    fun `reply prefills, sends with threading headers and marks the original answered`() {
        repo.add("INBOX", mailSummary(5, subject = "期中考"))
        repo.bodies[5] = MailBody(null, "line1", emptyList(), emptyMap())
        val vm = vm(ComposeMode.REPLY, "INBOX", 5)
        val s = vm.state.value
        assertEquals("教務處 <office@mail.ntust.edu.tw>", s.to.text)
        assertEquals("Re: 期中考", s.subject)
        assertFalse(s.dirty)

        vm.setBody("好的\n" + s.body)
        assertTrue(vm.state.value.dirty)
        vm.send()
        val (mail, answered) = repo.sent.single()
        assertEquals("INBOX" to 5L, answered)
        assertEquals("<m5@x>", mail.inReplyTo)
        assertEquals(repo.self, mail.from)
        assertEquals(listOf("office@mail.ntust.edu.tw"), mail.to.map { it.address })
        assertTrue(vm.state.value.done)
    }

    @Test
    fun `forward carries the original attachments, fetched when sending`() {
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodies[5] = MailBody(null, "body", listOf(MailAttachment("2", "a.pdf", "application/pdf", 12, null)), emptyMap())
        val vm = vm(ComposeMode.FORWARD, "INBOX", 5)
        assertEquals(listOf("a.pdf"), vm.state.value.attachments.map { it.fileName })
        vm.setTo("x@y.tw")
        vm.send()
        assertEquals(listOf("a.pdf" to "attachment 2"), repo.sentAttachments.single())
        assertEquals(null, repo.sent.single().second)
        assertTrue(cache.attachmentsDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `forward and a reopened draft carry the pictures in the body, each once`() {
        val pictures = mapOf("logo@x" to InlineImage("image/png", byteArrayOf(1, 2, 3)))
        for ((mode, folder) in listOf(ComposeMode.FORWARD to "INBOX", ComposeMode.DRAFT to repo.resolved.nameOf(SpecialFolder.DRAFTS)!!)) {
            repo.add(folder, mailSummary(5, hasAttachments = true))
            repo.bodies[5] = MailBody("""<p>see <img src="cid:logo@x"></p>""", null, listOf(MailAttachment("2", "a.pdf", "application/pdf", 12, null)), pictures)
            val vm = vm(mode, folder, 5)
            assertEquals(mode.name, listOf("a.pdf", "image.png"), vm.state.value.attachments.map { it.fileName })
            assertFalse(vm.state.value.dirty)
        }
        val saved = vm(ComposeMode.DRAFT, repo.resolved.nameOf(SpecialFolder.DRAFTS)!!, 5)
        saved.saveDraft()
        assertEquals(listOf("a.pdf", "image.png"), repo.drafts.single().first.attachments.map { it.fileName })
    }

    @Test
    fun `prefill runs once per instance -- a second call changes nothing`() {
        repo.add("INBOX", mailSummary(5, subject = "期中考"))
        repo.bodies[5] = MailBody(null, "line1", emptyList(), emptyMap())
        val vm = vm(ComposeMode.REPLY, "INBOX", 5) // the vm() factory already called prefill() once
        val toAfterFirst = vm.state.value.to
        vm.addAttachments(listOf(ComposeAttachment("p", "p.txt", "text/plain", 2,
            ComposeAttachment.Source.Local { ByteArrayInputStream("hi".toByteArray()) })))
        val attachmentsBefore = vm.state.value.attachments
        val dirtyBefore = vm.state.value.dirty

        vm.prefill(labels) // second call -- must be a no-op
        assertEquals(toAfterFirst, vm.state.value.to)
        assertEquals(attachmentsBefore, vm.state.value.attachments)
        assertEquals(dirtyBefore, vm.state.value.dirty)
    }

    @Test
    fun `retry after a failure keeps edited text and local picks, adds the carried originals, and leaves the form dirty`() {
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodyError = MailError.Network()
        val vm = vm(ComposeMode.FORWARD, "INBOX", 5)
        assertTrue(vm.state.value.loadError != null)

        vm.setBody("我自己寫的內容")
        vm.addAttachments(listOf(ComposeAttachment("p", "p.txt", "text/plain", 2,
            ComposeAttachment.Source.Local { ByteArrayInputStream("hi".toByteArray()) })))

        repo.bodyError = null
        repo.bodies[5] = MailBody(null, "body", listOf(MailAttachment("2", "a.pdf", "application/pdf", 12, null)), emptyMap())
        vm.retryPrefill(labels)

        assertEquals(null, vm.state.value.loadError)
        assertEquals("我自己寫的內容", vm.state.value.body)
        assertEquals(setOf("p.txt", "a.pdf"), vm.state.value.attachments.map { it.fileName }.toSet())
        assertTrue(vm.state.value.dirty)
    }

    @Test
    fun `editing fields, changing attachments, and a send validation error all leave the load failure and Retry visible`() {
        repo.add("INBOX", mailSummary(5, subject = "期中考"))
        repo.bodyError = MailError.Network()
        val vm = vm(ComposeMode.REPLY, "INBOX", 5)
        assertTrue(vm.state.value.loadError != null)

        vm.setTo("typed@x.tw")
        assertTrue(vm.state.value.loadError != null)
        assertEquals("typed@x.tw", vm.state.value.to.text)

        vm.addAttachments(listOf(ComposeAttachment("p", "p.txt", "text/plain", 2,
            ComposeAttachment.Source.Local { ByteArrayInputStream("hi".toByteArray()) })))
        assertTrue(vm.state.value.loadError != null)
        vm.removeAttachment("p")
        assertTrue(vm.state.value.loadError != null)

        vm.setTo("not an address")
        vm.send()
        assertEquals(ComposeError.InvalidRecipients(listOf("not an address")), vm.state.value.error)
        assertTrue(vm.state.value.loadError != null)
    }

    @Test
    fun `a pick that can't be measured shows the attachment error instead of vanishing silently`() {
        val unmeasurable = PickedAttachmentReader { null }
        val vm = SchoolMailComposeViewModel(handle(ComposeMode.NEW), repo, account, cache, unmeasurable, notices, main.dispatcher, heldSends).also { it.sendHoldMs = 0 }
        vm.addPicked(listOf<Uri?>(null))
        assertEquals(ComposeError.TooLarge, vm.state.value.error)
        assertTrue(vm.state.value.attachments.isEmpty())
    }

    /** A composer whose picks load on [io], one [files] entry for each file picked, in order; null for one that cannot be read. */
    private fun pickingVm(io: CoroutineDispatcher, vararg files: ComposeAttachment?): SchoolMailComposeViewModel {
        val queue = ArrayDeque(files.toList())
        return SchoolMailComposeViewModel(handle(ComposeMode.NEW), repo, account, cache, { queue.removeFirst() }, notices, io, heldSends)
            .also { it.sendHoldMs = 0; it.prefill(labels); (io as? HeldDispatcher)?.drain() }
    }

    private fun file(id: String, sizeBytes: Long = 2) =
        ComposeAttachment(id, "$id.txt", "text/plain", sizeBytes, ComposeAttachment.Source.Local { ByteArrayInputStream("hi".toByteArray()) })

    private val onePick = listOf<Uri?>(null)
    private fun SchoolMailComposeViewModel.attached() = state.value.attachments.map { it.id }

    @Test
    fun `two picks loading at once never pass the size limit together`() {
        val io = HeldDispatcher()
        val vm = pickingVm(io, file("a", 30_000_000), file("b", 30_000_000), file("c"))
        vm.addPicked(onePick)
        vm.addPicked(listOf(null, null))
        io.drain()

        assertEquals(listOf("a", "c"), vm.attached())
        assertEquals(ComposeError.TooLarge, vm.state.value.error)
        assertFalse(vm.state.value.errorAcknowledged)
    }

    @Test
    fun `a file refused for its size keeps its error until the next pick starts`() {
        val io = HeldDispatcher()
        val vm = pickingVm(io, file("big", 60_000_000), file("a"), file("b"))
        vm.addPicked(onePick)
        vm.addPicked(onePick)
        io.drain()
        assertEquals(listOf("a"), vm.attached())
        assertEquals("a later success covered it", ComposeError.TooLarge, vm.state.value.error)
        vm.setTo("a@x.tw")
        vm.removeAttachment("a")
        assertEquals("an edit covered it", ComposeError.TooLarge, vm.state.value.error)

        vm.addPicked(onePick)
        assertEquals(null, vm.state.value.error)
        io.drain()
        assertEquals(listOf("b"), vm.attached())
        assertEquals(null, vm.state.value.error)
    }

    @Test
    fun `a pick started while a refused one's batch still loads does not clear its error`() {
        val io = HeldDispatcher()
        val vm = pickingVm(io, file("big", 60_000_000), file("a"), file("b"))
        vm.addPicked(onePick)
        vm.addPicked(onePick)
        io.runNext()
        assertEquals(ComposeError.TooLarge, vm.state.value.error)
        vm.addPicked(onePick)
        assertEquals(ComposeError.TooLarge, vm.state.value.error)
        io.drain()
        assertEquals(ComposeError.TooLarge, vm.state.value.error)
    }

    @Test
    fun `a file picked twice is attached once, and is not refused`() {
        val vm = pickingVm(main.dispatcher, file("a", 30_000_000), file("a", 30_000_000), file("a", 30_000_000))
        vm.addPicked(listOf(null, null))
        vm.addPicked(onePick)
        assertEquals(listOf("a"), vm.attached())
        assertEquals(null, vm.state.value.error)
    }

    @Test
    fun `a file whose provider throws is told, not a crash`() {
        val vm = SchoolMailComposeViewModel(
            handle(ComposeMode.NEW), repo, account, cache, { throw SecurityException("no access") }, notices, main.dispatcher, heldSends,
        )
        vm.addPicked(onePick)
        assertEquals(ComposeError.TooLarge, vm.state.value.error)
        assertEquals(0, vm.state.value.pendingPicks)
    }

    @Test
    fun `a file refused as the mail is thrown away raises no popup`() {
        val io = HeldDispatcher()
        val vm = pickingVm(io, file("big", 60_000_000))
        vm.addPicked(onePick)
        vm.deleteDraft()
        io.drain()
        assertTrue(vm.state.value.done && vm.state.value.errorAcknowledged)
    }

    @Test
    fun `a draft saved while files load waits for them, and is saved with them`() {
        val io = HeldDispatcher()
        val vm = pickingVm(io, file("a"), file("b"), file("late"))
        vm.setTo("a@x.tw")
        vm.addPicked(onePick)
        vm.addPicked(onePick)
        assertEquals("both load at once", 2, vm.state.value.pendingPicks)
        vm.saveDraft()
        vm.addPicked(onePick) // the attachment button is off by now
        assertEquals(2, vm.state.value.pendingPicks)
        io.runNext()
        assertEquals(listOf("a"), vm.attached())
        assertTrue("it saved without the second", repo.drafts.isEmpty() && !vm.state.value.sending)
        io.drain()

        assertEquals(listOf("a.txt", "b.txt"), repo.drafts.single().first.attachments.map { it.fileName })
        assertTrue(vm.state.value.savedDraft)
    }

    /** The page of a changed draft of student b10000001's, once [act] has run on it, signing in whom it names; what it picks loads after. */
    private fun afterAnotherStudent(act: (SchoolMailComposeViewModel, HeldDispatcher, signIn: (String) -> Unit) -> Unit): SchoolMailComposeViewModel {
        val server = FakeMailServer().apply { passwords["B10000002"] = "pw" }
        val account = MailAccount(InMemoryCredentialStore(), InMemoryMailStateStore(), server.factory(), cache,
            FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope)
        assertNull(runBlocking { account.signIn("b10000001", "pw") })
        repo.add("草稿匣", mailSummary(9, subject = "draft"))
        repo.bodies[9] = MailBody(null, "draft body", listOf(MailAttachment("2", "a.pdf", "application/pdf", 12, null)), emptyMap())
        val io = HeldDispatcher()
        val vm = SchoolMailComposeViewModel(handle(ComposeMode.DRAFT, "草稿匣", 9), repo, account, cache, { file("a") }, notices, io, heldSends)
            .also { it.sendHoldMs = 0; it.prefill(labels) }
        io.drain()
        vm.setTo("a@x.tw")
        act(vm, io) { id -> assertNull(runBlocking { account.signIn(id, "pw") }) }
        io.drain()
        return vm
    }

    private fun assertNothingWritten(vm: SchoolMailComposeViewModel) {
        assertTrue(repo.drafts.isEmpty() && repo.deleted.isEmpty() && repo.sent.isEmpty() && repo.discardedDrafts.isEmpty())
        assertFalse(vm.state.value.done || vm.state.value.sending || vm.state.value.savesOnceAttached)
        assertTrue(vm.state.value.error != null)
    }

    @Test
    fun `a save still waiting for a file as another student signs in is not stored in their mailbox`() =
        assertNothingWritten(afterAnotherStudent { vm, _, next -> vm.addPicked(onePick); vm.saveDraft(); next("b10000002") })

    @Test
    fun `nor is one whose files are still fetched from the server`() =
        assertNothingWritten(afterAnotherStudent { vm, _, next -> vm.saveDraft(); next("b10000002") })

    @Test
    fun `nor is one asked for once they have`() = assertNothingWritten(afterAnotherStudent { vm, _, next -> next("b10000002"); vm.saveDraft() })

    @Test
    fun `nor does the last student's page delete a draft of theirs`() =
        assertNothingWritten(afterAnotherStudent { vm, _, next -> next("b10000002"); vm.deleteDraft() })

    @Test
    fun `nor send as them`() = assertNothingWritten(afterAnotherStudent { vm, _, next -> next("b10000002"); vm.send() })

    @Test
    fun `a save waiting as the same student types their password again still goes through`() {
        val vm = afterAnotherStudent { vm, _, again -> vm.addPicked(onePick); vm.saveDraft(); again("b10000001") }
        assertTrue(vm.state.value.savedDraft)
    }

    @Test
    fun `a wait ends without a save by the refused file, whatever became of its message`() {
        val ended = SchoolMailComposeViewModel.UiState(pendingPicks = 1, savesOnceAttached = true, pickRefused = true, error = null).pickEnded()
        assertEquals(ComposeError.TooLarge, ended.error)
        assertFalse(ended.errorAcknowledged || ended.savesOnceAttached)
    }

    @Test
    fun `a draft waiting for a file that is refused is not saved without it`() {
        val io = HeldDispatcher()
        val vm = pickingVm(io, file("big", 60_000_000), file("a"))
        vm.addPicked(onePick)
        vm.addPicked(onePick)
        vm.saveDraft()
        io.runNext()
        vm.acknowledgeError()
        io.drain()

        assertTrue(repo.drafts.isEmpty())
        assertFalse(vm.state.value.done)
        assertEquals(ComposeError.TooLarge, vm.state.value.error)
        assertFalse("it says so again, as the save was asked for", vm.state.value.errorAcknowledged)
        // Told of it, the student saves the draft as it is.
        vm.saveDraft()
        assertEquals(1, repo.drafts.size)
    }

    // --- a mailto link -----------------------------------------------------------------

    @Test
    fun `a mailto link starts a new mail from its fields, and leaving it untouched asks nothing`() {
        val vm = SchoolMailComposeViewModel(
            handle(ComposeMode.NEW, mailto = "mailto:office@mail.ntust.edu.tw?cc=b@x.tw&subject=%E8%AB%8B%E5%95%8F&body=Hi"),
            repo, account, cache, noPicks, notices, main.dispatcher, heldSends,
        ).also { it.sendHoldMs = 0 }
        vm.prefill(labels)
        val s = vm.state.value
        assertEquals(listOf("office@mail.ntust.edu.tw"), s.to.entries)
        assertEquals(listOf("b@x.tw"), s.cc.entries)
        assertTrue(s.showCcBcc)
        assertEquals("請問", s.subject)
        assertEquals("Hi", s.body)
        assertFalse("nothing typed yet", s.dirty)
        vm.send()
        assertEquals(listOf("office@mail.ntust.edu.tw"), repo.sent.single().first.to.map { it.address })
    }

    // --- the sent copy ---------------------------------------------------------------

    @Test
    fun `a filed sent copy raises no notice`() {
        listOf(SentCopy.Filed, SentCopy.ServerFiledItself).forEach { outcome ->
            repo.sentCopy = outcome
            val vm = vm(ComposeMode.NEW)
            vm.setTo("a@x.tw")
            vm.send()
            assertTrue(vm.state.value.done)
            assertNull("$outcome", notices.posted?.notice)
        }
    }

    @Test
    fun `a sent copy that never reached the server is a notice with its reason, not a failed send`() {
        val busy = MailError.ServerBusy()
        listOf(
            SentCopy.NotAttempted to SentCopyNotice.NoFolder,
            SentCopy.Unknown to SentCopyNotice.Unknown,
            SentCopy.Failed(busy) to SentCopyNotice.Failed(busy),
        ).forEach { (outcome, notice) ->
            notices.dismiss()
            repo.sentCopy = outcome
            val vm = vm(ComposeMode.NEW)
            vm.setTo("a@x.tw")
            vm.send()
            val s = vm.state.value
            assertTrue("$outcome still sent the mail", s.done)
            assertEquals("$outcome must never read as a failed send", null, s.error)
            assertEquals("$outcome must say why the copy is missing", notice, notices.posted?.notice)
        }
        assertEquals(3, repo.sent.size)
    }

    @Test
    fun `a sent-copy notice names the screen the mail goes back to`() {
        repo.sentCopy = SentCopy.NotAttempted
        repo.add("INBOX", mailSummary(5, subject = "期中考"))
        repo.bodies[5] = MailBody(null, "line1", emptyList(), emptyMap())
        fun originAfterSending(vm: SchoolMailComposeViewModel): SentCopyOrigin? {
            notices.dismiss()
            if (vm.state.value.to.entries.isEmpty()) vm.setTo("a@x.tw")
            vm.send()
            return notices.posted?.origin
        }
        assertEquals(SentCopyOrigin.List, originAfterSending(vm(ComposeMode.NEW)))
        assertEquals(SentCopyOrigin.Message("INBOX", 5), originAfterSending(vm(ComposeMode.REPLY, "INBOX", 5)))
        assertEquals(SentCopyOrigin.Message("INBOX", 5), originAfterSending(vm(ComposeMode.FORWARD, "INBOX", 5)))
        // A mailto: link tapped in a mail goes back to that mail.
        assertEquals(
            SentCopyOrigin.Message("INBOX", 5),
            originAfterSending(vm(ComposeMode.NEW, "INBOX", 5, mailto = "mailto:office@mail.ntust.edu.tw")),
        )
    }

    @Test
    fun `a send the account left during reports nothing to the next one`() {
        repo.sentCopy = SentCopy.NotAttempted
        // Unconfined, so the sign-out's cleanup has run by the time the send comes back.
        val notices = SentCopyNotices(account, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val vm = SchoolMailComposeViewModel(handle(ComposeMode.NEW), repo, account, cache, noPicks, notices, main.dispatcher, heldSends).also { it.sendHoldMs = 0 }
        vm.prefill(labels)
        vm.setTo("a@x.tw")
        repo.onSend = { account.signOut(SignOutReason.MAIL) }
        vm.send()
        assertTrue(vm.state.value.done)
        assertNull(notices.posted)
    }

    // As on the message screen: a rejection that comes back once its account has left is not
    // the next sign-in's (spec §7.4).

    @Test
    fun `an original refused after its account left leaves the next sign-in alone`() {
        repo.add("INBOX", mailSummary(5, subject = "期中考"))
        repo.onBody = { account.signOut(SignOutReason.MAIL) }
        repo.bodyError = MailError.AuthFailed()

        vm(ComposeMode.REPLY, "INBOX", 5)

        assertFalse(account.authFailed.value)
    }

    @Test
    fun `a send refused after its account left leaves the next sign-in alone`() {
        repo.onSend = { account.signOut(SignOutReason.MAIL) }
        repo.sendError = MailError.AuthFailed()
        val vm = vm(ComposeMode.NEW)
        vm.setTo("a@x.tw")

        vm.send()

        assertFalse(account.authFailed.value)
    }

    @Test
    fun `a sent copy refused after its account left leaves the next sign-in alone`() {
        repo.onSend = { account.signOut(SignOutReason.MAIL) }
        repo.sentCopy = SentCopy.Failed(MailError.AuthFailed())
        val vm = vm(ComposeMode.NEW)
        vm.setTo("a@x.tw")

        vm.send()

        assertFalse(account.authFailed.value)
    }

    @Test
    fun `a rejected password on the sent copy still reaches the account`() {
        // The APPEND logs in with the same stored password; nothing throws, because the mail
        // itself went out -- so only the outcome can carry the rejection to section 7.4.
        repo.sentCopy = SentCopy.Failed(MailError.AuthFailed())
        val vm = vm(ComposeMode.NEW)
        vm.setTo("a@x.tw")
        vm.send()
        assertTrue(account.authFailed.value)
        assertTrue("the send still succeeded", vm.state.value.done)
        assertEquals(null, vm.state.value.error)
        assertTrue(notices.posted?.notice is SentCopyNotice.Failed)
    }

    @Test
    fun `an empty pick clears nothing`() {
        val vm = vm(ComposeMode.NEW)
        vm.setTo("a@x.tw")
        vm.addPicked(emptyList())
        assertEquals("a@x.tw", vm.state.value.to.text)
        assertEquals(null, vm.state.value.error)
    }

    @Test
    fun `send checks recipients and size first`() {
        val vm = vm(ComposeMode.NEW)
        vm.setTo("not an address")
        vm.send()
        assertEquals(ComposeError.InvalidRecipients(listOf("not an address")), vm.state.value.error)
        vm.setTo("")
        vm.send()
        assertEquals(ComposeError.NoRecipient, vm.state.value.error)
        vm.setTo("a@x.tw")
        vm.setBody("a".repeat(60_000_000))
        vm.send()
        assertEquals(ComposeError.TooLarge, vm.state.value.error)
        vm.setBody("Hi")
        vm.addAttachments(listOf(ComposeAttachment("s", "s.txt", "text/plain", 2,
            ComposeAttachment.Source.Local { ByteArrayInputStream("hi".toByteArray()) })))
        vm.send()
        assertEquals(listOf("s.txt" to "hi"), repo.sentAttachments.single())
    }

    @Test
    fun `a non-ASCII recipient is reported invalid and nothing is sent`() {
        val vm = vm(ComposeMode.NEW)
        vm.setTo("中文@x.tw")
        vm.send()
        assertEquals(ComposeError.InvalidRecipients(listOf("中文@x.tw")), vm.state.value.error)
        assertTrue(repo.sent.isEmpty())
    }

    @Test
    fun `a forwarded attachment's already-encoded size is not grown again`() {
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodies[5] = MailBody(null, "body", listOf(MailAttachment("2", "big.pdf", "application/pdf", 49L * 1024 * 1024, null)), emptyMap())
        val vm = vm(ComposeMode.FORWARD, "INBOX", 5)
        vm.setTo("x@y.tw")
        vm.send()
        assertEquals(null, vm.state.value.error)
        assertTrue(vm.state.value.done)
    }

    @Test
    fun `a forwarded attachment still over budget without double counting is rejected`() {
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodies[5] = MailBody(null, "body", listOf(MailAttachment("2", "big.pdf", "application/pdf", 51L * 1024 * 1024, null)), emptyMap())
        val vm = vm(ComposeMode.FORWARD, "INBOX", 5)
        vm.setTo("x@y.tw")
        vm.send()
        assertEquals(ComposeError.TooLarge, vm.state.value.error)
        assertTrue(repo.sent.isEmpty())
    }

    @Test
    fun `a failed send keeps everything on screen`() {
        repo.sendError = MailError.Network()
        val vm = vm(ComposeMode.NEW)
        vm.setTo("a@x.tw")
        vm.setBody("keep me")
        vm.send()
        assertTrue(vm.state.value.error is ComposeError.SendFailed)
        assertFalse(vm.state.value.done)
        assertEquals("keep me", vm.state.value.body)
    }

    @Test
    fun `cancelling the view model scope mid-send still cleans up staged files`() {
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodies[5] = MailBody(
            null, "body",
            listOf(
                MailAttachment("2", "a.pdf", "application/pdf", 12, null),
                MailAttachment("3", "b.pdf", "application/pdf", 12, null),
            ),
            emptyMap(),
        )
        val vm = vm(ComposeMode.FORWARD, "INBOX", 5)
        vm.setTo("x@y.tw")
        repo.onWriteAttachment = { vm.viewModelScope.cancel() }
        vm.send()
        assertTrue(cache.attachmentsDir.listFiles().orEmpty().none { it.name.startsWith("outgoing-") })
    }

    @Test
    fun `editing a draft saves over it, and sending it discards the draft`() {
        repo.add("草稿匣", mailSummary(9, subject = "draft", to = listOf(MailAddress(null, "a@x.tw"))))
        repo.bodies[9] = MailBody(null, "draft body", emptyList(), emptyMap())
        val saving = vm(ComposeMode.DRAFT, "草稿匣", 9)
        assertEquals("a@x.tw", saving.state.value.to.text)
        assertEquals("draft body", saving.state.value.body)
        saving.saveDraft()
        assertEquals(9L, repo.drafts.single().second)
        assertTrue(saving.state.value.done)
        assertTrue(saving.state.value.savedDraft)

        val sending = vm(ComposeMode.DRAFT, "草稿匣", 9)
        sending.send()
        assertEquals(listOf(9L), repo.discardedDrafts)
        assertEquals(null, repo.sent.single().second)
    }

    @Test
    fun `a draft reopens with its Bcc and with a recipient it cannot read, and saves none of them away`() {
        repo.add("草稿匣", mailSummary(9, subject = "draft", to = listOf(MailAddress(null, "a@x.tw"))))
        repo.bodies[9] = MailBody(null, "draft body", emptyList(), emptyMap())
        repo.draftRecipients[9] = DraftRecipients(listOf("a@x.tw", "b@x.tw", "wrong \"quote"), emptyList(), listOf("c@x.tw", "d@x.tw"))
        val vm = vm(ComposeMode.DRAFT, "草稿匣", 9)

        val s = vm.state.value
        assertEquals(listOf("a@x.tw", "b@x.tw", "wrong \"quote"), s.to.entries)
        assertEquals(listOf("c@x.tw", "d@x.tw"), s.bcc.entries)
        assertTrue(s.showCcBcc)
        assertFalse(s.dirty)
        vm.saveDraft()
        assertEquals(ComposeError.InvalidRecipients(listOf("wrong \"quote")), vm.state.value.error)
        assertTrue(repo.drafts.isEmpty())

        vm.updateRecipients(RecipientSlot.TO) { it.remove(it.tokens.last().id) }
        vm.saveDraft()
        assertEquals(listOf("a@x.tw", "b@x.tw"), repo.drafts.single().first.to.map { it.address })
        assertEquals(listOf("c@x.tw", "d@x.tw"), repo.drafts.single().first.bcc.map { it.address })
    }

    @Test
    fun `saveDraft reports an invalid recipient instead of silently dropping it`() {
        val vm = vm(ComposeMode.NEW)
        vm.setTo("not an address, ok@x.tw")
        vm.saveDraft()
        assertEquals(ComposeError.InvalidRecipients(listOf("not an address")), vm.state.value.error)
        assertTrue(repo.drafts.isEmpty())
    }

    @Test
    fun `saveDraft applies the same total-size check as send`() {
        val vm = vm(ComposeMode.NEW)
        vm.setBody("a".repeat(60_000_000))
        vm.saveDraft()
        assertEquals(ComposeError.TooLarge, vm.state.value.error)
        assertTrue(repo.drafts.isEmpty())
    }

    @Test
    fun `a FolderChanged discarding the sent draft still ends in done with no send failure`() {
        repo.add("草稿匣", mailSummary(9, subject = "draft", to = listOf(MailAddress(null, "a@x.tw"))))
        repo.bodies[9] = MailBody(null, "draft body", emptyList(), emptyMap())
        repo.discardDraftError = MailError.FolderChanged()
        val vm = vm(ComposeMode.DRAFT, "草稿匣", 9)
        vm.send()
        assertTrue(vm.state.value.done)
        assertEquals(null, vm.state.value.error)
        assertEquals(1, repo.sent.size)
    }

    @Test
    fun `cancellation while discarding the sent draft is not swallowed as a send failure`() {
        repo.add("草稿匣", mailSummary(9, subject = "draft", to = listOf(MailAddress(null, "a@x.tw"))))
        repo.bodies[9] = MailBody(null, "draft body", emptyList(), emptyMap())
        repo.discardDraftError = CancellationException("cancelled")
        val vm = vm(ComposeMode.DRAFT, "草稿匣", 9)
        vm.send()
        // The CancellationException unwinds past the final "done = true" update and is never
        // mapped through onError -- a cancelled coroutine is not "best effort".
        assertFalse(vm.state.value.done)
        assertEquals(null, vm.state.value.error)
    }

    @Test
    fun `a failed prefill shows the error with fields untouched, and retry re-attempts it`() {
        repo.add("INBOX", mailSummary(5, subject = "期中考"))
        repo.bodyError = MailError.Network()
        val vm = vm(ComposeMode.REPLY, "INBOX", 5)
        assertTrue(vm.state.value.loadError != null)
        assertFalse(vm.state.value.loading)
        assertEquals("", vm.state.value.to.text)

        repo.bodyError = null
        repo.bodies[5] = MailBody(null, "line1", emptyList(), emptyMap())
        vm.retryPrefill(labels)
        assertEquals(null, vm.state.value.loadError)
        assertEquals("教務處 <office@mail.ntust.edu.tw>", vm.state.value.to.text)
    }

    @Test
    fun `sending a reply whose source never loaded does not mark any original answered`() {
        repo.add("INBOX", mailSummary(5, subject = "期中考"))
        repo.bodyError = MailError.Network()
        val vm = vm(ComposeMode.REPLY, "INBOX", 5)
        assertTrue(vm.state.value.loadError != null)
        vm.setTo("x@y.tw")
        vm.send()
        assertEquals(null, repo.sent.single().second)
    }

    @Test
    fun `saving a draft whose source never loaded creates a new draft instead of replacing it`() {
        repo.add("草稿匣", mailSummary(9, subject = "draft", to = listOf(MailAddress(null, "a@x.tw"))))
        repo.bodyError = MailError.Network()
        val vm = vm(ComposeMode.DRAFT, "草稿匣", 9)
        assertTrue(vm.state.value.loadError != null)
        vm.setTo("x@y.tw")
        vm.saveDraft()
        assertEquals(null, repo.drafts.single().second)
    }

    @Test
    fun `sending from a draft whose source never loaded does not discard it`() {
        repo.add("草稿匣", mailSummary(9, subject = "draft", to = listOf(MailAddress(null, "a@x.tw"))))
        repo.bodyError = MailError.Network()
        val vm = vm(ComposeMode.DRAFT, "草稿匣", 9)
        assertTrue(vm.state.value.loadError != null)
        vm.setTo("x@y.tw")
        vm.send()
        assertTrue(repo.discardedDrafts.isEmpty())
    }

    @Test
    fun `send is refused while a picked attachment is still being measured`() {
        val pickerDispatcher = StandardTestDispatcher()
        val slowReader = PickedAttachmentReader {
            ComposeAttachment("p", "p.txt", "text/plain", 3, ComposeAttachment.Source.Local { ByteArrayInputStream("hi!".toByteArray()) })
        }
        val vm = SchoolMailComposeViewModel(handle(ComposeMode.NEW), repo, account, cache, slowReader, notices, pickerDispatcher, heldSends).also { it.sendHoldMs = 0 }
        vm.setTo("a@x.tw")
        vm.addPicked(listOf<Uri?>(null))
        assertTrue(vm.state.value.pendingPicks > 0)
        vm.send()
        assertTrue(repo.sent.isEmpty())

        pickerDispatcher.scheduler.advanceUntilIdle()
        assertEquals(0, vm.state.value.pendingPicks)
        assertEquals(listOf("p.txt"), vm.state.value.attachments.map { it.fileName })
        vm.send()
        // The send keeps the mail on the phone first, on the same dispatcher.
        pickerDispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, repo.sent.size)
    }

    @Test
    fun `acknowledging an error leaves the inline message alone, and a repeated failure raises the popup again`() {
        val vm = vm(ComposeMode.NEW)
        vm.setTo("a@x.tw")
        vm.setBody("a".repeat(60_000_000))
        vm.send()
        assertEquals(ComposeError.TooLarge, vm.state.value.error)
        assertFalse(vm.state.value.errorAcknowledged)

        vm.acknowledgeError()
        assertTrue(vm.state.value.errorAcknowledged)
        // The popup is dismissed, but the inline message this is checked against must survive it.
        assertEquals(ComposeError.TooLarge, vm.state.value.error)

        // The exact same error shape recurs (still over budget) -- the earlier acknowledgement
        // must not swallow the popup for this new failure.
        vm.send()
        assertEquals(ComposeError.TooLarge, vm.state.value.error)
        assertFalse(vm.state.value.errorAcknowledged)
    }

    @Test
    fun `editing a field after an acknowledged error resets the acknowledgement along with the error`() {
        val vm = vm(ComposeMode.NEW)
        vm.send()
        assertEquals(ComposeError.NoRecipient, vm.state.value.error)
        vm.acknowledgeError()
        assertTrue(vm.state.value.errorAcknowledged)

        vm.setTo("a@x.tw")
        assertEquals(null, vm.state.value.error)
        assertFalse(vm.state.value.errorAcknowledged)
    }

    @Test
    fun `a new mail is clean until something is typed`() {
        val vm = vm(ComposeMode.NEW)
        assertFalse(vm.state.value.dirty)
        vm.setSubject("x")
        assertTrue(vm.state.value.dirty)
        vm.discard()
        assertTrue(vm.state.value.done)
        assertTrue(repo.drafts.isEmpty())
    }

    /** Tapping a bubble to look at it takes it back into the text in its own place: nothing to save. */
    @Test
    fun `opening a recipient to edit it and leaving it again is not an edit`() {
        val to = listOf(MailAddress(null, "a@x.tw"), MailAddress(null, "b@x.tw"), MailAddress(null, "c@x.tw"))
        repo.add("草稿匣", mailSummary(9, subject = "draft", to = to))
        repo.bodies[9] = MailBody(null, "draft body", emptyList(), emptyMap())
        val vm = vm(ComposeMode.DRAFT, "草稿匣", 9)

        val opened = vm.updateRecipients(RecipientSlot.TO) { it.edit(it.tokens.first().id) }
        assertEquals("a@x.tw", opened.draft)
        assertEquals("a@x.tw, b@x.tw, c@x.tw", vm.state.value.to.text)
        assertFalse(vm.state.value.dirty)

        vm.updateRecipients(RecipientSlot.TO) { it.finishDraft() }
        assertEquals(listOf("a@x.tw", "b@x.tw", "c@x.tw"), vm.state.value.to.tokens.map { it.text })
        assertFalse(vm.state.value.dirty)
        vm.send()
        assertEquals(listOf("a@x.tw", "b@x.tw", "c@x.tw"), repo.sent.single().first.to.map { it.address })
    }

    /** Each bubble is read on its own, so one with its quote left open is refused alone. */
    @Test
    fun `a recipient left unfinished does not swallow the ones after it`() {
        val vm = vm(ComposeMode.NEW)
        vm.updateRecipients(RecipientSlot.TO) { it.typed(listOf("\"Chen"), "").typed(listOf("bob@x.tw"), "") }
        vm.send()
        assertEquals(ComposeError.InvalidRecipients(listOf("\"Chen")), vm.state.value.error)
    }

    // --- a held mail kept on the phone (tigerduck-app#555) ---------------------------

    private val owner = "b10000001@mail.ntust.edu.tw"

    private fun signedIn() = assertNull(runBlocking { account.signIn("b10000001", "pw") })

    /** The store as the app sees it after a restart: nothing of it in use. */
    private fun afterRestart() = HeldSendStore(heldRoot)

    /** The composer the app opens after a restart for kept mail [id], as MainActivityHost routes to it. */
    private fun reopened(id: String) = SchoolMailComposeViewModel(
        SavedStateHandle(mapOf("mode" to "NEW", "folder" to "", "uid" to -1L, "mailto" to "", "held" to id)),
        repo, account, cache, noPicks, notices, main.dispatcher, afterRestart(),
    ).also { it.prefill(labels) }

    @OptIn(StartsAccountWork::class)
    @Test
    fun `a draft kept by an older build, its UID read under no one knows what, replaces and deletes nothing`() {
        signedIn()
        val kept = HeldSendStore.Fields("DRAFT", "草稿匣", 9, true, null, null, emptyList(), emptyList(), emptyList(), "Hi", "Hello")
        for (validity in listOf(null, 1L)) {
            repo.drafts.clear()
            heldSends.keep("m1", owner, kept.copy(sourceUidValidity = validity), emptyList(), account.currentSignIn)
            val vm = SchoolMailComposeViewModel(
                SavedStateHandle(mapOf("mode" to "DRAFT", "folder" to "草稿匣", "uid" to 9L, "held" to "m1")),
                repo, account, cache, noPicks, notices, main.dispatcher, afterRestart(),
            ).also { it.prefill(labels) }
            assertEquals(validity != null, vm.opensStoredDraft)
            vm.saveDraft()
            assertEquals(9L.takeIf { validity != null }, repo.drafts.single().second)
        }
    }

    private val keptFields = HeldSendStore.Fields(
        "NEW", "", -1, false, null, null, listOf("amy@mail.ntust.edu.tw"), emptyList(), emptyList(), "Hi", "Hello",
    )

    private fun runOutTheHold() {
        main.dispatcher.scheduler.advanceTimeBy(SchoolMailComposeViewModel.SEND_HOLD_MS)
        main.dispatcher.scheduler.runCurrent()
    }

    /** The school's session, in the demo over the real mail account signed in here. */
    private fun demoOverRealMail(): AccountSession {
        val school = AccountSession(SignInSeries(), appScope)
        account = MailAccount(
            InMemoryCredentialStore(), InMemoryMailStateStore(), FakeMailServer().factory(), cache, FakeDemoGate(), schoolMailSite(),
            RecordingScheduler(), RecordingNotifier(), appScope,
            session = AccountSession(SignInSeries(), appScope, alsoDemoWhile = school, account = Account.MAIL),
        )
        notices = SentCopyNotices(account, appScope)
        signedIn()
        return school
    }

    @Test
    fun `a mail written in the school's demo is not kept as the real student's`() {
        val school = demoOverRealMail()
        school.signIns.startDemo()
        val vm = heldVm()

        vm.send()

        assertTrue("it is held all the same", vm.state.value.holding)
        assertNull(afterRestart().orphan(owner))
        runOutTheHold()
        assertEquals("and goes where the demo sends", 1, repo.sent.size)
    }

    @Test
    fun `a real student's kept mail stays out of the school's demo, and is theirs again after it`() {
        val school = demoOverRealMail()
        heldSends.keep("m1", owner, keptFields, emptyList(), openSignIn())
        school.signIns.startDemo()

        assertNull(account.heldMailOwner)
        assertEquals("an empty form", "", reopened("m1").state.value.subject)
        assertNotNull("still kept", afterRestart().orphan(owner))

        school.signIns.leaveDemo()

        assertEquals(owner, account.heldMailOwner)
        assertEquals("Hi", reopened("m1").state.value.subject)
    }

    /**
     * The school's demo beginning while a send is held moves mail's sign-in, the student staying:
     * the send stops, and the mail stays kept for them to send again.
     */
    @OptIn(StartsAccountWork::class)
    @Test
    fun `a send held as the school's demo begins does not go out, and stays kept for the student`() {
        val school = demoOverRealMail()
        val vm = heldVm()
        vm.send()

        school.startDemo(school.current) {}
        runOutTheHold()

        assertTrue(repo.sent.isEmpty())
        assertFalse(vm.state.value.sending)
        assertNotNull("kept for the student", afterRestart().orphan(owner))
    }

    @Test
    fun `a demo mailbox of its own keeps its mail as any account does`() {
        val server = FakeMailServer()
        account = MailAccount(
            InMemoryCredentialStore(), InMemoryMailStateStore(), server.factory(), cache, FakeDemoGate(), schoolMailSite(),
            RecordingScheduler(), RecordingNotifier(), appScope,
        )
        notices = SentCopyNotices(account, appScope)
        assertNull(runBlocking { account.signIn("B10000099", "demo") })

        assertEquals(account.ownAddress, account.heldMailOwner)
    }

    @Test
    fun `a held mail is kept on the phone, marked sending as it goes, and gone once it has gone out`() {
        signedIn()
        var whileSending: Long? = null
        repo.onSend = { whileSending = afterRestart().orphan(owner)?.sendingSinceMs }
        val vm = heldVm()

        vm.send()

        val kept = afterRestart().orphan(owner)
        assertEquals(listOf("amy@mail.ntust.edu.tw"), kept?.fields?.to)
        assertNull("held, its send not started", kept?.sendingSinceMs)
        runOutTheHold()
        assertNotNull("marked before it went to the server", whileSending)
        assertEquals(1, repo.sent.size)
        assertNull(afterRestart().orphan(owner))
    }

    @Test
    fun `undo deletes the kept mail`() {
        signedIn()
        val vm = heldVm()
        vm.send()

        vm.undoSend()

        assertNull(afterRestart().orphan(owner))
    }

    @Test
    fun `a mail held when the system ended the app opens again in the composer, with the file picked`() {
        signedIn()
        val vm = heldVm()
        vm.addAttachments(listOf(ComposeAttachment("p1", "notes.txt", "text/plain", 9, ComposeAttachment.Source.Local { "lab notes".byteInputStream() })))

        vm.send()
        val id = afterRestart().orphan(owner)!!.id

        // The system ends the app during the hold, and the composer opens again for it.
        val back = reopened(id).state.value

        assertEquals(listOf("amy@mail.ntust.edu.tw"), back.to.entries)
        assertEquals("Hi", back.subject)
        val file = back.attachments.single()
        assertEquals("notes.txt", file.fileName)
        assertEquals("lab notes", (file.source as ComposeAttachment.Source.Local).open().reader().readText())
        assertNull("nothing went out, so nothing to warn of", back.error)
        assertTrue("leaving asks about a draft", back.dirty)
        assertFalse(back.sending)
        assertTrue(repo.sent.isEmpty())
    }

    @Test
    fun `one whose send had started opens with the warning that it may have gone out, and sends nothing itself`() {
        signedIn()
        heldSends.keep("m1", owner, keptFields, emptyList(), openSignIn())
        heldSends.markSending("m1")

        val vm = reopened("m1")

        val error = vm.state.value.error as ComposeError.SendFailed
        assertTrue(error.error is MailError.SendUnconfirmed)
        assertFalse("raised, not just written", vm.state.value.errorAcknowledged)
        main.dispatcher.scheduler.advanceTimeBy(60_000)
        main.dispatcher.scheduler.runCurrent()
        assertTrue(repo.sent.isEmpty())
    }

    @Test
    fun `a send that failed for sure is no longer kept, and one that may have gone out still is`() {
        signedIn()
        val vm = vm(ComposeMode.NEW)
        vm.setTo("amy@mail.ntust.edu.tw")

        repo.sendError = MailError.Network()
        vm.send()
        assertNull(afterRestart().orphan(owner))

        repo.sendError = MailError.SendUnconfirmed()
        vm.send()
        assertNotNull(afterRestart().orphan(owner)?.sendingSinceMs)
    }

    @Test
    fun `a reopened mail saved as a draft, or discarded, is no longer kept`() {
        signedIn()
        heldSends.keep("m1", owner, keptFields, emptyList(), openSignIn())
        heldSends.keep("m2", owner, keptFields, emptyList(), openSignIn())

        reopened("m1").saveDraft()
        reopened("m2").discard()

        assertEquals(1, repo.drafts.size)
        assertNull(afterRestart().orphan(owner))
    }

    @Test
    fun `a kept mail that cannot be read opens an empty composer`() {
        signedIn()
        File(heldRoot, "m1").apply { mkdirs() }.resolve("record.json").writeText("{ not json")

        val state = reopened("m1").state.value

        assertEquals(emptyList<String>(), state.to.entries)
        assertNull(state.error)
        assertFalse(state.loading)
    }

    @Test
    fun `nothing is kept for a mail account no one is signed in to`() {
        val vm = heldVm()

        vm.send()

        assertTrue(heldRoot.list().orEmpty().isEmpty())
    }

    @Test
    fun `a composer the system rebuilt from saved state opens afresh, leaving the kept mail to the one the app opens`() {
        signedIn()
        heldSends.keep("m1", owner, keptFields, emptyList(), openSignIn())
        // Its saved state, as the system hands it back after ending the app.
        val saved = SavedStateHandle(mapOf("mode" to "NEW", "folder" to "", "uid" to -1L, "held" to "m1", "composerOpened" to true))

        val rebuilt = SchoolMailComposeViewModel(saved, repo, account, cache, noPicks, notices, main.dispatcher, afterRestart())
            .also { it.prefill(labels) }

        assertEquals(emptyList<String>(), rebuilt.state.value.to.entries)
        assertFalse("nothing to save, so it gives way at once", rebuilt.state.value.dirty)
        assertEquals("m1", afterRestart().orphan(owner)?.id)
    }

    private fun typeThePasswordAgain() = assertNull(runBlocking { account.signIn("b10000001", "pw") })

    @Test
    fun `a mail whose sign-in ended during the hold is never marked as sending`() {
        signedIn()
        var stamps = 0
        heldSends = HeldSendStore(heldRoot, clock = { stamps++; 1_000L })
        val vm = heldVm()
        vm.send()
        assertEquals("kept once", 1, stamps)

        typeThePasswordAgain()
        runOutTheHold()

        assertEquals("marked as sending", 1, stamps)
        assertTrue(repo.sent.isEmpty())
        assertFalse(vm.state.value.sending)
    }

    @Test
    fun `a mail whose sign-in ends as it is marked sending does not go out, and stays kept unsent for the student still here`() {
        signedIn()
        val io = HeldDispatcher()
        val vm = SchoolMailComposeViewModel(handle(ComposeMode.NEW), repo, account, cache, noPicks, notices, io, heldSends)
            .also { it.prefill(labels); it.setTo("amy@mail.ntust.edu.tw"); it.setSubject("Hi") }
        vm.send()
        io.drain()
        runOutTheHold()

        typeThePasswordAgain()
        repeat(3) {
            io.drain()
            main.dispatcher.scheduler.runCurrent()
        }

        assertTrue(repo.sent.isEmpty())
        assertNull(vm.state.value.error)
        assertFalse(vm.state.value.sending)
        val kept = afterRestart().orphan(owner)
        assertNotNull("kept for the student", kept)
        assertNull("not as one that may have gone out", kept?.sendingSinceMs)
    }

    @Test
    fun `a mail whose student leaves as it is marked sending is not kept for them`() {
        val server = FakeMailServer().apply { passwords["B10000002"] = "pw" }
        // No store of the account's: the student change clears nothing here, so only the composer's own cleanup can.
        account = MailAccount(InMemoryCredentialStore(), InMemoryMailStateStore(), server.factory(), cache, FakeDemoGate(), schoolMailSite(),
            RecordingScheduler(), RecordingNotifier(), appScope)
        notices = SentCopyNotices(account, appScope)
        signedIn()
        val io = HeldDispatcher()
        val vm = SchoolMailComposeViewModel(handle(ComposeMode.NEW), repo, account, cache, noPicks, notices, io, heldSends)
            .also { it.prefill(labels); it.setTo("amy@mail.ntust.edu.tw"); it.setSubject("Hi") }
        vm.send()
        io.drain()
        runOutTheHold()

        assertNull(runBlocking { account.signIn("b10000002", "pw") })
        repeat(3) {
            io.drain()
            main.dispatcher.scheduler.runCurrent()
        }

        assertTrue(repo.sent.isEmpty())
        assertNull(afterRestart().orphan(owner))
    }

    @Test
    fun `a mail whose sign-in ends as its marking fails stays kept for the student still here`() {
        signedIn()
        var stamps = 0
        // Kept at the first reading of the clock; the mark, at the second, cannot be written.
        heldSends = HeldSendStore(heldRoot, clock = { if (++stamps == 2) throw java.io.IOException("disk") else 1_000L })
        val io = HeldDispatcher()
        val vm = SchoolMailComposeViewModel(handle(ComposeMode.NEW), repo, account, cache, noPicks, notices, io, heldSends)
            .also { it.prefill(labels); it.setTo("amy@mail.ntust.edu.tw"); it.setSubject("Hi") }
        vm.send()
        io.drain()
        runOutTheHold()

        typeThePasswordAgain()
        repeat(3) {
            io.drain()
            main.dispatcher.scheduler.runCurrent()
        }

        assertEquals("the mark was tried", 2, stamps)
        assertTrue(repo.sent.isEmpty())
        val kept = afterRestart().orphan(owner)
        assertNotNull("kept for the student", kept)
        assertNull(kept?.sendingSinceMs)
    }

    @Test
    fun `a prefill whose read is let go shows no error, and reads both parts under one sign-in`() {
        signedIn()
        repo.add("INBOX", mailSummary(5))
        repo.bodyError = MailError.Abandoned()

        val vm = vm(ComposeMode.REPLY, "INBOX", 5)

        assertNull(vm.state.value.loadError)
        assertFalse(vm.state.value.loading)
        assertEquals(2, repo.readSignIns.size)
        assertNotNull(repo.readSignIns[0])
        assertSame(repo.readSignIns[0], repo.readSignIns[1])
    }

    @OptIn(StartsAccountWork::class)
    @Test
    fun `the real student's contacts are not suggested once the school's demo begins`() {
        val school = demoOverRealMail()
        repo.correspondence = listOf(mailSummary(1, from = MailAddress("王大明", "wang@example.com")))
        val vm = vm(ComposeMode.NEW)
        vm.updateRecipients(RecipientSlot.TO) { it.typed(emptyList(), "wang") }
        assertEquals(listOf("wang@example.com"), vm.state.value.suggestions(RecipientSlot.TO).map { it.address })

        school.startDemo(school.current) {}

        assertEquals(emptyList<MailAddress>(), vm.state.value.suggestions(RecipientSlot.TO))
    }

    @Test
    fun `a mail whose sign-in ends while its originals are staged does not go out`() {
        signedIn()
        repo.add("INBOX", mailSummary(5, hasAttachments = true))
        repo.bodies[5] = MailBody(null, "body", listOf(MailAttachment("2", "a.pdf", "application/pdf", 12, null)), emptyMap())
        val vm = vm(ComposeMode.FORWARD, "INBOX", 5)
        vm.setTo("x@y.tw")
        repo.onWriteAttachment = {
            repo.onWriteAttachment = null
            typeThePasswordAgain()
        }

        vm.send()
        main.dispatcher.scheduler.runCurrent()

        assertTrue(repo.sent.isEmpty())
    }

    @Test
    fun `a kept mail read across a password typed again is let go for the next composer`() {
        signedIn()
        heldSends.keep("m1", owner, keptFields, emptyList(), openSignIn())
        val io = HeldDispatcher()
        val store = afterRestart()
        val vm = SchoolMailComposeViewModel(
            SavedStateHandle(mapOf("mode" to "NEW", "folder" to "", "uid" to -1L, "mailto" to "", "held" to "m1")),
            repo, account, cache, noPicks, notices, io, store,
        ).also { it.prefill(labels) }

        typeThePasswordAgain()
        repeat(3) {
            io.drain()
            main.dispatcher.scheduler.runCurrent()
        }

        assertEquals(emptyList<String>(), vm.state.value.to.entries)
        assertEquals("m1", store.adopt("m1", owner)?.id)
    }

    @Test
    fun `contacts read under a sign-in a password typed again ended are not suggested`() {
        signedIn()
        repo.correspondence = listOf(mailSummary(1, from = MailAddress("王大明", "wang@example.com")))
        val io = HeldDispatcher()
        val vm = SchoolMailComposeViewModel(handle(ComposeMode.NEW), repo, account, cache, noPicks, notices, io, heldSends).also { it.sendHoldMs = 0 }

        typeThePasswordAgain()
        io.drain()

        vm.updateRecipients(RecipientSlot.TO) { it.typed(emptyList(), "wang") }
        assertEquals(emptyList<MailAddress>(), vm.state.value.suggestions(RecipientSlot.TO))
    }

    @Test
    fun `a kept mail read as another student signs in is not shown`() {
        signedIn()
        heldSends.keep("m1", owner, keptFields, emptyList(), openSignIn())
        val io = HeldDispatcher()
        val vm = SchoolMailComposeViewModel(
            SavedStateHandle(mapOf("mode" to "NEW", "folder" to "", "uid" to -1L, "mailto" to "", "held" to "m1")),
            repo, account, cache, noPicks, notices, io, afterRestart(),
        ).also { it.prefill(labels) }

        account.signOut(SignOutReason.MAIL)
        io.drain()

        assertEquals(emptyList<String>(), vm.state.value.to.entries)
        assertFalse(vm.state.value.loading)
    }

    @Test
    fun `a composer closed while it reads a kept mail leaves it for the next one to open`() {
        signedIn()
        heldSends.keep("m1", owner, keptFields, emptyList(), openSignIn())
        val store = afterRestart()
        val io = HeldDispatcher()
        val owners = ViewModelStore()
        val vm = ViewModelProvider(owners, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = SchoolMailComposeViewModel(
                SavedStateHandle(mapOf("mode" to "NEW", "folder" to "", "uid" to -1L, "mailto" to "", "held" to "m1")),
                repo, account, cache, noPicks, notices, io, store,
            ) as T
        })[SchoolMailComposeViewModel::class.java]
        vm.prefill(labels)

        owners.clear()
        io.drain()

        assertEquals("m1", store.orphan(owner)?.id)
    }

    @Test
    fun `a failed send's mail is forgotten before the form can be sent again`() {
        signedIn()
        val io = EitherEndDispatcher()
        val vm = SchoolMailComposeViewModel(handle(ComposeMode.NEW), repo, account, cache, noPicks, notices, io, heldSends)
            .also { it.sendHoldMs = 0; it.prefill(labels); it.setTo("amy@mail.ntust.edu.tw") }
        repo.sendError = MailError.Network()
        vm.send()
        // Until the form is usable again; whatever IO of the failed send is left then waits.
        while (vm.state.value.sending) io.runOldest()

        // Sent again at once, and held this time. Its keeping runs ahead of what the first attempt
        // left, as a pool of threads may run them; nothing of the first attempt may take it.
        repo.sendError = null
        vm.sendHoldMs = SchoolMailComposeViewModel.SEND_HOLD_MS
        vm.send()
        io.runNewest()
        io.drain()

        assertNotNull(afterRestart().orphan(owner))
    }

    @Test
    fun `a reopened mail names the files it could not keep, and shows the rest`() {
        signedIn()
        val picked = HeldSendStore.Keep("p1", "notes.txt", "text/plain", 9, open = { "lab notes".byteInputStream() })
        val carried = HeldSendStore.Keep("orig-2", "slides.pdf", "application/pdf", 900, original = HeldSendStore.Original("INBOX", 42, "2", 1))
        heldSends.keep("m1", owner, keptFields, listOf(picked, carried), openSignIn())
        afterRestart().orphan(owner)!!.attachments[0].copy!!.delete()

        val state = reopened("m1").state.value

        assertEquals(listOf("slides.pdf"), state.attachments.map { it.fileName })
        assertEquals(listOf("notes.txt"), state.lostAttachments)
        assertNull("not a failure of the form's", state.error)
    }

    /** The update page comes up during the hold: the mail stays, unsent, for the update or the end of the block. */
    @Test
    fun `a held mail stays kept, unsent, when requests are stopped before it goes`() {
        signedIn()
        val vm = heldVm()
        vm.send()
        RequestStop.set(true)
        // The page under the update page is gone, which ends the hold.
        vm.sendHeldNow()
        runOutTheHold()

        assertTrue(repo.sent.isEmpty())
        val kept = afterRestart().orphan(owner)
        assertNotNull("kept", kept)
        assertNull("not as one that may have gone out", kept?.sendingSinceMs)
        assertFalse(vm.state.value.sending)
        assertNull(vm.state.value.error)

        RequestStop.set(false)
        vm.send(holdMs = 0)
        main.dispatcher.scheduler.runCurrent()
        assertEquals(1, repo.sent.size)
        assertNull(afterRestart().orphan(owner))
    }

    @Test
    fun `nor is one lost when the stop comes as it goes out`() {
        signedIn()
        val vm = heldVm()
        repo.onSend = { RequestStop.set(true) }
        repo.sendError = MailError.Network()
        vm.send()
        runOutTheHold()

        val kept = afterRestart().orphan(owner)
        assertNotNull("kept", kept)
        assertNull("it never went", kept?.sendingSinceMs)
        assertFalse(vm.state.value.sending)
    }

    /** The update page covers the composer, and the update ends the app: the mail opens again after it. */
    @Test
    fun `a mail half written as requests are stopped is kept for after the update, and let go if the app is freed`() {
        signedIn()
        val vm = heldVm()
        vm.setBody("half a sentence")
        assertNull(afterRestart().orphan(owner))

        RequestStop.set(true)
        main.dispatcher.scheduler.runCurrent()
        val kept = afterRestart().orphan(owner)
        assertEquals("half a sentence", kept?.fields?.body)
        assertNull("nothing went out", kept?.sendingSinceMs)
        assertNull("still this composer's in this process", heldSends.orphan(owner))

        RequestStop.set(false)
        main.dispatcher.scheduler.runCurrent()
        assertEquals("half a sentence", vm.state.value.body)
        assertNull("on screen again, as before", afterRestart().orphan(owner))
        assertTrue(repo.sent.isEmpty())
    }

    @Test
    fun `an untouched composer leaves nothing behind`() {
        signedIn()
        vm(ComposeMode.NEW)
        RequestStop.set(true)
        main.dispatcher.scheduler.runCurrent()
        assertNull(afterRestart().orphan(owner))
    }

    @Test
    fun `a mail that may have gone out still says so after the update`() {
        signedIn()
        val vm = vm(ComposeMode.NEW)
        vm.setTo("amy@mail.ntust.edu.tw")
        repo.sendError = MailError.SendUnconfirmed()
        vm.send()
        RequestStop.set(true)
        main.dispatcher.scheduler.runCurrent()
        assertNotNull(afterRestart().orphan(owner)?.sendingSinceMs)
        RequestStop.set(false)
        main.dispatcher.scheduler.runCurrent()
        assertNotNull(afterRestart().orphan(owner)?.sendingSinceMs)
    }

    /** The IO threads take what waits for them in any order. */
    private class AnyOrderIo : CoroutineDispatcher() {
        private val waiting = mutableListOf<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            waiting += block
        }

        /** Runs what waits and what that brings, the [newest] first or the oldest. */
        fun drain(newest: Boolean = false) {
            while (waiting.isNotEmpty()) waiting.removeAt(if (newest) waiting.lastIndex else 0).run()
        }
    }

    private fun writtenVm(io: CoroutineDispatcher) =
        SchoolMailComposeViewModel(handle(ComposeMode.NEW), repo, account, cache, noPicks, notices, io, heldSends)
            .also { it.prefill(labels); it.setTo("amy@mail.ntust.edu.tw"); it.setSubject("Hi") }

    @Test
    fun `a mail sent as the block ends keeps the record of its own send, whichever the disk takes first`() {
        signedIn()
        for (newest in listOf(true, false)) {
            val io = AnyOrderIo()
            val vm = writtenVm(io)
            RequestStop.set(true)
            io.drain()
            assertNotNull("kept for the block", afterRestart().orphan(owner))
            var whileSending: Long? = null
            repo.onSend = { whileSending = afterRestart().orphan(owner)?.sendingSinceMs }
            val before = repo.sent.size

            // The clean-up after the block waits for the disk as the student sends.
            RequestStop.set(false)
            vm.send()
            io.drain(newest)
            assertNotNull("newest first: $newest, the held mail has its copy", afterRestart().orphan(owner))
            main.dispatcher.scheduler.advanceTimeBy(SchoolMailComposeViewModel.SEND_HOLD_MS + 1)
            io.drain(newest)

            assertEquals(before + 1, repo.sent.size)
            assertNotNull("newest first: $newest, says it may have gone out", whileSending)
            assertNull("gone once sent", afterRestart().orphan(owner))
        }
    }

    @Test
    fun `a mail sent before the block's own record was written is not taken over by it`() {
        signedIn()
        for (newest in listOf(true, false)) {
            val io = AnyOrderIo()
            val vm = writtenVm(io)
            var whileSending: Long? = null
            repo.onSend = { whileSending = afterRestart().orphan(owner)?.sendingSinceMs }
            // Over before the disk took any of it.
            RequestStop.set(true)
            RequestStop.set(false)
            vm.send(holdMs = 0)
            repeat(3) {
                io.drain(newest)
                main.dispatcher.scheduler.advanceTimeBy(1)
            }

            assertNotNull("newest first: $newest", whileSending)
            assertNull("newest first: $newest, nothing left of a mail that went out", afterRestart().orphan(owner))
            assertFalse(vm.state.value.sending)
        }
    }

    /** The other way round: the block falls while the send is keeping or marking its record. */
    @Test
    fun `a block that falls at any step of a send's record leaves the mail kept as unsent`() {
        signedIn()
        for (step in 0..2) {
            val io = HeldDispatcher()
            val vm = writtenVm(io)
            vm.send(holdMs = 0)
            repeat(step) {
                if (io.pending > 0) io.runNext()
                main.dispatcher.scheduler.advanceTimeBy(1)
            }
            RequestStop.set(true)
            repeat(4) {
                io.drain()
                main.dispatcher.scheduler.advanceTimeBy(1)
            }

            assertTrue("step $step", repo.sent.isEmpty())
            assertFalse("step $step", vm.state.value.sending)
            val kept = afterRestart().orphan(owner)
            assertNotNull("step $step: kept", kept)
            assertNull("step $step: as unsent", kept?.sendingSinceMs)
            RequestStop.set(false)
            vm.discard()
            io.drain()
        }
    }

    @Test
    fun `a second block that falls as the first one's record is let go keeps the mail again`() {
        signedIn()
        val io = AnyOrderIo()
        writtenVm(io)
        RequestStop.set(true)
        io.drain()

        RequestStop.set(false)
        RequestStop.set(true)
        io.drain()

        assertNotNull(afterRestart().orphan(owner))
    }
}

/** Holds what it is handed for a test to run oldest or newest first, as a pool of threads may. */
private class EitherEndDispatcher : kotlinx.coroutines.CoroutineDispatcher() {
    private val queued = ArrayDeque<Runnable>()

    override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
        queued.addLast(block)
    }

    fun runOldest() = queued.removeFirst().run()

    fun runNewest() = queued.removeLast().run()

    fun drain() {
        while (queued.isNotEmpty()) runOldest()
    }
}
