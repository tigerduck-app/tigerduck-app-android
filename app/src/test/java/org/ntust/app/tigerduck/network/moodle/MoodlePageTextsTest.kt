package org.ntust.app.tigerduck.network.moodle

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.network.model.moodle.MoodlePageMedia

/** A label's or a section summary's text as the Materials page keeps it; from iOS `MoodleCourseContentsServiceTests`. */
class MoodlePageTextsTest {

    private fun decoded(html: String) = MoodlePageTexts.decoded(html, place = null, visible = true, reportable = false)

    @Test
    fun `a label of media alone lists its kinds once each in order, a known video host a video and any other embed a website`() {
        val cases = listOf(
            """<iframe src="https://www.youtube.com/embed/abc"></iframe>""" to listOf(MoodlePageMedia.VIDEO),
            """<iframe src="https://player.vimeo.com/video/1"></iframe><img src="https://moodle2.ntust.edu.tw/pluginfile.php/1/a.png">""" to
                listOf(MoodlePageMedia.VIDEO, MoodlePageMedia.IMAGE),
            """<iframe src="https://docs.google.com/forms/d/e/x/viewform?embedded=true"></iframe>""" to listOf(MoodlePageMedia.WEBSITE),
            """<img src="https://a.example/1.png"><video src="https://a.example/v.mp4"></video><img src="https://a.example/2.png">""" to
                listOf(MoodlePageMedia.IMAGE, MoodlePageMedia.VIDEO),
            """<object data="https://notyoutube.com/x"></object><embed src="https://youtu.be/x">""" to
                listOf(MoodlePageMedia.WEBSITE, MoodlePageMedia.VIDEO),
        )
        for ((html, kinds) in cases) {
            val text = decoded(html)
            assertNotNull(html, text)
            assertEquals(html, "", text!!.text)
            assertEquals(html, kinds, text.shownMedia)
            assertTrue(html, text.hasRichContent)
        }
    }

    @Test
    fun `a label of audio alone is listed as audio, one of nothing to show is not listed`() {
        for (html in listOf(
            """<audio src="https://a.example/a.mp3"></audio>""",
            """<audio controls><source src="https://a.example/a.mp3" type="audio/mpeg"></audio>""",
        )) {
            val audio = decoded(html)
            assertEquals(html, listOf(MoodlePageMedia.AUDIO), audio?.shownMedia)
            assertTrue(html, audio!!.hasRichContent)
        }
        assertEquals(
            listOf(MoodlePageMedia.IMAGE, MoodlePageMedia.AUDIO),
            decoded("""<img src="https://a.example/1.png"><audio src="https://a.example/a.mp3"></audio><audio src="https://a.example/b.mp3"></audio>""")?.shownMedia,
        )
        assertEquals(
            listOf(MoodlePageMedia.AUDIO, MoodlePageMedia.IMAGE),
            decoded("""<audio src="https://a.example/a.mp3"></audio><img src="https://a.example/1.png">""")?.shownMedia,
        )
        assertNull("an audio with no source has nothing to link", decoded("<audio controls></audio>"))
        assertNull(decoded("<p>&nbsp;</p>"))
        assertNull("a thin space alone is nothing to show", decoded("<p>&thinsp;</p>"))
        assertNull(decoded("  "))
    }

    @Test
    fun `text alone is not rich, a table or a link is`() {
        assertFalse(decoded("<p>Bring a calculator.</p>")!!.hasRichContent)
        assertTrue(decoded("<table><tr><td>1</td></tr></table>")!!.hasRichContent)
        assertTrue(decoded("""<p><a href="https://example.com">Notes</a></p>""")!!.hasRichContent)
    }

    @Test
    fun `a text's Unicode spaces read as ordinary ones, while its report version is still its HTML's`() {
        val raw = "<p>Quiz&thinsp;Friday</p>"
        val place = MoodleSectionPlace(3, "Week 3")
        val text = MoodlePageTexts.decoded(raw, place, visible = true, reportable = true)

        assertEquals("Quiz Friday", text?.text)
        assertEquals(MoodlePageTexts.reportVersion(raw, place, visible = true), text?.reportVersion)
        assertTrue(text?.reportVersion != MoodlePageTexts.reportVersion("<p>Quiz Friday</p>", place, visible = true))
    }

    @Test
    fun `report versions match the file shared with the backend`() {
        val vectors = JsonParser.parseString(
            requireNotNull(javaClass.getResource("/moodle/MoodlePageTextVersions.json")) { "missing vectors" }.readText(),
        ).asJsonObject
        val versions = mutableMapOf<String, String>()
        for (element in vectors.getAsJsonArray("cases")) {
            val case = element.asJsonObject
            val place = MoodleSectionPlace(case.int("section_number"), case.string("section_name"))
            val version = MoodlePageTexts.reportVersion(case.string("html"), place, case.get("visible").asBoolean)
            assertEquals(case.string("name"), case.string("version"), version)
            versions[case.string("name")] = version
        }
        for (group in vectors.getAsJsonArray("same_version")) {
            val names = group.asJsonArray.map { it.asString }
            assertEquals(names.toString(), 1, names.mapNotNull(versions::get).toSet().size)
        }
    }

    @Test
    fun `only a visible copy the user may see without restrictions is reportable`() {
        assertTrue(MoodlePageTexts.isReportable(visible = 1, userVisible = true, availability = null))
        assertTrue(MoodlePageTexts.isReportable(visible = 1, userVisible = true, availability = "  "))
        assertFalse(MoodlePageTexts.isReportable(visible = 0, userVisible = true, availability = null))
        assertFalse(MoodlePageTexts.isReportable(visible = null, userVisible = true, availability = null))
        assertFalse(MoodlePageTexts.isReportable(visible = 1, userVisible = null, availability = null))
        assertFalse(MoodlePageTexts.isReportable(visible = 1, userVisible = true, availability = "Group A only"))
    }

    @Test
    fun `a label or summary still holding the token or access key is left out, and a link loses its user information`() {
        val token = "0f3a9c51d2e84b7a9c0d1e2f3a4b5c6d"
        val json = """
            [{"id": 300, "name": "Week 1 TOKEN", "visible": 1, "section": 1, "uservisible": true,
              "summary": "<p>Code TOKEN</p>", "modules": [
               {"id": 9701, "name": "Nested", "instance": 901, "visible": 1, "uservisible": true, "modname": "label",
                "description": "<a href=\"https://example.com/r?u=https%3A%2F%2Fmoodle2.ntust.edu.tw%2Fpluginfile.php%2F1%2Fa.pdf%3Ftoken%3DTOKEN\">Notes</a>"},
               {"id": 9702, "name": "Key", "instance": 902, "visible": 1, "uservisible": true, "modname": "label",
                "description": "<p>Key KEYVALUE9</p>"},
               {"id": 9703, "name": "Site", "instance": 903, "visible": 1, "uservisible": true, "modname": "label",
                "description": "<a href=\"https://user:pw@example.com/x\">Site</a>"},
               {"id": 9704, "name": "Slides TOKEN", "instance": 904, "visible": 1, "uservisible": true, "modname": "url",
                "contents": [{"type": "url", "filename": "s", "fileurl": "https://slides.example.com/ds"}]}
             ]},
             {"id": 301, "name": "Week 2", "visible": 1, "section": 2, "uservisible": true,
              "summary": "<p>KEYVALUE9</p>", "modules": []}]
        """.replace("TOKEN", token)
        val parsed = MoodleMaterialsJson.materials(JsonParser.parseString(json))

        val materials = MoodlePageTexts.withoutCredentials(parsed, listOf(token, "KEYVALUE9", null))

        val section = materials.sections.single()
        assertNull(section.summary)
        assertEquals(listOf(9703, 9704), section.materials.map { it.id })
        assertEquals("Week 1", section.name.trim())
        assertEquals("Slides", section.materials[1].name.trim())
        val stored = Gson().toJson(materials)
        for (secret in listOf(token, "KEYVALUE9", "user:pw")) assertFalse("$secret is stored", stored.contains(secret))
    }

    @Test
    fun `with no credential to compare the materials stay as they are`() {
        val parsed = MoodleMaterialsJson.materials(
            JsonParser.parseString("""[{"id": 1, "name": "W", "section": 1, "summary": "<p>Hi</p>"}]"""),
        )

        assertEquals(parsed, MoodlePageTexts.withoutCredentials(parsed, listOf(null, "")))
    }

    @Test
    fun `a credential is found however it is encoded, a malformed escape elsewhere notwithstanding`() {
        val token = "0f3a9c51d2e84b7a9c0d1e2f3a4b5c6d"
        val each = token.map { "%" + it.code.toString(16) }.joinToString("")
        val forms = listOf(
            "<p>95% complete</p><a href=\"https://example.com/r?u=$each\">Notes</a>",
            "<p>95% complete</p><a href=\"https://example.com/r?u=${each.uppercase()}\">Notes</a>",
            "<p>Code ${token.uppercase()}</p>",
            "<p>Code &amp;#48;${token.drop(1)}</p>",
            "<a href=\"https://example.com/r?u=${each.replace("%", "%25")}\">Notes</a>",
        )
        for (html in forms) {
            val json = """[{"id": 1, "name": "W", "section": 1, "modules": [
                {"id": 9, "name": "L", "instance": 9, "modname": "label", "description": ${com.google.gson.Gson().toJson(html)}},
                {"id": 8, "name": "K", "instance": 8, "modname": "label", "description": "<p>Kept</p>"}]}]"""
            val materials = MoodlePageTexts.withoutCredentials(MoodleMaterialsJson.materials(JsonParser.parseString(json)), listOf(token, null))

            assertEquals(html, listOf(8), materials.sections.single().materials.map { it.id })
        }
    }

    @Test
    fun `a name holding a credential in any encoding loses it, as page text is checked`() {
        val token = "0f3a9c51d2e84b7a9c0d1e2f3a4b5c6d"
        val each = token.map { "%" + it.code.toString(16).uppercase() }.joinToString("")
        val json = """[{"id": 1, "name": "Week 1 $each", "section": 1, "modules": [
            {"id": 8, "name": "Slides ${token.uppercase()}", "instance": 8, "modname": "url",
             "contents": [{"type": "url", "filename": "s", "fileurl": "https://slides.example.com/ds"}]},
            {"id": 9, "name": "Notes", "instance": 9, "modname": "url",
             "contents": [{"type": "url", "filename": "n", "fileurl": "https://slides.example.com/n"}]}]},
            {"id": 2, "name": "Week 2 &amp;#48;${token.drop(1)}", "section": 2, "summary": "<p>Hi</p>"}]"""

        val materials = MoodlePageTexts.withoutCredentials(MoodleMaterialsJson.materials(JsonParser.parseString(json)), listOf(token))

        // A name still holding the value in another form goes blank; one holding it as written loses it.
        assertEquals(listOf("", ""), materials.sections.map { it.name })
        assertEquals(listOf("Slides ", "Notes"), materials.sections.first().materials.map { it.name })
        assertEquals(listOf("", ""), materials.sectionNames.orEmpty().map { it.name })
    }

    private fun JsonObject.string(key: String): String = get(key).asString

    private fun JsonObject.int(key: String): Int = get(key).asInt
}
