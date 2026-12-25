package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.data.moodle.MoodleAttachment
import org.ntust.app.tigerduck.data.moodle.MoodleCourseStore
import org.ntust.app.tigerduck.data.moodle.MoodleDownloadState
import org.ntust.app.tigerduck.data.moodle.MoodleFileRef
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import java.io.File

/**
 * What a screen of Moodle files does with them. A file that finishes downloading opens only
 * while the screen is on top and only for the latest action, so several taps in a row do not
 * open one file after another, and a Share does not also open the file. Ported from iOS
 * `MoodleFileOpener`.
 */
@Stable
class MoodleFileOpener internal constructor(
    private val store: MoodleCourseStore,
    private val context: Context,
    private val scope: CoroutineScope,
    private val browserPreference: () -> String,
    /** Hands a copy to another app, or with share to the share sheet; tests stand in for it. */
    private val present: (copy: File, file: MoodleFile, share: Boolean) -> Unit = { copy, file, share ->
        // The system's chooser tells the reader itself when no app takes the file.
        launchMoodleFile(context, copy, moodleFileType(file.mimeType, file.name), share = share)
    },
) {
    internal var isOnScreen = false

    /** Moves on with every tap, share and link, so a download's end acts only on the latest. */
    private var latestAction = 0

    /**
     * A tap on [ref]'s row: stops its download, opens its copy, or downloads it and then opens it.
     * [opened] runs each time it opens, for its view on Moodle.
     */
    fun tap(ref: MoodleFileRef, state: MoodleDownloadState, opened: () -> Unit = {}) {
        val action = ++latestAction
        when (state) {
            is MoodleDownloadState.Downloading -> store.cancelDownload(ref)
            is MoodleDownloadState.Downloaded -> {
                present(state.file, ref.file, false)
                opened()
            }
            else -> scope.launch {
                val result = store.download(ref)
                if (!isLatest(action)) return@launch
                when (result) {
                    is MoodleAttachment.Local -> {
                        present(result.file, ref.file, false)
                        opened()
                    }
                    is MoodleAttachment.Link -> {
                        openMoodleContentLink(context, result.url, browserPreference())
                        opened()
                    }
                    is MoodleAttachment.Failed -> toast(result.error)
                    MoodleAttachment.Dropped -> Unit
                }
            }
        }
    }

    /** [ref] in the share sheet, downloaded first when there is no copy: the copy, never a link. */
    fun share(ref: MoodleFileRef) {
        val action = ++latestAction
        scope.launch {
            when (val result = store.download(ref)) {
                is MoodleAttachment.Local -> if (isLatest(action)) present(result.file, ref.file, true)
                is MoodleAttachment.Link -> if (isLatest(action)) shareMoodleLink(context, ref.file.name, result.url)
                is MoodleAttachment.Failed -> if (isLatest(action)) toast(result.error)
                MoodleAttachment.Dropped -> Unit
            }
        }
    }

    /** Deletes [ref]'s copy on the device; a tap or share still on its way then hands nothing over. */
    fun delete(ref: MoodleFileRef) {
        forgetPendingOpen()
        val copy = store.location(ref) ?: return
        scope.launch { store.downloads?.delete(copy) }
    }

    /** For a link or a Moodle page about to open: a file still downloading then no longer opens over it. */
    fun forgetPendingOpen() {
        latestAction++
    }

    private fun isLatest(action: Int) = isOnScreen && latestAction == action

    private fun toast(error: Throwable) {
        Toast.makeText(context, moodleErrorText(context.resources, error), Toast.LENGTH_SHORT).show()
    }
}

/** A [MoodleFileOpener] for [store], on screen while the screen is resumed. */
@Composable
internal fun rememberMoodleFileOpener(store: MoodleCourseStore, browserPreference: String): MoodleFileOpener {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestPreference by rememberUpdatedState(browserPreference)
    val opener = remember(store, context, scope) { MoodleFileOpener(store, context, scope, browserPreference = { latestPreference }) }
    LifecycleResumeEffect(opener) {
        opener.isOnScreen = true
        onPauseOrDispose { opener.isOnScreen = false }
    }
    return opener
}
