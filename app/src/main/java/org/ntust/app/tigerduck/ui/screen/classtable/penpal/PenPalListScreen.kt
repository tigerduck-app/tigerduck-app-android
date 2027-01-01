package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.outlined.People
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.model.AppFeature
import org.ntust.app.tigerduck.data.model.AssignmentOrder
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.penpal.PenPalMark
import org.ntust.app.tigerduck.penpal.PenPalShared
import org.ntust.app.tigerduck.ui.component.EmptyStateView
import org.ntust.app.tigerduck.ui.component.PageScaffold
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import org.ntust.app.tigerduck.ui.navigation.icon
import org.ntust.app.tigerduck.ui.screen.classtable.day
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableListViewModel
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ImportedPersonRenameDialog
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.PenPalListMark
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.SwipeToRemove
import org.ntust.app.tigerduck.ui.screen.classtable.spoken
import org.ntust.app.tigerduck.ui.screen.classtable.spokenDay
import org.ntust.app.tigerduck.ui.theme.ContentAlpha

/**
 * Every pen pal, opened from the class table's settings, by nickname, with what the student lets
 * each see (iOS PenPalListView). A tap on the name renames, one elsewhere opens their page
 * ([onOpenPenPal] with their pairing id), and a swipe to the start ends the pairing, asked first.
 */
@Composable
fun PenPalListScreen(onBack: () -> Unit, onOpenPenPal: (String) -> Unit, viewModel: ClassTableListViewModel = hiltViewModel()) {
    val tables by viewModel.tables.collectAsStateWithLifecycle()
    val pausesPenPals by viewModel.pausesPenPals.collectAsStateWithLifecycle()
    val saveFailed by viewModel.saveFailed.collectAsStateWithLifecycle()
    var renaming by remember { mutableStateOf<ImportedPerson?>(null) }
    var removing by remember { mutableStateOf<ImportedPerson?>(null) }
    PageScaffold(title = stringResource(R.string.pen_pal_list_title), onBack = onBack) { padding ->
        PenPalList(
            people = tables.people,
            ownSyncPausesPenPals = pausesPenPals,
            onRename = { renaming = it },
            onOpen = { onOpenPenPal(it.id) },
            onRemove = { removing = it },
            modifier = Modifier.padding(padding),
        )
    }
    renaming?.let { person ->
        ImportedPersonRenameDialog(person, { viewModel.rename(person.id, it); renaming = null }) { renaming = null }
    }
    PersonRemovalPrompts(removing, onDelete = {}, onDone = { removing = null })
    if (saveFailed) {
        TigerDuckDialog(
            onDismissRequest = viewModel::dismissSaveFailed,
            title = stringResource(R.string.bulletin_save_failed_title),
            confirmText = stringResource(R.string.action_got_it),
        )
    }
}

/** The pen pals among [people], by nickname, a number in one by its value. */
internal fun penPalsByNickname(people: List<ImportedPerson>): List<ImportedPerson> =
    people.filter { it.penPal != null }.sortedWith(compareBy(AssignmentOrder.titles()) { it.nickname })

/** The rows of the pen pals among [people], or that there are none. */
@Composable
internal fun PenPalList(
    people: List<ImportedPerson>,
    ownSyncPausesPenPals: Boolean,
    onRename: (ImportedPerson) -> Unit,
    onOpen: (ImportedPerson) -> Unit,
    onRemove: (ImportedPerson) -> Unit,
    modifier: Modifier = Modifier,
) {
    val penPals = remember(people) { penPalsByNickname(people) }
    if (penPals.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyStateView(icon = Icons.Outlined.People, title = stringResource(R.string.pen_pal_list_empty), message = null)
        }
        return
    }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 12.dp)) {
        items(penPals, key = { it.id }) { person ->
            SwipeToRemove(onRemove = { onRemove(person) }) {
                PenPalListRow(
                    person, person.listMark(ownSyncPausesPenPals),
                    onRename = { onRename(person) }, onOpen = { onOpen(person) }, onRemove = { onRemove(person) },
                )
            }
        }
    }
}

/**
 * A pen pal: their name, their [mark], and an icon for each thing the student may share with them,
 * in the accent color when shared. TalkBack reads one button, which opens their page, with what is
 * shared as its state and the rename and the removal as its actions.
 */
@Composable
private fun PenPalListRow(person: ImportedPerson, mark: PenPalMark?, onRename: () -> Unit, onOpen: () -> Unit, onRemove: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val spoken = listOfNotNull(person.nickname, mark?.let { it.spoken(it.spokenDay(locale)) }).joinToString(", ")
    val names = PenPalShared.entries.associateWith { stringResource(it.switchLabel) }
    val allowed = names.filterKeys { person.penPal?.iAllow?.get(it) == true }
    val state = if (allowed.isEmpty()) "" else (listOf(stringResource(R.string.pen_pal_allow_section)) + allowed.values).joinToString(", ")
    val actions = listOf(
        CustomAccessibilityAction(stringResource(R.string.class_table_rename_title)) { onRename(); true },
        CustomAccessibilityAction(stringResource(R.string.pen_pal_end)) { onRemove(); true },
    )
    val settings = stringResource(R.string.a11y_pen_pal_settings)
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .clearAndSetSemantics {
                contentDescription = spoken
                if (state.isNotEmpty()) stateDescription = state
                role = Role.Button
                customActions = actions
                onClick(settings) { onOpen(); true }
            }
            .clickable(onClick = onOpen)
            .padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                person.nickname, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .testTag(penPalNameTag(person.id))
                    .clickable(onClick = onRename)
                    .heightIn(min = 56.dp)
                    .wrapContentHeight()
                    .padding(start = 16.dp, end = 8.dp),
            )
            mark?.let { PenPalListMark(it) }
        }
        PenPalShared.entries.forEach { SharedIcon(it, names.getValue(it), isAllowed = it in allowed) }
    }
}

/** The test tag of a pen pal's name on the pen pal list, whose tap renames them. */
internal fun penPalNameTag(id: String) = "pen-pal-name-$id"

/** One of the three things a pen pal may see; a tap says which ([name]). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SharedIcon(shared: PenPalShared, name: String, isAllowed: Boolean) {
    val tooltip = rememberTooltipState()
    val scope = rememberCoroutineScope()
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(name) } },
        state = tooltip,
    ) {
        Box(Modifier.size(width = 40.dp, height = 48.dp).clickable { scope.launch { tooltip.show() } }, contentAlignment = Alignment.Center) {
            Icon(
                shared.icon,
                contentDescription = null,
                tint = if (isAllowed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.DISABLED),
            )
        }
    }
}

private val PenPalShared.icon: ImageVector
    get() = when (this) {
        PenPalShared.CLASS_TABLE -> AppFeature.CLASS_TABLE.icon
        PenPalShared.CLUBS -> AppFeature.CLUBS.icon
        PenPalShared.ASSIGNMENTS -> Icons.AutoMirrored.Outlined.Assignment
    }
