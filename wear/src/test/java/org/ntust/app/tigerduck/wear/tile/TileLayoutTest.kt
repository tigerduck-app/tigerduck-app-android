package org.ntust.app.tigerduck.wear.tile

import android.app.Application
import androidx.wear.protolayout.LayoutElementBuilders
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.wear.data.SchedulePersistence
import org.ntust.app.tigerduck.wear.data.WatchSnapshot
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.Locale

/**
 * The tile as it is laid out: each of its lines a text of its own, since a ProtoLayout text shows
 * one line, so a class's room and instructor are not lost under its name.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class TileLayoutTest {

    private val context: Application get() = RuntimeEnvironment.getApplication()

    private val monday = LocalDate.of(2026, 11, 2)

    // Monday 10:20-12:10.
    private val db = Course.fromSchedule(
        "DB", "Databases", instructor = "Prof. Lin", classroom = "TR-412", schedule = mapOf(1 to listOf("3", "4")),
    )

    // Monday 14:20-16:20, with no room or instructor.
    private val ai = Course.fromSchedule("AI", "Artificial Intelligence", schedule = mapOf(1 to listOf("7", "8")))

    private fun snapshot(languageTag: String? = null) =
        WatchSnapshot(listOf(db, ai), SchedulePersistence.DEFAULT_ACCENT, 1_000L, true, languageTag, emptySet())

    private fun LayoutElementBuilders.Layout.lines(): List<String> {
        val column = (root as LayoutElementBuilders.Box).contents.single() as LayoutElementBuilders.Column
        return column.contents.map { (it as LayoutElementBuilders.Text).text!!.value }
    }

    private var formatLocale: Locale = Locale.getDefault(Locale.Category.FORMAT)

    /** The times are formatted with the default locale: ASCII digits whatever the machine's. */
    @Before
    fun pinFormatLocale() {
        formatLocale = Locale.getDefault(Locale.Category.FORMAT)
        Locale.setDefault(Locale.Category.FORMAT, Locale.US)
    }

    @After
    fun restoreFormatLocale() = Locale.setDefault(Locale.Category.FORMAT, formatLocale)

    @Test
    fun `each part of the tile is a line of its own`() {
        val text = TileText("NOW · Ends 12:10", "Databases", "TR-412 · Prof. Lin", "Next: Artificial Intelligence · 14:20")
        assertEquals(
            listOf("NOW · Ends 12:10", "Databases", "TR-412 · Prof. Lin", "Next: Artificial Intelligence · 14:20"),
            tileLayout(text, "org.example").lines(),
        )
    }

    @Test
    fun `a class with no room or instructor has no line for them`() {
        val layout = tileLayout(TileText("Starts 14:20", "Artificial Intelligence"), "org.example")
        assertEquals(listOf("Starts 14:20", "Artificial Intelligence"), layout.lines())
    }

    @Test
    fun `the class going on shows its name, then its room and instructor, then the next class`() {
        val layout = tileLayout(tileText(context, snapshot(), monday, 11 * 60 + 15), "org.example")
        assertEquals(
            listOf("NOW · Ends 12:10", "Databases", "TR-412 · Prof. Lin", "Next: Artificial Intelligence · 14:20"),
            layout.lines(),
        )
    }

    @Test
    fun `the class shown next with no room or instructor shows its name alone`() {
        val layout = tileLayout(tileText(context, snapshot(), monday, 12 * 60 + 30), "org.example")
        assertEquals(listOf("Starts 14:20", "Artificial Intelligence"), layout.lines())
    }
}
