package org.ntust.app.tigerduck.data.moodle

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseGrades
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseMaterials
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseSummary
import org.ntust.app.tigerduck.network.model.moodle.MoodleDiscussion
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import org.ntust.app.tigerduck.network.model.moodle.MoodleForum
import org.ntust.app.tigerduck.network.model.moodle.MoodleGradeItem
import org.ntust.app.tigerduck.network.model.moodle.MoodleMemberList
import org.ntust.app.tigerduck.network.moodle.MoodleCourseApi
import java.io.File
import java.io.IOException
import java.lang.reflect.Type

/** The course pages' copies loaded before their page is first opened (tigerduck-app#1348). */
class MoodleAheadTest {
    private val day = MoodleAheadRound.DAY_MS
    private var now = 100 * day
    private val cache = Copies()
    private val loaded = mutableListOf<String>()
    private var failures = mapOf<String, Throwable>()
    private var mayLoad: () -> Boolean = { true }
    private var online = true

    private class Copies : MoodleCachePort {
        val kept = mutableMapOf<String, Pair<Any, Long>>()

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T> load(type: Type, name: String): Pair<T, Long>? = kept[name] as Pair<T, Long>?
        override suspend fun save(value: Any, fetchedAtMs: Long, name: String) {
            kept[name] = value to fetchedAtMs
        }
    }

    private fun copies(name: String, courses: List<Int>, days: Int? = 7, isKept: Boolean = false, newsAtMs: Long? = null) =
        AheadCopies(name, days?.let { it * day }, courses, { "$name-$it" }, { isKept }, { newsAtMs }) { id ->
            loaded += "$name-$id"
            failures["$name-$id"] ?: null.also { cache.save("copy", now, "$name-$id") }
        }

    private suspend fun round(vararg entries: AheadCopies) =
        MoodleAheadRound(cache, entries.toList(), { mayLoad() }, { online }, { now }).run()

    @Test
    fun `missing copies load in order, and again only once old`() = runTest {
        val members = copies("members", listOf(1, 2))
        val past = copies("past", listOf(3), days = null)
        round(members, past)
        assertEquals(listOf("members-1", "members-2", "past-3"), loaded)

        now += 6 * day
        round(members, past)
        assertEquals(3, loaded.size)
        now += day
        round(members, past)
        assertEquals(listOf("members-1", "members-2"), loaded.drop(3))
    }

    @Test
    fun `no more than twenty a day`() = runTest {
        val many = copies("past", (1..50).toList(), days = null)
        round(many)
        assertEquals(20, loaded.size)
        round(many)
        assertEquals(20, loaded.size)
        now += day
        round(many)
        assertEquals(40, loaded.size)
    }

    @Test
    fun `a refused copy is passed over, a failed one ends the round, and both wait a day`() = runTest {
        failures = mapOf("a-1" to MoodleWebserviceError.AccessDenied(), "a-2" to MoodleWebserviceError.HttpStatus(500))
        val copies = copies("a", listOf(1, 2, 3))
        round(copies)
        assertEquals(listOf("a-1", "a-2"), loaded)
        round(copies)
        assertEquals(listOf("a-1", "a-2", "a-3"), loaded)
        now += day
        round(copies)
        assertEquals(listOf("a-1", "a-2"), loaded.drop(3))
    }

    @Test
    fun `a request that never went out is not counted as a try`() = runTest {
        failures = mapOf("a-1" to MoodleWebserviceError.TransientNetwork("no route"))
        online = false
        round(copies("a", listOf(1, 2)))
        failures = mapOf("a-1" to IOException("held after a 429"))
        online = true
        round(copies("a", listOf(1, 2)))
        assertEquals(listOf("a-1", "a-1"), loaded)
    }

    @Test
    fun `nothing loads once it may not, a copy is kept, or a page brought it meanwhile`() = runTest {
        mayLoad = { false }
        round(copies("a", listOf(1)))
        mayLoad = { cache.kept["a-1"] = "the page's" to now; true }
        round(copies("a", listOf(1)), copies("b", listOf(1), isKept = true))
        assertTrue(loaded.isEmpty())
    }

    @Test
    fun `a grade heard of since makes a fresh copy due`() = runTest {
        round(copies("grades", listOf(1)))
        now += 2 * day
        round(copies("grades", listOf(1)))
        assertEquals(1, loaded.size)
        round(copies("grades", listOf(1), newsAtMs = now - day))
        assertEquals(2, loaded.size)
    }

    private inner class Api : MoodleCourseApi {
        var beforeAnswer: suspend () -> Unit = {}
        override suspend fun functions() = setOf(MoodleCourseApi.GRADE_ITEMS_FUNCTION, MoodleCourseApi.COURSES_FUNCTION)
        override suspend fun forums(courseIds: List<Int>): List<MoodleForum> = error("not allowed")
        override suspend fun discussions(forumId: Int, page: Int): List<MoodleDiscussion> = error("not asked")
        override suspend fun members(courseId: Int): MoodleMemberList = error("not allowed")
        override suspend fun markViewed(discussionId: Int, isCurrent: () -> Boolean) = error("not asked")
        override suspend fun download(file: MoodleFile, target: File, maxBytes: Long, progress: (Float) -> Unit) = error("not asked")
        override suspend fun picture(url: String): ByteArray = error("not asked")
        override suspend fun summary(courseId: Int): MoodleCourseSummary = throw MoodleWebserviceError.HttpStatus(500)
        override suspend fun gradeItems(courseId: Int): List<MoodleGradeItem> {
            beforeAnswer()
            return emptyList()
        }
    }

    private val api = Api()
    private val source = AheadSource(
        MoodleCacheContext("B99999001", cache, { true }, { now }), api,
        idMap = mapOf("1151AA1001" to 11, "1151AA1002" to 12, "1142AA1003" to 9), enrolled = setOf(11, 12, 9, 5), downloadsDir = null,
    )

    private fun ahead(name: String) = moodleCopiesAhead(source, "1151", { null }, { true }).first { it.name == name }

    @Test
    fun `this term's courses get every kind, the others their members alone, the newest first`() {
        assertEquals(listOf(11, 12), ahead("grades").courses)
        assertEquals("one copy for the term", listOf(11), ahead("forums").courses)
        assertEquals("terms/1151/forums", ahead("forums").cacheName(11))
        assertEquals(listOf(9, 5), ahead("past_members").courses)
    }

    @Test
    fun `a copy goes where its page looks, and a failure is told`() = runTest {
        assertEquals(null, ahead("grades").load(11))
        assertEquals(MoodleCourseGrades(emptyList()) to now, cache.kept["courses/11/grades"])
        assertTrue(ahead("summary").load(11) is MoodleWebserviceError.HttpStatus)
        assertFalse("courses/11/summary" in cache.kept)
    }

    @Test
    fun `an answer a page got meanwhile stays`() = runTest {
        val pages = MoodleCourseMaterials(emptyList())
        api.beforeAnswer = { cache.kept["courses/11/grades"] = pages to now }
        assertEquals(null, ahead("grades").load(11))
        assertEquals(pages, cache.kept["courses/11/grades"]?.first)
    }
}
