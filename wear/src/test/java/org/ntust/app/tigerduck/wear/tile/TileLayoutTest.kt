package org.ntust.app.tigerduck.wear.tile

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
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

    private fun LayoutElementBuilders.Layout.texts(): List<LayoutElementBuilders.Text> {
        val column = (root as LayoutElementBuilders.Box).contents.single() as LayoutElementBuilders.Column
        return column.contents.map { it as LayoutElementBuilders.Text }
    }

    private fun LayoutElementBuilders.Layout.lines(): List<String> = texts().map { it.text!!.value }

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
    @Suppress("DEPRECATION") // TEXT_OVERFLOW_ELLIPSIZE_END, as TileLayout.kt's textPart says why.
    fun `the label, name and details wrap to two lines and the next class keeps one, each cut with an ellipsis`() {
        val text = TileText(
            "MAINTENANT · Fin 12:10", "Databases", "TR-412 · Prof. Lin", "Suivant : Artificial Intelligence · 14:20",
        )
        val texts = tileLayout(text, "org.example").texts()
        assertEquals(listOf(2, 2, 2, 1), texts.map { it.maxLines?.value })
        assertEquals(List(4) { LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE_END }, texts.map { it.overflow?.value })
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
    fun `the tile is worded in the language the phone synced, whatever the service's`() {
        // The service's own configuration is English here, as it stays on a watch before API 33.
        val layout = tileLayout(tileText(context, snapshot(languageTag = "zh-TW"), monday, 11 * 60 + 15), "org.example")
        assertEquals(
            listOf("現在 · 12:10 結束", "Databases", "TR-412 · Prof. Lin", "下一節：Artificial Intelligence · 14:20"),
            layout.lines(),
        )
        assertEquals("14:20 開始", tileText(context, snapshot(languageTag = "zh-TW"), monday, 12 * 60 + 30).label)
    }

    /** Counts the configuration contexts made from it: each one a new set of resources. */
    private class CountingContext(base: Context) : ContextWrapper(base) {
        var configurationContexts = 0

        override fun createConfigurationContext(overrideConfiguration: Configuration): Context =
            super.createConfigurationContext(overrideConfiguration).also { configurationContexts++ }
    }

    @Test
    fun `the timeline words every entry in the synced language, resolved once for all of them`() {
        val service = CountingContext(context)
        val timeline = tileTimeline(service, snapshot(languageTag = "zh-TW"), monday.atTime(9, 0))
        // Now, then each start and end today: 10:20, 12:10, 14:20 and 16:20.
        val labels = timeline.timelineEntries.map { it.layout!!.lines().first() }
        assertEquals(5, labels.size)
        assertEquals(listOf("10:20 開始", "現在 · 12:10 結束", "14:20 開始", "現在 · 16:20 結束"), labels.take(4))
        assertEquals(1, service.configurationContexts)
    }

    @Test
    fun `with no language from the phone the tile keeps the service's`() {
        assertEquals("Starts 14:20", tileText(context, snapshot(languageTag = " "), monday, 12 * 60 + 30).label)
    }

    @Test
    fun `the class shown next with no room or instructor shows its name alone`() {
        val layout = tileLayout(tileText(context, snapshot(), monday, 12 * 60 + 30), "org.example")
        assertEquals(listOf("Starts 14:20", "Artificial Intelligence"), layout.lines())
    }

    @Test
    fun `a class to come is led by its room, then its name and instructor`() {
        val layout = tileLayout(tileText(context, snapshot(), monday, 9 * 60), "org.example")
        assertEquals(listOf("Starts 10:20", "TR-412", "Databases · Prof. Lin"), layout.lines())
    }
}
