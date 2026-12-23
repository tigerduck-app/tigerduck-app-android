package org.ntust.app.tigerduck.demo

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.network.moodle.MoodleCourseApi
import org.ntust.app.tigerduck.network.moodle.MoodlePageMarkdown
import org.ntust.app.tigerduck.network.moodle.MoodlePageTexts
import java.io.File

class DemoMoodleCourseApiTest {

    private val moodle = DemoFixture.parse(File("src/main/assets/demo.json").readText(), DemoFixture.LANG_EN).moodle!!
    private val course = moodle.courses.first { it.announcements.any { a -> a.unreadCount > 0 } }
    private val unreadId = course.announcements.first { it.unreadCount > 0 }.id

    @Test
    fun `an announcement read once stays read for the next start`() = runTest {
        val stored = mutableSetOf<Int>()
        DemoMoodleCourseApi(moodle, readIds = { stored }, markRead = { stored += it })
            .markViewed(unreadId) { true }

        // A new API over the same store, as after the app restarts.
        val next = DemoMoodleCourseApi(moodle, readIds = { stored }, markRead = { stored += it })
        val page = next.discussions(course.newsForumId, 0)

        assertEquals(0, page.first { it.id == unreadId }.unreadCount)
        val forum = next.forums(listOf(course.moodleId)).single { it.isNews }
        assertEquals(course.announcements.count { it.unreadCount > 0 } - 1, forum.unreadPostCount)
    }

    @Test
    fun `a view logged after a sign-out is not kept`() = runTest {
        val stored = mutableSetOf<Int>()
        DemoMoodleCourseApi(moodle, readIds = { stored }, markRead = { stored += it }).markViewed(unreadId) { false }
        assertEquals(emptySet<Int>(), stored)
    }

    @Test
    fun `the demo student's submissions, comments and groups answer from the file, as Moodle would`() = runTest {
        val api = DemoMoodleCourseApi(moodle, readIds = { emptySet() }, markRead = {})
        val handedIn = moodle.courses.flatMap { c -> c.assignments.map { c to it } }
            .first { (_, a) -> a.submission?.isSubmitted == true && !a.submission.comments.isNullOrEmpty() }
        val (course, page) = handedIn

        assertTrue(api.functions().containsAll(listOf(MoodleCourseApi.COMMENTS_FUNCTION, MoodleCourseApi.GROUPS_FUNCTION)))
        val submission = api.submission(page.id)
        assertTrue(submission.isSubmitted)
        assertEquals("the comments and the group's name come from their own calls", null, submission.comments)
        assertEquals(null, submission.groupName)
        assertEquals(page.submission!!.comments, api.comments(page.cmid, submission.id!!))
        page.submission.groupId?.let { assertEquals(page.submission.groupName, api.groups(course.moodleId)[it]) }

        val notHandedIn = moodle.courses.flatMap { it.assignments }.first { it.submission?.isSubmitted != true }
        assertFalse(api.submission(notHandedIn.id).isSubmitted)
        // One with no record on Moodle, as an assignment the file does not describe.
        assertFalse(api.submission(1).isSubmitted)
        assertEquals(null, api.submission(1).id)
    }

    private val dataStructures = moodle.courses.first { it.forums.isNotEmpty() }

    @Test
    fun `the demo course has a forum with a thread to read, its replies nested and one deleted`() = runTest {
        val api = DemoMoodleCourseApi(moodle, readIds = { emptySet() }, markRead = {})
        val functions = api.functions()
        assertTrue(org.ntust.app.tigerduck.network.moodle.MoodleCourseApi.DISCUSSION_POSTS_FUNCTION in functions)

        val general = api.forums(listOf(dataStructures.moodleId)).single { !it.isNews }
        val discussions = api.discussions(general.id, 0)
        assertEquals(general.discussionCount, discussions.size)
        val thread = discussions.maxByOrNull { it.replyCount }!!
        val posts = api.posts(thread.id)

        assertEquals(thread.replyCount, posts.size - 1)
        assertEquals(thread.message, posts.first().message)
        assertEquals("the first post carries the discussion's title", thread.title, posts.first().subject)
        assertEquals(posts.maxOf { it.created!! }, thread.modified)
        assertTrue(posts.any { it.isDeleted })
        assertTrue("replies nest deeper than the three levels shown", org.ntust.app.tigerduck.data.moodle.MoodleThreads
            .entries(thread, org.ntust.app.tigerduck.network.model.moodle.MoodleDiscussionThread(thread.id, posts))
            .any { it.replyingTo != null })
        assertTrue(posts.flatMap { it.attachments }.all { org.ntust.app.tigerduck.network.moodle.MoodleFileUrls.isMoodleFile(it.url) })
        assertEquals(posts.count { it.isUnread }, thread.unreadCount)
        assertEquals(discussions.sumOf { it.unreadCount }, general.unreadPostCount)
    }

    @Test
    fun `a thread read once stays read, its posts and the forum's count with it`() = runTest {
        val stored = mutableSetOf<Int>()
        val api = DemoMoodleCourseApi(moodle, readIds = { stored }, markRead = { stored += it })
        val general = api.forums(listOf(dataStructures.moodleId)).single { !it.isNews }
        val thread = api.discussions(general.id, 0).first { it.unreadCount > 0 }

        api.markViewed(thread.id) { true }

        assertTrue(api.posts(thread.id).none { it.isUnread })
        assertEquals(0, api.discussions(general.id, 0).first { it.id == thread.id }.unreadCount)
        assertEquals(general.unreadPostCount - thread.unreadCount, api.forums(listOf(dataStructures.moodleId)).single { !it.isNews }.unreadPostCount)
    }

    @Test
    fun `the demo course's materials hold files, a folder and links`() = runTest {
        val api = DemoMoodleCourseApi(moodle, readIds = { emptySet() }, markRead = {})
        val materials = api.materials(dataStructures.moodleId, shown = null)
        val all = materials.sections.flatMap { it.materials }

        assertTrue(all.any { it.isFolder && it.files.size > 1 })
        assertTrue(all.any { it.isLink && it.link!!.startsWith("https://") })
        assertTrue(all.filter { !it.isLink }.flatMap { it.files }.all {
            org.ntust.app.tigerduck.network.moodle.MoodleFileUrls.isMoodleFile(it.url) && it.modified != null
        })
        assertTrue(org.ntust.app.tigerduck.network.moodle.MoodleCourseApi.CONTENTS_FUNCTION in api.functions())
        assertTrue("another course has none", api.materials(-1, shown = null).sections.isEmpty())
    }

    @Test
    fun `every file of the demo account downloads with the entry's name, bytes and size`() = runTest {
        val api = DemoMoodleCourseApi(moodle, readIds = { emptySet() }, markRead = {})
        val dir = java.nio.file.Files.createTempDirectory("demo-files").toFile()
        try {
            val listed = allFiles(moodle).distinctBy { it.url }
            val inJson = entriesWithContent(com.google.gson.JsonParser.parseString(File("src/main/assets/demo.json").readText()))
            assertEquals("every file entry in the file carries content", 16, inJson.size)

            val downloaded = listed.map { file ->
                val target = File(dir, "${file.url.hashCode()}-${file.name}")
                api.download(file, target, Long.MAX_VALUE) {}
                assertEquals("${file.name}: the listed size is the size of the bytes", file.size, target.length())
                Triple(file.name, file.size, target.readBytes().toList())
            }
            val expected = inJson.map { (name, bytes) -> Triple(name, bytes.size.toLong(), bytes.toList()) }
            assertEquals(expected.toSet(), downloaded.toSet())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `the demo course shows a section summary, a label and an image label whose image loads offline`() = runTest {
        val api = DemoMoodleCourseApi(moodle, readIds = { emptySet() }, markRead = {})
        val sections = api.materials(dataStructures.moodleId, shown = null).sections
        val week1 = sections.single { it.id == 2 }
        val week5 = sections.single { it.id == 3 }

        assertTrue(week1.summary!!.text.startsWith("Read chapter 1"))
        val note = week1.materials.first()
        val schedule = week5.materials.first()
        assertTrue(note.isLabel && schedule.isLabel)
        assertTrue(note.text!!.text.contains("9/25 23:59"))
        assertEquals("the demo's text is never reported", null, note.text.reportVersion)
        assertEquals("", schedule.text!!.text)
        assertTrue(schedule.text.hasImage)
        // Read as the real feed reads Moodle's HTML.
        assertEquals(MoodlePageTexts.decoded(rawHtml("905198"), null, visible = true, reportable = false), note.text)
        assertEquals(MoodlePageTexts.decoded(rawHtml("905199"), null, visible = true, reportable = false), schedule.text)

        // The page asks for its image at the site's own file path, which the demo answers from the file.
        val image = MoodlePageMarkdown.address(MoodlePageMarkdown.of(schedule.text.html).alts.keys.single())
        assertTrue(image, org.ntust.app.tigerduck.network.moodle.MoodleFileUrls.isMoodleFile(image))
        val bytes = api.inlineImage(image) { true }
        assertEquals(listOf(0x89, 'P'.code, 'N'.code, 'G'.code), bytes.take(4).map { it.toInt() and 0xff })
        assertEquals(889, bytes.size)
        assertTrue(runCatching { api.inlineImage("$image.missing") { true } }.exceptionOrNull() is java.io.IOException)
    }

    /** The HTML of the label of [id] in the file, in English, as Moodle would send it. */
    private fun rawHtml(id: String): String {
        val root = com.google.gson.JsonParser.parseString(File("src/main/assets/demo.json").readText())
        fun find(e: com.google.gson.JsonElement): com.google.gson.JsonObject? = when {
            e.isJsonObject && e.asJsonObject.get("id")?.toString() == id && e.asJsonObject.has("html") -> e.asJsonObject
            e.isJsonObject -> e.asJsonObject.entrySet().firstNotNullOfOrNull { find(it.value) }
            e.isJsonArray -> e.asJsonArray.firstNotNullOfOrNull { find(it) }
            else -> null
        }
        val html = find(root)!!.get("html")
        return if (html.isJsonObject) html.asJsonObject.get(DemoFixture.LANG_EN).asString else html.asString
    }

    @Test
    fun `a demo file without content still fails to download`() = runTest {
        val api = DemoMoodleCourseApi(moodle, readIds = { emptySet() }, markRead = {})
        val stranger = org.ntust.app.tigerduck.network.model.moodle.MoodleFile(
            name = "none.pdf", size = 1, url = "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/0/x/none.pdf",
            mimeType = "application/pdf", modified = null, path = "/",
        )
        val target = File.createTempFile("demo-none", ".pdf")
        try {
            val failure = runCatching { api.download(stranger, target, Long.MAX_VALUE) {} }.exceptionOrNull()
            assertTrue(failure is java.io.IOException)
        } finally {
            target.delete()
        }
    }

    private fun allFiles(m: DemoMoodle): List<org.ntust.app.tigerduck.network.model.moodle.MoodleFile> =
        m.courses.flatMap { c ->
            c.announcements.flatMap { it.attachments } +
                c.assignments.flatMap { it.attachments + it.submission?.files.orEmpty() } +
                c.forums.flatMap { f -> f.posts.values.flatMap { posts -> posts.flatMap { it.attachments } } } +
                c.materials.sections.flatMap { s -> s.materials.flatMap { it.files } }
        }

    /** Every JSON object with a `name` and a `base64`, as (name, decoded bytes). */
    private fun entriesWithContent(e: com.google.gson.JsonElement): List<Pair<String, ByteArray>> = when {
        // A label's image shows in its text: no file the course lists (the test above).
        e.isJsonObject && e.asJsonObject.get("type")?.takeIf { it.isJsonPrimitive }?.asString == "label" -> emptyList()
        e.isJsonObject -> {
            val o = e.asJsonObject
            val here = if (o.has("base64") && o.get("name")?.isJsonPrimitive == true) {
                listOf(o.get("name").asString to java.util.Base64.getDecoder().decode(o.get("base64").asString))
            } else emptyList()
            here + o.entrySet().flatMap { entriesWithContent(it.value) }
        }
        e.isJsonArray -> e.asJsonArray.flatMap { entriesWithContent(it) }
        else -> emptyList()
    }
}
