package org.ntust.app.tigerduck.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** [DataMigration]'s step from schema 7: what earlier builds kept of Moodle without the key checks goes. */
class MoodleUncheckedCopiesTest {

    @get:Rule val tmp = TemporaryFolder()

    private val cacheDir by lazy { File(tmp.root, "cache/TigerDuckCache") }
    private val filesDir by lazy { File(tmp.root, "files") }

    private fun write(dir: File, path: String) = File(dir, path).apply {
        parentFile!!.mkdirs()
        writeText("{}")
    }

    @Test
    fun `every account's unchecked lists and the course files downloaded with them go, the rest stays`() {
        val unchecked = listOf(
            write(cacheDir, "moodle/B11300001/courses/20119/materials.json"),
            write(cacheDir, "moodle/B11300002/courses/20120/materials.json"),
            write(cacheDir, "moodle/B11300002/courses/20120/materials.json.tmp"),
            write(cacheDir, "moodle_open/20261201/slides.pdf"),
            write(filesDir, "moodle_files/a1b2/20119/m9301/0123456789abcdef/1788100000/slides.pdf"),
            write(filesDir, "moodle_files/a1b2/20119/p7001/0123456789abcdef/0/.dl123.part"),
            write(filesDir, "moodle_files/c3d4/20120/s31/0123456789abcdef/1/hw.pdf"),
        )
        val kept = listOf(
            write(cacheDir, "moodle/B11300001/courses/20119/grades.json"),
            write(cacheDir, "moodle/B11300001/courses/20119/discussions/materials.json"),
            write(cacheDir, "moodle/B11300001/terms/1151/forums.json"),
            write(cacheDir, "moodle/B11300001/pictures/42-3"),
            write(cacheDir, "assignments.json"),
            write(filesDir, "moodle_files/a1b2/pictures/42.jpg"),
            write(filesDir, "TigerDuckData/manual_courses_1151.json"),
        )

        assertTrue(MoodleUncheckedCopies.purge(cacheDir, filesDir))

        assertEquals(emptyList<File>(), unchecked.filter(File::exists))
        assertEquals(emptyList<File>(), kept.filterNot(File::exists))
    }

    @Test
    fun `a loose file beside the folders does not hold the purge back`() {
        val loose = listOf(write(cacheDir, "moodle/.x"), write(filesDir, "moodle_files/.x"), write(filesDir, "moodle_files/a1b2/7"))
        val list = write(cacheDir, "moodle/B11300001/courses/20119/materials.json")

        assertTrue(MoodleUncheckedCopies.purge(cacheDir, filesDir))

        assertFalse(list.exists())
        assertTrue(loose.all(File::exists))
    }

    @Test
    fun `a copy that cannot be deleted is tried again, and nothing this build keeps goes with it`() {
        val stuck = write(filesDir, "moodle_files/a1b2/20119/m9301/0123456789abcdef/1/slides.pdf")
        val old = write(cacheDir, "moodle/B11300001/courses/20119/materials.json").apply { writeText("""{"v":6,"fetchedAt":1,"value":{}}""") }
        val folder = stuck.parentFile!!
        assumeTrue(folder.setWritable(false) && !folder.canWrite())
        try {
            assertFalse(MoodleUncheckedCopies.purge(cacheDir, filesDir))
            assertTrue(stuck.exists())
            assertFalse("the rest goes all the same", old.exists())

            // What this build keeps before the next launch.
            val list = write(cacheDir, "moodle/B11300001/courses/20119/materials.json").apply { writeText("""{"v":7,"fetchedAt":1,"value":{}}""") }
            val file = write(filesDir, "moodle_files/a1b2/files/20119/m9301/0123456789abcdef/1/slides.pdf")
            assertFalse(MoodleUncheckedCopies.purge(cacheDir, filesDir))
            assertTrue(list.exists() && file.exists())

            assertTrue(folder.setWritable(true))
            assertTrue(MoodleUncheckedCopies.purge(cacheDir, filesDir))
            assertFalse(stuck.exists())
            assertTrue(list.exists() && file.exists())
        } finally {
            folder.setWritable(true)
        }
    }

    @Test
    fun `a folder that cannot be looked into is tried again`() {
        val list = write(cacheDir, "moodle/B11300001/courses/20119/materials.json")
        val account = File(cacheDir, "moodle/B11300001/courses")
        assumeTrue(account.setReadable(false) && !account.canRead())
        try {
            assertFalse(MoodleUncheckedCopies.purge(cacheDir, filesDir))
        } finally {
            account.setReadable(true)
        }
        assertTrue(list.exists())
    }

    @Test
    fun `an install with nothing kept is left as it is`() {
        assertTrue(MoodleUncheckedCopies.purge(cacheDir, filesDir))

        assertEquals(0, tmp.root.list()!!.size)
    }
}
