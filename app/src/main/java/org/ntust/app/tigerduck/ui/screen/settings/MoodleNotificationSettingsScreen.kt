// Settings › Notifications › Moodle notifications: the student's Moodle notification preferences,
// as Moodle's own "Notification preferences" page and iOS's MoodleNotificationSettingsView show
// them. A method picker, then a section per component with a switch per notification; every name
// is the server's.

package org.ntust.app.tigerduck.ui.screen.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.moodle.MoodleNotificationMatrix
import org.ntust.app.tigerduck.network.moodle.MoodleNotificationPreferences
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.ui.component.ContentCard
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.SectionHeader
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleFirstLoad
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodleSignedOutEffect
import org.ntust.app.tigerduck.ui.screen.coursemoodle.moodleErrorMessage
import javax.inject.Inject

/**
 * The page's [MoodleNotificationSettings], under the school's sign-in as the page opened, and
 * Moodle's names in the language the app shows at each read.
 */
@HiltViewModel
class MoodleNotificationSettingsViewModel @Inject constructor(
    sessions: AccountSessions,
    auth: AuthService,
    preferences: MoodleNotificationPreferences,
    appPreferences: AppPreferences,
) : ViewModel() {
    /** The school account's sign-ins and sign-outs, which close the page as it leaves. */
    val signedIn: StateFlow<Boolean> =
        sessions.school.changes.stateIn(viewModelScope, SharingStarted.Eagerly, auth.authState.value)

    @OptIn(StartsAccountWork::class)
    private val signIn: SignIn = sessions.school.current

    internal val settings: MoodleNotificationSettings = MoodleNotificationSettings(
        signIn,
        object : MoodleNotificationApi {
            private fun chinese() = !AppLanguageManager.isCourseApiEnglish(appPreferences.appLanguage)

            override suspend fun load() = preferences.matrix(chinese())

            override suspend fun save(preference: MoodleNotificationMatrix.Preference, signIn: SignIn) =
                preferences.save(preference, chinese(), signIn)
        },
        viewModelScope,
    )

    init {
        load()
    }

    fun load() {
        viewModelScope.launch { settings.load() }
    }

    /** Whether the sign-in the page opened under still stands. */
    fun isCurrent(): Boolean = signIn.isCurrent
}

@Composable
fun MoodleNotificationSettingsScreen(onBack: () -> Unit, viewModel: MoodleNotificationSettingsViewModel = hiltViewModel()) {
    val page by viewModel.settings.page.collectAsStateWithLifecycle()
    MoodleSignedOutEffect(viewModel.signedIn, held = viewModel, isCurrent = { it.isCurrent() }, onClose = onBack)
    PageScaffold(title = stringResource(R.string.moodle_notification_settings_title), onBack = onBack) { padding ->
        val matrix = page.matrix
        if (matrix == null) {
            MoodleFirstLoad(page.loadFailure, onRetry = viewModel::load, modifier = Modifier.padding(padding))
        } else {
            MoodleNotificationList(
                page = page,
                matrix = matrix,
                onMethod = viewModel.settings::choose,
                onSwitch = { key, on -> viewModel.settings.set(on, key) },
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        }
    }
    page.saveFailure?.let { MoodleSaveFailureDialog(it, viewModel.settings::dismissSaveFailure) }
}

/** Why a switch went back: Moodle's own words where it gave them, as for any Moodle failure ([moodleErrorMessage]). */
@Composable
internal fun MoodleSaveFailureDialog(failure: Throwable, onDismiss: () -> Unit) {
    TigerDuckDialog(
        onDismissRequest = onDismiss,
        message = moodleErrorMessage(failure),
        confirmText = stringResource(R.string.action_got_it),
    )
}

/** The method picker, then each component's switches for the method it shows. */
@Composable
internal fun MoodleNotificationList(
    page: MoodleNotificationPage,
    matrix: MoodleNotificationMatrix,
    onMethod: (String) -> Unit,
    onSwitch: (key: String, on: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier = modifier, contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp)) {
        item { MethodPicker(matrix.methods, page.method, onMethod) }
        // By position: a key the server sends twice would crash a keyed list.
        items(matrix.components) { component ->
            Column {
                SectionHeader(component.name, Modifier.padding(top = 16.dp))
                ContentCard {
                    Column {
                        component.preferences.forEachIndexed { index, preference ->
                            if (index > 0) HorizontalDivider()
                            SettingsToggleRow(
                                label = preference.name,
                                checked = page.isOn(preference),
                                enabled = page.canChange(preference),
                            ) { on -> onSwitch(preference.key, on) }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MethodPicker(methods: List<MoodleNotificationMatrix.Method>, selected: String?, onMethod: (String) -> Unit) {
    if (methods.isEmpty()) return
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        methods.forEachIndexed { index, method ->
            SegmentedButton(
                selected = method.id == selected,
                onClick = { onMethod(method.id) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = methods.size),
            ) {
                Text(method.name, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
