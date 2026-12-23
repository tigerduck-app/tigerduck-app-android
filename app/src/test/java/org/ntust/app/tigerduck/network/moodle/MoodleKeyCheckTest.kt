package org.ntust.app.tigerduck.network.moodle

import com.google.gson.Gson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.data.moodle.MoodleCacheContext
import org.ntust.app.tigerduck.data.moodle.MoodleCachePort
import org.ntust.app.tigerduck.data.moodle.MoodleCourseStore
import org.ntust.app.tigerduck.data.moodle.MoodleFileDownloads
import org.ntust.app.tigerduck.data.moodle.MoodleMaterials
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseMaterials
import org.ntust.app.tigerduck.shared.account.SignInSeries
import java.io.InterruptedIOException
import java.lang.reflect.Type
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Moodle can issue a new private access key while the token stays: a changed Materials list is
 * checked with the key Moodle holds now, and every lookup belongs to one sign-in. As iOS
 * `MoodleKeyCheckTests` (tigerduck-app#1251, #1240).
 */
class MoodleKeyCheckTest {

    @get:Rule val tmp = TemporaryFolder()

    private val moodle = MoodleStandIn()
    private val gson = Gson()

    private fun contents(section: String = "Week 1", file: String = "slides.pdf", label: String = "<p>Read this</p>") = """
        [{"id": 100, "name": "$section", "visible": 1, "summary": "", "section": 1, "uservisible": true, "modules": [
          {"id": 9101, "name": "Slides", "instance": 301, "visible": 1, "uservisible": true, "modname": "resource",
           "contents": [{"type": "file", "filename": "$file", "filepath": "/", "filesize": 8, "mimetype": "application/pdf",
             "fileurl": "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/31/mod_resource/content/1/slides.pdf",
             "timemodified": 1788100000}]},
          {"id": 9102, "name": "Note", "instance": 302, "visible": 1, "uservisible": true, "modname": "label",
           "description": "$label"}
        ]}]
    """

    private suspend fun read(shown: MoodleCourseMaterials? = null) = moodle.api.materials(COURSE, shown)

    // --- Materials ---

    @Test
    fun `a changed list is also checked with the key of a lookup sent once it had arrived`() = runTest {
        moodle.keys = listOf("0LDK3Y", "N3WK3Y")
        moodle.contents = contents(section = "Week N3WK3Y 0LDK3Y", file = "n3wk3y.pdf", label = "<p>Key N3WK3Y</p>")

        val materials = read()

        assertEquals(2, moodle.siteInfos)
        assertEquals(
            "the lookup goes out after the list",
            listOf(MoodleWebservice.SITE_INFO_FUNCTION, MoodleCourseApi.CONTENTS_FUNCTION, MoodleWebservice.SITE_INFO_FUNCTION),
            moodle.sent.map { it.url.queryParameter("wsfunction") },
        )
        assertEquals(listOf(9101), materials.sections.single().materials.map { it.id })
        val stored = gson.toJson(MoodlePageTexts.cacheable(materials)).lowercase()
        for (key in listOf("n3wk3y", "0ldk3y")) assertFalse(key, key in stored)
    }

    @Test
    fun `a list equal to the one shown sends no further lookup, after a relaunch too`() = runTest {
        moodle.contents = contents()
        val first = read()
        assertEquals(2, moodle.siteInfos)

        val relaunched = gson.fromJson(gson.toJson(first), MoodleCourseMaterials::class.java)
        assertEquals(first, read(shown = relaunched))

        assertEquals(2, moodle.siteInfos)
    }

    @Test
    fun `a key the app cannot use is checked for, kept off the device and never put in a URL`() = runTest {
        moodle.keys = listOf("b@d-k3y")
        moodle.contents = contents(section = "Week b@d-k3y", label = "<p>b@d-k3y</p>")

        val materials = read()

        assertTrue(materials.staysInMemory)
        assertNull("nothing for the device", MoodlePageTexts.cacheable(materials))
        assertEquals(listOf(9101), materials.sections.single().materials.map { it.id })
        assertFalse("b@d-k3y" in gson.toJson(materials))

        val file = materials.sections.single().materials.single().files.single()
        moodle.pages = mapOf(file.url to { MoodleStandIn.answer(it, 200, "application/pdf", "%PDF".toByteArray()) })
        moodle.api.download(file, tmp.newFile(), maxBytes = 100) {}
        assertEquals("POST", moodle.sent.last().method)
        assertTrue(moodle.sent.none { "d-k3y" in it.url.toString() })
    }

    // --- Names ---

    @Test
    fun `a token or key in a file's name, path or address, or in a link, is neither kept nor used`() = runTest {
        moodle.contents = """
            [{"id": 100, "name": "Week 1", "visible": 1, "summary": "", "section": 1, "uservisible": true, "modules": [
              {"id": 1, "name": "Folder K3YVALUE", "instance": 301, "modname": "folder", "contents": [
                {"type": "file", "filename": "aK3YVALUE.pdf", "filepath": "/K3YVALUE/", "filesize": 8,
                 "fileurl": "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/31/mod_folder/content/1/a.pdf?token=TOKEN&forcedownload=1"},
                {"type": "file", "filename": "aTOKEN.pdf", "filepath": "/K3YVALUE/", "filesize": 8,
                 "fileurl": "https://moodle2.ntust.edu.tw/tokenpluginfile.php/K3YVALUE/31/mod_folder/content/1/b.pdf"},
                {"type": "file", "filename": "c.pdf", "filepath": "/", "filesize": 8,
                 "fileurl": "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/31/mod_folder/content/1/%4B3YVALUE.pdf"},
                {"type": "file", "filename": "d%4B3YVALUE.pdf", "filepath": "/", "filesize": 8,
                 "fileurl": "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/31/mod_folder/content/1/d.pdf"},
                {"type": "file", "filename": "e.pdf?wstoken=0THER", "filepath": "/", "filesize": 8,
                 "fileurl": "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/31/mod_folder/content/1/e.pdf"}]},
              {"id": 2, "name": "Own link", "instance": 302, "modname": "url", "contents": [
                {"type": "url", "filename": "x", "fileurl": "https://moodle2.ntust.edu.tw/pluginfile.php/9/a.pdf?token=TOKEN"}]},
              {"id": 3, "name": "Leaking link", "instance": 303, "modname": "url", "contents": [
                {"type": "url", "filename": "x", "fileurl": "https://example.com/?u=TOKEN"}]},
              {"id": 4, "name": "Ordinary link", "instance": 304, "modname": "url", "contents": [
                {"type": "url", "filename": "x", "fileurl": "https://example.com/a?token=theirs#b"}]},
              {"id": 5, "name": "Leaking file", "instance": 305, "modname": "resource", "contents": [
                {"type": "file", "filename": "f.pdf", "filepath": "/", "filesize": 8,
                 "fileurl": "https://moodle2.ntust.edu.tw/pluginfile.php/31/mod_resource/content/1/TOKEN.pdf"}]}
            ]}]
        """.replace("TOKEN", moodle.token)

        val materials = read()

        val kept = gson.toJson(materials)
        for (secret in listOf(moodle.token, "3YVALUE", "0THER")) assertFalse(secret, kept.contains(secret, ignoreCase = true))
        val shown = materials.sections.single().materials
        assertEquals(listOf(1, 2, 4), shown.map { it.id })
        assertEquals("https://moodle2.ntust.edu.tw/pluginfile.php/9/a.pdf", shown[1].link)
        assertEquals("https://example.com/a?token=theirs#b", shown[2].link)
        val files = shown[0].files
        assertEquals(listOf("a.pdf", "a.pdf", "d.pdf", "e.pdf"), files.map { it.name })
        assertEquals(listOf("//", "//", "/", "/"), files.map { it.path })
        assertEquals("https://moodle2.ntust.edu.tw/pluginfile.php/31/mod_folder/content/1/b.pdf", files[1].url)
    }

    /** Both addresses lose the same token, so nothing but the names as Moodle sent them tells the files apart. */
    @Test
    fun `two files whose names become equal keep their own rows and copies, after a relaunch too`() = runTest {
        val address = "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/31/mod_folder/content/1/a.pdf"
        fun file(name: String) = """{"type": "file", "filename": "$name", "filepath": "/", "filesize": 8, "fileurl": "$address"}"""
        moodle.contents = """
            [{"id": 100, "name": "Week 1", "section": 1, "modules": [
              {"id": 1, "name": "Folder", "instance": 301, "modname": "folder", "contents": [
                ${file("aK3YVALUE.pdf")}, ${file("a${moodle.token}.pdf")}, ${file("a.pdf")}]}]}]
        """

        val materials = read()

        assertEquals(listOf("a.pdf", "a.pdf", "a.pdf"), materials.sections.single().materials.single().files.map { it.name })
        val rows = MoodleMaterials.rows(materials.sections.single())
        assertEquals(rows.size, rows.map { it.key }.toSet().size)
        val downloads = MoodleFileDownloads(root = { tmp.root }, scope = this)
        fun copies(of: MoodleCourseMaterials) = MoodleMaterials.fileRefs(of).map { downloads.location(tmp.root, it.file, it.owner) }
        val locations = copies(materials)
        assertEquals(3, locations.toSet().size)
        assertEquals(locations, copies(gson.fromJson(gson.toJson(materials), MoodleCourseMaterials::class.java)))
        assertTrue(locations.none { moodle.token in it.path || "K3YVALUE" in it.path })
    }

    // --- Through the store ---

    private class Copies : MoodleCachePort {
        val saved = mutableMapOf<String, Any>()

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T> load(type: Type, name: String): Pair<T, Long>? = saved[name]?.let { (it as T) to 1L }
        override suspend fun save(value: Any, fetchedAtMs: Long, name: String) {
            saved[name] = value
        }
    }

    /** Runs [body] with a store of the course over the stand-in, whose coroutines are done when this returns. */
    private fun withStore(copies: Copies, body: suspend (MoodleCourseStore) -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            body(MoodleCourseStore(COURSE, emptyList(), emptyList(), moodle.api, MoodleCacheContext("B1", copies, { true }), scope))
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun `a first lookup that fails is a failed read, not a course without materials`() {
        moodle.keys = listOf(null)
        val copies = Copies()

        withStore(copies) { store ->
            store.refreshMaterials()

            assertNotNull(store.materials.state.value.failure)
            assertNull(store.materials.value)
        }

        assertEquals(emptyMap<String, Any>(), copies.saved)
        assertEquals(0, moodle.calls(MoodleCourseApi.CONTENTS_FUNCTION))
    }

    @Test
    fun `nothing of a changed list shows or is kept while its lookup runs or after it fails`() {
        moodle.keys = listOf("K3Y", "K3Y", null)
        moodle.contents = contents()
        val copies = Copies()

        withStore(copies) { store ->
            store.refreshMaterials()
            val shown = checkNotNull(store.materials.value)
            assertEquals(mapOf<String, Any>(MATERIALS to shown), copies.saved)

            moodle.contents = contents(section = "Week 2")
            val asked = CompletableDeferred<Unit>()
            val answer = CountDownLatch(1)
            moodle.beforeAnswer = { function ->
                if (function == MoodleWebservice.SITE_INFO_FUNCTION) {
                    asked.complete(Unit)
                    answer.await(10, TimeUnit.SECONDS)
                }
            }
            coroutineScope {
                val refresh = launch { store.refreshMaterials() }
                try {
                    withTimeout(10_000) { asked.await() }
                    assertEquals(shown, store.materials.value)
                    assertEquals(mapOf<String, Any>(MATERIALS to shown), copies.saved)
                } finally {
                    answer.countDown()
                }
                refresh.join()
            }

            assertNotNull(store.materials.state.value.failure)
            assertEquals(shown, store.materials.value)
            assertEquals(mapOf<String, Any>(MATERIALS to shown), copies.saved)
        }
    }

    @Test
    fun `a list that stays in memory leaves the copy kept before it`() {
        moodle.contents = contents()
        val copies = Copies()

        withStore(copies) { store ->
            store.refreshMaterials()
            val kept = copies.saved.toMap()
            moodle.keys = listOf("b@d-k3y")
            moodle.contents = contents(section = "Week 2")
            store.refreshMaterials()

            assertEquals("Week 2", store.materials.value?.sections?.single()?.name)
            assertEquals(kept, copies.saved.toMap())
        }
    }

    // --- Lookups and their sign-in ---

    @Test
    fun `a lookup sent before a mark is not taken for it, one sent after is shared`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var sent = 0
        val infos = MoodleSiteInfos { sent++; gate.await(); MoodleSiteInfo(42, emptySet(), "K3Y") }
        val signIn = SignInSeries().current
        val first = infos.mark()
        val lookups = mutableListOf(async { infos.get("t", signIn, first) }, async { infos.get("t", signIn, first) })
        testScheduler.runCurrent()
        assertEquals(1, sent)

        val later = infos.mark()
        lookups += async { infos.get("t", signIn, later) }
        testScheduler.runCurrent()
        gate.complete(Unit)
        lookups.forEach { it.await() }

        assertEquals("one for the first two, one for the later mark", 2, sent)
    }

    @Test
    fun `the next sign-in gets no answer of the last one's lookup, with one token too`() = runTest {
        moodle.keys = listOf("0LDK3Y", "N3WK3Y")
        repeat(2) { assertEquals("0LDK3Y", moodle.webservice.siteInfo(moodle.token).privateAccessKey) }
        assertEquals(1, moodle.siteInfos)

        moodle.series.end()
        moodle.series.open()

        assertEquals("N3WK3Y", moodle.webservice.siteInfo(moodle.token).privateAccessKey)
    }

    @Test
    fun `an answer after the sign-out is not kept, and an ended sign-in reads and sends nothing`() = runTest {
        var sent = 0
        val series = SignInSeries()
        val left = series.current
        val infos = MoodleSiteInfos { if (sent++ == 0) series.end(); MoodleSiteInfo(42, emptySet(), "K3Y") }

        val pending = runCatching { infos.get("t", left) }.exceptionOrNull()
        assertTrue("$pending", pending is InterruptedIOException)
        val ended = runCatching { infos.get("t", left) }.exceptionOrNull()
        assertTrue("$ended", ended is InterruptedIOException)
        assertEquals(1, sent)

        series.open()
        infos.get("t", series.current)
        assertEquals("the next sign-in asks for itself", 2, sent)
    }

    @Test
    fun `a sign-in that ends once its token was read sends no request with it`() = runTest {
        val failure = runCatching {
            moodle.webservice.withToken { token ->
                moodle.series.end()
                moodle.series.open()
                moodle.webservice.call(MoodleCourseApi.CONTENTS_FUNCTION, token)
            }
        }.exceptionOrNull()

        assertTrue("$failure", failure is InterruptedIOException)
        assertTrue(moodle.sent.isEmpty())
    }

    @Test
    fun `a rejected token is not renewed once the sign-in has ended`() = runTest {
        val failure = runCatching {
            moodle.webservice.withToken<Unit> {
                moodle.series.end()
                throw MoodleWebserviceError.InvalidToken()
            }
        }.exceptionOrNull()

        assertTrue("$failure", failure is InterruptedIOException)
        assertEquals(0, moodle.renewals)
    }

    @Test
    fun `calls made for a sign-in that ended go out under no other`() = runTest {
        val left = moodle.series.current
        moodle.series.end()
        moodle.series.open()

        val failure = runCatching { withContext(MoodleSignIn(left)) { read() } }.exceptionOrNull()

        assertTrue("$failure", failure is InterruptedIOException)
        assertTrue(moodle.sent.isEmpty())
    }

    @Test
    fun `the browser's sign-in sends no private token for a sign-in that ended during its lookup`() = runTest {
        moodle.beforeAnswer = { if (it == MoodleWebservice.SITE_INFO_FUNCTION) moodle.series.end() }

        val failure = runCatching { MoodleAutologin.requestKey(moodle.webservice) { "pr1vate" } }.exceptionOrNull()

        assertTrue("$failure", failure is InterruptedIOException)
        assertEquals(1, moodle.sent.size)
    }

    private companion object {
        const val COURSE = 20119
        const val MATERIALS = "courses/$COURSE/materials"
    }
}
