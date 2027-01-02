package org.ntust.app.tigerduck.ui.screen.coursemoodle

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.data.moodle.MoodleCourseStore
import org.ntust.app.tigerduck.data.moodle.MoodleDownloadState
import org.ntust.app.tigerduck.data.moodle.MoodleFileDownloads
import org.ntust.app.tigerduck.data.moodle.MoodleMaterialRow
import org.ntust.app.tigerduck.data.moodle.MoodleMaterials
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterial
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterialSection

/**
 * One row of a Materials card: a file downloads on a tap and opens in another app, a link opens,
 * either logging a view on Moodle; a folder heads its files; a label or the section's summary
 * opens its page ([onOpenRoute]).
 */
@Composable
internal fun MaterialRow(
    store: MoodleCourseStore,
    section: MoodleMaterialSection,
    row: MoodleMaterialRow,
    snapshot: MoodleFileDownloads.Snapshot?,
    files: MoodleFileOpener,
    browserPreference: String,
    onOpenRoute: (String) -> Unit,
) {
    val context = LocalContext.current
    val openInMoodle = { material: MoodleMaterial ->
        files.forgetPendingOpen()
        openMoodlePage(context, MoodlePage.module(material.module, material.id))
    }
    when (row) {
        is MoodleMaterialRow.File -> {
            val material = row.material
            val state = snapshot?.let { store.downloadState(row.ref, it) } ?: MoodleDownloadState.NotDownloaded
            MoodleFileRow(
                title = if (row.inFolder) row.file.name else material.name.ifEmpty { row.file.name },
                file = row.file,
                state = state,
                indent = if (row.inFolder) MoodleFolderIndent else 0.dp,
                onTap = { files.tap(row.ref, state, among = section.materials.flatMap(MoodleMaterials::fileRefs)) { store.open(material) } },
                onShare = { files.share(row.ref) },
                onDelete = { files.delete(row.ref) },
                onOpenInMoodle = { openInMoodle(material) },
            )
        }
        is MoodleMaterialRow.Link -> MoodleLinkRow(
            title = row.material.name,
            url = row.url,
            onOpen = {
                files.forgetPendingOpen()
                openMoodleContentLink(context, row.url, browserPreference)
                store.open(row.material)
            },
            onShare = {
                files.forgetPendingOpen()
                shareMoodleLink(context, row.material.name, row.url)
            },
            onOpenInMoodle = { openInMoodle(row.material) },
        )
        is MoodleMaterialRow.Folder -> MoodleFolderRow(row.material.name, row.fileCount)
        is MoodleMaterialRow.Text -> MoodleTextRow(row.text) {
            files.forgetPendingOpen()
            onOpenRoute(MoodleRoutes.pageText(store.courseId, section.id, row.material?.id ?: MoodleMaterials.SUMMARY))
        }
    }
}
