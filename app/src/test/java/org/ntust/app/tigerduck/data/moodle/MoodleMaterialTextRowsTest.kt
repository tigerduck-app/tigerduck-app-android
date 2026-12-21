package org.ntust.app.tigerduck.data.moodle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseMaterials
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterial
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterialSection
import org.ntust.app.tigerduck.network.model.moodle.MoodlePageText

/** Labels and section summaries among the Materials page's rows, and the page each opens. */
class MoodleMaterialTextRowsTest {

    private fun text(value: String) = MoodlePageText("<p>$value</p>", value, false, emptyList(), null)

    private val label = MoodleMaterial(9602, 802, MoodleMaterial.LABEL, "Quiz moved", emptyList(), null, text("Quiz moves to Friday"))
    private val week = MoodleMaterialSection(
        200, "Week 1",
        listOf(
            MoodleMaterial(9601, 801, MoodleMaterial.RESOURCE, "Slides", listOf(testFile("w1.pdf")), null),
            label,
            MoodleMaterial(9603, 803, MoodleMaterial.FOLDER, "Labs", listOf(testFile("lab1.zip", path = "/a/")), null),
        ),
        3,
        summary = text("Read chapter 1 before class."),
    )
    private val materials = MoodleCourseMaterials(listOf(week, MoodleMaterialSection(201, "Week 2", emptyList(), null, text("No class"))))

    @Test
    fun `a summary is the first row of its section and a label a row at its place among the files`() {
        val rows = MoodleMaterials.rows(week)

        assertEquals(listOf("tsummary", "f9601/w1.pdf", "t9602", "d9603", "f9603/a/lab1.zip"), rows.map { it.key })
        val summary = rows[0] as MoodleMaterialRow.Text
        assertNull(summary.material)
        assertEquals("Read chapter 1 before class.", summary.text.text)
        assertSame(label, (rows[2] as MoodleMaterialRow.Text).material)
    }

    @Test
    fun `a row's page finds its text by section and module, the summary by none`() {
        assertEquals("Quiz moves to Friday", MoodleMaterials.pageText(materials, 200, 9602)?.text?.text)
        assertEquals("Read chapter 1 before class.", MoodleMaterials.pageText(materials, 200, MoodleMaterials.SUMMARY)?.text?.text)
        assertEquals("Week 1", MoodleMaterials.pageText(materials, 200, 9602)?.section?.name)
        assertNull("a file has no page text", MoodleMaterials.pageText(materials, 200, 9601))
        assertNull(MoodleMaterials.pageText(materials, 999, 9602))
        assertNull(MoodleMaterials.pageText(materials, 200, 1234))
    }

    @Test
    fun `a label's page opens the course at its module, a summary's at its section number`() {
        assertEquals("module-9602", MoodleMaterials.pageText(materials, 200, 9602)?.anchor)
        assertEquals("section-3", MoodleMaterials.pageText(materials, 200, MoodleMaterials.SUMMARY)?.anchor)
        assertNull("a section Moodle sent no number for", MoodleMaterials.pageText(materials, 201, MoodleMaterials.SUMMARY)?.anchor)
    }
}
