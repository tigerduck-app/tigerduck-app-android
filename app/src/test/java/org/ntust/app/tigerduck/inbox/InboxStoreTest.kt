package org.ntust.app.tigerduck.inbox

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.model.CourseGrade
import org.ntust.app.tigerduck.data.model.GradeStatus
import org.ntust.app.tigerduck.data.model.ScoreReport
import org.ntust.app.tigerduck.network.model.moodle.MoodleAssignmentRecord
import org.ntust.app.tigerduck.network.moodle.MoodleNotification
import org.ntust.app.tigerduck.penpal.PenPalRequestLists
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.ntust.app.tigerduck.penpal.PenPalsDocumentTest.Companion.penPal
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class InboxStoreTest {
    private val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("inbox", Context.MODE_PRIVATE)
    private val told = mutableListOf<List<String>>()
    private val notices = object : InboxNotices {
        override fun tell(news: List<InboxItem>) { told += news.map { it.key } }
        override fun cancel() = Unit
    }
    private val store = InboxStore(prefs, notices)
    private val series = SignInSeries()
    private val signIn = series.current
    private val course = InboxCourse(7, "CS1001", "資料結構")

    private val keys get() = store.document.value.items.map { it.key }

    private fun post(id: Int, discussion: Int, forum: Int = 5, read: Boolean = false) =
        MoodleNotification(id, MoodleNotification.Subject.Discussion(discussion, forum), 7, "post $discussion", id * 1000L, read)

    private fun note(vararg posts: MoodleNotification, news: Map<Int, Boolean> = mapOf(5 to true)) =
        store.noteNotifications(posts.toList(), mapOf(7 to course), news, nowMs = 1, signIn = signIn)

    private fun record(id: Int, modified: Long? = null) =
        MoodleAssignmentRecord(id, id * 10, 7, "hw $id", 0, 0, 0, "", emptyList(), noSubmissions = false, teamSubmission = false, modified = modified)

    private fun report(vararg grades: Pair<String, String>) = ScoreReport.EMPTY.copy(
        courses = grades.map { (code, grade) ->
            CourseGrade(term = "1151", code = code, name = "course $code", grade = grade, status = if (grade == "") GradeStatus.PENDING else GradeStatus.GRADED)
        },
    )

    @Test
    fun `only a course's announcements are listed of the forum posts, as Moodle has them read`() {
        note()
        note(post(1, 31), post(2, 32, read = true), post(3, 33, forum = 6), news = mapOf(5 to true, 6 to false))
        assertEquals(listOf("announcement/32" to true, "announcement/31" to false), store.document.value.items.map { it.key to it.isRead })
        assertEquals(course, store.document.value.items.first().course)
    }

    @Test
    fun `refreshes that overlap tell their news once, and each news once`() = runTest {
        note()
        val first = CompletableDeferred<Unit>()
        val slow = launch { store.holdingNews(signIn) { first.await(); note(post(1, 31)) } }
        testScheduler.runCurrent()
        store.holdingNews(signIn) { note(post(2, 32)) }
        assertEquals(emptyList<List<String>>(), told)

        first.complete(Unit)
        slow.join()
        assertEquals(listOf(listOf("announcement/32", "announcement/31")), told)
        store.holdingNews(signIn) { note(post(2, 32)) }
        assertEquals(1, told.size)
    }

    @Test
    fun `news is told when the last of the refreshes that overlap is cut short`() = runTest {
        note()
        val slow = launch { store.holdingNews(signIn) { CompletableDeferred<Unit>().await() } }
        testScheduler.runCurrent()
        store.holdingNews(signIn) { note(post(1, 31)) }
        assertEquals(emptyList<List<String>>(), told)
        slow.cancel()
        slow.join()
        assertEquals(listOf(listOf("announcement/31")), told)
    }

    @Test
    fun `news of a refresh cut short waits for the next, in a new process too, but not once read`() = runTest {
        note()
        runCatching { store.holdingNews(signIn) { note(post(1, 31), post(2, 32)); error("cut short") } }
        assertEquals(emptyList<List<String>>(), told)

        val restarted = InboxStore(prefs, notices)
        restarted.setRead(true, signIn) { it.key == "announcement/31" }
        restarted.holdingNews(signIn) {}
        assertEquals(listOf(listOf("announcement/32")), told)
    }

    @Test
    fun `a new assignment is news, one with nothing left to do comes read, one with no row is left out`() {
        fun note(vararg ids: Int) = store.noteAssignments(ids.map { record(it) }, 5_000, signIn) { record ->
            (course to (record.assignId == 2)).takeIf { record.assignId != 3 }
        }
        note()
        note(1, 2, 3)
        assertEquals(mapOf("assignment/1" to false, "assignment/2" to true), store.document.value.items.associate { it.key to it.isRead })
    }

    @Test
    fun `an assignment is dated by its last change since the last look, never ahead of now`() {
        assertEquals(9_000, InboxStore.givenAt(modified = null, lastRead = null, nowMs = 9_000))
        assertEquals(3_000, InboxStore.givenAt(modified = 3, lastRead = null, nowMs = 9_000))
        assertEquals(9_000, InboxStore.givenAt(modified = 3, lastRead = 4_000, nowMs = 9_000))
        assertEquals(9_000, InboxStore.givenAt(modified = 30, lastRead = 4_000, nowMs = 9_000))
    }

    @Test
    fun `a first report lists nothing, a grade given after it is news, and one changed back is news again`() {
        store.noteGrades(report("A" to "A+", "B" to ""), 1, signIn)
        assertTrue(keys.isEmpty())

        store.noteGrades(report("A" to "A+", "B" to "B-"), 2, signIn)
        assertEquals(listOf("termGrade/1151/B" to "B-"), store.document.value.items.map { it.key to it.detail })
        store.noteGrades(report("A" to "A+", "B" to "C"), 3, signIn)
        store.noteGrades(report("A" to "A+", "B" to "B-"), 4, signIn)
        assertEquals(listOf("B-" to 4L), store.document.value.items.map { it.detail to it.atMs })
        // A report that failed to list any course says nothing.
        store.noteGrades(ScoreReport.EMPTY, 5, signIn)
        assertEquals(1, keys.size)
    }

    @Test
    fun `a sign-in that ended writes and tells nothing, and a sign-out forgets the list`() = runTest {
        note()
        store.holdingNews(signIn) {
            note(post(1, 31))
            series.end()
            note(post(2, 32))
        }
        assertEquals(emptyList<List<String>>(), told)
        assertEquals(listOf("announcement/31"), keys)

        store.forgetAccount()
        assertEquals(InboxDocument(), InboxStore(prefs, notices).document.value)
    }

    @Test
    fun `a notification names one item, or the page over several, and never a grade`() {
        val grade = InboxItem(InboxContent.TermGrade("1151", "A"), "Calculus", detail = "A+", atMs = 2)
        val one = InboxNotice.of(listOf(grade)) { "kind" }
        assertEquals(InboxNotice("Calculus", listOf("kind"), "termGrade/1151/A"), one)

        val post = InboxItem(InboxContent.Announcement(1), "Midterm", course, atMs = 3)
        assertEquals(InboxNotice("Midterm", listOf("kind · 資料結構"), "announcement/1"), InboxNotice.of(listOf(post)) { "kind" })
        assertEquals(InboxNotice(null, listOf("Midterm", "Calculus"), null), InboxNotice.of(listOf(grade, post)) { "kind" })
    }

    private fun request(id: String, name: String? = "王小明", withdrawn: Boolean = false) =
        PenPalRequestLists.Received(id, PenPalStudent("B11300001", name), Instant.ofEpochMilli(5), withdrawn)

    @Test
    fun `a request that waits is unread news from the first read, told by its push alone, and leaves once answered`() = runTest {
        val news = PenPalNews(store)
        store.holdingNews(signIn) { news.noteRequests(listOf(request("a"), request("b", name = null), request("c", withdrawn = true)), signIn) }

        val items = store.document.value.items
        assertEquals(setOf("penPalRequest/a" to "王小明", "penPalRequest/b" to "B11300001"), items.map { it.key to it.title }.toSet())
        assertTrue(items.none { it.isRead })
        assertEquals(emptyList<List<String>>(), told)

        store.setRead(true, signIn) { it.content == InboxContent.PenPalRequest("a") }
        news.noteRequests(listOf(request("a")), signIn)
        assertEquals(listOf("penPalRequest/a" to true), store.document.value.items.map { it.key to it.isRead })
        assertEquals("kept over a restart", store.document.value, InboxStore(prefs, notices).document.value)

        news.keepRequests(listOf("a"), signIn)
        assertEquals(listOf("penPalRequest/a"), keys)
        news.keepRequests(emptyList(), signIn)
        assertEquals("gone with the list alone, its own read failed", emptyList<String>(), keys)
        news.noteRequests(listOf(request("a")), signIn)
        assertEquals("it waits after all, newer than that list", listOf("penPalRequest/a"), keys)
        news.noteRequests(emptyList(), signIn)
        assertEquals(emptyList<String>(), keys)
    }

    @Test
    fun `a pairing is listed only for the student whose step did not make it, and leaves with the pen pal`() {
        val news = PenPalNews(store)
        fun person(id: String, byMe: Boolean?) = penPal(id, nickname = "阿明", pairedAt = Instant.ofEpochMilli(5))
            .let { it.copy(penPal = it.penPal?.copy(pairedByMe = byMe)) }
        val earlier = person("a", byMe = false)
        news.notePenPals(listOf(earlier), signIn)
        assertEquals("one from before the page is no news", listOf("penPalPaired/a" to true), store.document.value.items.map { it.key to it.isRead })

        news.notePenPals(listOf(earlier, person("b", byMe = false), person("c", byMe = true), person("d", byMe = null)), signIn)
        assertEquals(listOf("penPalPaired/b"), store.document.value.items.filter { !it.isRead }.map { it.key })

        news.notePenPals(listOf(earlier), signIn)
        assertEquals(listOf("penPalPaired/a"), keys)
    }

    @Test
    fun `an item listed while its page is open is read too, and the others stay unread`() = runTest {
        note()
        note(post(1, 31))
        val page = launch { store.keepingRead(signIn) { it.content == InboxContent.Announcement(32) } }
        testScheduler.runCurrent()
        note(post(2, 32), post(3, 33))
        testScheduler.runCurrent()
        page.cancel()

        assertEquals(listOf("announcement/32"), store.document.value.items.filter { it.isRead }.map { it.key })
    }
}
