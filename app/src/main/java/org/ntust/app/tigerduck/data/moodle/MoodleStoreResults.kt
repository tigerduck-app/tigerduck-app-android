package org.ntust.app.tigerduck.data.moodle

import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.moodle.MoodleCredentialScrub
import java.io.File

/** A file as it opens: the copy in the app, its own link off the Moodle site, or why neither. */
sealed interface MoodleAttachment {
    data class Local(val file: File) : MoodleAttachment
    data class Link(val url: String) : MoodleAttachment
    data class Failed(val error: Throwable) : MoodleAttachment

    /** Stopped, or landed after the account signed out and was not kept: there is nothing to show. */
    data object Dropped : MoodleAttachment

    companion object {
        /**
         * A file at [url] the app does not download: its own link, or a failure for one whose
         * address the scrub dropped, so its row says so rather than open Moodle's front page.
         */
        fun notDownloaded(url: String): MoodleAttachment = if (MoodleCredentialScrub.isDropped(url)) {
            Failed(MoodleWebserviceError.MalformedResponse("file address not kept"))
        } else {
            Link(url)
        }
    }
}

/** What a page opened with nothing cached found: what it shows, nothing (it is gone), or why not. */
sealed interface MoodleLookup {
    data object Found : MoodleLookup
    data object Missing : MoodleLookup
    data class Failed(val error: Throwable) : MoodleLookup
}
