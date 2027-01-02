package org.ntust.app.tigerduck.data.moodle

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.sharing.ImportedClassTables
import org.ntust.app.tigerduck.mail.MainDispatcherRule
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.moodle.MoodlePublicPicture
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.penPal
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalPictureViewModel
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** A pen pal's picture from Moodle's public address, kept on the phone, as iOS's `PenPalPictures`. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PenPalPicturesTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()

    private val series = SignInSeries()
    private val signIn = series.current
    private val asked = mutableListOf<Pair<Int, Boolean>>()
    private var account: String? = "B11300000"
    private var small: () -> String = { "small" }
    private var large: suspend () -> String = { "large" }
    private val coursemates = mutableMapOf<String, Int>()

    /** What each picture's bytes said, by the image they decoded to. */
    private val decoded = mutableMapOf<ImageBitmap, String>()

    private val shownDir by lazy { File(tmp.root, "pictures") }
    private val openedDir by lazy { File(tmp.root, "opened") }
    private val pictures = newPictures()

    /** As each start of the app makes them, over the same files. */
    private fun newPictures(small: suspend () -> String = { this.small() }) = PenPalPictures(
        account = { account }, picturesDir = { shownDir }, openedPicturesDir = { openedDir },
        coursemate = { _, studentId -> coursemates[studentId] },
        fetch = { userId, isLarge, _ -> asked += userId to isLarge; (if (isLarge) large() else small()).toByteArray() },
        decode = { bytes -> Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap().also { decoded[it] = bytes.decodeToString() } },
        io = Dispatchers.Unconfined,
    )
    private val ming = PenPalPictures.Student("B11300009", 43)

    private fun shown(student: PenPalPictures.Student = ming, pictures: PenPalPictures = this.pictures) = runBlocking { pictures.of(student, signIn).toList().map { it?.let(decoded::get) } }

    private fun opened(pictures: PenPalPictures = this.pictures) = runBlocking { pictures.open(ming, "王小明", signIn) }

    @Test
    fun `the phone's copy shows at once, and Moodle is asked whether it is still theirs`() {
        assertEquals(listOf("small"), shown())
        assertEquals("the same picture is not drawn again", listOf("small"), shown())
        small = { "new" }
        assertEquals(listOf("small", "new"), shown())
        small = { throw MoodleWebserviceError.HttpStatus(503) }
        assertEquals("out of reach, the copy stays", listOf("new"), shown())
        assertEquals(List(4) { 43 to false }, asked)
    }

    @Test
    fun `a pen pal who took their picture off loses the copies, one in the viewer once the app starts anew`() {
        shown()
        val inViewer = opened()!!.file
        small = { throw MoodlePublicPicture.NoOwnPicture() }

        assertEquals(listOf("small", null), shown())
        assertEquals("large", inViewer.readText())

        assertEquals(listOf(null), shown(pictures = newPictures()))
        assertEquals(emptyList<String?>(), shownDir.list().orEmpty().toList() + openedDir.list().orEmpty())
    }

    @Test
    fun `the phone's copy does not wait for Moodle`() {
        shown()
        val answer = CompletableDeferred<String>()
        val slow = newPictures(small = { answer.await() })
        runBlocking {
            val seen = mutableListOf<String?>()
            val page = launch(Dispatchers.Unconfined) { slow.of(ming, signIn).collect { seen += it?.let(decoded::get) } }
            assertEquals(listOf("small"), seen)
            // Opened meanwhile, it is the copy of the picture shown, whatever the answer then is.
            val inViewer = slow.open(ming, "王小明", signIn)!!.file
            answer.complete("new")
            page.join()
            assertEquals(listOf("small", "new"), seen)
            assertEquals("large", inViewer.readText())
        }
    }

    /** The page asks Moodle while the viewer it opened may already be reading the phone's copy. */
    @Test
    fun `a picture that changes leaves the file the viewer has, and the next open is the new one`() {
        shown()
        val inViewer = opened()!!.file
        small = { "new" }
        large = { "new large" }
        shown()

        assertEquals("large", inViewer.readText())
        val newer = opened()!!.file
        assertEquals("new large", newer.readText())
        assertEquals("large", inViewer.readText())

        // Nobody reads the old one by the next start: it goes, and the one shown stays.
        shown(pictures = newPictures())
        assertFalse(inViewer.exists())
        assertEquals("new large", newer.readText())
    }

    @Test
    fun `two opens at once share one file, which the later does not write over`() {
        shown()
        val ready = CompletableDeferred<Unit>()
        large = { ready.await(); "large" }
        runBlocking {
            val files = mutableListOf<MoodleOpenedPicture?>()
            val opens = List(2) { launch(Dispatchers.Unconfined) { files += pictures.open(ming, "王小明", signIn).also { if (files.isEmpty()) it?.file?.setLastModified(1_000) } } }
            ready.complete(Unit)
            opens.forEach { it.join() }
            assertEquals(1, files.toSet().size)
            assertEquals(1_000L, files.first()!!.file.lastModified())
        }
    }

    @Test
    fun `with the page's copy cleared from under it, the picture still opens`() {
        shown()
        shownDir.deleteRecursively()

        assertEquals("large", opened()!!.file.readText())
    }

    @Test
    fun `one the backend knows no Moodle user of is found among the coursemates, and else asked for nowhere`() {
        val unknown = PenPalPictures.Student("B11300009", null)
        assertEquals(emptyList<String?>(), shown(unknown))
        assertEquals(0, asked.size)

        coursemates["B11300009"] = 7
        assertEquals(listOf("small"), shown(unknown))
        account = null
        assertEquals(emptyList<String?>(), shown(unknown))
        assertEquals(listOf(7 to false), asked)
    }

    @Test
    fun `it opens in the large size under their name, downloaded once, until they change it`() {
        shown()
        val first = opened()!!
        assertEquals("王小明.jpg", first.file.name)
        assertEquals("large", first.file.readText())
        assertEquals(first, opened())
        assertEquals(1, asked.count { it.second })

        small = { "new" }
        large = { "new large" }
        shown()
        assertEquals("new large", opened()!!.file.readText())
    }

    @Test
    fun `with the large size out of reach the one shown opens, and the next open tries again`() {
        large = { throw MoodleWebserviceError.HttpStatus(503) }
        assertNull("none on the phone either", opened())
        shown()
        assertEquals("small", opened()!!.file.readText())
        large = { "large" }
        assertEquals("large", opened()!!.file.readText())
    }

    @Test
    fun `nothing is kept or opened once the sign-in has ended`() {
        small = { series.end(); "small" }
        assertEquals(emptyList<String?>(), shown())
        assertFalse(File(shownDir, "penpal-43").exists())
        assertNull(opened())
        assertEquals(emptyList<String>(), openedDir.list().orEmpty().toList())
    }

    @Test
    fun `the page's model shows the picture, and opens one at a time under the school's name`() {
        val person = penPal(MING, nickname = "阿明").let { it.copy(penPal = it.penPal!!.copy(moodleUserId = 43)) }
        val tables = MutableStateFlow(ImportedClassTables(people = listOf(person)))
        val viewModel = PenPalPictureViewModel(MING, tables, pictures) { signIn }
        assertEquals("small", decoded[viewModel.picture.value])

        val ready = CompletableDeferred<Unit>()
        large = { ready.await(); "large" }
        runBlocking {
            var file: File? = null
            val opening = launch(Dispatchers.Unconfined) { file = viewModel.open()?.file }
            assertTrue(viewModel.isOpening.value)
            assertNull(viewModel.open())
            ready.complete(Unit)
            opening.join()
            assertEquals("王小明.jpg", file?.name)
        }
        assertFalse(viewModel.isOpening.value)
        assertEquals(listOf(43 to false, 43 to true), asked)

        tables.value = ImportedClassTables(people = emptyList())
        assertNull(viewModel.picture.value)
    }
}
