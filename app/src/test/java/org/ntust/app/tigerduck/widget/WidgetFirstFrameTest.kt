package org.ntust.app.tigerduck.widget

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.datastore.preferences.core.preferencesOf
import androidx.glance.ExperimentalGlanceApi
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.runComposition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.academic.AcademicCalendar
import org.ntust.app.tigerduck.academic.QuietDays
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.shared.timeline.CourseChanges
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/**
 * The first content of a Glance session, which goes to the home screen over what the widget
 * showed: the class table, never a blank box while the table loads.
 */
@OptIn(ExperimentalGlanceApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WidgetFirstFrameTest {

    private val app: Application = RuntimeEnvironment.getApplication()
    private val prefs = AppPreferences(app).apply { appLanguage = "en" }
    private val asked = mutableListOf<String?>()

    private fun widget(layout: WidgetLayout) = object : BaseClassTableWidget(
        layout,
        SizeMode.Single,
        preferencesOf = { prefs },
        loadState = { _, personId ->
            asked += personId
            // As the real one, which reads its files on another thread.
            withContext(Dispatchers.IO) { delay(200) }
            WidgetDataLoader.state(
                courses = emptyList(),
                now = LocalDateTime.of(2026, 10, 12, 7, 0),
                isLoggedIn = true,
                quietDays = QuietDays(AcademicCalendar.EMPTY, emptySet()),
                changes = CourseChanges.EMPTY,
                courseNameScale = 1f,
            )
        },
    ) {}

    private fun texts(views: RemoteViews): List<String> {
        val out = mutableListOf<String>()
        fun walk(view: View) {
            if (view is TextView && view.text.isNotEmpty()) out += view.text.toString()
            if (view is ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
        }
        walk(views.apply(app, FrameLayout(app)))
        return out
    }

    @Test
    fun `a session's first content is the class table, loaded once`() {
        for (layout in WidgetLayout.entries) {
            asked.clear()
            val first = runBlocking { withTimeout(10_000) { widget(layout).runComposition(app).first() } }

            assertTrue("$layout drew a blank box first", texts(first).isNotEmpty())
            assertEquals("$layout", listOf<String?>(null), asked)
        }
    }

    /** The choice may change between the load and the first content, as [WidgetUpdater.followReplaced] does. */
    @Test
    fun `a choice made since the first load is loaded too`() = runBlocking {
        val drawn = widget(WidgetLayout.Today).runComposition(app, state = preferencesOf(WidgetClassTable.PersonKey to "ming"))

        withTimeout(10_000) { drawn.first { asked.size == 2 } }

        assertEquals(listOf(null, "ming"), asked)
    }
}
