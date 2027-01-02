package org.ntust.app.tigerduck.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.data.sharing.ClassTableShare
import org.ntust.app.tigerduck.penpal.PenPalRequestModel
import org.ntust.app.tigerduck.ui.screen.classtable.ClassTableViewModel
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalAnswer
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalCodeSheet
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalCodeViewModel
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalRequestPrompts
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableImportHost
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ClassTableImportViewModel
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.ScannerShareSheet
import org.ntust.app.tigerduck.ui.screen.classtable.sharing.SharedClassTable
import org.ntust.app.tigerduck.ui.screen.penpals.PenPalRoutes
import org.ntust.app.tigerduck.ui.screen.settings.ClassTableExportRow
import org.ntust.app.tigerduck.ui.screen.settings.SettingsLink
import javax.inject.Inject

/**
 * The class table's sheets that are no page's, held at the activity so a link can close them
 * ([LinkOverlays]): the pairing code ([codes]) and the user's share sheet ([shareCode]).
 */
@Stable
internal class ClassTableSheets(
    private val classTable: ClassTableViewModel,
    val codes: PenPalCodeViewModel,
    shown: ShownClassTableShare,
    private val scope: CoroutineScope,
) {
    /**
     * The user's own share sheet: from Settings' Export class table, and from Share on a build that
     * cannot pair, the scanner's QR button's included, shown once the scanner is gone.
     */
    var shareCode: SharedClassTable? by shown::share

    private var exporting: Job? = null

    /** Whether a share code has a term to carry, as last read ([ClassTableViewModel.refreshShareTerms]). */
    val exportable: StateFlow<Boolean> = classTable.shareTerms
        .map { terms -> terms.isNotEmpty() && ClassTableShare.canName(classTable.studentId) }
        .stateIn(scope, SharingStarted.Eagerly, false)

    /**
     * Settings' Export class table, whose terms are read again as the class table's courses load,
     * and other terms land in the cache, as the scanner's QR button reads them.
     */
    val exportRow = ClassTableExportRow(
        available = exportable,
        follow = {
            // One read at a time: a newer change calls off the read before it, which would land
            // after it with the older terms.
            combine(classTable.courses, classTable.availableSemesters, classTable.coursesVersion) { _, _, _ -> }
                .collectLatest {
                    val read = classTable.refreshShareTerms()
                    try {
                        read.join()
                    } finally {
                        read.cancel()
                    }
                }
        },
        open = { export(exported = true) },
    )

    /**
     * Share class table, null while there is nothing to share: the pairing code, or on a build that
     * cannot pair the share code, once a term it can carry has been read ([exportable], plan Q2).
     */
    fun shareAction(exportable: Boolean): (() -> Unit)? = shareAction(codes.pairs, exportable, codes::open) { export(exported = false) }

    /**
     * The share sheet, once the terms a share code can carry are read again, titled Export class
     * table when Settings' row opens it ([exported]) and Share class table when Share does, on the
     * term the user's class table shows. Nothing opens without one, or signed out.
     */
    fun export(exported: Boolean) {
        exporting?.cancel()
        exporting = scope.launch {
            classTable.refreshShareTerms().join()
            val studentId = classTable.studentId?.takeIf(ClassTableShare::canName) ?: return@launch
            val terms = classTable.shareTerms.value.takeIf { it.isNotEmpty() } ?: return@launch
            shareCode = SharedClassTable(ClassTableShare(studentId, terms, exported, shown = classTable.currentSemester.value))
        }
    }

    /**
     * Share class table away from the class table's menu, on the class table tab's menu and the
     * scanner's QR button: Share's action ([shareAction]), and none signed out, or with no student
     * ID a share can name, as the class table's menu holds back its Share then.
     */
    fun ownShare(exportable: Boolean, signedIn: Boolean): (() -> Unit)? =
        ownShare(shareAction(exportable), signedIn, classTable.studentId)

    /** The scanner's QR button: [ownShare] once the scanner has closed, as iOS opens the pairing code after it. */
    fun scannerShare(exportable: Boolean, signedIn: Boolean, closeScanner: () -> Unit): (() -> Unit)? =
        fromScanner(ownShare(exportable, signedIn), closeScanner)

    /** A link closes them, as [LinkOverlays] lists. */
    fun closeForLink() {
        exporting?.cancel()
        shareCode = null
        codes.dismiss()
    }

    companion object {
        /** Share's action: [pair] where the build [pairs], else [export] while it is [exportable], else none. */
        fun shareAction(pairs: Boolean, exportable: Boolean, pair: () -> Unit, export: () -> Unit): (() -> Unit)? =
            if (pairs) pair else export.takeIf { exportable }

        /** [share] while [signedIn] with a [studentId] a share can name, else none. */
        fun ownShare(share: (() -> Unit)?, signedIn: Boolean, studentId: String?): (() -> Unit)? =
            share?.takeIf { signedIn && ClassTableShare.canName(studentId) }

        /**
         * [share] from the scanner: the scanner closes first, so the pairing code, which closes for
         * an import open over it, opens once it is gone.
         */
        fun fromScanner(share: (() -> Unit)?, closeScanner: () -> Unit): (() -> Unit)? = share?.let {
            {
                closeScanner()
                it()
            }
        }
    }
}

/**
 * The share on screen, held at the activity as the pairing code is, so its sheet stays as the activity
 * is made again, as a change of font size makes it. A sign-out closes it, as it names the account that left.
 */
@HiltViewModel
internal class ShownClassTableShare(
    /** The school account's sign-ins and sign-outs ([org.ntust.app.tigerduck.auth.session.AccountSession.changes]). */
    schoolChanges: Flow<Boolean>,
) : ViewModel() {
    @Inject constructor(sessions: AccountSessions) : this(sessions.school.changes)

    var share: SharedClassTable? by mutableStateOf(null)

    init {
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { schoolChanges.collect { signedIn -> if (!signedIn) share = null } }
    }
}

/** The sheets of [classTable], with the view models of what they show held at the activity. */
@Composable
internal fun rememberClassTableSheets(
    classTable: ClassTableViewModel,
    codes: PenPalCodeViewModel = hiltViewModel(),
    shown: ShownClassTableShare = hiltViewModel(),
): ClassTableSheets {
    val scope = rememberCoroutineScope()
    return remember(classTable, codes, shown) { ClassTableSheets(classTable, codes, shown, scope) }
}

/**
 * Over every page: the class table import, which the tab's menu or a link can start from any of
 * them, the share its QR button hands over to ([ClassTableSheets.scannerShare]), the pairing code
 * ([sheets]), and the dialogs of a pairing code the import read, which stand over the class table
 * once the scanner has closed. [onImported] hears a person saved, and opens the
 * class table; a request sent or a pairing made opens its page of the pen pals ([openRoute]). Go to settings opens TigerSync's page with [navController], and on the way
 * back from it the pairing code shows again, but not a request's dialog, as on iOS.
 */
@Composable
internal fun ClassTableOverlays(
    sheets: ClassTableSheets,
    classTable: ClassTableViewModel,
    imports: ClassTableImportViewModel,
    signedIn: Boolean,
    navController: NavController,
    openRoute: (String) -> Unit,
    onImported: () -> Unit,
) {
    // What a build that cannot pair shares from the scanner, read again as the class table's courses load.
    val exportable by sheets.exportable.collectAsStateWithLifecycle()
    val shownCourses by classTable.courses.collectAsStateWithLifecycle()
    val semesters by classTable.availableSemesters.collectAsStateWithLifecycle()
    // Other terms load into the cache in the background, which the share terms read too.
    val coursesVersion by classTable.coursesVersion.collectAsStateWithLifecycle()

    ClassTableImportHost(
        viewModel = imports,
        onImported = onImported,
        onShare = sheets.scannerShare(exportable, signedIn, imports::end),
        refreshShare = classTable::refreshShareTerms,
        shareSource = Triple(shownCourses, semesters, coursesVersion),
    )
    val importSession by imports.session.collectAsStateWithLifecycle()
    ScannerShareSheet(
        shared = sheets.shareCode,
        importOpen = importSession != null,
        signedIn = signedIn,
        labelFor = classTable::displayLabel,
        onDismiss = { sheets.shareCode = null },
        onScan = imports::start,
    )
    val request by imports.pairing.collectAsStateWithLifecycle()
    // A dialog of a pairing code read, as a link opens one, stands in the code's place too.
    val requestShown = request?.let { it.step.collectAsStateWithLifecycle().value != null } == true
    PairingCode(sheets.codes, importOpen = importSession != null || requestShown, onScan = imports::start) {
        sheets.codes.tripStarted(navController.startSyncSettingsTrip())
    }
    EndsSyncSettingsTrip(navController, sheets.codes)
    request?.let { PairingRequest(it, imports, openRoute) { navController.openSettings(SettingsLink.CLOUD_SYNC) } }
}

/** The dialogs of [request], the pairing code the import read last ([ClassTableImportViewModel.pairing]). */
@Composable
private fun PairingRequest(
    request: PenPalRequestModel,
    imports: ClassTableImportViewModel,
    openRoute: (String) -> Unit,
    onOpenSyncSettings: () -> Unit,
) {
    key(request) {
        val step by request.step.collectAsStateWithLifecycle()
        LaunchedEffect(step) {
            val route = step?.endsAt
            if (route != null && imports.pairingEnded(request)) openRoute(route)
        }
        PenPalRequestPrompts(request) { answer ->
            // As the code sheet's: TigerSync's page opens in the dialog's place, unless a newer
            // pairing has taken it.
            if (imports.answerPairing(request, answer) && answer == PenPalAnswer.OpenSyncSettings) onOpenSyncSettings()
        }
    }
}

/** The page that shows what the request became, as on the iPhone; null while it goes on. */
private val PenPalRequestModel.Step.endsAt: String?
    get() = when (this) {
        PenPalRequestModel.Step.Sent -> PenPalRoutes.REQUESTS
        PenPalRequestModel.Step.Paired -> Screen.PenPals.route
        else -> null
    }

/**
 * The pairing code [codes] shows. An import opened over it, as a share link opens one, closes it,
 * as it closes the share sheet: it is no page's, and would stand over the import. So does a
 * pairing code's dialog, as a pairing link opens one ([importOpen] covers both).
 */
@Composable
private fun PairingCode(codes: PenPalCodeViewModel, importOpen: Boolean, onScan: () -> Unit, onOpenSyncSettings: () -> Unit) {
    val model by codes.model.collectAsStateWithLifecycle()
    val icon by codes.icon.collectAsStateWithLifecycle()
    val closes = model != null && importOpen
    LaunchedEffect(closes) { if (closes) codes.dismiss() }
    // Nor does one opened from TigerSync's page let the code come back after it.
    LaunchedEffect(importOpen) { if (importOpen) codes.tripStarted(null) }
    val shown = model?.takeUnless { closes } ?: return
    key(shown) {
        PenPalCodeSheet(
            model = shown,
            icon = icon,
            onDismiss = codes::dismiss,
            onScan = onScan,
            onOpenSyncSettings = onOpenSyncSettings,
            onSave = codes::savePicture,
        )
    }
}
