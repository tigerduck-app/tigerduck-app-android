package org.ntust.app.tigerduck.data.moodle

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseMaterials
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseSummary
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterial
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterialSection
import org.ntust.app.tigerduck.network.model.moodle.MoodleMemberList
import org.ntust.app.tigerduck.network.model.moodle.MoodlePageText
import org.ntust.app.tigerduck.network.moodle.MoodleCourseApi
import java.lang.reflect.Type

/** Page text the access key could not be checked against is shown, never kept on the device. */
class MoodleMaterialsCacheTest {

    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    @After
    fun tearDown() = scope.cancel()

    private fun text(value: String) = MoodlePageText("<p>$value</p>", value, false, emptyList(), null)

    private val answer = MoodleCourseMaterials(
        listOf(
            MoodleMaterialSection(
                200, "Week 1",
                listOf(
                    MoodleMaterial(9601, 801, MoodleMaterial.URL, "Slides", emptyList(), "https://example.com/s"),
                    MoodleMaterial(9602, 802, MoodleMaterial.LABEL, "Note", emptyList(), null, text("Maybe a key")),
                ),
                1,
                summary = text("Maybe a key too"),
            ),
            MoodleMaterialSection(201, "Week 2", emptyList(), 2, summary = text("Only text")),
        ),
        pageTextUnchecked = true,
    )

    private val api = object : MoodleCourseApi {
        override suspend fun functions() = setOf(MoodleCourseApi.CONTENTS_FUNCTION)
        override suspend fun forums(courseIds: List<Int>) = emptyList<org.ntust.app.tigerduck.network.model.moodle.MoodleForum>()
        override suspend fun discussions(forumId: Int, page: Int) = emptyList<org.ntust.app.tigerduck.network.model.moodle.MoodleDiscussion>()
        override suspend fun markViewed(discussionId: Int, isCurrent: () -> Boolean) = Unit
        override suspend fun members(courseId: Int) = MoodleMemberList(null, emptyList())
        override suspend fun picture(url: String) = ByteArray(0)
        override suspend fun gradeItems(courseId: Int) = emptyList<org.ntust.app.tigerduck.network.model.moodle.MoodleGradeItem>()
        override suspend fun summary(courseId: Int) = MoodleCourseSummary.EMPTY
        override suspend fun download(file: MoodleFile, target: java.io.File, maxBytes: Long, progress: (Float) -> Unit) = Unit
        override suspend fun materials(courseId: Int, shown: MoodleCourseMaterials?) = answer
    }

    private val saved = mutableMapOf<String, Any>()
    private val savedAt = mutableMapOf<String, Long>()

    /** The device's copies: what was saved comes back, as after a restart. */
    private val cache = object : MoodleCachePort {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <T> load(type: Type, name: String): Pair<T, Long>? =
            saved[name]?.let { (it as T) to savedAt.getValue(name) }
        override suspend fun save(value: Any, fetchedAtMs: Long, name: String) {
            saved[name] = value
            savedAt[name] = fetchedAtMs
        }
    }

    @Test
    fun `unchecked page text shows from memory while the kept copy has none`() = runTest(dispatcher) {
        val store = MoodleCourseStore(5, emptyList(), emptyList(), api, MoodleCacheContext("B1", cache, { true }), scope, background = dispatcher)

        store.refreshMaterials()
        advanceUntilIdle()

        assertEquals(answer, store.materials.state.value.value)
        val kept = saved["courses/5/materials"] as MoodleCourseMaterials
        assertEquals(listOf(200), kept.sections.map { it.id })
        assertEquals(listOf(9601), kept.sections.single().materials.map { it.id })
        assertNull(kept.sections.single().summary)
    }

    @Test
    fun `a copy kept without its unchecked page text is kept as stale, so a restart soon after fetches again`() = runTest(dispatcher) {
        val store = MoodleCourseStore(5, emptyList(), emptyList(), api, MoodleCacheContext("B1", cache, { true }), scope, background = dispatcher)
        store.refreshMaterials()
        advanceUntilIdle()

        assertEquals("kept as fetched at no time", 0L, savedAt["courses/5/materials"])
        // The store's own copy stays fresh, so the open page does not fetch again at once.
        assertTrue(store.materials.state.value.fetchedAtMs!! > 0L)

        // A restart a minute later, within the five minutes a copy counts as fresh.
        val restarted = MoodleCourseStore(5, emptyList(), emptyList(), api, MoodleCacheContext("B1", cache, { true }), scope, background = dispatcher)
        restarted.awaitCache()
        val fetchedAt = restarted.materials.state.value.fetchedAtMs
        val now = System.currentTimeMillis() + 60_000
        assertEquals("due at once", 0L, MoodleRefreshSchedule.waitMs(fetchedAt, null, restarted.materials.ttlMs, now))
    }

    @Test
    fun `a copy kept whole keeps its time`() = runTest(dispatcher) {
        val checked = object : MoodleCourseApi by api {
            override suspend fun materials(courseId: Int, shown: MoodleCourseMaterials?) = answer.copy(pageTextUnchecked = false)
        }
        val store = MoodleCourseStore(5, emptyList(), emptyList(), checked, MoodleCacheContext("B1", cache, { true }), scope, background = dispatcher)
        store.refreshMaterials()
        advanceUntilIdle()

        assertTrue(savedAt.getValue("courses/5/materials") > 0L)
    }

    @Test
    fun `an unchecked copy that holds no page text to leave out keeps its time`() = runTest(dispatcher) {
        val filesOnly = object : MoodleCourseApi by api {
            override suspend fun materials(courseId: Int, shown: MoodleCourseMaterials?) = MoodleCourseMaterials(
                listOf(MoodleMaterialSection(200, "Week 1", listOf(answer.sections.first().materials.first()), 1)),
                pageTextUnchecked = true,
            )
        }
        val store = MoodleCourseStore(5, emptyList(), emptyList(), filesOnly, MoodleCacheContext("B1", cache, { true }), scope, background = dispatcher)
        store.refreshMaterials()
        advanceUntilIdle()

        assertTrue("kept as fresh", savedAt.getValue("courses/5/materials") > 0L)
        assertEquals(listOf(9601), (saved.getValue("courses/5/materials") as MoodleCourseMaterials).sections.single().materials.map { it.id })
    }
}
