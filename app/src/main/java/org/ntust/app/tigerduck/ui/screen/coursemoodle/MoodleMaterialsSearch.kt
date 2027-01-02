package org.ntust.app.tigerduck.ui.screen.coursemoodle

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.moodle.MoodleMaterialSearch
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseMaterials
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterialSection
import org.ntust.app.tigerduck.ui.component.EmptyStateView
import org.ntust.app.tigerduck.ui.component.FieldShape
import org.ntust.app.tigerduck.ui.component.SearchDrawer
import org.ntust.app.tigerduck.ui.component.SearchFieldIcon
import org.ntust.app.tigerduck.ui.component.SearchPull
import org.ntust.app.tigerduck.ui.component.SearchRevealState
import org.ntust.app.tigerduck.ui.component.TigerDuckTextField
import org.ntust.app.tigerduck.ui.component.rememberSearchRevealState
import org.ntust.app.tigerduck.ui.component.searchClearIcon
import org.ntust.app.tigerduck.util.SearchText

/**
 * The search of one of a course's Moodle lists, as iOS's has it: its field waits in a drawer
 * above the list ([ListSearchDrawer]), which a pull at the list's top opens ([pull]) and a
 * scroll of the list shuts, but not while the field has the focus or holds text.
 */
@Stable
internal open class ListSearch(
    query: MutableState<String>,
    val reveal: SearchRevealState,
    /** The composition's, whose frame clock times the drawer's settle. */
    scope: CoroutineScope,
) {
    var query by query
    var focused by mutableStateOf(false)

    /** Set on the list: it opens the drawer with what is left of a pull at the top, and passes the rest on to the refresh. */
    val pull = SearchPull(reveal, scope)

    /** The query has something to search for once trimmed ([SearchText.trimmed]), as the filter trims it. */
    val hasQuery: Boolean get() = SearchText.trimmed(query).isNotEmpty()

    /** The reader is searching: the field has the focus or holds text, iOS's `isActive`. */
    val isActive: Boolean get() = focused || query.isNotEmpty()
}

/** The Materials page's, whose query filters the sections on the device ([MoodleMaterialSearch]). */
@Stable
internal class MaterialsSearch(
    query: MutableState<String>,
    reveal: SearchRevealState,
    scope: CoroutineScope,
    private val fold: (String) -> String = SearchText::fold,
) : ListSearch(query, reveal, scope) {

    /** The course last searched, its text folded once; a refresh's new copy of it is folded anew. */
    private var course: MoodleMaterialSearch? = null

    /**
     * [materials]' sections that [query] leaves, every one while it is blank. Read inside a
     * `derivedStateOf`, so it runs again only for a new query or a new copy of the course, and a
     * keystroke folds only the query.
     */
    fun sections(materials: MoodleCourseMaterials): List<MoodleMaterialSection> {
        val search = course?.takeIf { it.materials === materials } ?: MoodleMaterialSearch(materials, fold).also { course = it }
        return search.sections(query)
    }
}

@Composable
internal fun rememberMaterialsSearch(): MaterialsSearch = rememberListSearch { query, reveal, scope -> MaterialsSearch(query, reveal, scope) }

@Composable
internal fun <S : ListSearch> rememberListSearch(make: (MutableState<String>, SearchRevealState, CoroutineScope) -> S): S {
    val query = rememberSaveable { mutableStateOf("") }
    val reveal = rememberSearchRevealState()
    val scope = rememberCoroutineScope()
    val search = remember(query, reveal, scope) { make(query, reveal, scope) }
    // Pinning also opens the drawer, for a query kept across a rotation or a field focused without a pull.
    reveal.pinned = search.isActive
    return search
}

/**
 * The search field in its drawer above [list]. It asks for no focus of its own: a pull reveals it,
 * and a keyboard rising on every pull would cover the list the pull was for. Search on the keyboard
 * puts the keyboard away, as Return does on iOS.
 *
 * A drag that starts on the field moves the list as one on the list does, as on iOS, where the
 * field is in the scroll view: it scrolls [list]'s own state through the same nested scroll
 * ([ListSearch.pull], then the pull to refresh), so it pulls to refresh, shuts the drawer and
 * scrolls. A tap still focuses the field.
 */
@Composable
internal fun ListSearchDrawer(search: ListSearch, list: LazyListState) {
    val focusManager = LocalFocusManager.current
    // As the list's own: a finger moves the content with it.
    val reverse = ScrollableDefaults.reverseDirection(LocalLayoutDirection.current, Orientation.Vertical, false)
    Box(Modifier.scrollable(list, Orientation.Vertical, reverseDirection = reverse)) {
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
}

/** What a query that finds nothing shows, in place of iOS's `ContentUnavailableView.search`. */
@Composable
internal fun SearchNoMatches() {
    EmptyStateView(icon = Icons.Filled.SearchOff, title = stringResource(R.string.desktop_bulletins_no_matches), message = null)
}

/**
 * A changed query's matches start at the list's top, wherever the reader had scrolled it with the
 * field kept open: the list would otherwise hold its place by index among fewer items.
 */
@Composable
internal fun ScrollToTopOnSearch(search: ListSearch, listState: LazyListState) {
    val needle = SearchText.trimmed(search.query)
    var searched by remember { mutableStateOf(needle) }
    LaunchedEffect(needle) {
        if (needle == searched) return@LaunchedEffect
        searched = needle
        listState.scrollToItem(0)
    }
}
