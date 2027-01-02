package org.ntust.app.tigerduck.ui.screen.penpals

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarViewDay
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.penpal.PenPalAllows
import org.ntust.app.tigerduck.penpal.PenPalAssignment
import org.ntust.app.tigerduck.penpal.PenPalSwitch
import org.ntust.app.tigerduck.shared.time.DateText
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import org.ntust.app.tigerduck.ui.component.AssignmentItem
import org.ntust.app.tigerduck.ui.component.ContentCard
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.PersonAvatar
import org.ntust.app.tigerduck.ui.component.PersonPictureButton
import org.ntust.app.tigerduck.ui.component.SpokenDates
import org.ntust.app.tigerduck.ui.component.spokenAs
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalAssignmentPage
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ImportedPersonRenameDialog
import org.ntust.app.tigerduck.ui.screen.coursemoodle.launchMoodleFile
import org.ntust.app.tigerduck.ui.screen.settings.SettingRowHeight
import org.ntust.app.tigerduck.ui.screen.settings.SettingsSectionTitle
import org.ntust.app.tigerduck.ui.screen.settings.SettingsToggleRow
import org.ntust.app.tigerduck.ui.theme.ContentAlpha
import org.ntust.app.tigerduck.util.replaceIosArg

/** Where a pen pal's page leads. */
class PenPalPageNavigation(
    val back: () -> Unit,
    /** The class table page, which shows their class table by then. */
    val showClassTable: () -> Unit,
    val openAssignment: (PenPalAssignment) -> Unit,
    val report: (studentId: String, name: String?) -> Unit,
)

/**
 * A pen pal's page (iOS PenPalPage.swift): who they are, under the nickname the student gives them
 * here; their class table and unfinished assignments while they share them; the student's own
 * switches for them; and the report and the end of the pairing, which is asked first. It closes itself once the
 * pen pal is gone, ended here or anywhere else.
 */
@Composable
fun PenPalPageScreen(
    navigation: PenPalPageNavigation,
    viewModel: PenPalPageViewModel = hiltViewModel(),
    pictures: PenPalPictureViewModel = hiltViewModel(),
) {
    val picture by pictures.picture.collectAsStateWithLifecycle()
    val openingPicture by pictures.isOpening.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val person by viewModel.person.collectAsStateWithLifecycle()
    val allows by viewModel.shownAllows.collectAsStateWithLifecycle()
    val busy by viewModel.isBusy.collectAsStateWithLifecycle()
    val showsClassTable by viewModel.showsClassTable.collectAsStateWithLifecycle()
    val assignments by viewModel.assignments.collectAsStateWithLifecycle()
    val failure by viewModel.failure.collectAsStateWithLifecycle()
    val gone by viewModel.gone.collectAsStateWithLifecycle()
    var asksToEnd by rememberSaveable { mutableStateOf(false) }
    var renames by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(gone) { if (gone) navigation.back() }
    val shown = person
    PageScaffold(title = "", onBack = navigation.back) { padding ->
        if (shown == null) return@PageScaffold
        PenPalPageContent(
            person = shown,
            allows = allows,
            busy = busy,
            assignments = assignments?.listed,
            actions = PenPalPageActions(
                rename = { renames = true },
                showClassTable = { viewModel.showClassTable(); navigation.showClassTable() }.takeIf { showsClassTable },
                openAssignment = { listed -> assignments?.opened(listed)?.let(navigation.openAssignment) },
                set = { switch, value -> val _ = viewModel.set(switch, value) },
                report = shown.studentId?.let { id -> { navigation.report(id, shown.penPal?.name) } },
                end = { asksToEnd = true },
                openPicture = { scope.launch { pictures.open()?.let { launchMoodleFile(context, it.file, it.mimeType) } } },
            ),
            picture = picture,
            openingPicture = openingPicture,
            modifier = Modifier.padding(padding),
        )
    }
    if (renames && shown != null) ImportedPersonRenameDialog(shown, { viewModel.rename(it); renames = false }) { renames = false }
    if (asksToEnd && shown != null) {
        PenPalEndDialog(shown.nickname, onEnd = { asksToEnd = false; val _ = viewModel.end(it) }, onDismiss = { asksToEnd = false })
    }
    failure?.let { PenPalChangeFailedDialog(it, onDismiss = viewModel::dismissFailed) }
}

/** The page of one of a pen pal's shared assignments, which closes itself once it is no longer shared. */
@Composable
fun PenPalSharedAssignmentScreen(
    semester: String,
    courseNo: String,
    assignmentId: Long,
    onBack: () -> Unit,
    viewModel: PenPalPageViewModel = hiltViewModel(),
) {
    val assignments by viewModel.assignments.collectAsStateWithLifecycle()
    PenPalAssignmentPage(assignments?.find(assignmentId, semester, courseNo), onBack)
}

/** What a pen pal's page does. */
internal class PenPalPageActions(
    val rename: () -> Unit = {},
    /** Null while their class table may not be shown. */
    val showClassTable: (() -> Unit)? = null,
    val openAssignment: (Assignment) -> Unit = {},
    val set: (PenPalSwitch, Boolean) -> Unit = { _, _ -> },
    /** Null for one with no student ID to report. */
    val report: (() -> Unit)? = null,
    val end: () -> Unit = {},
    /** Opens their own picture full screen. */
    val openPicture: () -> Unit = {},
)

/**
 * The page's rows for [person], with [allows] as shown, none to change while [busy], and their
 * [assignments] while they share them. Their own [picture], if any, opens full screen.
 */
@Composable
internal fun PenPalPageContent(
    person: ImportedPerson,
    allows: PenPalAllows?,
    busy: Boolean,
    assignments: List<Assignment>?,
    actions: PenPalPageActions,
    modifier: Modifier = Modifier,
    picture: ImageBitmap? = null,
    openingPicture: Boolean = false,
) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(top = 16.dp, bottom = 32.dp)) {
        item(key = "header") { PenPalHeader(person, picture, openingPicture, actions) }
        actions.showClassTable?.let { show ->
            item(key = "classTable") {
                ContentCard { ActionRow(stringResource(R.string.pen_pal_show_class_table), icon = Icons.Filled.CalendarViewDay, onClick = show) }
                Spacer(Modifier.height(SECTION_GAP))
            }
        }
        assignments?.let { listed -> item(key = "assignments") { Assignments(listed, actions.openAssignment) } }
        item(key = "switches") {
            SettingsSectionTitle(stringResource(R.string.pen_pal_allow_section))
            ContentCard {
                Column {
                    PenPalSwitch.entries.forEach { switch ->
                        SettingsToggleRow(
                            label = stringResource(switch.label),
                            checked = allows?.get(switch) == true,
                            enabled = !busy && allows != null,
                            onCheckedChange = { actions.set(switch, it) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(SECTION_GAP))
        }
        item(key = "end") {
            ContentCard {
                Column {
                    actions.report?.let { ActionRow(stringResource(R.string.pen_pal_report), onClick = it) }
                    val (end, spokenEnd) = endLabel(person)
                    ActionRow(end, spoken = spokenEnd, color = MaterialTheme.colorScheme.error, enabled = !busy, onClick = actions.end)
                }
            }
        }
    }
}

private val SECTION_GAP = 16.dp

/** Remove pen pal, and the day since when they are one, drawn and spoken. */
@Composable
private fun endLabel(person: ImportedPerson): Pair<String, String> {
    val since = person.penPal?.pairedAt?.atZone(TaipeiClock.zone)?.toLocalDate() ?: return stringResource(R.string.pen_pal_end).let { it to it }
    val label = stringResource(R.string.pen_pal_end_since)
    val spoken = SpokenDates.date(since, LocalConfiguration.current.locales[0])
    return label.replaceIosArg(1, DateText.fullDate(since)) to label.replaceIosArg(1, spoken)
}

/** The nickname, which a tap changes, over the school's name and the student ID where the nickname is not the same. */
@Composable
private fun PenPalHeader(person: ImportedPerson, picture: ImageBitmap?, openingPicture: Boolean, actions: PenPalPageActions) {
    val rename = stringResource(R.string.class_table_rename_title)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PersonPictureButton(actions.openPicture.takeIf { picture != null }, busy = openingPicture) {
            PersonAvatar(person.penPal?.name, person.studentId, 88.dp, picture)
        }
        Spacer(Modifier.height(8.dp))
        Column(
            Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClickLabel = rename, role = Role.Button, onClick = actions.rename)
                .semantics(mergeDescendants = true) {}
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // As wide as the pencil, so the name stays in the middle.
                Spacer(Modifier.width(PENCIL + PENCIL_GAP))
                Text(
                    person.nickname, Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                )
                Spacer(Modifier.width(PENCIL_GAP))
                Icon(Icons.Filled.Edit, contentDescription = null, tint = secondary(), modifier = Modifier.size(PENCIL))
            }
            listOfNotNull(person.penPal?.name, person.studentId).filter { it.isNotEmpty() && it != person.nickname }.forEach {
                Text(it, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = secondary())
            }
        }
    }
}

private val PENCIL = 18.dp
private val PENCIL_GAP = 6.dp

@Composable
private fun secondary(): Color = MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY)

@Composable
private fun Assignments(listed: List<Assignment>, onOpen: (Assignment) -> Unit) {
    SettingsSectionTitle(stringResource(R.string.pen_pal_assignments_title))
    ContentCard {
        if (listed.isEmpty()) {
            Row(
                Modifier.heightIn(min = SettingRowHeight).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = secondary(), modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.pen_pal_assignments_empty), style = MaterialTheme.typography.bodyMedium, color = secondary())
            }
        } else {
            Column(Modifier.padding(vertical = 4.dp)) {
                listed.forEach { assignment -> AssignmentItem(assignment, onClick = { onOpen(assignment) }) }
            }
        }
    }
    Spacer(Modifier.height(SECTION_GAP))
}

@Composable
private fun ActionRow(
    label: String,
    spoken: String = label,
    color: Color = MaterialTheme.colorScheme.onSurface,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = SettingRowHeight)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { Icon(it, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)) }
        Text(
            label, if (spoken == label) Modifier else Modifier.spokenAs(spoken), style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) color else color.copy(alpha = ContentAlpha.DISABLED),
        )
    }
}

private val PenPalSwitch.label: Int
    get() = when (this) {
        PenPalSwitch.LATEST_CLASS_TABLE -> R.string.pen_pal_switch_latest
        PenPalSwitch.PAST_CLASS_TABLES -> R.string.pen_pal_switch_past
        PenPalSwitch.CLUBS -> R.string.pen_pal_switch_clubs
        PenPalSwitch.ASSIGNMENTS -> R.string.pen_pal_switch_assignments
    }
