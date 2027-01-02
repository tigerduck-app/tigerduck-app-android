package org.ntust.app.tigerduck.display

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.model.HomeSection
import org.ntust.app.tigerduck.data.model.HomeSection.HomeSectionType
import org.ntust.app.tigerduck.data.model.WidgetItem
import org.ntust.app.tigerduck.display.HomeLayoutDocument.Held
import org.ntust.app.tigerduck.display.HomeLayoutDocument.Part

/** The `home_layout` document's JSON and merge, as iOS's HomeLayoutDocumentTests. */
class HomeLayoutDocumentTest {

    private fun json(text: String): JsonElement = JsonParser.parseString(text)

    private fun read(text: String): HomeLayoutDocument = HomeLayoutCodec.read(json(text).asJsonObject)

    private fun tabs(names: String, minute: Int, format: String = "1") =
        read("""{"tabs": {"value": $names, "format": $format, "at": "2026-12-09T02:0$minute:00.000Z"}}""")

    private val sections = listOf(
        HomeSection("today-courses", HomeSectionType.TODAY_COURSES, "today-courses", 0, isVisible = false),
        HomeSection("mine", HomeSectionType.CUSTOM, "Quick", 1, isVisible = true, widgets = listOf(WidgetItem("w1", AppFeature.SCORE))),
    )

    @Test
    fun `a layout is written as the iPhone writes it, the scores as gpa and a new shortcut small, and read back the same`() {
        val value = HomeLayoutWire.layout(sections, null)

        assertEquals(
            json(
                """[{"id": "today-courses", "type": "todayCourses", "visible": false, "shortcuts": []},
                    {"id": "mine", "type": "custom", "visible": true, "title": "Quick",
                     "shortcuts": [{"id": "w1", "feature": "gpa", "size": "small"}]}]""",
            ),
            value,
        )
        assertEquals(sections, HomeLayoutWire.sections(value))
    }

    @Test
    fun `a title this phone stored in its own language for a built-in section does not travel`() {
        val quick = HomeSection("q", HomeSectionType.QUICK_WIDGETS, "快捷功能", 0, isVisible = true)
        assertNull(HomeLayoutWire.layout(listOf(quick), null)[0].asJsonObject.get("title"))
        // A custom section another device gave no title shows its type's, in this phone's language.
        val untitled = json("""[{"id": "c", "type": "custom", "visible": true, "shortcuts": []}]""")
        val read = HomeLayoutWire.sections(untitled)!!
        assertEquals("", read.single().title)
        assertEquals(untitled, HomeLayoutWire.layout(read, untitled.asJsonArray))
    }

    @Test
    fun `sizes, unknown shortcut features and unknown fields survive a write, in their places`() {
        val stored = json(
            """[{"id": "today-courses", "type": "todayCourses", "visible": true, "shortcuts": [], "pinned": true},
                {"id": "q", "type": "quickWidgets", "visible": true, "title": "Mine", "shortcuts": [
                  {"id": "0", "feature": "parking", "size": "large"},
                  {"id": "1", "feature": "gpa", "size": "medium", "tint": "#FFFFFF"},
                  {"id": "2", "feature": "bikes", "size": "small"},
                  {"id": "3", "feature": "announcements", "size": "large"}]}]""",
        ).asJsonArray
        val shown = HomeLayoutWire.sections(stored)!!
        assertEquals(listOf(AppFeature.SCORE, AppFeature.ANNOUNCEMENTS), shown[1].widgets.map { it.feature })
        assertEquals("read and written back with nothing changed", stored, HomeLayoutWire.layout(shown, stored))

        val edited = listOf(shown[1].copy(widgets = shown[1].widgets + WidgetItem("new", AppFeature.LIBRARY)), shown[0])
        val written = HomeLayoutWire.layout(edited, stored)

        assertEquals(stored[0], written[1])
        assertEquals("Mine", written[0].asJsonObject.get("title").asString)
        assertEquals(
            listOf("0 parking large", "1 gpa medium", "2 bikes small", "3 announcements large", "new library small"),
            written[0].asJsonObject.getAsJsonArray("shortcuts").map { it.asJsonObject }
                .map { "${it.get("id").asString} ${it.get("feature").asString} ${it.get("size").asString}" },
        )
        assertEquals("#FFFFFF", written[0].asJsonObject.getAsJsonArray("shortcuts")[1].asJsonObject.get("tint").asString)

        // The shortcut it followed is gone: the unknown one stays, last.
        val removed = HomeLayoutWire.layout(listOf(shown[1].copy(widgets = shown[1].widgets.drop(1))), stored)
        assertEquals(listOf("0", "3", "2"), removed[0].asJsonObject.getAsJsonArray("shortcuts").map { it.asJsonObject.get("id").asString })
    }

    @Test
    fun `tabs show the pages this build has, four at most, and an unknown one survives an edit`() {
        fun bar(vararg names: String) = HomeLayoutWire.tabs(names.toList())
        assertEquals(listOf(AppFeature.HOME, AppFeature.LIBRARY), bar("home", "notATab", "library"))
        assertEquals(listOf(AppFeature.HOME, AppFeature.SCORE), bar("home", "home", "gpa"))
        assertEquals(
            listOf(AppFeature.HOME, AppFeature.CLASS_TABLE, AppFeature.CALENDAR, AppFeature.ANNOUNCEMENTS),
            bar("home", "classTable", "calendar", "announcements", "library"),
        )
        assertEquals("the bar is never empty", AppFeature.defaultTabs, bar("notATab"))

        val stored = json("""["home", "notATab", "library"]""").asJsonArray
        assertEquals(stored, HomeLayoutWire.tabValue(listOf(AppFeature.HOME, AppFeature.LIBRARY), stored))
        assertEquals(
            json("""["calendar", "home", "notATab"]"""),
            HomeLayoutWire.tabValue(listOf(AppFeature.CALENDAR, AppFeature.HOME), stored),
        )
    }

    @Test
    fun `a tab past the four shown is kept behind them, until there is room, where it would show unasked`() {
        val stored = json("""["home", "classTable", "calendar", "library", "gpa"]""").asJsonArray
        val four = HomeLayoutWire.tabs(HomeLayoutWire.tabNames(stored)!!)
        assertEquals(stored, HomeLayoutWire.tabValue(four, stored))

        val moved = listOf(AppFeature.LIBRARY, AppFeature.HOME, AppFeature.CLASS_TABLE, AppFeature.CALENDAR)
        val written = HomeLayoutWire.tabValue(moved, stored)
        assertEquals(json("""["library", "home", "classTable", "calendar", "gpa"]"""), written)
        assertEquals(moved, HomeLayoutWire.tabs(HomeLayoutWire.tabNames(written)!!))

        // Put on the bar by hand it is there once, and a tab taken off leaves the bar as the student left it.
        val picked = moved.dropLast(1) + AppFeature.SCORE
        assertEquals(json("""["library", "home", "classTable", "gpa"]"""), HomeLayoutWire.tabValue(picked, written))
        assertEquals(json("""["library", "home", "classTable"]"""), HomeLayoutWire.tabValue(moved.dropLast(1), written))
    }

    @Test
    fun `every feature has a name of its own on the wire, the iPhone's`() {
        assertEquals(AppFeature.entries.size, AppFeature.entries.map(HomeLayoutWire::name).toSet().size)
        assertTrue("gpa" in AppFeature.entries.map(HomeLayoutWire::name))
    }

    @Test
    fun `the later one wins whole whichever side holds it, and a tie is the server's`() {
        val phone = tabs("""["home", "calendar"]""", 5)
        val tablet = tabs("""["home", "library"]""", 3)
        assertEquals(phone, HomeLayoutCodec.merged(local = phone, server = tablet))
        assertEquals(phone, HomeLayoutCodec.merged(local = tablet, server = phone))
        assertEquals(tablet, HomeLayoutCodec.merged(local = tabs("""["calendar"]""", 3), server = tablet))
    }

    @Test
    fun `what cannot be read stays as it came whatever its time, and the phone keeps its own`() {
        val own = tabs("""["home", "calendar"]""", 9)
        val foreign = listOf(
            """{"value": [{"group": ["gpa"]}], "format": 2, "at": "2026-12-09T02:01:00.000Z", "pinned": true}""",
            """{"value": "phone", "format": "2", "at": "soon"}""",
            """{"value": ["home"], "format": 1.5, "at": "2026-12-09T02:01:00.000Z"}""",
            """{"value": "phone", "format": 1, "at": "2026-12-09T02:01:00.000Z"}""",
        )
        for (entry in foreign) {
            val server = read("""{"tabs": $entry}""")
            assertTrue(entry, server.parts[Part.TABS] is Held.Foreign)
            val merged = HomeLayoutCodec.merged(local = own, server = server)
            assertEquals(server, merged)
            assertEquals(json("""{"tabs": $entry}"""), HomeLayoutCodec.json(merged))
            assertEquals(own, HomeLayoutCodec.kept(merged, own))
            assertEquals(HomeLayoutDocument(), HomeLayoutCodec.kept(merged, HomeLayoutDocument()))
        }
    }

    @Test
    fun `a layout with a kind of section this build does not know, a broken entry or an id twice is not shown in part`() {
        fun layout(section: String) = read("""{"layout": {"value": [$section], "format": 1, "at": "2026-12-09T02:01:00.000Z"}}""")
        val good = """{"id": "a", "type": "custom", "visible": true, "shortcuts": []}"""
        assertTrue(layout(good).parts[Part.LAYOUT] is Held.Read)
        listOf(
            """{"id": "a", "type": "countdown", "visible": true, "shortcuts": []}""",
            """{"id": "a", "type": "custom", "visible": "yes", "shortcuts": []}""",
            """{"id": "a", "type": "custom", "visible": true}""",
            """{"id": "a", "type": "custom", "title": 3, "visible": true, "shortcuts": []}""",
            """{"id": "a", "type": "custom", "visible": true, "shortcuts": [{"id": "1", "feature": "gpa"}, {"id": "1", "feature": "library"}]}""",
            "3, $good",
            "$good, $good",
        ).forEach { assertTrue(it, layout(it).parts[Part.LAYOUT] is Held.Foreign) }
    }

    @Test
    fun `an entry with no format, or of this one without its value or time, reads as absent`() {
        listOf(
            """{"tabs": {"value": ["home"], "at": "2026-12-09T02:01:00.000Z"}, "layout": 3}""",
            """{"tabs": {"value": ["home"], "at": "later", "format": 1}}""",
            """{"tabs": {"at": "2026-12-09T02:01:00.000Z", "format": 1}}""",
        ).forEach { assertEquals(it, HomeLayoutDocument(), read(it)) }
        assertEquals(HomeLayoutDocument(), HomeLayoutCodec.read(JsonObject()))
    }
}
