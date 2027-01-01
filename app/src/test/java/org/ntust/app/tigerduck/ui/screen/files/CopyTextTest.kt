package org.ntust.app.tigerduck.ui.screen.files

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.os.TransactionTooLargeException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.util.forgetFileProviderRoots
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowToast
import java.io.File

/** Copying more text than an app may hand over in one go, as a mail's whole source can be. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, shadows = [CopyTextTest.BoundedClipboard::class], sdk = [30])
class CopyTextTest {
    @get:Rule val tmp = TemporaryFolder()

    /** The system's clipboard, which refuses text past a binder transaction's size. */
    @Implements(ClipboardManager::class)
    class BoundedClipboard {
        @Implementation
        fun setPrimaryClip(clip: ClipData) {
            if ((clip.getItemAt(0).text?.length ?: 0) > 500_000) throw RuntimeException(TransactionTooLargeException())
            held = clip
        }
    }

    // The FileProvider keeps the roots it read first, under another test's data folder.
    @Before
    fun freshFileProvider() = forgetFileProviderRoots()

    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun `a short text is copied as it is`() {
        held = null
        copyText(context, "raw", R.string.school_mail_source_copied, tmp.root)
        assertEquals("raw", held!!.getItemAt(0).text)
        assertEquals(context.getString(R.string.school_mail_source_copied), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `one too long to hand over goes as a file in the folder given, and nothing is thrown`() {
        held = null
        val source = "x".repeat(600_000)
        val folder = File(context.cacheDir, "mail/attachments/copied_text")
        copyText(context, source, R.string.school_mail_source_copied, folder)
        assertNull(held!!.getItemAt(0).text)
        val uri = held!!.getItemAt(0).uri
        assertEquals("content", uri.scheme)
        assertEquals(source, context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() })
    }

    private companion object {
        var held: ClipData? = null
    }
}
