package org.ntust.app.tigerduck.network.model.moodle

/**
 * A label's or a section summary's HTML and text, with every Moodle credential removed before
 * either is kept (`MoodleCredentialScrub`). Persisted with the course's materials; see the note
 * atop MoodleModels.kt.
 */
data class MoodlePageText(
    val html: String,
    /** The text as one line; empty for media alone. */
    val text: String,
    /** A link, an image, an embed or a table. */
    val hasRichContent: Boolean,
    /** Each kind once, in the order it first appears. */
    val media: List<MoodlePageMedia>,
    /** Null for a copy the backend does not store: hidden, not visible to the user, or restricted. */
    val reportVersion: String?,
) {
    /** [media] as read back, a kind this build does not know left out. */
    val shownMedia: List<MoodlePageMedia>
        @Suppress("USELESS_CAST")
        get() = (media as List<MoodlePageMedia?>?).orEmpty().filterNotNull()

    val hasImage: Boolean get() = MoodlePageMedia.IMAGE in shownMedia
}

/**
 * What a label of media alone names its row by. Persisted by name: a build that does not know a
 * kind reads it as null, which [MoodlePageText.shownMedia] leaves out, so a kind may be added
 * within a schema; one may never be renamed or removed.
 */
enum class MoodlePageMedia { IMAGE, VIDEO, WEBSITE, AUDIO }
