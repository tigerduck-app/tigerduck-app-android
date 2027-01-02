package org.ntust.app.tigerduck.ui.screen.announcements

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.BulletinReadStateStore
import org.ntust.app.tigerduck.data.BulletinRepository
import org.ntust.app.tigerduck.data.cache.BulletinCache
import org.ntust.app.tigerduck.demo.keepsEveryBody
import org.ntust.app.tigerduck.network.BulletinApiClient
import org.ntust.app.tigerduck.network.BulletinsNeedSessionException
import org.ntust.app.tigerduck.network.model.BulletinDetail
import org.ntust.app.tigerduck.network.model.BulletinSummary
import org.ntust.app.tigerduck.network.model.TaxonomyResponse
import javax.inject.Inject

@HiltViewModel
class AnnouncementDetailViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val api: BulletinApiClient,
    private val cache: BulletinCache,
    private val repository: BulletinRepository,
    private val readState: BulletinReadStateStore,
    private val sessions: AccountSessions,
) : ViewModel() {

    val bulletinId: Int = checkNotNull(savedState["id"])

    // The backend this page's bulletin is from, by [BulletinRepository.generation]: after an API
    // endpoint move the id names another backend's bulletin, so what this page fetched or read
    // for the old one is kept nowhere and shown no more.
    private val generation = repository.generation

    private fun isCurrent() = repository.generation == generation

    /** The school's sign-in as it is now, which a read of the feed goes under. */
    @OptIn(StartsAccountWork::class)
    private fun signInNow() = sessions.school.current

    /**
     * The list row's summary, read before this page's fetch puts the detail's own in its place:
     * the body's last fallback, after the detail's summary. See [BulletinBodyRenderer.bodyMarkdown].
     */
    val listSummary: String? = repository.summary(bulletinId)?.summary

    sealed interface State {
        /** No summary in cache yet — typically a deep-link cold open. */
        data class Loading(val taxonomy: TaxonomyResponse?) : State

        /** Have the list summary; body is still loading. Renders chrome instantly. */
        data class Partial(
            val summary: BulletinSummary,
            val taxonomy: TaxonomyResponse?,
        ) : State

        data class Loaded(val detail: BulletinDetail, val taxonomy: TaxonomyResponse?) : State
        data class Failed(
            val summary: BulletinSummary?,
            val taxonomy: TaxonomyResponse?,
        ) : State

        /**
         * The Play build signed out, which reads nothing, as the iPhone's: the feed goes with the
         * session alone. A bulletin notification opened signed out lands here too.
         */
        data object SignedOut : State

        /** F-Droid's read, refused for want of the session it never sends (plan Q3). */
        data object Unavailable : State
    }

    private val _state = MutableStateFlow<State>(State.Loading(null))
    val state: StateFlow<State> = _state.asStateFlow()

    // Declared ahead of init, which starts the first read: the sign-out's cancels that read.
    private var refreshJob: Job? = null

    // The visit's read of the disk's copy, which a sign-out ends too, and the page opened again
    // after a sign-out once the session is open; see [leftBySignOut].
    private var diskJob: Job? = null
    private var reopenJob: Job? = null

    init {
        // Signed out, the page says to sign in; a sign-in then loads it, as the list.
        sessions.school.changes.drop(1)
            .onEach { signedIn -> if (!signedIn) leftBySignOut() else if (_state.value == State.SignedOut) open() }
            .launchIn(viewModelScope)
        if (signedOut()) _state.value = State.SignedOut else open()
    }

    /** Whether the Play build is signed out, when it reads nothing; see [State.SignedOut]. */
    private fun signedOut() = api.feedsNeedSession && !sessions.school.isSignedIn

    /**
     * Every sign-out ends this visit, however soon the next sign-in follows: its reads are cancelled.
     * The Play build still signed out says to sign in, and the sign-in opens the page again.
     * Otherwise (signed in again before this heard of the sign-out, or F-Droid, which reads signed
     * out) the page opens again for whoever comes next once the sign-out's wipe opens the session.
     * The iPhone's page follows no sign-out: it keeps its bulletin and reads nothing again. This
     * one says to sign in while signed out, so a quick switch ends as a slow one does: read again
     * under the next sign-in, not left on the old visit.
     */
    private fun leftBySignOut() {
        refreshJob?.cancel()
        diskJob?.cancel()
        reopenJob?.cancel()
        if (signedOut()) {
            _state.value = State.SignedOut
            return
        }
        reopenJob = viewModelScope.launch {
            sessions.school.awaitOpen()
            open()
        }
    }

    /** The page as far as memory and the disk have it, then the read of the bulletin. */
    private fun open() {
        // Opening the detail page is the read signal — matches iOS's
        // `readState.markRead` in BulletinDetailView.task(id:).
        readState.markRead(bulletinId)
        // The sign-in this visit reads under: what it brings back once that has ended is not kept.
        val signIn = signInNow()

        val cachedTaxonomy = repository.taxonomy()
        val cachedDetail = repository.detail(bulletinId)
        val cachedSummary = repository.summary(bulletinId)

        _state.value = when {
            cachedDetail != null -> State.Loaded(cachedDetail, cachedTaxonomy)
            cachedSummary != null -> State.Partial(cachedSummary, cachedTaxonomy)
            else -> State.Loading(cachedTaxonomy)
        }

        // Disk fallback when the in-memory repo is empty (cold start, deep
        // link). Mirrors iOS DataCache.loadBulletinDetail — re-opens after a
        // process kill have no spinner at all.
        if (cachedDetail == null) {
            diskJob = viewModelScope.launch {
                val disk = cache.loadDetail(bulletinId) ?: return@launch
                if (!isCurrent() || !signIn.isCurrent || repository.detail(bulletinId) != null) return@launch
                repository.putDetail(disk)
                // Race note: this runs concurrently with refresh() below. The
                // `current is State.Loaded` guard yields to the network result
                // if it arrived first; if disk wins the race, refresh() will
                // still overwrite this with the fresher payload when it
                // resolves. Don't "fix" the early-return — the network must
                // always be allowed to win. A copy read past a sign-out
                // does not cover the page's prompt to sign in either.
                _state.update { current ->
                    if (current is State.Loaded || current == State.SignedOut) current
                    else State.Loaded(disk, repository.taxonomy())
                }
            }
        }

        if (cachedTaxonomy == null) {
            viewModelScope.launch {
                val tax = repository.getOrFetchTaxonomy {
                    runCatching { api.fetchTaxonomy(signIn) }.getOrNull()
                } ?: return@launch
                _state.update { current ->
                    when (current) {
                        is State.Loading -> current.copy(taxonomy = tax)
                        is State.Partial -> current.copy(taxonomy = tax)
                        is State.Loaded -> current.copy(taxonomy = tax)
                        is State.Failed -> current.copy(taxonomy = tax)
                        State.SignedOut, State.Unavailable -> current
                    }
                }
            }
        }

        refresh()
    }

    fun reload() {
        if (_state.value == State.SignedOut) {
            if (!signedOut()) open()
            return
        }
        if (_state.value is State.Failed || _state.value == State.Unavailable) {
            // Show a chrome-only state again so the body slot transitions back
            // to a loader/summary preview while we retry.
            val summary = repository.summary(bulletinId)
            _state.value = if (summary != null) {
                State.Partial(summary, repository.taxonomy())
            } else {
                State.Loading(repository.taxonomy())
            }
        }
        refresh()
    }

    private fun refresh() {
        refreshJob?.cancel()
        if (signedOut()) {
            _state.value = State.SignedOut
            return
        }
        val signIn = signInNow()
        refreshJob = viewModelScope.launch {
            try {
                val detail = api.fetchDetail(bulletinId, signIn)
                // Kept for this backend and this sign-in only: past a sign-out the wipe took the
                // copy, and the next sign-in reads again.
                val keeps = { isCurrent() && signIn.isCurrent }
                if (!keeps()) return@launch
                repository.putDetail(detail)
                cache.saveDetail(detail, keeps)
                // Asked again: the move or the sign-out may have come while the save waited.
                if (!keeps()) return@launch
                _state.update { State.Loaded(detail, repository.taxonomy()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: BulletinsNeedSessionException) {
                // A body on screen stays, as for any failure below.
                _state.update { current -> if (current is State.Loaded) current else State.Unavailable }
            } catch (e: Exception) {
                // A failure that lands after the cancel (a sign-out's) is still thrown here: it shows nothing.
                ensureActive()
                // The demo's fetch is always refused, sooner than the disk answers with the body.
                if (signIn.keepsEveryBody) diskJob?.join()
                _state.update { current ->
                    // Offline-first: when we already have a body on screen,
                    // suppress the failure so the user keeps reading. Only
                    // surface Failed if there's nothing rendered yet.
                    when (current) {
                        is State.Loaded -> current
                        else -> State.Failed(
                            summary = repository.summary(bulletinId),
                            taxonomy = repository.taxonomy(),
                        )
                    }
                }
            }
        }
    }
}
