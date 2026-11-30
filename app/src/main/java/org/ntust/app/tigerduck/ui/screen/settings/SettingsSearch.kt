package org.ntust.app.tigerduck.ui.screen.settings

import java.text.Normalizer

/**
 * A row search found, or with [item] one of the items on the page the row opens
 * ([SettingsRow.itemsOn]), named by its path: the root's part it is under, where in it, and its
 * title, as `Pages › Page › Setting`, `Section › Sub-page › Setting` or `Section › Setting › Item`,
 * an item in a section of its page read `… › Setting › Section › Item`.
 */
internal data class SettingsSearchResult(val row: SettingsRow, val path: List<String>, val item: SettingsItem? = null) {
    val text: String get() = path.joinToString(" › ")

    /**
     * The page a tap opens: an item's, the row's page or sub-page, or null for a row on the root,
     * which the root scrolls back to.
     */
    val opens: SettingsDestination?
        get() = if (item != null) {
            row.itemsOn
        } else {
            when (val place = row.place) {
                is SettingsPlace.Page -> SettingsDestination.Page(place.page)
                is SettingsPlace.SubPage -> SettingsDestination.Link(place.subPage.link)
                is SettingsPlace.Section -> null
            }
        }
}

/** Settings' search, as iOS's `SettingsSearch`: [results] reads the catalog's titles through `label`. */
internal object SettingsSearch {
    /**
     * The shown rows whose path ([path]) holds every word of [query], in its title or any name before
     * it, ignoring case and character width: a part's name finds every row under it. Each row is
     * followed by the items on the page it opens that the query is about: one whose own names (its
     * section's and title) hold every word, or whose path does with a word in them the row's path
     * lacks, which narrows from the row to it. A row's or a part's name alone so lists no item. A row whose gate is
     * closed opens no page, so lists none. A blank query finds none.
     */
    fun results(query: String, state: SettingsState, label: (Int) -> String): List<SettingsSearchResult> {
        val words = folded(query).split(WHITESPACE).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return SettingsRow.entries.flatMap { row ->
            if (!row.isShown(state)) return@flatMap emptyList()
            val path = path(row, label)
            val found = SettingsSearchResult(row, path).takeIf { holds(path, words) }
            listOfNotNull(found) + itemResults(row, path, words, state, label)
        }
    }

    private fun itemResults(
        row: SettingsRow,
        path: List<String>,
        words: List<String>,
        state: SettingsState,
        label: (Int) -> String,
    ): List<SettingsSearchResult> {
        if (row.closedReason(state) != null) return emptyList()
        val items = row.itemsOn?.items(state).orEmpty()
        return items.mapNotNull { item ->
            // The item's own names: its section's, where it has one, and its title.
            val own = listOfNotNull(item.section, item.title).map(label)
            val itemPath = said(path + own)
            // An item read as its row is the row.
            if (itemPath.size == path.size) return@mapNotNull null
            val narrows = words.any { word -> !holds(path, listOf(word)) && holds(own, listOf(word)) }
            val found = holds(own, words) || (holds(itemPath, words) && narrows)
            if (found) SettingsSearchResult(row, itemPath, item) else null
        }
    }

    /**
     * The root's part the row is under, then where in it, then its title: a section's row reads
     * `Section › Setting`, a sub-page's `Section › Sub-page › Setting`, and a page's
     * `Pages › Page › Setting`, or `Other settings › Page › Setting` for the browser's and
     * Moodle's. A name the one before it reads the same as is said once, as TigerSync's section and
     * its one row, or Other settings and its sub-page.
     */
    fun path(row: SettingsRow, label: (Int) -> String): List<String> {
        val names = when (val place = row.place) {
            is SettingsPlace.Section -> listOf(place.title)
            is SettingsPlace.SubPage -> listOf(place.subPage.section.title, place.title)
            is SettingsPlace.Page -> listOf(place.page.partTitle, place.title)
        }
        return said((names + row.title).map(label))
    }

    /** [names] with a name the one before it reads the same as said once. */
    private fun said(names: List<String>): List<String> =
        names.fold(emptyList()) { said, name -> if (said.lastOrNull() == name) said else said + name }

    /** Whether every word is in one of [names] or another. */
    private fun holds(names: List<String>, words: List<String>): Boolean {
        val folded = names.map(::folded)
        return words.all { word -> folded.any { word in it } }
    }

    private val WHITESPACE = Regex("\\s+")

    /**
     * [text] as the search compares it, as School Mail's recipient search does: NFKC, which turns
     * what a Chinese keyboard types in full-width mode (`ＡＰＩ`, its wide space) into its ASCII
     * form, then each character lowercased through its uppercase.
     */
    private fun folded(text: String): String = buildString {
        Normalizer.normalize(text, Normalizer.Form.NFKC).forEach { append(it.uppercaseChar().lowercaseChar()) }
    }
}
