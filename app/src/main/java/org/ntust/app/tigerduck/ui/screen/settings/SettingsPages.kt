// The pages of Settings' Pages section, one per page of the app (tigerduck-app#939), and the
// browser's and Moodle's under Other settings: each lists its rows from the catalog, as iOS's
// PageSettings.view does, its own storage last.

package org.ntust.app.tigerduck.ui.screen.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.ui.AppState
import org.ntust.app.tigerduck.ui.screen.home.HomeGradesViewModel
import org.ntust.app.tigerduck.ui.BrowserPreference
import org.ntust.app.tigerduck.ui.component.ContentCard
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.PageSettings
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import org.ntust.app.tigerduck.ui.screen.announcements.SubscriptionSettingsScreen
import org.ntust.app.tigerduck.ui.screen.mail.SchoolMailSettingsScreen
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

/** A page Settings opens, which the app's navigation maps to its route. A [debugOnly] one is in a debug build only. */
enum class SettingsLink(val debugOnly: Boolean = false) {
    TAB_EDITOR, ACCENT_COLOR, GRADIENT_USAGE, DISPLAY_SIZE, NOTIFICATION_PERMISSIONS, NOTIFICATION_SWITCHES, CLOUD_SYNC,
    LANGUAGE, APP_ICON, STORAGE, OTHER_SETTINGS, VIBRATION, API_ENDPOINT, ABOUT_OTHERS, LICENSES, SOURCE_CODE,
    ASSIGNMENT_REMINDERS, LIVE_ACTIVITY, COURSE_NAME_SIZE, MAIL_NOTIFICATIONS, MOODLE_NOTIFICATIONS, CLASS_TABLE_LIST,
    DEBUG_TIME(true), DEBUG_NOTIFICATION(true), DEBUG_TRIGGERS(true), DEBUG_SERVER_FAILURE(true),
    DEBUG_OUTSIDE_APPS(true), DEBUG_MAIL_SERVER(true), DEBUG_BROWSER_ALLOWLIST(true), DEBUG_VIEWER_SAMPLES(true),
    DEBUG_MOODLE_BACKEND(true),
}

/**
 * Settings' Export class table: whether the user has a class table a share code can carry, as last
 * read, [follow] to read it again as the class table changes while the page shows, as iOS reads it
 * on appear (ClassTablePageSettingsView.swift:23-29), and [open] to show the share sheet over it.
 */
class ClassTableExportRow(val available: StateFlow<Boolean>, val follow: suspend () -> Unit, val open: () -> Unit)

/**
 * [page]'s settings, opened from Settings' Pages or Other settings section, a search result, or
 * the page's own ⋮. It closes once it has no row left to show, as iOS's page leaves. The class
 * table's Export class table is [exportClassTable].
 */
@Composable
fun PageSettingsScreen(page: PageSettings, onBack: () -> Unit, open: (SettingsLink) -> Unit, exportClassTable: ClassTableExportRow) {
    val state = settingsState()
    ClosesWhenEmpty(page, state, onBack)
    when (page) {
        PageSettings.BULLETINS -> BulletinsPageSettings(state, onBack)
        PageSettings.MAIL -> SchoolMailSettingsScreen(state, onBack, open)
        PageSettings.LIBRARY -> LibrarySettingsScreen(state, onBack)
        PageSettings.HOME, PageSettings.CLASS_TABLE, PageSettings.BROWSER, PageSettings.MOODLE ->
            PageScaffold(title = stringResource(page.title), onBack = onBack) { padding ->
                val viewModel: SettingsViewModel = hiltViewModel()
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp),
                ) {
                    item {
                        Column {
                            when (page) {
                                PageSettings.HOME -> HomePageSettings(viewModel.appState, state, open)
                                PageSettings.CLASS_TABLE -> ClassTablePageSettings(viewModel, state, open, exportClassTable)
                                PageSettings.BROWSER -> BrowserPageSettings(viewModel.appState)
                                else -> MoodlePageSettings(viewModel, state, open)
                            }
                        }
                    }
                }
            }
    }
}

/**
 * Closes [page] once [state] leaves it no row to show, as iOS's page leaves, and only once it is
 * on top: composed as a predictive back gesture's preview, under the page still current, it is
 * not, and closing then would pop that page instead.
 */
@Composable
internal fun ClosesWhenEmpty(page: PageSettings, state: SettingsState, onBack: () -> Unit) {
    if (page.isShown(state)) return
    val close by rememberUpdatedState(onBack)
    LifecycleResumeEffect(Unit) {
        close()
        onPauseOrDispose { }
    }
}

/** A row that opens a page of its own, dimmed while its gate is closed, or while it is not [enabled]. */
@Composable
internal fun PageLinkRow(row: SettingsRow, state: SettingsState, enabled: Boolean = true, onClick: () -> Unit) {
    SettingsLinkRow(row.label(), enabled = enabled, closedReason = row.closedText(state), onClick = onClick)
}

@Composable
internal fun PageGap() = Spacer(Modifier.height(24.dp))

@Composable
internal fun PageFootnote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
    )
}

/**
 * Home's: which way the time slider runs and whether assignments show their scores, then its reminders and Live Updates, which the phone
 * runs itself, TigerSync on or off.
 */
@Composable
private fun HomePageSettings(appState: AppState, state: SettingsState, open: (SettingsLink) -> Unit) {
    val scores = hiltViewModel<HomeGradesViewModel>().scores
    val showsScores by scores.isOn.collectAsStateWithLifecycle()
    ContentCard {
        Column {
            SettingsToggleRow(SettingsRow.INVERT_SLIDER.label(), appState.invertSliderDirection) {
                appState.invertSliderDirection = it
            }
            HorizontalDivider()
            SettingsToggleRow(SettingsRow.SHOW_ASSIGNMENT_SCORES.label(), showsScores) { scores.set(it) }
        }
    }
    PageGap()
    ContentCard {
        Column {
            PageLinkRow(SettingsRow.ASSIGNMENT_REMINDERS, state) { open(SettingsLink.ASSIGNMENT_REMINDERS) }
            HorizontalDivider()
            PageLinkRow(SettingsRow.LIVE_ACTIVITY, state) { open(SettingsLink.LIVE_ACTIVITY) }
        }
    }
}

/**
 * The class table's: the list of class tables while anyone is on it and the share code's export
 * while signed in, as iOS's first section (ClassTablePageSettingsView.swift:10-31), today's
 * courses above the grid and what each cell shows, the course name's size, the English
 * abbreviations where course names come in English, new colors for every course, and the images
 * made for sharing.
 */
@Composable
private fun ClassTablePageSettings(
    viewModel: SettingsViewModel,
    state: SettingsState,
    open: (SettingsLink) -> Unit,
    export: ClassTableExportRow,
) {
    val appState = viewModel.appState
    val sharing = listOf(SettingsRow.CLASS_TABLE_LIST, SettingsRow.CLASS_TABLE_EXPORT).filter { it.isShown(state) }
    // Dimmed while no term has a course a share code can carry.
    val canExport by export.available.collectAsStateWithLifecycle()
    LaunchedEffect(export) { export.follow() }
    if (sharing.isNotEmpty()) {
        ContentCard {
            Column {
                sharing.forEachIndexed { index, row ->
                    if (index > 0) HorizontalDivider()
                    PageLinkRow(row, state, enabled = row != SettingsRow.CLASS_TABLE_EXPORT || canExport) {
                        when (row) {
                            SettingsRow.CLASS_TABLE_LIST -> open(SettingsLink.CLASS_TABLE_LIST)
                            else -> export.open()
                        }
                    }
                }
            }
        }
        PageGap()
    }
    ContentCard {
        Column {
            SettingsToggleRow(SettingsRow.PIN_TODAY_COURSES.label(), appState.pinTodayCoursesOnClassTable) {
                appState.pinTodayCoursesOnClassTable = it
            }
            HorizontalDivider()
            MarkNowSetting(viewModel.prefs.marksNowOnClassTable)
            HorizontalDivider()
            SettingsToggleRow(SettingsRow.SHOW_CLASSROOM.label(), appState.showClassroomInClassTable) {
                appState.showClassroomInClassTable = it
            }
            HorizontalDivider()
            SettingsToggleRow(SettingsRow.OUTLINE_REQUIRED_COURSES.label(), appState.outlineRequiredCourses) {
                appState.outlineRequiredCourses = it
            }
            HorizontalDivider()
            SettingsToggleRow(SettingsRow.SHOW_ALL_PERIODS.label(), appState.alwaysShowAllPeriods) {
                appState.alwaysShowAllPeriods = it
            }
            HorizontalDivider()
            ShowWithdrawnSetting(viewModel.prefs.showWithdrawnCourses)
        }
    }
    PageGap()
    ContentCard { PageLinkRow(SettingsRow.COURSE_NAME_SIZE, state) { open(SettingsLink.COURSE_NAME_SIZE) } }
    PageFootnote(stringResource(R.string.settings_font_size_summary))
    if (SettingsRow.ENGLISH_COURSE_NAMES.isShown(state)) {
        PageGap()
        SettingsSectionTitle(stringResource(R.string.settings_section_abbreviation))
        ContentCard { AbbreviationRows(appState, state) }
    }
    PageGap()
    ReassignCourseColors(viewModel::resetCourseColors)
    PageGap()
    PageStorageSection(PageSettings.CLASS_TABLE)
}

@Composable
private fun AbbreviationRows(appState: AppState, state: SettingsState) {
    Column {
        SettingsToggleRow(SettingsRow.ENGLISH_COURSE_NAMES.label(), appState.useEnglishCourseAbbreviation) {
            appState.useEnglishCourseAbbreviation = it
        }
        HorizontalDivider()
        SettingsToggleRow(SettingsRow.ENGLISH_CLASSROOM_NAMES.label(), appState.useEnglishClassroomAbbreviation) {
            appState.useEnglishClassroomAbbreviation = it
        }
        if (SettingsRow.MANDARIN_CLASSROOM_NAMES.isShown(state)) {
            HorizontalDivider()
            val options = listOf(
                AppPreferences.CLASSROOM_MANDARIN_DISPLAY_ORIGINAL to stringResource(R.string.settings_classroom_mandarin_display_original),
                AppPreferences.CLASSROOM_MANDARIN_DISPLAY_PINYIN to stringResource(R.string.settings_classroom_mandarin_display_pinyin),
                AppPreferences.CLASSROOM_MANDARIN_DISPLAY_TRANSLATED to stringResource(R.string.settings_classroom_mandarin_display_translated),
            )
            val selected = appState.classroomMandarinDisplay
            SettingsPickerRow(
                label = SettingsRow.MANDARIN_CLASSROOM_NAMES.label(),
                // Anything else stored reads as the original, as the class table shows it.
                value = options.firstOrNull { it.first == selected }?.second ?: options.first().second,
                options = options,
                selectedKey = selected,
                onSelect = { appState.classroomMandarinDisplay = it },
            )
        }
    }
}

/** New colors for every course, once the user says so. */
@Composable
private fun ReassignCourseColors(reset: () -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    ContentCard { SettingsActionRow(SettingsRow.REASSIGN_COURSE_COLORS.label()) { confirming = true } }
    if (confirming) {
        TigerDuckDialog(
            onDismissRequest = { confirming = false },
            title = stringResource(R.string.settings_reset_course_colors_confirm_title),
            message = stringResource(R.string.settings_reset_course_colors_confirm_message),
            confirmText = stringResource(R.string.action_reset),
            onConfirm = {
                reset()
                confirming = false
            },
            dismissText = stringResource(R.string.action_cancel),
            onDismiss = { confirming = false },
        )
    }
}

/** The browser's: where links open, and the sites' data it keeps. */
@Composable
private fun BrowserPageSettings(appState: AppState) {
    val system = stringResource(R.string.settings_browser_system_default)
    val inApp = stringResource(R.string.settings_browser_in_app)
    ContentCard {
        SettingsPickerRow(
            label = SettingsRow.LINK_OPENING_METHOD.label(),
            value = if (appState.browserPreference == BrowserPreference.IN_APP) inApp else system,
            options = listOf(BrowserPreference.SYSTEM to system, BrowserPreference.IN_APP to inApp),
            selectedKey = appState.browserPreference,
            onSelect = { appState.browserPreference = it },
        )
    }
    PageGap()
    PageStorageSection(PageSettings.BROWSER)
}

/**
 * Moodle's: where "Open in Moodle" goes while the Moodle app is there, Pin myself, the
 * guessed departments, Moodle's own notifications, dimmed signed out, and its files.
 */
@Composable
private fun MoodlePageSettings(viewModel: SettingsViewModel, state: SettingsState, open: (SettingsLink) -> Unit) {
    val appState = viewModel.appState
    ContentCard {
        Column {
            if (SettingsRow.MOODLE_OPEN_IN.isShown(state)) {
                MoodleOpenInSetting(installed = true, appState.moodleOpenIn) { appState.moodleOpenIn = it }
                HorizontalDivider()
            }
            PinMyselfSetting(viewModel.prefs.pinMyselfInCourseMembers)
            HorizontalDivider()
            GuessDepartmentsSetting(viewModel.prefs.guessDepartmentsInCourseMembers)
        }
    }
    if (SettingsRow.MOODLE_NOTIFICATIONS.isShown(state)) {
        PageGap()
        ContentCard { PageLinkRow(SettingsRow.MOODLE_NOTIFICATIONS, state) { open(SettingsLink.MOODLE_NOTIFICATIONS) } }
    }
    PageGap()
    PageStorageSection(PageSettings.MOODLE)
}

/**
 * Bulletins': signed in, the push settings themselves, as on iOS. Signed out, the backend keeps no
 * rules (backend #89), so their row stays, dimmed, and says to sign in.
 */
@Composable
private fun BulletinsPageSettings(state: SettingsState, onBack: () -> Unit) {
    if (state.schoolSignedIn) {
        SubscriptionSettingsScreen(signedIn = true, onBack = onBack)
        return
    }
    PageScaffold(title = stringResource(PageSettings.BULLETINS.title), onBack = onBack) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp),
        ) {
            item { ContentCard { PageLinkRow(SettingsRow.BULLETIN_PUSH, state) {} } }
        }
    }
}
