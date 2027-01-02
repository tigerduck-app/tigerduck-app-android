package org.ntust.app.tigerduck.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.LocalContext
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.currentState
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import org.ntust.app.tigerduck.AppLink
import org.ntust.app.tigerduck.activityIntent
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.ui.theme.VisualStylePolicy
import org.ntust.app.tigerduck.widget.content.NextClassContent
import org.ntust.app.tigerduck.widget.content.TodayListContent
import org.ntust.app.tigerduck.widget.content.WeekGridContent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetThemeEntryPoint {
    fun appPreferences(): AppPreferences
}

abstract class BaseClassTableWidget(
    private val layout: WidgetLayout,
    sizeMode: SizeMode = SizeMode.Exact,
    /** Where the settings come from: Hilt's, except in a test, which has no Hilt. */
    private val preferencesOf: (Context) -> AppPreferences = ::widgetPreferences,
    /**
     * What the widget draws, for the imported person it is set to or null for the user's own:
     * [WidgetDataLoader.load], except in a test.
     */
    private val loadState: suspend (Context, String?) -> WidgetState = WidgetDataLoader::load,
) : GlanceAppWidget() {

    /** Whether the widget shows the class table chosen for it ([WidgetClassTable]): Next Class shows the user's own. */
    internal val showsChosenTable: Boolean get() = layout != WidgetLayout.NextClass

    // SizeMode.Exact lets layouts read LocalSize.current, for their responsive
    // variants: Today's medium and large lists, Week's dates, Next Class's
    // compact card. Every layout still fills match_parent, so a launcher that
    // reports a smaller OPTION_APPWIDGET_MIN_HEIGHT than the cells it gives
    // (the Motorola g34's) costs a Today widget rows, not its fill.
    override val sizeMode: SizeMode = sizeMode

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val prefs = preferencesOf(context)
        val tapAction = actionStartActivity(tapIntent(context))
        // Loaded before there is any content: Glance sends the home screen the first content it is
        // given, so a box waiting for the class table blanked the widget at each new session. Until
        // then the widget stays as last drawn.
        val stored = getAppWidgetState<Preferences>(context, id)
        val first = load(context, stored[WidgetState.TickKey] ?: 0L, if (showsChosenTable) stored[WidgetClassTable.PersonKey] else null)
        provideContent {
            // Reactive tick read from Glance preferences — bumping it from
            // WidgetUpdater forces this composition to re-run, which in turn
            // re-launches the loader below AND re-reads theme/accent prefs.
            // provideGlance itself only runs once per Glance session, so any
            // prefs-derived state has to live inside provideContent.
            val tick = currentState(WidgetState.TickKey) ?: 0L
            // Whose class table, as the widget's configuration chose it; read the same way, so a
            // new choice redraws.
            val personId = if (showsChosenTable) currentState(WidgetClassTable.PersonKey) else null
            val isDark = resolveWidgetIsDark(prefs, context)
            // The accent, its gradient while Settings' widgets switch is on.
            val colors = widgetColorsWithAccent(prefs, isDark)
            // The interface style, for the Week grid, which draws as the class table
            // does, and the Today list's course colors.
            val style = VisualStylePolicy(prefs.visualPreset)
            // The widget sizes picked on the Display and text size page, the phone's font size capped.
            val scale = WidgetScale.of(prefs).capped(context.resources.configuration.fontScale)

            var loaded by remember { mutableStateOf(first) }
            LaunchedEffect(tick, personId) {
                if (loaded.tick != tick || loaded.personId != personId) loaded = load(context, tick, personId)
            }
            val s = loaded.state
            // Read per tick, like the theme, so a language switch
            // redraws in the new language.
            CompositionLocalProvider(
                LocalContext provides widgetContext(context, prefs.appLanguage),
                LocalWidgetScale provides scale,
            ) {
                when (layout) {
                    WidgetLayout.Week -> WeekGridContent(s, colors, style, tapAction)
                    WidgetLayout.Today -> TodayListContent(s, colors, style, tapAction)
                    WidgetLayout.NextClass -> NextClassContent(s, colors, style, tapAction)
                }
            }
        }
    }

    /** What the widget draws, and the tick and the person it was loaded for. */
    private class Loaded(val tick: Long, val personId: String?, val state: WidgetState)

    private suspend fun load(context: Context, tick: Long, personId: String?) = Loaded(tick, personId, loadState(context, personId))

    companion object {
        /**
         * A tap opens `tigerduck://classtable`. The link goes as the intent's
         * data, which Glance leaves alone: an intent with none is given a
         * `glance-action:` URI of Glance's own.
         */
        internal fun tapIntent(context: Context): Intent =
            AppLink.ClassTable.activityIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

/** The app's settings, as every widget reads them. */
internal fun widgetPreferences(context: Context): AppPreferences =
    EntryPointAccessors.fromApplication(
        context.applicationContext,
        WidgetThemeEntryPoint::class.java,
    ).appPreferences()

/**
 * [context] in the app's own language, for the strings a widget draws.
 *
 * Below API 33 an in-app language reaches Activities only, so the context a
 * widget is drawn from answers in the phone's language: a Chinese phone running
 * the app in English drew "下一堂課" on the Next class widget. On API 33+ that
 * context already carries the in-app language and this changes nothing. See
 * [AppLanguageManager.localizedContext].
 */
internal fun widgetContext(context: Context, appLanguage: String): Context =
    AppLanguageManager.localizedContext(context, appLanguage)

