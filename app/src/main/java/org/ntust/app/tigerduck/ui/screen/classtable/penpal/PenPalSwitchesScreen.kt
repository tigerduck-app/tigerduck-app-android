package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalShared
import org.ntust.app.tigerduck.ui.component.ContentCard
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import org.ntust.app.tigerduck.ui.screen.settings.SettingRowHeight
import org.ntust.app.tigerduck.ui.screen.settings.SettingsSectionTitle
import org.ntust.app.tigerduck.ui.screen.settings.SettingsToggleRow
import org.ntust.app.tigerduck.ui.theme.ContentAlpha
import org.ntust.app.tigerduck.util.replaceIosArg

/** The pages a pen pal's own page is reached by: `penPal/{id}`, opened from the class table list or the pen pals'. */
object PenPalPageRoutes {
    const val PAGE = "penPal/{${PenPalSwitchesViewModel.ARG_ID}}"

    fun page(id: String) = "penPal/$id"
}

/**
 * A pen pal's page, opened from the class table list or the pen pals' (iOS PenPalSwitchesView.swift): the school's
 * name and the student ID over the student's own three switches for them, and the end of the
 * pairing, asked first. A change that did not go through is told by what failed, or as the
 * network's when the backend was not reached. The page closes itself once the pen pal is gone,
 * ended here or anywhere else. Its title is the nickname; the header holds no nickname, nor
 * anything the pen pal typed.
 */
@Composable
fun PenPalSwitchesScreen(onBack: () -> Unit, onGone: () -> Unit, viewModel: PenPalSwitchesViewModel = hiltViewModel()) {
    val person by viewModel.person.collectAsStateWithLifecycle()
    val allows by viewModel.shownAllows.collectAsStateWithLifecycle()
    val busy by viewModel.isBusy.collectAsStateWithLifecycle()
    val failure by viewModel.failure.collectAsStateWithLifecycle()
    val gone by viewModel.gone.collectAsStateWithLifecycle()
    var asksToEnd by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(gone) { if (gone) onGone() }
    PageScaffold(title = person?.nickname.orEmpty(), onBack = onBack) { padding ->
        val shown = person ?: return@PageScaffold
        PenPalSwitches(shown, allows, busy, viewModel::set, onEnd = { asksToEnd = true }, modifier = Modifier.padding(padding))
    }
    val shown = person
    if (asksToEnd && shown != null) {
        PenPalEndDialog(shown.nickname, onEnd = { asksToEnd = false; viewModel.end() }, onDismiss = { asksToEnd = false })
    }
    failure?.let { PenPalFailedDialog(it, onDismiss = viewModel::dismissFailed) }
}

/** Tells a change that did not go through: the network only when the backend was not reached, else what failed. */
@Composable
internal fun PenPalFailedDialog(failure: PenPalSwitchesViewModel.Failure, onDismiss: () -> Unit) {
    TigerDuckDialog(
        onDismissRequest = onDismiss,
        title = stringResource(failure.title),
        confirmText = stringResource(R.string.action_got_it),
    )
}

/** The page's rows for [person], with [allows] as shown, none to change while [busy]. */
@Composable
internal fun PenPalSwitches(
    person: ImportedPerson,
    allows: PenPalAllows?,
    busy: Boolean,
    onSet: (PenPalShared, Boolean) -> Unit,
    onEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp)) {
        item(key = "header") { PenPalHeader(person) }
        item(key = "switches") {
            Column {
                SettingsSectionTitle(stringResource(R.string.pen_pal_allow_section))
                ContentCard {
                    Column {
                        PenPalShared.entries.forEach { shared ->
                            SettingsToggleRow(
                                label = stringResource(shared.switchLabel),
                                checked = allows?.get(shared) == true,
                                enabled = !busy && allows != null,
                                onCheckedChange = { onSet(shared, it) },
                            )
                        }
                    }
                }
            }
        }
        item(key = "end") {
            Spacer(Modifier.height(16.dp))
            ContentCard { PenPalEndRow(enabled = !busy, onClick = onEnd) }
        }
    }
}

/** The school's name over the student ID, or the student ID alone, read as one. */
@Composable
private fun PenPalHeader(person: ImportedPerson) {
    val name = person.penPal?.name?.takeIf { it.isNotEmpty() }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            name ?: person.studentId.orEmpty(),
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
        )
        if (name != null && person.studentId != null) {
            Text(
                person.studentId,
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY),
            )
        }
    }
}

/** Ends the pairing, in the error color, centered as iOS's destructive button. */
@Composable
private fun PenPalEndRow(enabled: Boolean, onClick: () -> Unit) {
    Text(
        stringResource(R.string.pen_pal_end),
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.error.copy(alpha = if (enabled) 1f else ContentAlpha.DISABLED),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = SettingRowHeight)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 16.dp),
    )
}

/** Asks before the pairing with [nickname] ends. */
@Composable
internal fun PenPalEndDialog(nickname: String, onEnd: () -> Unit, onDismiss: () -> Unit) {
    TigerDuckDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.pen_pal_end_confirm).replaceIosArg(1, nickname),
        message = stringResource(R.string.pen_pal_end_message),
        confirmText = stringResource(R.string.action_remove),
        confirmColors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        ),
        onConfirm = onEnd,
        dismissText = stringResource(R.string.action_cancel),
    )
}

/** The switch's label on a pen pal's page (iOS ImportedPerson.PenPal.Shared.switchKey). */
internal val PenPalShared.switchLabel: Int
    get() = when (this) {
        PenPalShared.CLASS_TABLE -> R.string.pen_pal_switch_live
        PenPalShared.CLUBS -> R.string.pen_pal_switch_clubs
        PenPalShared.ASSIGNMENTS -> R.string.pen_pal_switch_assignments
    }

/** The alert's title for a change that did not go through (iOS PenPalSwitchesModel.Failure.titleKey). */
private val PenPalSwitchesViewModel.Failure.title: Int
    get() = when (this) {
        PenPalSwitchesViewModel.Failure.OFFLINE -> R.string.error_network_unavailable
        PenPalSwitchesViewModel.Failure.CHANGE -> R.string.pen_pal_change_failed
        PenPalSwitchesViewModel.Failure.END -> R.string.pen_pal_end_failed
    }
