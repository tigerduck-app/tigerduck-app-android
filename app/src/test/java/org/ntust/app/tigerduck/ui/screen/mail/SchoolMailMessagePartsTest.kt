package org.ntust.app.tigerduck.ui.screen.mail

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
import org.ntust.app.tigerduck.mail.MailBodyImages
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.mail.RecordingNotifier
import org.ntust.app.tigerduck.mail.RecordingScheduler
import org.ntust.app.tigerduck.mail.SentCopyNotices
import org.ntust.app.tigerduck.mail.cancelAndJoinBlocking
import org.ntust.app.tigerduck.mail.mailSummary
import org.ntust.app.tigerduck.mail.model.InlineImage
import org.ntust.app.tigerduck.mail.model.MailAttachment
import org.ntust.app.tigerduck.mail.model.MailBody
import org.ntust.app.tigerduck.mail.schoolMailSite
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.testApplicationScope
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailMessageViewModel.Content
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailMessageViewModel.ViewMode
import org.ntust.app.tigerduck.util.JvmContext
import java.io.ByteArrayOutputStream

/** An open mail's pictures, files and source: what the page leaves out is listed, and each is asked for under the mail's own UIDVALIDITY. */
class SchoolMailMessagePartsTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()

    private val appScope = testApplicationScope()

    @After
    fun stopTheAppScope() = appScope.cancelAndJoinBlocking()

    private val repo = FakeSchoolMailRepository()
    private lateinit var account: MailAccount
    private lateinit var cache: MailCache

    @Before
    fun setUp() {
        cache = MailCache(tmp.newFolder("cache"))
        account = MailAccount(InMemoryCredentialStore(), InMemoryMailStateStore(), FakeMailServer().factory(), cache,
            FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope)
    }

    private fun opened(body: MailBody, io: CoroutineDispatcher = main.dispatcher, load: Boolean = true): SchoolMailMessageViewModel {
        repo.add("INBOX", mailSummary(5))
        repo.bodies[5] = body
        return SchoolMailMessageViewModel(
            SavedStateHandle(mapOf("folder" to "INBOX", "uid" to 5L)), repo, account, RecordingNotifier(), cache, schoolMailSite(),
            SentCopyNotices(account, appScope), io, MailBodyImages({ error("no fetch here") }, cache, io), AppPreferences(JvmContext()).mailTextSize,
        ).also { if (load) it.load() }
    }

    private val SchoolMailMessageViewModel.listed get() = (state.value.content as Content.Ready).body.attachments

    private val file = MailAttachment("2", "a.txt", "text/plain", 10, null)

    @Test
    fun `a picture the page does not draw is listed and opens, and one it draws is not listed`() {
        val vm = opened(
            MailBody(
                """<p><img src="cid:drawn@x"></p>""", null, listOf(file),
                mapOf("drawn@x" to InlineImage("image/png", ByteArray(3)), "left@x" to InlineImage("image/png", ByteArray(3))),
            ),
        )
        assertEquals(listOf("a.txt", "image.png"), vm.listed.map { it.fileName })
        vm.requestOpen(vm.listed.last())
        assertEquals("image.png", vm.state.value.openRequest!!.file.name)
    }

    @Test
    fun `once the folder is made anew no file, move or delete of the open mail goes through`() {
        val vm = opened(MailBody(null, "x", listOf(file), emptyMap()))
        repo.pageValidity++
        fun refused(action: () -> Unit) {
            val before = repo.writesRefused
            action()
            assertEquals(before + 1, repo.writesRefused)
            assertTrue(vm.state.value.actionError is MailError.FolderChanged)
            vm.dismissActionError()
        }
        refused { vm.requestOpen(file) }
        refused { vm.saveAttachment(file, { ByteArrayOutputStream() }) }
        refused { vm.moveTo("回收筒") }
        refused { vm.delete() }
        assertNull(vm.state.value.openRequest)
    }

    @Test
    fun `a mail that would not parse, or is still loading, is not moved or deleted once the folder is made anew`() {
        repo.bodyError = MailError.Protocol("bad mime")
        val unparsed = opened(MailBody(null, "x", emptyList(), emptyMap()))
        assertTrue(unparsed.state.value.parseFailed)
        repo.pageValidity++
        unparsed.moveTo("回收筒")
        unparsed.delete()
        assertEquals(2, repo.writesRefused)

        repo.bodyError = null
        runBlocking { repo.loadPage("INBOX", null) }
        var whileLoading: SchoolMailMessageViewModel? = null
        repo.onBody = {
            repo.pageValidity++
            whileLoading!!.delete()
        }
        whileLoading = opened(MailBody(null, "x", emptyList(), emptyMap()), load = false)
        whileLoading.load()
        assertEquals(3, repo.writesRefused)
        assertTrue(repo.deleted.isEmpty() && repo.moved.isEmpty())
    }

    @Test
    fun `a mail is not deleted until its header says the folder's version, and then before its body is in`() {
        val vm = opened(MailBody(null, "x", emptyList(), emptyMap()), load = false)
        val header = CompletableDeferred<Unit>().also { repo.rowGate = it }
        repo.bodyGate = CompletableDeferred()
        vm.load()
        assertTrue(vm.state.value.content is Content.Loading)
        vm.delete()
        assertTrue(vm.state.value.actionError is MailError.FolderChanged)
        assertTrue(repo.deleted.isEmpty())
        vm.dismissActionError()

        header.complete(Unit)
        assertTrue(vm.state.value.content is Content.LoadingBody)
        vm.delete()
        assertNull(vm.state.value.actionError)
        assertEquals(listOf("INBOX" to 5L), repo.deleted)
    }

    @Test
    fun `the source is cut into its rows off the main thread`() {
        val vm = opened(MailBody(null, "x", emptyList(), emptyMap()))
        repo.raw = (1..450).joinToString("\n") { "line $it" }
        vm.selectMode(ViewMode.SOURCE)
        val rows = vm.state.value.sourceRows
        assertEquals(3, rows.size)
        assertEquals(repo.raw, rows.joinToString("\n"))

        val io = HeldDispatcher()
        val held = opened(MailBody(null, "x", emptyList(), emptyMap()), io).also { io.drain() }
        held.selectMode(ViewMode.SOURCE)
        assertNull(held.state.value.source)
        assertTrue(held.state.value.sourceLoading)
        io.drain()
        assertEquals(3, held.state.value.sourceRows.size)
    }
}
