package org.ntust.app.tigerduck.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.penpal.PenPalPausingSwitch
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.ui.component.ContentCard
import org.ntust.app.tigerduck.ui.component.PageScaffold

/**
 * "同步內容" (Synced content), under TigerSync's "同步課程資訊" switch: the class table, with what
 * hangs on it ([SyncContentToggles], as iOS's), and the two notification settings.
 *
 * iOS dropped its reminder and Live Activity switches, as there the backend sends both from what
 * Assignments and Class table upload. Here they stay, under their own names ("…設定",
 * `sync_content_assignment_reminders` and `sync_content_live_activity`, forked per platform): this
 * phone raises both notifications itself, and a switch only decides whether its settings for that
 * notification sync with the account's other devices.
 */
@Composable
fun SyncContentScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val syncOff: SyncOffQuestion = hiltViewModel()
    val readingOff by syncOff.readingOff.collectAsState()
    // A course-off a pen pal's question confirmed while this screen was built again from the
    // switch still on (a rotation, a return) is stored once the backend took it: the switch is
    // read again as it changes, into new state, so nothing here holds it past a composition.
    val coursesStored by remember(syncOff) { syncOff.stored(PenPalPausingSwitch.COURSES) }.collectAsState(initial = null)
    val switches = remember(viewModel) { SyncSwitches(viewModel) }
    var classTable by remember(coursesStored) { mutableStateOf(switches.chooses(SyncCategory.COURSES)) }

    ReenableConflictDialog(viewModel)
    SyncOffDialogs(syncOff)

    PageScaffold(
        title = stringResource(R.string.sync_content_nav_label),
        onBack = onBack,
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                ContentCard {
                    SyncContentToggles(
                        classTable = classTable && readingOff != PenPalPausingSwitch.COURSES,
                        chosen = switches::chooses,
                        // Turned off with a pen pal, it may ask first (SyncOffQuestion).
                        onClassTable = { on ->
                            syncOff.set(PenPalPausingSwitch.COURSES, on) {
                                classTable = it
                                // The backend pauses and resumes the pen pals by course sync as it holds
                                // it, so they are read again once a change of it is sent.
                                syncOff.readPenPals(after = switches.set(SyncCategory.COURSES, it))
                            }
                        },
                        onUnderIt = { category, on -> val _ = switches.set(category, on) },
                    )
                }
            }
            item { ContentCard { NotificationSettingsToggles(viewModel.prefs) } }
        }
    }
}

/**
 * The class table's switch, and under it, only while it is on, those of what hangs on it, each as
 * [chosen]; their choices are kept while it is off (iOS SyncContentToggles).
 */
@Composable
internal fun SyncContentToggles(
    classTable: Boolean,
    chosen: (SyncCategory) -> Boolean,
    onClassTable: (Boolean) -> Unit,
    onUnderIt: (SyncCategory, Boolean) -> Unit,
) {
    Column {
        SyncToggleRow(stringResource(R.string.cloud_sync_class_table), classTable, onClassTable)
        if (classTable) {
            for ((category, title) in UNDER_CLASS_TABLE) {
                var on by remember(category) { mutableStateOf(chosen(category)) }
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                SyncToggleRow(stringResource(title), on) {
                    on = it
                    onUnderIt(category, it)
                }
            }
        }
    }
}

private val UNDER_CLASS_TABLE = listOf(
    SyncCategory.COURSE_COLORS to R.string.cloud_sync_course_colours,
    SyncCategory.COURSE_NAMES to R.string.cloud_sync_custom_course_names,
    SyncCategory.ASSIGNMENTS to R.string.cloud_sync_assignments,
)

/**
 * Whether this phone's reminder and Live Update settings sync. Each gates its section of
 * NotificationSettingsSync in both directions, and coming back on takes the account's. Neither is
 * content with a server-vs-local question, nor anything the backend is told.
 */
@Composable
private fun NotificationSettingsToggles(prefs: AppPreferences) {
    var reminders by remember { mutableStateOf(prefs.syncAssignmentReminders) }
    var liveUpdates by remember { mutableStateOf(prefs.syncLiveActivity) }
    Column {
        SyncToggleRow(stringResource(R.string.sync_content_assignment_reminders), reminders) {
            reminders = it
            prefs.syncAssignmentReminders = it
        }
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        SyncToggleRow(stringResource(R.string.sync_content_live_activity), liveUpdates) {
            liveUpdates = it
            prefs.syncLiveActivity = it
        }
    }
}
