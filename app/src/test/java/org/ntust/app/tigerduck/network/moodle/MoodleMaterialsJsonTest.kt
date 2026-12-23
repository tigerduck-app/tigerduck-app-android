package org.ntust.app.tigerduck.network.moodle

import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
    fun `a link to the site's host is kept without its credentials, another site's as written`() {
        val materials = MoodleMaterialsJson.materials(
            json(
                """
                [{"id":10,"name":"Links","section":1,"modules":[
                   {"id":201,"instance":21,"modname":"url","name":"Attachment","contents":[{"type":"url",
                     "fileurl":"https://moodle2.ntust.edu.tw/webservice/pluginfile.php/1/mod_forum/attachment/2/a.pdf?token=SECRET1&forcedownload=1"}]},
                   {"id":202,"instance":22,"modname":"url","name":"Other port","contents":[{"type":"url",
                     "fileurl":"https://reader:pw@moodle2.ntust.edu.tw:8443/mod/page/view.php?id=3&WSTOKEN=SECRET2"}]},
                   {"id":203,"instance":23,"modname":"url","name":"Form","contents":[{"type":"url",
                     "fileurl":"https://reader:pw@forms.example/join?token=theirs&x=1"}]},
                   {"id":204,"instance":24,"modname":"url","name":"Signed in","contents":[{"type":"url",
                     "fileurl":"https://moodle2.ntust.edu.tw/admin/tool/mobile/autologin.php?userid=7&key=SECRET4&urltogo=https%3A%2F%2Fmoodle2.ntust.edu.tw%2Fmod%2Fquiz%2Fview.php%3Fid%3D9"}]}]}]
                """,
            ),
        )

        assertEquals(
            listOf(
                "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/1/mod_forum/attachment/2/a.pdf?forcedownload=1",
                "https://moodle2.ntust.edu.tw:8443/mod/page/view.php?id=3",
                "https://reader:pw@forms.example/join?token=theirs&x=1",
                "https://moodle2.ntust.edu.tw/mod/quiz/view.php?id=9",
            ),
            materials.sections.single().materials.map { it.link },
        )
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

    /** iOS `MoodleCourseContentsServiceTests.pageText`. */
    private val pageText = """
        [
          {"id": 200, "name": "Week 1", "visible": 1, "section": 1, "uservisible": true,
           "summary": "<p>Read chapter 1 before class.</p>", "modules": [
            {"id": 9601, "name": "Slides", "instance": 801, "visible": 1, "uservisible": true, "modname": "resource",
             "contents": [{"type": "file", "filename": "w1.pdf", "filepath": "/", "filesize": 10,
               "fileurl": "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/36/mod_resource/content/1/w1.pdf",
               "timemodified": 1788500000, "mimetype": "application/pdf"}]},
            {"id": 9602, "name": "Quiz moved", "instance": 802, "visible": 1, "uservisible": true, "modname": "label",
             "description": "<p>The quiz moves to <a href=\"https://moodle2.ntust.edu.tw/pluginfile.php/37/a.pdf?token=SECRET1\">Friday</a>.</p>"},
            {"id": 9603, "name": "Map", "instance": 803, "visible": 1, "uservisible": true, "modname": "label",
             "description": "<img src=\"https://moodle2.ntust.edu.tw/tokenpluginfile.php/KEY123/37/mod_label/intro/map.png\" alt=\"\">"},
            {"id": 9604, "name": "Hidden note", "instance": 804, "visible": 0, "uservisible": true, "modname": "label",
             "description": "<p>Only some see this.</p>"},
            {"id": 9605, "name": "Restricted note", "instance": 805, "visible": 1, "uservisible": true, "modname": "label",
             "availabilityinfo": "Not available unless: you belong to Group A", "description": "<p>Group A only.</p>"},
            {"id": 9606, "name": "Empty", "instance": 806, "visible": 1, "uservisible": true, "modname": "label",
             "description": "<p> </p>"},
            {"id": 9607, "name": "Not for you", "instance": 807, "visible": 1, "uservisible": false, "modname": "label",
             "description": "<p>Teachers only.</p>"}
          ]},
          {"id": 201, "name": "Week 2", "visible": 1, "section": 2, "uservisible": true,
           "summary": "<p>No class this week.</p>", "modules": []},
          {"id": 202, "name": "Week 3", "visible": 1, "section": 3, "uservisible": true, "summary": "", "modules": []},
          {"id": 203, "name": "Closed", "visible": 1, "section": 4, "uservisible": false,
           "summary": "<p>Closed week.</p>", "modules": []}
        ]
    """

    @Test
    fun `a label is text at its place among the files, a summary comes with its section, and a section of text alone stays`() {
        val materials = MoodleMaterialsJson.materials(json(pageText))

        assertEquals(listOf(200, 201), materials.sections.map { it.id })
        assertEquals("every section Moodle listed, for dating", listOf(200, 201, 202, 203), materials.sectionNames?.map { it.id })
        assertEquals(listOf(1, 2, 3, 4), materials.sectionNames?.map { it.number })
        val week = materials.sections[0]
        assertEquals(listOf(9601, 9602, 9603, 9604, 9605), week.materials.map { it.id })
        assertEquals("Read chapter 1 before class.", week.summary?.text)
        assertTrue(materials.sections[1].materials.isEmpty())
        assertEquals("No class this week.", materials.sections[1].summary?.text)
        val quiz = week.materials[1]
        assertTrue(quiz.isLabel)
        assertTrue(quiz.files.isEmpty())
        assertEquals("The quiz moves to Friday.", quiz.text?.text)
        assertTrue(quiz.text!!.hasRichContent)
        assertFalse(quiz.text!!.hasImage)
        assertEquals("every row the page lists, a summary among them", 7, MoodleMaterials.count(materials))
    }

    @Test
    fun `an image-only label keeps its image and no text`() {
        val map = MoodleMaterialsJson.materials(json(pageText)).sections[0].materials[2].text!!

        assertEquals("", map.text)
        assertTrue(map.hasImage && map.hasRichContent)
        assertTrue(map.html.contains("https://moodle2.ntust.edu.tw/pluginfile.php/37/mod_label/intro/map.png"))
    }

    @Test
    fun `a hidden or restricted label still shows but gets no report version, a visible one and a summary do`() {
        val week = MoodleMaterialsJson.materials(json(pageText)).sections[0]

        val versions = week.materials.mapNotNull { material -> material.text?.let { it.reportVersion != null } }
        assertEquals(listOf(true, true, false, false), versions)
        assertNotNull(week.summary?.reportVersion)
    }

    @Test
    fun `the kept materials hold no token, access key or the HTML as Moodle sent it`() {
        val stored = Gson().toJson(MoodleMaterialsJson.materials(json(pageText)))

        for (secret in listOf("SECRET1", "KEY123", "tokenpluginfile", "token=")) {
            assertFalse("$secret is stored", stored.contains(secret))
        }
    }

    @Test
    fun `a name loses user information and the site's tokens, and keeps another site's parameters`() {
        val materials = MoodleMaterialsJson.materials(
            json(
                """
                [{"id": 1, "section": 1, "name": "Join https://forms.example/join?token=abc at https://u:p@x.example/y",
                  "modules": [{"id": 9, "instance": 9, "modname": "url", "name": "Notes https://moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf?token=SITE1",
                    "contents": [{"type": "url", "filename": "n", "fileurl": "https://slides.example.com/n"}]}]}]
                """,
            ),
        )

        val expected = "Join https://forms.example/join?token=abc at https://x.example/y"
        assertEquals(expected, materials.sections.single().name)
        assertEquals(expected, materials.sectionNames?.single()?.name)
        assertEquals("Notes https://moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf", materials.sections.single().materials.single().name)
    }
}
