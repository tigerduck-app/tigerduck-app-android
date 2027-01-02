package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Application
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.mail.FakeDemoGate
import org.ntust.app.tigerduck.mail.FakeMailServer
import org.ntust.app.tigerduck.mail.InMemoryCredentialStore
import org.ntust.app.tigerduck.mail.InMemoryMailStateStore
import org.ntust.app.tigerduck.mail.MailAccount
import org.ntust.app.tigerduck.mail.RecordingNotifier
import org.ntust.app.tigerduck.mail.RecordingScheduler
import org.ntust.app.tigerduck.mail.cancelAndJoinBlocking
import org.ntust.app.tigerduck.mail.schoolMailSite
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.testApplicationScope
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.net.URI
import java.util.zip.ZipFile

/** What Google's scanner leaves in the app's cache, and what the Play build does about it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DocumentScannerBuildTest {
    @get:Rule val tmp = TemporaryFolder()

    private val app = RuntimeEnvironment.getApplication()
    private val appScope = testApplicationScope()
    private val scansDir = DocumentScannerBuild.scansDir(app)!!
    private val scan get() = File(scansDir, "1.pdf")

    private val mail = object : ScannersMail {
        val credentials = InMemoryCredentialStore()
        val cache by lazy { MailCache(tmp.root, scansDir = scansDir) }
        val account by lazy {
            MailAccount(credentials, InMemoryMailStateStore(), FakeMailServer().factory(), cache, FakeDemoGate(), schoolMailSite(),
                RecordingScheduler(), RecordingNotifier(), appScope)
        }
        override fun cache() = cache
        override fun account() = account
        override fun scope(): CoroutineScope = appScope
    }

    @After
    fun stopTheAppScope() = appScope.cancelAndJoinBlocking()

    private fun signIn() {
        mail.credentials.mailStudentId = "b10000001"
        mail.credentials.mailPassword = "x"
    }

    private fun closed(samePages: Boolean) {
        scansDir.mkdirs()
        scan.writeText("scan")
        runBlocking { mail.scannerClosed(samePages).join() }
    }

    /** By its name alone, which a later library may change: what it keeps there is then no longer cleared. */
    @Test
    fun `the library still names the folder that is cleared for it`() {
        assertEquals(app.cacheDir, scansDir.parentFile)
        val jar = GmsDocumentScanning::class.java.getResource("GmsDocumentScanning.class")!!.toString().removePrefix("jar:").substringBefore("!")
        ZipFile(File(URI(jar))).use { library ->
            val classes = library.entries().asSequence().filter { it.name.endsWith(".class") }
            assertTrue(classes.any { scansDir.name in library.getInputStream(it).readBytes().toString(Charsets.ISO_8859_1) })
        }
    }

    @Test
    fun `a scan nobody waits for goes as the scanner's page closes, and one waited for stays`() {
        signIn()
        closed(samePages = true)
        assertFalse(scan.exists())
        mail.cache.awaitScan(this)
        closed(samePages = true)
        assertTrue(scan.exists())
    }

    @Test
    fun `it stays too while a page may be on its way back for it`() {
        signIn()
        closed(samePages = false)
        assertTrue(scan.exists())
    }

    @Test
    fun `with nobody signed in it goes in any case`() {
        closed(samePages = false)
        assertFalse(scan.exists())
    }
}
