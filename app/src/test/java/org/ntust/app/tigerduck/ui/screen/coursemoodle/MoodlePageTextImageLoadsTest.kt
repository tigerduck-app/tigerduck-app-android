package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.data.moodle.MoodleCacheContext
import org.ntust.app.tigerduck.data.moodle.MoodleCachePort
import org.ntust.app.tigerduck.data.moodle.MoodleCourseStore
import org.ntust.app.tigerduck.data.moodle.MoodleRefreshInterval
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseMaterials
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseSummary
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterial
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterialSection
import org.ntust.app.tigerduck.network.model.moodle.MoodleMemberList
import org.ntust.app.tigerduck.network.model.moodle.MoodlePageMedia
import org.ntust.app.tigerduck.network.model.moodle.MoodlePageText
import org.ntust.app.tigerduck.network.moodle.MoodleCourseApi
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.lang.reflect.Type

/**
 * A label's page stops the images it was loading once it no longer shows them: when a refresh
 * brings edited text, and when the page leaves. Each text's images load on their own, so the
 * old text's go with it, the ones under way and the ones still waiting.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MoodlePageTextImageLoadsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() = scope.cancel()

    private val site = "https://moodle2.ntust.edu.tw/pluginfile.php/37/mod_label/intro"

    private fun label(vararg images: String) = MoodleMaterial(
        9602, 802, MoodleMaterial.LABEL, "Map", emptyList(), null,
        MoodlePageText(
            images.joinToString("") { """<p><img src="$site/$it.png" alt="$it"></p>""" },
            "Map", true, listOf(MoodlePageMedia.IMAGE), null,
        ),
    )

    private fun materials(label: MoodleMaterial) = MoodleCourseMaterials(listOf(MoodleMaterialSection(200, "Week 1", listOf(label), 1)))

    private var label = label("a", "b", "c", "d", "e")

    /** The copy kept on the device, none by default. */
    private var cached: Pair<MoodleCourseMaterials, Long>? = null

    /** Holds each fetch until it completes, when set. */
    private var fetchGate: CompletableDeferred<Unit>? = null

    private val asked = mutableListOf<String>()
    private val stopped = mutableListOf<String>()
    private val arrive = CompletableDeferred<Unit>()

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
        override suspend fun materials(courseId: Int, shown: MoodleCourseMaterials?): MoodleCourseMaterials {
            fetchGate?.await()
            return materials(label)
        }

        override suspend fun inlineImage(url: String, isCurrent: () -> Boolean): ByteArray {
            val name = url.substringAfterLast('/').substringBefore('.')
            asked += name
            try {
                arrive.await()
            } catch (e: CancellationException) {
                stopped += name
                throw e
            }
            return ByteArray(0)
        }
    }

    private val cache = object : MoodleCachePort {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <T> load(type: Type, name: String): Pair<T, Long>? =
            (if (name == "courses/5/materials") cached else null) as Pair<T, Long>?
        override suspend fun save(value: Any, fetchedAtMs: Long, name: String) = Unit
    }

    /** Made at first use, so it reads the copy the test keeps ([cached]). */
    private val store by lazy { MoodleCourseStore(5, emptyList(), emptyList(), api, MoodleCacheContext("B1", cache, { true }), scope) }

    @Test
    fun `edited text stops the old text's images, under way or waiting`() {
        composeRule.setContent { MoodlePageTextContent(store, 200, 9602, browserPreference = "", onBack = {}) }
        composeRule.waitUntil(5_000) { asked.size == MoodlePageImages.MAX_LOADS }

        label = label("x")
        scope.launch { store.refreshMaterials() }
        composeRule.waitUntil(5_000) { "x" in asked }
        composeRule.waitForIdle()

        assertEquals(listOf("a", "b", "c"), stopped.sorted())
        arrive.complete(Unit)
        composeRule.waitForIdle()
        // The old text's last two were never asked for.
        assertEquals(listOf("a", "b", "c", "x"), asked.sorted())
    }

    @Test
    fun `an old copy's text, edited when the page fetches it again, stops the old text's images`() {
        cached = materials(label) to System.currentTimeMillis() - MoodleRefreshInterval.MATERIALS_MS - 60_000L
        val fetched = CompletableDeferred<Unit>()
        fetchGate = fetched
        label = label("x")
        composeRule.setContent { MoodlePageTextContent(store, 200, 9602, browserPreference = "", onBack = {}) }
        composeRule.waitUntil(5_000) { asked.size == MoodlePageImages.MAX_LOADS }

        fetched.complete(Unit)
        composeRule.waitUntil(5_000) { "x" in asked }
        composeRule.waitForIdle()

        assertEquals(listOf("a", "b", "c"), stopped.sorted())
        arrive.complete(Unit)
        composeRule.waitForIdle()
        assertEquals(listOf("a", "b", "c", "x"), asked.sorted())
    }

    @Test
    fun `leaving the page stops its images`() {
        var shown by mutableStateOf(true)
        composeRule.setContent {
            if (shown) MoodlePageTextContent(store, 200, 9602, browserPreference = "", onBack = {})
        }
        composeRule.waitUntil(5_000) { asked.size == MoodlePageImages.MAX_LOADS }

        shown = false
        composeRule.waitForIdle()

        assertEquals(listOf("a", "b", "c"), stopped.sorted())
        arrive.complete(Unit)
        composeRule.waitForIdle()
        assertEquals(listOf("a", "b", "c"), asked.sorted())
    }
}
