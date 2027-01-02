package org.ntust.app.tigerduck.data.moodle

import org.ntust.app.tigerduck.network.model.moodle.MoodleDiscussion
import org.ntust.app.tigerduck.util.SearchText

/** A search of the discussions a list has loaded, as iOS's `MoodleDiscussion.matching`. */
object MoodleDiscussionSearch {
    /**
     * Those of [discussions] whose title, the start of whose message or whose author's name holds
     * [query], case and accents aside ([SearchText]); every one for a blank query.
     */
    fun matching(query: String, discussions: List<MoodleDiscussion>): List<MoodleDiscussion> {
        val trimmed = SearchText.trimmed(query)
        if (trimmed.isEmpty()) return discussions
        // A query of marks alone, which the fold takes away, finds nothing.
        val needle = SearchText.fold(trimmed).ifEmpty { return emptyList() }
        return discussions.filter { discussion ->
            listOfNotNull(discussion.title, discussion.preview, discussion.authorName?.let(MoodlePersonName::displayName))
                .any { needle in SearchText.fold(it) }
        }
    }
}
