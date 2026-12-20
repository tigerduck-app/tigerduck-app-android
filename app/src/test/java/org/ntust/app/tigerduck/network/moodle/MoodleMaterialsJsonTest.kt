package org.ntust.app.tigerduck.network.moodle

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.moodle.MoodleMaterials

/** A course's materials as `core_course_get_contents` answers them. */
class MoodleMaterialsJsonTest {

    private fun json(text: String) = JsonParser.parseString(text)

    @Test
    fun `materials keep the sections in order with their files, folders and links`() {
        val materials = MoodleMaterialsJson.materials(
            json(
                """
                [{"id":10,"name":"General","section":0,"modules":[
                   {"id":101,"instance":7,"modname":"resource","name":"Syllabus","contents":[
                     {"type":"file","filename":"syllabus.pdf","filepath":"/","filesize":10,
                      "fileurl":"https://moodle2.ntust.edu.tw/webservice/pluginfile.php/1/mod_resource/content/1/syllabus.pdf",
                      "mimetype":"application/pdf","timemodified":1700000000},
                     {"type":"file","filename":"extra.css","filepath":"/","filesize":1,
                      "fileurl":"https://moodle2.ntust.edu.tw/webservice/pluginfile.php/1/mod_resource/content/1/extra.css"}]},
                   {"id":102,"instance":8,"modname":"forum","name":"Q&amp;A"},
                   {"id":103,"instance":9,"modname":"url","name":"Slides site","contents":[
                     {"type":"url","filename":"Slides","fileurl":"https://slides.example.com/ds"}]},
                   {"id":104,"instance":10,"modname":"url","name":"Script","contents":[
                     {"type":"url","filename":"x","fileurl":"javascript:alert(1)"}]}]},
                 {"id":11,"name":"<b>Week 1</b>","section":1,"modules":[
                   {"id":105,"instance":11,"modname":"folder","name":"Labs","contents":[
                     {"type":"file","filename":"lab1.zip","filepath":"/a/","filesize":5,
                      "fileurl":"https://moodle2.ntust.edu.tw/webservice/pluginfile.php/2/mod_folder/content/0/a/lab1.zip"},
                     {"type":"file","filename":"lab2.zip","filepath":"/b/","filesize":6,
                      "fileurl":"https://moodle2.ntust.edu.tw/webservice/pluginfile.php/2/mod_folder/content/0/b/lab2.zip"}]},
                   {"id":106,"instance":12,"modname":"resource","name":"Hidden","uservisible":false,"contents":[
                     {"type":"file","filename":"h.pdf","fileurl":"https://moodle2.ntust.edu.tw/webservice/pluginfile.php/3/h.pdf"}]}]},
                 {"id":12,"name":"Closed","uservisible":false,"modules":[
                   {"id":107,"instance":13,"modname":"resource","name":"R","contents":[
                     {"type":"file","filename":"r.pdf","fileurl":"https://moodle2.ntust.edu.tw/webservice/pluginfile.php/4/r.pdf"}]}]},
                 {"id":13,"name":"Empty","modules":[{"id":108,"instance":14,"modname":"quiz","name":"Q"}]}]
                """,
            ),
        )
        assertEquals(listOf(10, 11), materials.sections.map { it.id })
        assertEquals("Week 1", materials.sections[1].name)
        assertEquals("Moodle's section numbers", listOf(0, 1), materials.sections.map { it.number })
        val general = materials.sections[0].materials
        assertEquals(listOf(101, 103), general.map { it.id })
        assertEquals("a resource shows its first file", listOf("syllabus.pdf"), general[0].files.map { it.name })
        assertEquals(7, general[0].instance)
        assertEquals("https://slides.example.com/ds", general[1].link)
        assertTrue(general[1].files.isEmpty())
        val labs = materials.sections[1].materials.single()
        assertEquals("folder", labs.module)
        assertEquals(listOf("/a/", "/b/"), labs.files.map { it.path })
        assertEquals("files and links, a folder by its files", 4, MoodleMaterials.count(materials))
    }

    @Test
    fun `a section Moodle sends without its number has none`() {
        val materials = MoodleMaterialsJson.materials(
            json(
                """
                [{"id":10,"name":"Week 1","modules":[
                   {"id":103,"instance":9,"modname":"url","name":"Slides","contents":[
                     {"type":"url","filename":"Slides","fileurl":"https://slides.example.com/ds"}]}]}]
                """,
            ),
        )
        assertNull(materials.sections.single().number)
    }
}
