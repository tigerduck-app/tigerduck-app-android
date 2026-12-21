package org.ntust.app.tigerduck.ui.screen.coursemoodle

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.EmptyStateView
import org.ntust.app.tigerduck.ui.component.FieldShape
import org.ntust.app.tigerduck.ui.component.SearchDrawer
import org.ntust.app.tigerduck.ui.component.SearchFieldIcon
import org.ntust.app.tigerduck.ui.component.SearchPull
import org.ntust.app.tigerduck.ui.component.SearchRevealState
import org.ntust.app.tigerduck.ui.component.TigerDuckTextField
import org.ntust.app.tigerduck.ui.component.rememberSearchRevealState
import org.ntust.app.tigerduck.ui.component.searchClearIcon

/**
 * The Materials page's search, as iOS's `MoodleMaterialsView` has it: its field waits in a drawer
 * above the list ([MaterialsSearchDrawer]), which a pull at the list's top opens ([pull]) and a
 * scroll of the list shuts, but not while the field has the focus or holds text. What it holds
 * filters the sections on the device ([org.ntust.app.tigerduck.data.moodle.MoodleMaterials.sections]).
 */
@Stable
internal class MaterialsSearch(query: MutableState<String>, val reveal: SearchRevealState) {
    var query by query
    var focused by mutableStateOf(false)

    /** Set on the list: it opens the drawer with what is left of a pull at the top, and passes the rest on to the refresh. */
    val pull = SearchPull(reveal)

    /** The reader is searching: the field has the focus or holds text, iOS's `isActive`. */
    val isActive: Boolean get() = focused || query.isNotEmpty()
}

@Composable
internal fun rememberMaterialsSearch(): MaterialsSearch {
    val query = rememberSaveable { mutableStateOf("") }
    val reveal = rememberSearchRevealState()
    val search = remember(query, reveal) { MaterialsSearch(query, reveal) }
    // Pinning also opens the drawer, for a query kept across a rotation or a field focused without a pull.
    reveal.pinned = search.isActive
    return search
}

/**
 * The search field in its drawer. It asks for no focus of its own: a pull reveals it, and a
 * keyboard rising on every pull would cover the list the pull was for. Search on the keyboard puts
 * the keyboard away, as Return does on iOS.
 */
@Composable
internal fun MaterialsSearchDrawer(search: MaterialsSearch) {
    val focusManager = LocalFocusManager.current
    SearchDrawer(search.reveal) {
        TigerDuckTextField(
            value = search.query,
            onValueChange = { search.query = it },
            // As far from the bar as the list keeps its first card from the field.
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 12.dp)
                .onFocusChanged { search.focused = it.isFocused },
            leadingIcon = { SearchFieldIcon() },
            trailingIcon = searchClearIcon(search.query) { search.query = "" },
            placeholder = { Text(stringResource(R.string.action_search)) },
            singleLine = true,
            shape = FieldShape,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
        )
    }
}

/** What a query no section holds shows, in place of iOS's `ContentUnavailableView.search`. */
@Composable
internal fun MaterialsNoMatches() {
    EmptyStateView(icon = Icons.Filled.SearchOff, title = stringResource(R.string.desktop_bulletins_no_matches), message = null)
}

/**
 * A changed query's sections start at the list's top, wherever the reader had scrolled it with the
 * field kept open: the list would otherwise hold its place by index among fewer sections.
 */
@Composable
internal fun ScrollToTopOnSearch(search: MaterialsSearch, listState: LazyListState) {
    val needle = search.query.trim()
    var searched by remember { mutableStateOf(needle) }
    LaunchedEffect(needle) {
        if (needle == searched) return@LaunchedEffect
        searched = needle
        listState.scrollToItem(0)
    }
}
