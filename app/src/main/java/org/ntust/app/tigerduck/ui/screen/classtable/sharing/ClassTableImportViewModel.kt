package org.ntust.app.tigerduck.ui.screen.classtable.sharing

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedCourseLookup
import org.ntust.app.tigerduck.data.sharing.QrCodeImageReader
import org.ntust.app.tigerduck.penpal.PenPalLink
import org.ntust.app.tigerduck.penpal.PenPalRequestModel
import org.ntust.app.tigerduck.penpal.PenPalRequests
import org.ntust.app.tigerduck.ui.screen.classtable.penpal.PenPalAnswer
import javax.inject.Inject

/**
 * The app's one class table import, which the class table's ⋯ menu and the Class Table tab's
 * menu both start, and the request a pairing code it reads starts ([pairing]). Held at the
 * activity, above the pages, so either can start it from any tab, and a rotation or a trip to the
 * background keeps both.
 */
@HiltViewModel
class ClassTableImportViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val store: ImportedClassTableStore,
    private val authService: AuthService,
    private val lookup: ImportedCourseLookup,
    private val sessions: AccountSessions,
    private val requests: PenPalRequests,
) : ViewModel() {
    private val _session = MutableStateFlow<ClassTableImportModel?>(null)

    /** The import under way, null while none is. */
    val session: StateFlow<ClassTableImportModel?> = _session.asStateFlow()

    private val _pairing = MutableStateFlow<PenPalRequestModel?>(null)

    /**
     * The pairing code a scan or a link read last, whose dialogs stand over the pages once the
     * import has closed, as iOS's alerts stand over the class table (ContentView.swift:38-57);
     * null once they are done with.
     */
    val pairing: StateFlow<PenPalRequestModel?> = _pairing.asStateFlow()

    init {
        // The prompts ask the store who is imported already.
        viewModelScope.launch { store.load() }
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            // A sign-out ends an import: it would save into the store the sign-out empties. It
            // ends a pairing too, whose sign-in has ended, so nothing is taken back.
            sessions.school.changes.collect { signedIn ->
                if (!signedIn) {
                    end()
                    endPairing()
                }
            }
        }
    }

    /**
     * Starts an import for whoever is signed in now, or for no one, as the tab's menu can start one
     * signed out; it saves nothing once someone signs out or in meanwhile.
     */
    fun start() {
        if (_session.value != null) return
        _session.value = newSession()
    }

    /**
     * Reads [text], the share code a link opened, as a scanned code: the same prompts, the
     * nickname, and nothing saved without the confirm step. Any web page or app can open such a
     * link. An import already open is replaced (decided for both apps): its code is dropped, and
     * this one is read in a new import, under whoever is signed in now. So is a pairing under way,
     * as iOS's link replaces it: a request waiting is taken back, unless the link is to the code it
     * reads. A pairing link's import hands its code to the request and is done with at once, so it
     * never opens.
     */
    fun openLink(text: String) {
        pendingLink?.cancel()
        val asOpened = sameSignIn({ authService.authState.value }, { authService.storedStudentId })
        pendingLink = viewModelScope.launch {
            val endPairing = { if (PenPalLink.code(text)?.let { _pairing.value?.reads(it) } != true) endPairing() }
            linkedImport(store, { _session.value }, { newSession(fromLink = true) }, text, asOpened, endPairing)
                ?.let { _session.value = it.takeUnless { opened -> opened.state.value.isFinished } }
        }
    }

    // The link that came last, until it is taken.
    private var arrived: (() -> Unit)? = null

    /**
     * Keeps [text], the share code a link carries, for the move to the class table to open
     * ([takeLink]): the page on screen may be asked first, as an editor with changes, and an answer
     * that keeps the user there imports nothing. Nor is it opened once someone signs out or in meanwhile.
     */
    fun linkArrived(text: String) {
        val asArrived = sameSignIn({ authService.authState.value }, { authService.storedStudentId })
        arrived = { if (asArrived()) openLink(text) }
    }

    /** What opens the link that came last, handed out once; null with none. */
    fun takeLink(): (() -> Unit)? = arrived.also { arrived = null }

    // A link still waiting for the store's first read; a sign-out calls it off with the import.
    private var pendingLink: Job? = null

    private fun newSession(fromLink: Boolean = false): ClassTableImportModel {
        lateinit var session: ClassTableImportModel
        session = ClassTableImportModel(
            store = store,
            signedInStudentId = { authService.storedStudentId },
            isCurrent = sameSignIn({ authService.authState.value }, { authService.storedStudentId }),
            lookup = lookup::courses,
            scope = viewModelScope,
            // A scanner's code only while it is the import open: a frame the camera read as the
            // scanner closed, or as a link took its place, starts nothing. A link's import reads
            // its one code before it is open.
            onPairing = { code -> if (fromLink || _session.value === session) openPairing(code) },
            fromLink = fromLink,
        )
        return session
    }

    /**
     * Reads [code], a pairing code a scan or a link gave, in a new request under whoever is signed
     * in now, in place of one under way, which is taken back if it waits. The code that request
     * reads already leaves it as it is: taken back, the code would be spent. The look runs on the
     * application's scope, as the request's answers do, past this view model.
     */
    @OptIn(StartsAccountWork::class)
    fun openPairing(code: String) {
        if (_pairing.value?.reads(code) == true) return
        endPairing()
        val request = requests.request { authService.authState.value }
        _pairing.value = request
        val signIn = sessions.school.current
        requests.scope.launch(start = CoroutineStart.UNDISPATCHED) { request.opened(code, signIn) }
    }

    /** Ends the pairing's dialogs: a request that waits is taken back. */
    fun endPairing() {
        _pairing.value?.cancel()
        _pairing.value = null
    }

    /**
     * What [answer] does to [request], the pairing whose dialog it came from (iOS
     * penPalRequestPrompts, PenPalPrompts.swift:142-155): false, and nothing, once a newer one has
     * taken its place. The invite runs on the application's scope, so a dialog closing does not call it off; it starts
     * at once, so a step's change is seen before this returns.
     */
    internal fun answerPairing(request: PenPalRequestModel, answer: PenPalAnswer): Boolean {
        if (request !== _pairing.value) return false
        when (answer) {
            PenPalAnswer.Invite -> requests.scope.launch(start = CoroutineStart.UNDISPATCHED) { request.invite() }
            // Go to settings leaves too: TigerSync's page opens in the dialog's place.
            PenPalAnswer.Cancel, is PenPalAnswer.Dismissed, PenPalAnswer.OpenSyncSettings -> endPairing()
        }
        return true
    }

    /** [request] is done with, sent or paired: whether its page opens, which a newer request's place forbids. */
    internal fun pairingEnded(request: PenPalRequestModel): Boolean {
        if (request !== _pairing.value) return false
        endPairing()
        return true
    }

    internal companion object {
        /**
         * A check that whoever was signed in when it was made, or no one, still is: an import
         * saves only then, as a sign-out empties the store and another account must not inherit it.
         */
        fun sameSignIn(signedIn: () -> Boolean, studentId: () -> String?): () -> Boolean {
            val startedAs = signedIn() to studentId()
            return { (signedIn() to studentId()) == startedAs }
        }

        /**
         * The import that reads [text], the share code a link opened: [next], in place of [open],
         * the import on screen if any. That one is called off as its Cancel does: its code and
         * prompt are dropped, and a lookup under way saves nothing, though a person already being
         * written still ends saved, which Cancel cannot stop either. Unlike a scan, the link's code
         * is never passed over for what was on screen.
         *
         * Waits for [store]'s first read: a link can start the app, and so this view model, before
         * it is done, and the prompts ask it who is imported already. Read sooner, a person the
         * store holds would get the new person's confirm step instead of the update prompt.
         */
        suspend fun linkedImport(
            store: ImportedClassTableStore,
            open: () -> ClassTableImportModel?,
            next: () -> ClassTableImportModel,
            text: String,
            stillCurrent: () -> Boolean = { true },
            /** Ends a pairing under way ([endPairing]), before the link's own code is read. */
            endPairing: () -> Unit = {},
        ): ClassTableImportModel? {
            store.load()
            // Signed out, or someone else signed in, while the store was read: the link is dropped,
            // as one held for a sign-in is at a sign-out.
            if (!stillCurrent()) return null
            open()?.cancel()
            endPairing()
            return next().also { it.linkOpened(text) }
        }
    }

    /**
     * [model] is done with, saved or its pairing code handed over: it closes, unless a link's import
     * has taken its place, and a link still waiting for the store goes on.
     */
    fun finished(model: ClassTableImportModel) {
        if (_session.value === model) _session.value = null
    }

    fun end() {
        pendingLink?.cancel()
        pendingLink = null
        _session.value?.cancel()
        _session.value = null
    }

    /**
     * A link opens another page over the import: it ends, as its Close does, unless the person is
     * being written ([ClassTableImportModel.staysForLink]). A share link still waiting goes either
     * way, as the link that came after it wins.
     */
    fun closeForLink() {
        if (_session.value?.staysForLink() != true) return end()
        pendingLink?.cancel()
        pendingLink = null
    }

    // An activity finishing leaves the pairing, as its Cancel does.
    override fun onCleared() = endPairing()

    /** Reads the QR codes in the picture the photo picker returned. */
    fun readPicture(uri: Uri) {
        _session.value?.readImage {
            withContext(Dispatchers.Default) { QrCodeImageReader.read(context, uri) }
        }
    }
}
