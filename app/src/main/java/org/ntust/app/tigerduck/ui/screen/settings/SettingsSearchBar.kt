package org.ntust.app.tigerduck.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.ContentCard
import org.ntust.app.tigerduck.ui.component.FieldShape
import org.ntust.app.tigerduck.ui.component.FlashRequests
import org.ntust.app.tigerduck.ui.component.PageSettings
import org.ntust.app.tigerduck.ui.component.SearchFieldIcon
import org.ntust.app.tigerduck.ui.component.SearchPull
import org.ntust.app.tigerduck.ui.component.SearchRevealState
import org.ntust.app.tigerduck.ui.component.TigerDuckTextField
import org.ntust.app.tigerduck.ui.component.searchClearIcon

/**
 * Settings' search field, which sits in the drawer under the title as iOS's search bar does.
 * [onFocusChanged] pins the drawer open: the field must not be scrolled away from under someone
 * who is typing in it.
 */
@Composable
internal fun SettingsSearchField(query: String, onQueryChange: (String) -> Unit, onFocusChanged: (Boolean) -> Unit) {
    TigerDuckTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .onFocusChanged { onFocusChanged(it.isFocused) },
        leadingIcon = { SearchFieldIcon() },
        trailingIcon = searchClearIcon(query) { onQueryChange("") },
        placeholder = { Text(stringResource(R.string.action_search)) },
        singleLine = true,
        shape = FieldShape,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    )
}

/** The search drawer's place in Settings' list, under the title. */
internal const val SEARCH_DRAWER_INDEX = 1

/**
 * Settings' search pull: its drawer is a row of the list, so it is on screen, and a scroll up
 * shuts it first, only while the list is at that row or above it.
 */
internal fun settingsSearchPull(reveal: SearchRevealState, list: LazyListState, scope: CoroutineScope): SearchPull =
    SearchPull(reveal, scope) { list.firstVisibleItemIndex <= SEARCH_DRAWER_INDEX }

/**
 * The rows [query] finds, each read as its path (`Pages › Page › Setting`): one on a page opens it
 * with [onOpenPage], one on a sub-page opens that with [onOpen], and one on the root goes back to
 * the list at it with [onReveal]. An item on the page a row opens opens that page, through
 * whichever fits. What it found flashes there ([FlashRequests]). None found shows nothing.
 */
@Composable
internal fun SettingsSearchResults(
    query: String,
    state: SettingsState,
    onOpenPage: (PageSettings) -> Unit,
    onOpen: (SettingsLink) -> Unit,
    onReveal: (SettingsRow) -> Unit,
) {
    val context = LocalContext.current
    val locales = LocalConfiguration.current.locales
    val results = remember(query, state, locales) { SettingsSearch.results(query, state, context::getString) }
    if (results.isEmpty()) return
    ContentCard {
        Column {
            results.forEachIndexed { index, result ->
                if (index > 0) HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = SettingRowHeight)
                        .clickable(role = Role.Button) {
                            // What it found flashes on the page it opens; the root asks once it has scrolled.
                            if (result.opens != null) FlashRequests.request(result.path.last(), result.item?.section)
                            when (val opens = result.opens) {
                                is SettingsDestination.Page -> onOpenPage(opens.page)
                                is SettingsDestination.Link -> onOpen(opens.link)
                                null -> onReveal(result.row)
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(result.text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
