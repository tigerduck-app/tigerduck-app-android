package org.ntust.app.tigerduck.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ntust.app.tigerduck.data.sharing.ClassTableShare
import org.ntust.app.tigerduck.ui.screen.classtable.ClassTableViewModel
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableImportHost
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableImportViewModel
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ScannerShareSheet

/**
 * The class table's sheets that are no page's, held at the activity so a link can close them
 * ([LinkOverlays]).
 */
@Stable
internal class ClassTableSheets {
    /**
     * The user's own share sheet, which the scanner's QR button opens in its place, as iOS's root
     * presents both: shown once the scanner is gone.
     */
    var shareCode: ClassTableShare? by mutableStateOf(null)

    /** A link closes them, as [LinkOverlays] lists. */
    fun closeForLink() {
        shareCode = null
    }
}

/**
 * Over every page: the class table import, which the tab's menu or a link can start from any of
 * them, and the user's share sheet its QR button hands over to ([sheets]). [onImported] hears a
 * person saved.
 */
@Composable
internal fun ClassTableOverlays(
    sheets: ClassTableSheets,
    classTable: ClassTableViewModel,
    imports: ClassTableImportViewModel,
    signedIn: Boolean,
    onImported: () -> Unit,
) {
    // What the scanner's QR button shares, read again as the class table's courses load.
    val shareTerms by classTable.shareTerms.collectAsStateWithLifecycle()
    val shownCourses by classTable.courses.collectAsStateWithLifecycle()
    val semesters by classTable.availableSemesters.collectAsStateWithLifecycle()
    // Other terms load into the cache in the background, which the share terms read too.
    val coursesVersion by classTable.coursesVersion.collectAsStateWithLifecycle()
    val ownStudentId = classTable.studentId
        ?.takeIf { signedIn && shareTerms.isNotEmpty() && ClassTableShare.canName(it) }

    ClassTableImportHost(
        viewModel = imports,
        onImported = onImported,
        onShare = ownStudentId?.let { studentId ->
            {
                sheets.shareCode = ClassTableShare(studentId, shareTerms)
                imports.end()
            }
        },
        refreshShare = classTable::refreshShareTerms,
        shareSource = Triple(shownCourses, semesters, coursesVersion),
    )
    val importSession by imports.session.collectAsStateWithLifecycle()
    ScannerShareSheet(
        share = sheets.shareCode,
        importOpen = importSession != null,
        signedIn = signedIn,
        labelFor = classTable::displayLabel,
        onDismiss = { sheets.shareCode = null },
        onScan = imports::start,
    )
}
