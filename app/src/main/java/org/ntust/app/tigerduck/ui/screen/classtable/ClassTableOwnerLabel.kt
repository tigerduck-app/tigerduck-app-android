// Whose class table the page shows, beside the term picker: the owner and the credits, or a pen
// pal's mark in their place, and the class table switcher's menu once anyone's class table is
// in the list.

package org.ntust.app.tigerduck.ui.screen.classtable

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.outlined.AcUnit
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.sharing.ImportedClassTables
import org.ntust.app.tigerduck.penpal.PenPalMark
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.time.DateText
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import org.ntust.app.tigerduck.ui.component.SpokenDates
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableSwitcherEntry
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableSwitcherMenuItems
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.choose
import org.ntust.app.tigerduck.ui.theme.ContentAlpha
import org.ntust.app.tigerduck.util.formatCredits
import org.ntust.app.tigerduck.util.replaceIosArg
import java.util.Locale

/**
 * "B11315000 · 20 credits", the [owner] leading so a shared screenshot shows whose it is; dropped
 * rather than left as a stray separator when there is none. On a pen pal's class table, its [mark]
 * takes the credits' place, as on the iPhone (ClassTableSemesterBar.swift): a class table the
 * backend serves no more is not the owner's current one, so its credits would add up to nothing.
 * Plain text until someone's class table is drawn, then the class table switcher's menu: the tab's
 * long press reaches no class table under More or with TalkBack, so this does.
 */
@Composable
internal fun ClassTableOwnerLabel(
    owner: String?,
    credits: Float,
    mark: PenPalMark?,
    tables: ImportedClassTables,
    userName: String,
    onImport: () -> Unit,
    onShow: (personId: String?) -> Unit,
) {
    val name = owner?.takeIf { it.isNotBlank() }
    val locale = LocalConfiguration.current.locales[0]
    val day = remember(mark) { mark?.day() }
    val spoken = listOfNotNull(name, mark?.spoken(mark.spokenDay(locale)) ?: stringResource(R.string.class_table_total_credits_value, credits.formatCredits()))
        .joinToString(" · ")
    if (!tables.hasPeople) {
        OwnerText(name, mark, day, MaterialTheme.colorScheme.onSurface.copy(alpha = ContentAlpha.SECONDARY), spoken)
        return
    }
    var expanded by remember { mutableStateOf(false) }
    val switchLabel = stringResource(R.string.a11y_class_table_switch)
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .semantics(mergeDescendants = true) {
                    role = Role.DropdownList
                    contentDescription = switchLabel
                    stateDescription = spoken
                }
                .clickable { expanded = true }
                .padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
        ) {
            OwnerText(name, mark, day, MaterialTheme.colorScheme.primary, spoken, speaks = false)
            Icon(
                imageVector = Icons.Filled.UnfoldMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = RoundedCornerShape(12.dp),
        ) {
            ClassTableSwitcherMenuItems(ClassTableSwitcherEntry.sections(tables, userName)) { entry ->
                expanded = false
                entry.choose(show = onShow, scan = onImport)
            }
        }
    }
}

/**
 * [text], or with a [mark] and a [name], "name · ", the mark's symbol and the [day] of a frozen
 * class table, which TalkBack reads as [text] where it [speaks] (iOS ClassTableOwnerLabel); in the
 * switcher, which says it itself, as nothing.
 */
@Composable
private fun OwnerText(name: String?, mark: PenPalMark?, day: String?, color: Color, text: String, speaks: Boolean = true) {
    val style = MaterialTheme.typography.bodySmall
    if (mark == null || name == null) {
        Text(text = text, style = style, color = color)
        return
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.clearAndSetSemantics { if (speaks) contentDescription = text },
    ) {
        Text(text = "$name ·", style = style, color = color)
        Icon(mark.icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        if (day != null) Text(text = day, style = style, color = color)
    }
}

/** A pen pal's mark's symbol: a pause, or a snowflake for a class table as last read (iOS ClassTableListMark.symbol). */
internal val PenPalMark.icon: ImageVector
    get() = when (this) {
        PenPalMark.Paused -> Icons.Outlined.PauseCircle
        is PenPalMark.Frozen -> Icons.Outlined.AcUnit
    }

/** The day in Taipei a frozen class table was last read; null for any other mark. */
private val PenPalMark.since: LocalDate? get() = (this as? PenPalMark.Frozen)?.since?.atZone(TaipeiClock.zone)?.toLocalDate()

/** That day as drawn, `12/3`, with the year in another one (iOS `shortDateString`). */
internal fun PenPalMark.day(): String? = since?.let { DateText.shortDate(it, AppClock.localDateTime().toLocalDate()) }

/** What TalkBack says for [day]. */
internal fun PenPalMark.spokenDay(locale: Locale): String? = since?.let { SpokenDates.shortDate(it, AppClock.localDateTime().toLocalDate(), locale) }

/** What TalkBack reads for a pen pal's mark, with the [day] a frozen one carries ([PenPalMark.day]). */
@Composable
internal fun PenPalMark.spoken(day: String?): String = when (this) {
    PenPalMark.Paused -> stringResource(R.string.a11y_pen_pal_paused)
    is PenPalMark.Frozen -> stringResource(R.string.a11y_pen_pal_frozen).replaceIosArg(1, day.orEmpty())
}
