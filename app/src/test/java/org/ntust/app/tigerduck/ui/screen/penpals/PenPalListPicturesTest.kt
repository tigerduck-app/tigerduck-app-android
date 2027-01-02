package org.ntust.app.tigerduck.ui.screen.penpals

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.moodle.PenPalPictures
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.penpal.PenPalBlock
import org.ntust.app.tigerduck.penpal.PenPalRequestLists
import org.ntust.app.tigerduck.penpal.PenPalRequestStore
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.MING
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.penPal
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant

/** The rows' pictures for tests of the rest of their page: none, and nothing asked. */
internal fun noPictures() = PenPalListPicturesViewModel(
    PenPalPictures({ null }, { File(it) }, { File(it) }, { emptyMap() }, { _, _, _ -> error("asked") }, { null }, Dispatchers.Unconfined),
) { SignInSeries().current }

/** The pictures in the rows of the pen pals, the requests and the blocked students, as iOS's `PenPalAvatar`. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h700dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PenPalListPicturesTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val tmp = TemporaryFolder()

    private val series = SignInSeries()
    private var account: String? = "B11300000"
    private val asked = mutableListOf<Int>()
    private var memberReads = 0
    private var answer: suspend (userId: Int) -> String = { "picture" }

    /** The blocked students' Moodle users, whom the backend does not name. */
    private val coursemates = (1..BLOCKED).associate { blockedId(it) to it }

    private fun newPictures() = PenPalPictures(
        account = { account }, picturesDir = { File(tmp.root, "pictures") }, openedPicturesDir = { File(tmp.root, "opened") },
        coursemates = { memberReads++; coursemates },
        fetch = { userId, _, _ -> asked += userId; answer(userId).toByteArray() },
        decode = { Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }.asImageBitmap() },
        io = Dispatchers.Unconfined,
    )

    private fun newModel() = PenPalListPicturesViewModel(newPictures()) { series.current }

    private fun student(userId: Int) = PenPalPictures.Student("B1130000$userId", userId)

    private fun show(content: @Composable () -> Unit) {
        composeRule.setContent { MaterialTheme(content = content) }
        composeRule.waitForIdle()
    }

    /** The left, top, right and bottom of the one picture drawn, empty with none. */
    private fun red(): List<Int> {
        val drawn = composeRule.onRoot().captureToImage().asAndroidBitmap()
        val at = (0 until drawn.height).flatMap { y -> (0 until drawn.width).filter { x -> drawn.getPixel(x, y) == Color.RED }.map { it to y } }
        if (at.isEmpty()) return emptyList()
        return listOf(at.minOf { it.first }, at.minOf { it.second }, at.maxOf { it.first } + 1, at.maxOf { it.second } + 1)
    }

    private fun bounds(name: SemanticsMatcher) = composeRule.onAllNodes(name).fetchSemanticsNodes().map { it.boundsInRoot }

    /** The circle's edge is soft, so the picture's outermost pixels are not its color. */
    private fun assertAbout(size: Int, drawn: Int) = assertTrue("$drawn px, not about $size", drawn in size - 2..size)

    /** [rows] show initials until the picture is there, and then it, [size] wide and high, with nothing moved. */
    private fun assertDrawn(size: Int, row: SemanticsMatcher, rows: @Composable (PenPalListPicturesViewModel) -> Unit) {
        val ready = CompletableDeferred<Unit>()
        answer = { ready.await(); "picture" }
        val model = newModel()
        show { rows(model) }
        val before = bounds(row)
        assertEquals(1, before.size)
        assertEquals("initials first", emptyList<Int>(), red())

        ready.complete(Unit)
        composeRule.waitForIdle()
        val (left, top, right, bottom) = red().ifEmpty { listOf(0, 0, 0, 0) }
        assertAbout(size, right - left)
        assertAbout(size, bottom - top)
        assertEquals("the row moved", before, bounds(row))
        assertEquals(1, asked.size)
    }

    @Test
    fun `a pen pal's card draws their own picture, as large as the initials before it`() {
        val person = penPal(MING, nickname = "阿明").let { it.copy(penPal = it.penPal!!.copy(moodleUserId = 43)) }
        val card = SemanticsMatcher("阿明's card") { node ->
            node.config.getOrElseNullable(SemanticsProperties.ContentDescription) { null }.orEmpty().any { it.startsWith("阿明") }
        }
        assertDrawn(48, card) { pictures ->
            Column {
                PenPalCards(listOf(person), { false }, { _, _ -> null }, PenPalCardActions({}, {}, {}), pictures, rememberLazyListState(), "cards")
            }
        }
    }

    @Test
    fun `a received request draws the picture of the one who asks`() = assertRequestDrawn(
        PenPalRequestLists(listOf(PenPalRequestLists.Received("lin", lin, Instant.EPOCH, withdrawn = false)), emptyList()),
    )

    @Test
    fun `a sent request draws the picture of the one asked`() =
        assertRequestDrawn(PenPalRequestLists(emptyList(), listOf(PenPalRequestLists.Sent(lin, Instant.EPOCH))))

    private val lin = PenPalStudent("B11300001", "林小美", moodleUserId = 43)

    private fun assertRequestDrawn(requests: PenPalRequestLists) = assertDrawn(44, hasText("林小美")) { pictures ->
        PenPalRequestList(PenPalRequestStore.State(requests), null, PenPalRequestActions({}, { _, _ -> }, {}, {}), pictures)
    }

    @Test
    fun `a blocked student's row draws the picture of the course member they are`() = assertDrawn(44, hasText("林小美")) { pictures ->
        PenPalBlockedList(PenPalBlockedViewModel.State(listOf(PenPalBlock(blockedId(1), "林小美"))), pictures, {}, {})
    }

    @Test
    fun `a row scrolled away and back asks Moodle no more, one without a picture either`() {
        answer = { if (it % 2 == 0) "picture" else throw MoodleWebserviceError.HttpStatus(503) }
        val model = newModel()
        val blocks = (1..BLOCKED).map { PenPalBlock(blockedId(it), null) }
        show { PenPalBlockedList(PenPalBlockedViewModel.State(blocks), model, {}, {}, Modifier.height(600.dp)) }
        assertTrue("only the rows on screen ask: $asked", asked.size in 1 until BLOCKED / 2)

        repeat(3) {
            for (index in listOf(BLOCKED - 1, 0)) {
                composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(index)
                composeRule.waitForIdle()
            }
        }
        assertEquals("each once: $asked", asked.distinct(), asked)
        assertTrue(BLOCKED in asked)
        assertEquals("the course members are read once for them all", 1, memberReads)
    }

    @Test
    fun `Moodle is asked for one at a time, in the order the rows ask, the kept copies showing meanwhile`() {
        val answers = (1..3).associateWith { CompletableDeferred<String>() }
        newModel().run { (1..3).forEach { load(student(it)) } }
        asked.clear()
        answer = { answers.getValue(it).await() }
        val model = newModel()
        (1..3).forEach { model.load(student(it)) }

        assertEquals((1..3).map(::student).toSet(), model.shown.value.keys)
        assertEquals(listOf(1), asked)
        answers.getValue(1).complete("picture")
        assertEquals(listOf(1, 2), asked)
        answers.getValue(2).completeExceptionally(MoodleWebserviceError.HttpStatus(503))
        assertEquals(listOf(1, 2, 3), asked)
    }

    @Test
    fun `signed out, no one waiting is asked for, and the next sign-in starts with no picture`() {
        val first = CompletableDeferred<String>()
        answer = { first.await() }
        val model = newModel()
        model.load(student(1))
        model.load(student(2))
        series.end()
        account = null
        first.complete("picture")
        assertEquals(listOf(1), asked)
        assertEquals(emptySet<PenPalPictures.Student>(), model.shown.value.keys)

        model.load(student(3))
        assertEquals("signed out", listOf(1), asked)

        series.open()
        account = "B11300005"
        answer = { "picture" }
        model.load(student(1))
        assertEquals(listOf(1, 1), asked)
        assertEquals(setOf(student(1)), model.shown.value.keys)
        series.end()
        series.open()
        model.load(student(2))
        assertEquals("the one before's are gone", setOf(student(2)), model.shown.value.keys)
    }

    private companion object {
        const val BLOCKED = 40

        fun blockedId(index: Int) = "B113%05d".format(index)
    }
}
