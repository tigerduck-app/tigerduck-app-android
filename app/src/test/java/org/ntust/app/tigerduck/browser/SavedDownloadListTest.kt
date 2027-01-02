package org.ntust.app.tigerduck.browser

import android.app.Application
import android.net.Uri
import androidx.core.net.toUri
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The downloads page still lists a saved file after the app starts again, until a sign-out. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SavedDownloadListTest {
    @get:Rule val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, "browser_downloads.json") }
    private val gone = mutableSetOf<Uri>()
    private val never = CompletableDeferred<Uri>()

    /** The app's downloads in a new run; a file named "stuck" never ends. */
    private fun TestScope.run(): BrowserDownloads {
        val list = SavedDownloadFile(file, isThere = { it !in gone }, io = StandardTestDispatcher(testScheduler))
        return BrowserDownloads(backgroundScope, saved = list) { plan, progress ->
            progress(7, 7)
            if (plan.fileName == "stuck") never.await() else "content://media/${plan.fileName}".toUri()
        }
    }

    private fun BrowserDownloads.save(name: String) =
        start(DownloadPlan.Save("https://moodle2.ntust.edu.tw/$name", name, "application/pdf"))

    private fun BrowserDownloads.names() = items.value.map { it.fileName }

    @Test
    fun `a saved file is listed by the next run, under what that run starts, without its card`() = runTest {
        run().apply { save("a.pdf"); runCurrent(); save("b.pdf"); save("stuck"); runCurrent() }

        val next = run()
        next.save("c.pdf")
        runCurrent()

        assertEquals(listOf("c.pdf", "b.pdf", "a.pdf"), next.names())
        val kept = next.items.value.last()
        assertEquals(BrowserDownload.State.DONE, kept.state)
        assertEquals("content://media/a.pdf".toUri() to 7L, kept.uri to kept.bytes)
        assertEquals("application/pdf", kept.mimeType)
        assertFalse(kept.showsCard)
        assertEquals("every row has an id of its own", 3, next.items.value.map { it.id }.toSet().size)
    }

    @Test
    fun `a file deleted here or elsewhere is not listed again`() = runTest {
        run().apply {
            listOf("a.pdf", "b.pdf", "c.pdf").forEach { save(it); runCurrent() }
            delete(items.value.first { it.fileName == "b.pdf" }.id)
            runCurrent()
        }
        gone += "content://media/a.pdf".toUri()

        val next = run()
        runCurrent()
        assertEquals(listOf("c.pdf"), next.names())
    }

    @Test
    fun `a sign-out forgets the list, even as it is being read`() = runTest {
        run().apply { save("a.pdf"); runCurrent() }

        val next = run()
        next.clear()
        runCurrent()

        assertEquals(emptyList<String>(), next.names())
        assertFalse(file.exists())
    }

    @Test
    fun `a list that cannot be read is an empty one`() = runTest {
        file.writeText("{")
        val next = run()
        runCurrent()
        assertEquals(emptyList<String>(), next.names())
    }
}
