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
    /**
     * Opens a copy, in the viewer with those beside it to swipe to or in another app, or with share
     * hands it to the share sheet; tests stand in for it.
     */
    private val present: (copy: File, file: MoodleFile, share: Boolean, beside: List<Pair<File, MoodleFile>>) -> Unit = { copy, file, share, beside ->
        fun typeOf(file: MoodleFile) = moodleFileType(file.mimeType, file.name)
        // The system's chooser tells the reader itself when no app takes the file.
        launchMoodleFile(context, copy, typeOf(file), share, beside.map { (other, its) -> other to typeOf(its) })
    },
) {
    internal var isOnScreen = false

    /** Moves on with every tap, share and link, so a download's end acts only on the latest. */
    private var latestAction = 0

    /**
     * A tap on [ref]'s row: stops its download, opens its copy, or downloads it and then opens it.
     * [opened] runs each time it opens, for its view on Moodle. It opens with the copies already on
     * the phone of the files listed [among] it, as on iOS, for the viewer to swipe between.
     */
    fun tap(ref: MoodleFileRef, state: MoodleDownloadState, among: List<MoodleFileRef> = emptyList(), opened: () -> Unit = {}) {
        val action = ++latestAction
        when (state) {
            is MoodleDownloadState.Downloading -> store.cancelDownload(ref)
            is MoodleDownloadState.Downloaded -> {
                present(state.file, ref.file, false, copies(among, ref, state.file))
                opened()
            }
            else -> scope.launch {
                val result = store.download(ref)
                if (!isLatest(action)) return@launch
                when (result) {
                    is MoodleAttachment.Local -> {
                        present(result.file, ref.file, false, copies(among, ref, result.file))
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

    /** The copies on the phone of [files], with [opened]'s own [copy] in its place among them. */
    private fun copies(files: List<MoodleFileRef>, opened: MoodleFileRef, copy: File): List<Pair<File, MoodleFile>> {
        val snapshot = store.downloads?.snapshot?.value ?: return emptyList()
        return files.mapNotNull { ref ->
            if (ref == opened) return@mapNotNull copy to ref.file
            (store.downloadState(ref, snapshot) as? MoodleDownloadState.Downloaded)?.let { it.file to ref.file }
        }
    }

    /** [ref] in the share sheet, downloaded first when there is no copy: the copy, never a link. */
    fun share(ref: MoodleFileRef) {
        val action = ++latestAction
        scope.launch {
            when (val result = store.download(ref)) {
                is MoodleAttachment.Local -> if (isLatest(action)) present(result.file, ref.file, true, emptyList())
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
