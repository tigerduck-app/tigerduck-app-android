package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Looper
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.mail.FakeDemoGate
import org.ntust.app.tigerduck.mail.FakeMailServer
import org.ntust.app.tigerduck.mail.FakeSchoolMailRepository
import org.ntust.app.tigerduck.mail.InMemoryCredentialStore
import org.ntust.app.tigerduck.mail.InMemoryMailStateStore
import org.ntust.app.tigerduck.mail.MailAccount
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.mail.RecordingNotifier
import org.ntust.app.tigerduck.mail.RecordingScheduler
import org.ntust.app.tigerduck.mail.SentCopyNotices
import org.ntust.app.tigerduck.mail.cancelAndJoinBlocking
import org.ntust.app.tigerduck.mail.compose.ComposeRules
import org.ntust.app.tigerduck.mail.schoolMailSite
import org.ntust.app.tigerduck.mail.store.HeldSendStore
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.testApplicationScope
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.ntust.app.tigerduck.util.fileProviderAuthority
import org.ntust.app.tigerduck.util.forgetFileProviderRoots
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.io.RandomAccessFile

/** Scan document in the compose page's paperclip, over the real view model and file provider and a scanner made up here. */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the real one is a Hilt app these tests do not need.
@Config(application = Application::class)
class MailDocumentScanTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val appScope = testApplicationScope()
    private val app get() = RuntimeEnvironment.getApplication()
    private val reads = HeldDispatcher()
    private val scansDir get() = File(app.cacheDir, "scanner")
    private var cache = newCache()

    /** The composer's, and what the system keeps of it when it ends the app. */
    private val saved = SavedStateHandle(mapOf("mode" to "NEW"))
    private lateinit var account: MailAccount
    private var vm by mutableStateOf<SchoolMailComposeViewModel?>(null)
    private val vmStore = ViewModelStore()
    private var enabled by mutableStateOf(true)
    private val scanner = FakeScanner()

    /** What the scanner's page closes with; null keeps it open, until [close]. */
    private var answer: Int? = null
    private var open: Int? = null

    /** Whether the phone has the page the scanner names, as it has not once Google Play services is turned off. */
    private var hasPage = true
    private val registry = object : ActivityResultRegistry(), ActivityResultRegistryOwner {
        override val activityResultRegistry get() = this
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            assertTrue(contract is StartIntentSenderForResult)
            if (!hasPage) throw ActivityNotFoundException()
            open = requestCode
            answer?.let(::close)
        }
    }

    private fun close(resultCode: Int, data: Intent? = Intent()) {
        registry.dispatchResult(open!!, resultCode, data)
        open = null
    }

    /** Google's scanner as its documentation has it: it is downloaded first, and leaves the PDF as a file in the app's cache. */
    private inner class FakeScanner : DocumentScanner {
        var offered = true
        var downloads = false
        var failure: DocumentScannerException? = null
        val downloaded = CompletableDeferred<Unit>()
        var tell: (Float) -> Unit = {}
        var opened = 0
        var calledOff = 0
        var pdf: File? = null

        override fun isOffered() = offered

        override suspend fun open(activity: Activity, onDownload: (Float) -> Unit): IntentSender {
            opened++
            if (downloads) {
                tell = onDownload
                onDownload(0f)
                try { downloaded.await() } catch (e: CancellationException) { calledOff++; throw e }
            }
            failure?.let { throw it }
            return PendingIntent.getActivity(activity, 0, Intent("scan"), PendingIntent.FLAG_IMMUTABLE).intentSender
        }

        override fun scanIn(answer: Intent?): Uri? = pdf?.let(Uri::fromFile)
    }

    @Before
    fun setUp() {
        forgetFileProviderRoots()
        shadowOf(MimeTypeMap.getSingleton()).addExtensionMimeTypeMapping("pdf", "application/pdf")
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
    }

    @After
    fun stopTheAppScope() = appScope.cancelAndJoinBlocking()

    private fun text(@StringRes id: Int) = app.getString(id)

    private fun newCache() = MailCache(File(app.cacheDir, "mail"), scansDir = scansDir)

    private fun composer(): SchoolMailComposeViewModel {
        account = MailAccount(InMemoryCredentialStore(), InMemoryMailStateStore(), FakeMailServer().factory(), cache,
            FakeDemoGate(), schoolMailSite(), RecordingScheduler(), RecordingNotifier(), appScope)
        return SchoolMailComposeViewModel(saved, FakeSchoolMailRepository(), account, cache,
            ContentResolverAttachmentReader(app), SentCopyNotices(account, appScope), reads, HeldSendStore(File(tmp.root, "held")))
    }

    private fun show(fontScale: Float = 1f, restoration: StateRestorationTester? = null, withScanner: Boolean = true) {
        vm = composer().also { vmStore.put("vm", it) }
        val content = @Composable {
            CompositionLocalProvider(
                LocalActivityResultRegistryOwner provides registry,
                LocalDensity provides Density(LocalDensity.current.density, fontScale),
            ) {
                TigerDuckAppTheme(darkTheme = false) { MailAttachMenu(enabled, vm!!, scanner.takeIf { withScanner }) }
            }
        }
        if (restoration == null) composeRule.setContent(content) else restoration.setContent(content)
        composeRule.waitForIdle()
        settle()
    }

    private fun settle() {
        composeRule.runOnIdle { reads.drain() }
        composeRule.waitForIdle()
    }

    private val paperclip get() = composeRule.onNodeWithContentDescription(text(R.string.school_mail_attachments))
    private val item get() = composeRule.onNodeWithText(text(R.string.school_mail_scan_document))
    private val cancel get() = composeRule.onNode(hasText(text(R.string.action_cancel)) and hasAnyAncestor(isDialog()))

    private fun tapScan() {
        paperclip.performClick()
        composeRule.waitUntil(5_000) { runCatching { item.assertExists() }.isSuccess }
        item.performClick()
        composeRule.waitForIdle()
    }

    /** A scan as the scanner leaves it, outside what the app's file provider shares. */
    private fun scanned(bytes: Long = 5): File = File(scansDir, "1/scan.pdf").also { file ->
        file.parentFile!!.mkdirs()
        RandomAccessFile(file, "rw").use { it.setLength(bytes) }
        scanner.pdf = file
    }

    private val state get() = vm!!.state.value
    private val files get() = state.attachments
    private val kept get() = cache.attachmentsDir.walkTopDown().filter { it.isFile }.toList()

    @Test
    fun `it sits after Attach file, as on the iPhone`() {
        show()
        paperclip.performClick()
        composeRule.waitUntil(5_000) { runCatching { item.assertExists() }.isSuccess }
        val order = listOf(R.string.school_mail_add_attachment, R.string.school_mail_scan_document, R.string.school_mail_photo_library, R.string.school_mail_take_photo)
        val tops = order.map { composeRule.onNodeWithText(text(it)).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
    }

    @Test
    fun `a build without a scanner does not offer it`() {
        show(withScanner = false)
        paperclip.performClick()
        composeRule.onNodeWithText(text(R.string.school_mail_photo_library)).assertExists()
        item.assertDoesNotExist()
    }

    @Test
    fun `nor does a phone the scanner does not run on`() {
        scanner.offered = false
        show()
        paperclip.performClick()
        composeRule.waitForIdle()
        item.assertDoesNotExist()
    }

    @Test
    fun `nor does a phone without a camera`() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, false)
        show()
        paperclip.performClick()
        composeRule.waitForIdle()
        item.assertDoesNotExist()
    }

    @Test
    fun `a scan joins the mail as a PDF under the iPhone's name, out of the scanner's own file`() {
        answer = Activity.RESULT_OK
        show()
        val left = scanned()
        tapScan()
        assertEquals("the mail is not sent without it", 1, state.pendingPicks)
        settle()

        val file = files.single()
        assertEquals("Scan document.pdf", file.fileName)
        assertEquals("application/pdf", file.contentType)
        assertEquals(5L, file.sizeBytes)
        assertEquals(5, (file.source as ComposeAttachment.Source.Local).open().use { it.readBytes() }.size)
        assertFalse("nothing is left behind", left.exists())
        assertEquals(listOf("Scan document.pdf"), kept.map { it.name })
    }

    @Test
    fun `two scans are two files`() {
        answer = Activity.RESULT_OK
        show()
        repeat(2) {
            scanned()
            tapScan()
            settle()
        }
        assertEquals(2, files.distinctBy { it.id }.size)
    }

    @Test
    fun `a scan goes with its composer`() {
        answer = Activity.RESULT_OK
        show()
        scanned()
        tapScan()
        settle()
        assertEquals(1, kept.size)
        composeRule.runOnIdle { vmStore.clear() }
        settle()
        assertEquals(emptyList<File>(), kept)
    }

    @Test
    fun `one that comes as the composer closes leaves nothing`() {
        show()
        val scan = scanned()
        composeRule.runOnIdle {
            vm!!.captures.delete()
            assertNull(vm!!.captures.takeScan(scan, "Scan document.pdf"))
        }
        assertFalse(scan.exists())
        assertEquals(emptyList<File>(), kept)
    }

    @Test
    fun `a scan called off changes nothing`() {
        answer = Activity.RESULT_CANCELED
        show()
        tapScan()
        settle()
        assertEquals(1, scanner.opened)
        assertEquals(emptyList<ComposeAttachment>(), files)
        assertNull(state.error)
        assertFalse(state.hasChanges)
        assertNull(ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `a scan that is not there, or is over the mail's limit, says so as on the iPhone`() {
        answer = Activity.RESULT_OK
        show()
        tapScan()
        settle()
        assertEquals(SchoolMailComposeViewModel.ComposeError.TooLarge, state.error)

        var tooBig = 1L
        while (ComposeRules.fitsSizeLimit("", listOf(tooBig))) tooBig *= 2
        scanned(tooBig)
        tapScan()
        settle()
        assertEquals(SchoolMailComposeViewModel.ComposeError.TooLarge, state.error)
        assertEquals(emptyList<ComposeAttachment>(), files)
        assertEquals(emptyList<File>(), kept)
    }

    @Test
    fun `a photo over the mail's limit is not kept on the phone either, one that fits is`() {
        show()
        val fits = vm!!.captures.newPhoto().apply { writeBytes(ByteArray(5)) }
        val tooBig = vm!!.captures.newPhoto().apply { RandomAccessFile(this, "rw").use { it.setLength(1L shl 30) } }
        vm!!.addPicked(listOf(fits, tooBig).map { FileProvider.getUriForFile(app, fileProviderAuthority(app), it) })
        settle()
        assertEquals(SchoolMailComposeViewModel.ComposeError.TooLarge, state.error)
        assertEquals(listOf(fits.name), files.map { it.fileName })
        assertEquals(listOf(fits), kept)
        assertEquals(setOf(fits.parentFile!!.name), cache.attachmentSlotsInUse())
    }

    @Test
    fun `a page that fails to open says so`() {
        answer = Activity.RESULT_FIRST_USER
        show()
        tapScan()
        assertEquals(text(R.string.school_mail_error_generic), ShadowToast.getTextOfLatestToast())

        answer = null
        tapScan()
        composeRule.runOnIdle {
            close(Activity.RESULT_CANCELED, Intent().putExtra(StartIntentSenderForResult.EXTRA_SEND_INTENT_EXCEPTION, IntentSender.SendIntentException()))
        }
        assertEquals(2, ShadowToast.shownToastCount())
        assertEquals(emptyList<ComposeAttachment>(), files)
    }

    @Test
    fun `a phone without the scanner's page is told so, and the mail stays open`() {
        hasPage = false
        show()
        tapScan()
        assertEquals(text(R.string.school_mail_error_generic), ShadowToast.getTextOfLatestToast())
        hasPage = true
        assertNothingIsWaitedFor()
        tapScan()
        assertTrue("it can be tried again", open != null)
    }

    @Test
    fun `the first use shows the download, then the scanner`() {
        scanner.downloads = true
        show()
        tapScan()
        composeRule.onNodeWithText("Downloading · 0%").assertIsDisplayed()
        assertNull("not before it is there", open)
        composeRule.runOnIdle { scanner.tell(0.456f) }
        composeRule.onNodeWithText("Downloading · 46%").assertIsDisplayed()
        scanner.downloaded.complete(Unit)
        composeRule.waitForIdle()
        cancel.assertDoesNotExist()
        assertTrue(open != null)
    }

    @Test
    fun `the download can be called off, by its button or by going back, at the largest text size too`() {
        scanner.downloads = true
        show(fontScale = 2f)
        tapScan()
        cancel.assertIsDisplayed()
        cancel.performClick()
        composeRule.waitForIdle()
        cancel.assertDoesNotExist()
        assertEquals(1, scanner.calledOff)
        composeRule.runOnIdle { scanner.tell(0.5f) }
        cancel.assertDoesNotExist()

        tapScan()
        cancel.assertIsDisplayed()
        composeRule.runOnUiThread { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        cancel.assertDoesNotExist()
        assertEquals(2, scanner.calledOff)
        assertFalse("the page under it stays", composeRule.activity.isFinishing)
        assertNull(open)
    }

    @Test
    fun `a download that ends as it is called off opens nothing`() {
        scanner.downloads = true
        show()
        tapScan()
        val callOff = cancel.fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        // Both before the page is drawn again, which is what ends the wait for the scanner.
        composeRule.runOnUiThread {
            callOff()
            scanner.downloaded.complete(Unit)
        }
        composeRule.waitForIdle()
        assertNull(open)
        cancel.assertDoesNotExist()
    }

    @Test
    fun `without a network it says so, and can be tried again`() {
        scanner.failure = DocumentScannerException(DocumentScannerException.Reason.OFFLINE)
        show()
        tapScan()
        assertEquals(text(R.string.error_network_unavailable), ShadowToast.getTextOfLatestToast())
        scanner.failure = null
        tapScan()
        assertTrue(open != null)
    }

    @Test
    fun `a phone the scanner turns down is told, and not offered it again`() {
        scanner.failure = DocumentScannerException(DocumentScannerException.Reason.UNSUPPORTED)
        show()
        tapScan()
        assertEquals(text(R.string.school_mail_error_generic), ShadowToast.getTextOfLatestToast())
        paperclip.performClick()
        composeRule.onNodeWithText(text(R.string.school_mail_photo_library)).assertExists()
        item.assertDoesNotExist()
    }

    @Test
    fun `it does not open over a mail being sent or saved meanwhile`() {
        scanner.downloads = true
        show()
        tapScan()
        enabled = false
        composeRule.waitForIdle()
        scanner.downloaded.complete(Unit)
        composeRule.waitForIdle()
        assertNull(open)
        cancel.assertDoesNotExist()
    }

    @Test
    fun `nor over another app, but on the way back`() {
        scanner.downloads = true
        show()
        tapScan()
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        scanner.downloaded.complete(Unit)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(open)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.waitForIdle()
        assertTrue(open != null)
    }

    @Test
    fun `a page made anew goes on with the download, and takes the scan it was left for`() {
        scanner.downloads = true
        val restoration = StateRestorationTester(composeRule)
        show(restoration = restoration)
        tapScan()
        restoration.emulateSavedInstanceStateRestore()
        cancel.assertIsDisplayed()
        scanner.downloaded.complete(Unit)
        composeRule.waitForIdle()
        assertTrue(open != null)

        restoration.emulateSavedInstanceStateRestore()
        scanned()
        composeRule.runOnIdle { close(Activity.RESULT_OK) }
        settle()
        assertEquals(listOf("Scan document.pdf"), files.map { it.fileName })
    }

    /** A scan left behind now is one for the next sweep: none is waited for. */
    private fun assertNothingIsWaitedFor() {
        val left = scanned()
        cache.sweepScans()
        assertFalse(left.exists())
        scanner.pdf = null
    }

    @Test
    fun `a scan called off is not waited for any more`() {
        answer = Activity.RESULT_CANCELED
        show()
        tapScan()
        assertNothingIsWaitedFor()
    }

    @Test
    fun `a scan that comes back to a mail being saved is gone, without a word`() {
        show()
        tapScan()
        composeRule.runOnIdle {
            vm!!.addPicked(listOf(Uri.EMPTY))
            vm!!.saveDraft()
        }
        assertTrue(state.savesOnceAttached)
        val left = scanned()
        composeRule.runOnIdle { close(Activity.RESULT_OK) }
        assertFalse(left.exists())
        assertEquals("the one picked before is still on its way in", 1, state.pendingPicks)
        assertEquals(emptyList<File>(), kept)
    }

    @Test
    fun `so is one that comes back after its student left`() {
        show()
        tapScan()
        composeRule.runOnIdle { account.signOut(SignOutReason.MAIL) }
        val left = scanned()
        composeRule.runOnIdle { close(Activity.RESULT_OK) }
        settle()
        assertFalse(left.exists())
        assertEquals(emptyList<ComposeAttachment>(), files)
        assertNull(state.error)
        assertEquals(emptyList<File>(), kept)
    }

    @Test
    fun `what the scanner left is kept while its composer waits, and goes with it`() {
        show()
        tapScan()
        val left = scanned()
        cache.sweepScans()
        assertTrue(left.exists())
        composeRule.runOnIdle { vmStore.clear() }
        settle()
        assertFalse(left.exists())
        assertNothingIsWaitedFor()
    }

    @Test
    fun `a composer that opens clears what a scan left for nobody`() {
        val left = scanned()
        show()
        assertFalse(left.exists())
        assertTrue("the folder is the scanner's", scansDir.exists())
    }

    @Test
    fun `not the one it opened the scanner for, before the system ended the app under it`() {
        val restoration = StateRestorationTester(composeRule)
        show(restoration = restoration)
        tapScan()
        // The next process: the scanner has left its PDF before the composer is made again.
        val left = scanned()
        cache = newCache()
        vm = composer()
        settle()
        cache.sweepScans()
        restoration.emulateSavedInstanceStateRestore()
        assertTrue(left.exists())
        composeRule.runOnIdle { close(Activity.RESULT_OK) }
        settle()
        assertEquals(listOf("Scan document.pdf"), files.map { it.fileName })
        assertFalse(left.exists())
        assertNothingIsWaitedFor()
    }

    @Test
    fun `nor does it join the next student's mail, once its own has signed out meanwhile`() {
        val restoration = StateRestorationTester(composeRule)
        show(restoration = restoration)
        tapScan()
        // The next process, in which the first student signs out and another in, before the scanner is done.
        cache = newCache()
        cache.clearAll()
        val left = scanned()
        vm = composer()
        restoration.emulateSavedInstanceStateRestore()
        composeRule.runOnIdle { close(Activity.RESULT_OK) }
        settle()
        assertFalse(left.exists())
        assertEquals(emptyList<ComposeAttachment>(), files)
        assertNull("not theirs to be told of", state.error)
        assertNothingIsWaitedFor()
    }

    @Test
    fun `a scan taken off the mail is deleted`() {
        answer = Activity.RESULT_OK
        show()
        scanned()
        tapScan()
        settle()
        composeRule.runOnIdle { vm!!.removeAttachment(files.single().id) }
        settle()
        assertEquals(emptyList<File>(), kept)
        assertEquals(emptySet<String>(), cache.attachmentSlotsInUse())
    }

    @Test
    fun `it does not open over a save begun just now, before the page is drawn with it`() {
        scanner.downloads = true
        show()
        tapScan()
        composeRule.runOnIdle {
            vm!!.addPicked(listOf(null))
            vm!!.saveDraft()
            assertTrue(state.savesOnceAttached)
            scanner.downloaded.complete(Unit)
        }
        composeRule.waitForIdle()
        assertNull(open)
    }
}
