package org.ntust.app.tigerduck.data.moodle

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseMaterials
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterial
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterialSection
import org.ntust.app.tigerduck.network.model.moodle.MoodlePageText
import org.ntust.app.tigerduck.network.moodle.MoodlePageTexts
import org.ntust.app.tigerduck.util.SearchText
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Materials page's search, on the device: a section whose name matches keeps all it has, any
 * other keeps the items and the summary that match. Ported from iOS `MoodleCourseSearchTests` and
 * `MoodleMaterialsTests.searchFindsPageText`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MoodleMaterialSearchTest {

    /** A page text whose [html] holds [plain] only once its tags and entities are read, as Moodle's often does. */
    private fun text(html: String, plain: String) = MoodlePageText(html, plain, true, emptyList(), null)

    private fun resource(id: Int, name: String, file: String) =
        MoodleMaterial(id, id, MoodleMaterial.RESOURCE, name, listOf(testFile(file)), null)

    private fun link(id: Int, name: String, url: String) = MoodleMaterial(id, id, MoodleMaterial.URL, name, emptyList(), url)

    private fun folder(id: Int, name: String, vararg files: String) =
        MoodleMaterial(id, id, MoodleMaterial.FOLDER, name, files.map { testFile(it) }, null)

    private fun label(id: Int, name: String, html: String, plain: String) =
        MoodleMaterial(id, id, MoodleMaterial.LABEL, name, emptyList(), null, text(html, plain))

    private val materials = MoodleCourseMaterials(
        listOf(
            MoodleMaterialSection(1, "General", listOf(resource(11, "Syllabus", "syllabus.pdf")), 0),
            MoodleMaterialSection(
                2, "Week 1 Introduction",
                listOf(resource(21, "Slides 1", "intro.pdf"), link(22, "Course website", "https://example.invalid/course")),
                1,
            ),
            MoodleMaterialSection(
                3, "Week 2",
                listOf(
                    folder(31, "Lab files", "lab1.zip", "lab1-solution.pdf", "readme.txt"),
                    link(32, "Reading list", "https://example.invalid/reading"),
                    label(33, "Quiz", "<p>Quiz moves to fri<b>day</b></p>", "Quiz moves to Friday"),
                ),
                2,
                summary = text("""<p><a href="https://example.com/microscope">Bring a calcul&#97;tor</a></p>""", "Bring a calculator"),
            ),
            MoodleMaterialSection(4, "Semana 3: Introducción", listOf(resource(41, "Café de lectura", "lectura.pdf")), 3),
        ),
    )

    private fun sections(query: String) = MoodleMaterialSearch(materials).sections(query)

    @Test
    fun `a section whose name matches keeps every item and its summary`() {
        assertEquals(listOf(materials.sections[1]), sections("introduction "))
        assertEquals(listOf(materials.sections[2]), sections("week 2"))
    }

    @Test
    fun `an item's name keeps that item alone in its section`() {
        val found = sections("website")

        assertEquals(listOf(2), found.map { it.id })
        assertEquals("Week 1 Introduction", found.single().name)
        assertEquals(1, found.single().number)
        assertEquals(listOf(22), found.single().materials.map { it.id })
    }

    @Test
    fun `a file's name keeps its item, and a folder keeps only its matching files`() {
        assertEquals(listOf(21), sections("intro.pdf").flatMap { it.materials }.map { it.id })
        val folder = sections("solution").single().materials.single()
        assertEquals(31, folder.id)
        assertEquals(listOf("lab1-solution.pdf"), folder.files.map { it.name })
        assertEquals("a folder's name keeps all its files", listOf(materials.sections[2].materials[0]), sections("lab files").single().materials)
    }

    @Test
    fun `a link matches by its name alone, not its address`() {
        assertTrue(sections("example.invalid").isEmpty())
    }

    @Test
    fun `a label's text keeps that label alone, without the section's summary`() {
        val found = sections("friday").single()

        assertEquals(listOf(33), found.materials.map { it.id })
        assertNull(found.summary)
    }

    @Test
    fun `a summary's text keeps the summary alone, with none of the section's items`() {
        val found = sections("calculator").single()

        assertEquals(emptyList<MoodleMaterial>(), found.materials)
        assertEquals("Bring a calculator", found.summary?.text)
    }

    @Test
    fun `a page's text matches as it reads, never by its HTML`() {
        assertTrue("a word only an attribute holds", sections("microscope").isEmpty())
        assertTrue("a tag", sections("<b>").isEmpty())
        assertTrue("markup", sections("href").isEmpty())
        assertEquals("split by a tag", listOf(33), sections("friday").flatMap { it.materials }.map { it.id })
        assertEquals("spelled with an entity", "Bring a calculator", sections("calculator").single().summary?.text)
    }

    @Test
    fun `a section and an item match whatever the case and accents`() {
        assertEquals(listOf(materials.sections[3]), sections("INTRODUCCION"))
        assertEquals(listOf(41), sections("CAFE").flatMap { it.materials }.map { it.id })
        assertEquals("an accent in the query is set aside too", listOf(41), sections("cafè").flatMap { it.materials }.map { it.id })
        assertEquals(listOf(33), sections("FRIDAY").flatMap { it.materials }.map { it.id })
    }

    @Test
    fun `an empty or blank query keeps every section whole`() {
        listOf("", "  ", "\n", "\u3000", "\u0085", "\u2028 \u2029", "\u000B\u000C").forEach { query ->
            assertEquals("query '$query'", materials.sections, sections(query))
        }
    }

    @Test
    fun `a course's text is folded once, however many queries search it`() {
        var folds = 0
        val search = MoodleMaterialSearch(materials) { folds++; SearchText.fold(it) }
        search.sections("s")
        val first = folds

        listOf("sl", "sli", "slid").forEach { search.sections(it) }

        assertEquals("each later query folds only itself", first + 3, folds)
    }

    @Test
    fun `a blank query folds nothing`() {
        var folds = 0
        MoodleMaterialSearch(materials) { folds++; it }.sections("  ")

        assertEquals(0, folds)
    }

    @Test
    fun `a pasted query loses the Unicode whitespace around it, a next line included`() {
        assertEquals(listOf(22), sections("\u0085website\u2028").flatMap { it.materials }.map { it.id })
        assertEquals(listOf(22), sections("\u00A0\u2009website\u3000").flatMap { it.materials }.map { it.id })
    }

    @Test
    fun `a summary spaced with a thin space is found by an ordinary one`() {
        val summary = MoodlePageTexts.decoded("<p>Quiz&thinsp;Friday</p>", place = null, visible = true, reportable = false)
        val course = MoodleCourseMaterials(listOf(MoodleMaterialSection(9, "Week 9", emptyList(), 9, summary)))

        assertEquals(listOf(9), MoodleMaterialSearch(course).sections("quiz friday").map { it.id })
    }

    @Test
    fun `a query of marks alone, which folds to nothing, matches nothing`() {
        assertTrue("an emoji variation selector", sections("\uFE0F").isEmpty())
        assertTrue("both selectors", sections("\uFE0E\uFE0F").isEmpty())
        assertTrue("a combining accent", sections("\u0301").isEmpty())
        assertTrue("accents among spaces", sections(" \u0301\u0308 ").isEmpty())
    }

    @Test
    fun `a query nothing holds matches no section`() {
        assertTrue(sections("final exam").isEmpty())
        assertTrue(sections("microscope").isEmpty())
    }
}
