package org.ntust.app.tigerduck.ui.screen.mail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.ContentCard
import org.ntust.app.tigerduck.ui.component.FieldShape
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.PageSettings
import org.ntust.app.tigerduck.ui.component.TigerDuckTextField
import org.ntust.app.tigerduck.ui.component.flashOnRequest
import org.ntust.app.tigerduck.ui.component.rememberFlashListState
import org.ntust.app.tigerduck.ui.screen.settings.PageGap
import org.ntust.app.tigerduck.ui.screen.settings.PageLinkRow
import org.ntust.app.tigerduck.ui.screen.settings.PageStorageSection
import org.ntust.app.tigerduck.ui.screen.settings.SettingsLink
import org.ntust.app.tigerduck.ui.screen.settings.SettingsRow
import org.ntust.app.tigerduck.ui.screen.settings.SettingsSectionTitle
import org.ntust.app.tigerduck.ui.screen.settings.SettingsState
import org.ntust.app.tigerduck.ui.screen.settings.closedText
import org.ntust.app.tigerduck.ui.screen.settings.explainsClosed
import org.ntust.app.tigerduck.ui.screen.settings.label
import org.ntust.app.tigerduck.ui.screen.settings.title
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

/**
 * School Mail's page of Settings (spec §6.5), as iOS's `MailSettingsView`: its notifications, on a
 * page of their own ([SchoolMailNotificationSettingsScreen]); the name shown to recipients; and
 * the mail's storage, its attachments, cache and the mail downloaded for search, each measured
 * and cleared here as on Settings' Storage page.
 *
 * The notifications and the name belong to the mailbox, so signed out they show dimmed, the name
 * kept, and a tap says to sign in.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SchoolMailSettingsScreen(
    state: SettingsState,
    onBack: () -> Unit,
    open: (SettingsLink) -> Unit,
    viewModel: SchoolMailSettingsViewModel = hiltViewModel(),
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()

    PageScaffold(
        title = stringResource(PageSettings.MAIL.title),
        onBack = onBack,
    ) { padding ->
        LazyColumn(
            state = rememberFlashListState(),
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp),
        ) {
            item { ContentCard { PageLinkRow(SettingsRow.MAIL_NOTIFICATIONS, state) { open(SettingsLink.MAIL_NOTIFICATIONS) } } }
            item { PageGap() }
            item { SettingsSectionTitle(SettingsRow.MAIL_DISPLAY_NAME.label()) }
            item {
                ContentCard {
                    DisplayNameField(ui.displayName, SettingsRow.MAIL_DISPLAY_NAME.closedText(state), viewModel::setDisplayName)
                }
            }
            item { PageGap() }
            item { Column { PageStorageSection(PageSettings.MAIL) } }
        }
    }
}

/**
 * The name shown to recipients, with its hint. While [closedReason] closes it the field shows the
 * name dimmed, and a tap on it, or TalkBack's double tap, says why.
 */
@Composable
private fun DisplayNameField(name: String, closedReason: String?, onChange: (String) -> Unit) {
    val label = SettingsRow.MAIL_DISPLAY_NAME.label()
    Column(Modifier.flashOnRequest(label).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box {
            TigerDuckTextField(
                value = name,
                onValueChange = onChange,
                enabled = closedReason == null,
                singleLine = true, shape = FieldShape,
                // Closed, the cover below speaks for it.
                modifier = Modifier.fillMaxWidth().then(if (closedReason != null) Modifier.clearAndSetSemantics { } else Modifier),
            )
            if (closedReason != null) {
                Box(
                    Modifier
                        .matchParentSize()
                        .semantics(mergeDescendants = true) {
                            contentDescription = label
                            if (name.isNotEmpty()) stateDescription = name
                        }
                        .explainsClosed(closedReason),
                )
            }
        }
        Text(
            stringResource(R.string.school_mail_settings_display_name_hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(
                alpha = if (closedReason == null) ContentAlpha.SECONDARY else ContentAlpha.DISABLED,
            ),
        )
    }
}
