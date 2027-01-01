package org.ntust.app.tigerduck.inbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxDocumentTest {
    private fun post(id: Int, at: Long, title: String = "post $id") = InboxItem(InboxContent.Announcement(id), title, atMs = at)

    private fun InboxDocument.took(vararg posts: InboxItem, now: Long = 1_000) =
        taking(posts.toList(), InboxSource.MOODLE_NOTIFICATIONS, now, { it.key }) { item, _ -> item }

    @Test
    fun `a source's first read comes read and tells nothing, what it finds later is news`() {
        val first = InboxDocument().took(post(1, at = 10))
        assertEquals(listOf(true), first.items.map { it.isRead })
        assertEquals(emptySet<String>(), first.untold)

        val later = first.took(post(1, at = 10), post(2, at = 20), now = 2_000)
        assertEquals(listOf("post 2" to false, "post 1" to true), later.items.map { it.title to it.isRead })
        assertEquals(setOf("announcement/2"), later.untold)
        assertEquals(2_000L, later.lastRead(InboxSource.MOODLE_NOTIFICATIONS))
    }

    @Test
    fun `one left out counts as told`() {
        val document = InboxDocument().took()
            .taking(listOf(post(1, at = 10)), InboxSource.MOODLE_NOTIFICATIONS, 5, { it.key }) { _, _ -> null }
        assertTrue(document.hasSeen("announcement/1", InboxSource.MOODLE_NOTIFICATIONS))
        assertEquals(emptyList<InboxItem>(), document.took(post(1, at = 10)).items)
    }

    @Test
    fun `one that comes again later moves up and is unread, an older one changes nothing`() {
        val told = InboxDocument().took().took(post(1, at = 10), post(2, at = 20)).marking(true) { true }
        fun again(at: Long) = told.taking(listOf(post(1, at)), InboxSource.MOODLE_NOTIFICATIONS, 5, { "again" }) { item, _ -> item }

        assertEquals(listOf("post 1" to false, "post 2" to true), again(at = 30).items.map { it.title to it.isRead })
        assertEquals(told.items, again(at = 5).items)
        assertEquals(told.items, again(at = 10).items)
    }

    @Test
    fun `the newest 200 are kept, and news that did not fit is not told`() {
        val document = InboxDocument().took().took(*Array(201) { post(it, at = it.toLong()) })
        assertEquals(200, document.items.size)
        assertEquals("post 200", document.items.first().title)
        assertEquals(200, document.untold.size)
        assertTrue("announcement/0" !in document.untold)
    }

    @Test
    fun `a forgotten key is listed again`() {
        val told = InboxDocument().took().took(post(1, at = 10))
        val forgot = told.forgetting(InboxSource.MOODLE_NOTIFICATIONS) { it == "announcement/1" }
        assertEquals(false, forgot.hasSeen("announcement/1", InboxSource.MOODLE_NOTIFICATIONS))
        assertEquals(told.lastRead(InboxSource.MOODLE_NOTIFICATIONS), forgot.lastRead(InboxSource.MOODLE_NOTIFICATIONS))
    }

    @Test
    fun `the demo's items keep what was read`() {
        val document = InboxDocument().showing(listOf(post(1, at = 10), post(2, at = 20))).marking(true) { it.key == "announcement/1" }
        assertEquals(listOf(false, true), document.showing(listOf(post(1, at = 10), post(2, at = 20))).items.map { it.isRead })
    }

    @Test
    fun `the file gives back what was kept`() {
        val course = InboxCourse(7, "CS1001", "資料結構")
        val document = InboxDocument(
            items = listOf(
                InboxItem(InboxContent.Announcement(1), "a", course, atMs = 4),
                InboxItem(InboxContent.NewAssignment(2, 20), "b", course, atMs = 3, isRead = true),
                InboxItem(InboxContent.Graded(2, 20), "b", atMs = 2),
                InboxItem(InboxContent.TermGrade("1151", "CS1001"), "c", detail = "A+", atMs = 1),
            ),
            reads = mapOf(InboxSource.GRADES to InboxDocument.Read(9, setOf("x-A+"))),
            isNewsForum = mapOf(5 to true, 6 to false),
            courses = mapOf(7 to course),
            gradesAskedAtMs = 8,
            reportAskedAtMs = 7,
            untold = setOf("announcement/1"),
        )
        assertEquals(document, InboxJson.decode(InboxJson.encode(document)))
        assertEquals(InboxDocument(), InboxJson.decode(InboxJson.encode(InboxDocument())))
    }

    @Test
    fun `an item of another version is left out alone, and a missing field starts empty`() {
        val json = """{"items":[{"kind":"poll","title":"?","at":1},{"kind":"graded","title":"no id","at":1},
            {"kind":"announcement","id":3,"title":"kept","at":1}],"reads":{"polls":{"at":1,"seen":[]}}}"""
        assertEquals(InboxDocument(items = listOf(InboxItem(InboxContent.Announcement(3), "kept", atMs = 1))), InboxJson.decode(json))
        assertNull(InboxJson.decode("not a list"))
        assertNull(InboxJson.decode(""))
    }
}
