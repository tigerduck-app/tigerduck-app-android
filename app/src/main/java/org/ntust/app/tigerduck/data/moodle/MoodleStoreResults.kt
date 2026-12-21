package org.ntust.app.tigerduck.data.moodle

import java.io.File

/** A file as it opens: the copy in the app, its own link off the Moodle site, or why neither. */
sealed interface MoodleAttachment {
    data class Local(val file: File) : MoodleAttachment
    data class Link(val url: String) : MoodleAttachment
    data class Failed(val error: Throwable) : MoodleAttachment

    /** Stopped, or landed after the account signed out and was not kept: there is nothing to show. */
    data object Dropped : MoodleAttachment
}

/** What a page opened with nothing cached found: what it shows, nothing (it is gone), or why not. */
sealed interface MoodleLookup {
    data object Found : MoodleLookup
    data object Missing : MoodleLookup
    data class Failed(val error: Throwable) : MoodleLookup
}
