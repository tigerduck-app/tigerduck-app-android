package org.ntust.app.tigerduck.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The schema 6 → 7 step: course selection split its list on 2026-12-21, and builds before it
 * filed D01's courses, the term in session's (1151), under the term selection is open for (1152).
 * The step drops what they kept of that: every term's course selection answer, with its time,
 * and the open term's course cache, so the next fetch reads the right list and rebuilds the
 * term. Made-up course numbers.
 */
class DataMigrationSelectionListsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var cacheDir: File
    private lateinit var userDataDir: File

    @Before
    fun setUp() {
        cacheDir = tmp.newFolder("cache", "TigerDuckCache")
        userDataDir = tmp.newFolder("files", "TigerDuckData")
    }

    private fun write(dir: File, name: String, body: String) = File(dir, name).apply { writeText(body) }

    @Test
    fun `drops every term's course selection answer and when it came`() {
        val rosters = write(userDataDir, "selection_rosters.json", """{"1151":["XA0000001"],"1152":["XA0000001","XB0000002"]}""")
        val answeredAt = write(userDataDir, "selection_answered_at.json", """{"1151":1800000000000,"1152":1800000000001}""")

        DataMigration.dropSelectionLists(cacheDir, userDataDir, selectionTerm = "1152")

        assertFalse(rosters.exists())
        assertFalse(answeredAt.exists())
    }

    @Test
    fun `drops the open term's course cache, and no other term's`() {
        val open = write(cacheDir, "courses_1152.json", """[{"courseNo":"XA0000001","courseName":"A"}]""")
        val inSession = write(cacheDir, "courses_1151.json", """[{"courseNo":"XA0000001","courseName":"A"}]""")
        val past = write(cacheDir, "courses_1142.json", """[{"courseNo":"XC0000003","courseName":"C"}]""")

        DataMigration.dropSelectionLists(cacheDir, userDataDir, selectionTerm = "1152")

        assertFalse(open.exists())
        assertTrue(inSession.exists())
        assertTrue(past.exists())
    }

    /**
     * The drop list keeps a course 加退選 dropped off the backend's copy, and the next answer clears
     * any it lists again; hand-added courses have nowhere else to come back from.
     */
    @Test
    fun `keeps the drops, the courses added by hand and every other file`() {
        val kept = listOf(
            write(userDataDir, "selection_dropped.json", """{"1152":["XD0000004"]}"""),
            write(userDataDir, "server_dropped.json", """{"1152":["XD0000004"]}"""),
            write(userDataDir, "manual_courses_1152.json", """[{"courseNo":"XH0000008","courseName":"H","isManual":true}]"""),
            write(userDataDir, "deleted_courses.json", """["1152:XE0000005"]"""),
            write(cacheDir, "assignments.json", "[]"),
        )

        DataMigration.dropSelectionLists(cacheDir, userDataDir, selectionTerm = "1152")

        assertEquals(kept.map { true }, kept.map { it.exists() })
    }

    @Test
    fun `with no open term known, only the answers go`() {
        val rosters = write(userDataDir, "selection_rosters.json", """{"1151":["XA0000001"]}""")
        val courses = write(cacheDir, "courses_1151.json", """[{"courseNo":"XA0000001","courseName":"A"}]""")

        DataMigration.dropSelectionLists(cacheDir, userDataDir, selectionTerm = null)

        assertFalse(rosters.exists())
        assertTrue(courses.exists())
    }

    @Test
    fun `an open term that is not a term code names no file`() {
        val outside = write(tmp.root, "courses_x.json", "[]")
        val legacy = write(cacheDir, "courses.json", """[{"courseNo":"XA0000001","courseName":"A"}]""")

        for (term in listOf("../../courses_x", "", "abcd", "1152/..")) {
            DataMigration.dropSelectionLists(cacheDir, userDataDir, selectionTerm = term)
        }

        assertTrue(outside.exists())
        assertTrue(legacy.exists())
    }

    @Test
    fun `an install with nothing kept is left as it is`() {
        DataMigration.dropSelectionLists(File(tmp.root, "none"), File(tmp.root, "none either"), selectionTerm = "1152")

        assertEquals(listOf("cache", "files"), tmp.root.list()!!.sorted())
    }

    @Test
    fun `the step runs after schema 6`() {
        assertEquals(7, DataMigration.CURRENT_SCHEMA)
    }
}
