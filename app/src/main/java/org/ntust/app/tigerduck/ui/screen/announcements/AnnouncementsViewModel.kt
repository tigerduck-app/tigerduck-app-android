package org.ntust.app.tigerduck.ui.screen.announcements

import android.os.SystemClock
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.util.AppReturns
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.BulletinReadStateStore
import org.ntust.app.tigerduck.data.BulletinRepository
import org.ntust.app.tigerduck.data.RefreshPolicy
import org.ntust.app.tigerduck.data.cache.BulletinCache
import org.ntust.app.tigerduck.notification.SyncSource
import org.ntust.app.tigerduck.network.isOffline
import org.ntust.app.tigerduck.network.BulletinApiClient
import org.ntust.app.tigerduck.network.BulletinsNeedSessionException
import org.ntust.app.tigerduck.network.model.BulletinSummary
import org.ntust.app.tigerduck.network.model.TaxonomyResponse
import org.ntust.app.tigerduck.util.logSummary
import javax.inject.Inject

/**
 * Drives AnnouncementsScreen. Ports BulletinsViewModel.swift faithfully:
 * disk-cache seed → network refresh → background prefetch chain → filter
 * intersection. Sort key is `(postedAt DESC, id DESC)` so server pages and
 * cached items merge cleanly without duplicates or pinned-post jumps.
 */
@HiltViewModel
class AnnouncementsViewModel @Inject constructor(
    private val savedState: SavedStateHandle,
    private val api: BulletinApiClient,
    private val cache: BulletinCache,
    private val repository: BulletinRepository,
    private val readState: BulletinReadStateStore,
    private val sessions: AccountSessions,
    appReturns: AppReturns,
) : ViewModel() {

    sealed interface LoadState {
        data object Idle : LoadState
        data object Loading : LoadState
        data object Loaded : LoadState
        data class Failed(val offline: Boolean) : LoadState

        /** The Play build signed out: the feed is read with the session alone, so nothing is asked. */
        data object SignedOut : LoadState

        /** F-Droid's reads, refused for want of the session it never sends ([BulletinsNeedSessionException]). */
        data object Unavailable : LoadState
    }

    data class State(
        val items: List<BulletinSummary> = emptyList(),
        val filtered: List<BulletinSummary> = emptyList(),
        val loadState: LoadState = LoadState.Idle,
        val isPaginating: Boolean = false,
        val hasMore: Boolean = true,
        val taxonomy: TaxonomyResponse? = null,
        val selectedOrgs: Set<String> = emptySet(),
        val selectedTags: Set<String> = emptySet(),
        val searchText: String = "",
        val showDeleted: Boolean = false,
        val unreadOnly: Boolean = false,
        val readIds: Set<Int> = emptySet(),
        /**
         * [filtered] minus already-read items when [unreadOnly] is on. Stored
         * (not computed) so Compose recompositions triggered by frequent
         * readIds ticks don't re-run the filter pass on every read.
         */
        val displayed: List<BulletinSummary> = emptyList(),
        /** For the sync dot's "Last synced" row; see [BulletinCache.loadFetchedAt]. */
        val syncedAtMs: Long = 0L,
        /** An older page failed to load, so a search of the older bulletins stopped short. */
        val olderFailed: Boolean = false,
    ) {
        /** The feed is not the page's to read now, signed out or refused, so no filter shows either. */
        val feedClosed: Boolean
            get() = loadState == LoadState.SignedOut || loadState == LoadState.Unavailable

        val hasUnread: Boolean
            get() = filtered.any { it.id !in readIds }

        /** A department, category or search narrows the list, so an empty one has hidden bulletins. */
        val hasActiveFilter: Boolean
            get() = selectedOrgs.isNotEmpty() || selectedTags.isNotEmpty() || searchText.isNotBlank()
    }

    private val _state = MutableStateFlow(
        // A return visit finds the department list in memory, so the chips are
        // there from the first frame, with whatever this entry saved; a first
        // visit waits for fetchTaxonomyOnce(). A new entry has nothing saved,
        // so its filters start empty.
        repository.taxonomy().let {
            State(taxonomy = it, selectedOrgs = savedOrgs(it), selectedTags = savedTags(it))
        }
    )
    val state: StateFlow<State> = _state.asStateFlow()

    /**
     * Counts the searches cleared on the app's return ([BULLETIN_SEARCH_RESET_MS]), for the screen
     * to drop the search field's focus along with its text.
     */
    private val _searchResets = MutableStateFlow(0)
    val searchResets: StateFlow<Int> = _searchResets.asStateFlow()

    init {
        readState.readIds
            .onEach { ids ->
                _state.update { withDisplayed(it.copy(readIds = ids)) }
                // Read marks empty an unread-only list, whose older bulletins may be unread still.
                if (_state.value.unreadOnly) searchOlder()
            }
            .launchIn(viewModelScope)
        // A search left behind for more than five minutes in the background is cleared, so coming
        // back later does not open on a stale filtered list; a quick switch to another app keeps
        // it. The whole app's coming and going, not the list screen's: the app can be left from a
        // bulletin's own page, where the list is not on screen to notice.
        appReturns.returns
            .onEach { away ->
                if (bulletinSearchResets(away) && _state.value.searchText.isNotEmpty()) {
                    setSearch("")
                    _searchResets.update { it + 1 }
                }
            }
            .launchIn(viewModelScope)
        // Signed out, the list says to sign in; a sign-in loads the list it holds then (load() says).
        sessions.school.changes.drop(1)
            .onEach { signedIn -> if (!signedIn) signedOut() else load() }
            .launchIn(viewModelScope)
    }

    // Main-thread-only: read/written from coroutines launched on
    // viewModelScope, which inherits Dispatchers.Main.immediate. Do not
    // touch from a non-Main dispatcher without adding synchronisation.
    // None once the list it goes on from ([loadedFor]'s) is let go of: it is that one's backend's word.
    private var nextCursor: Int? = null
        get() = field?.takeIf { loadedFor?.let(::keeps) == true }
    private var inflight: Job? = null
    private var older = OlderBulletins()
    private var olderWalk: Job? = null
    /** The walk whose request for a page is out. */
    private var askingWalk: Job? = null
    /** Older pages are on screen that the cache does not hold yet. */
    private var unsavedOlder = false
    private var hasLoaded = false
    /** Whose list is held, or the last one was. */
    private var loadedFor: ListOwner? = null

    fun load() {
        letGoOfOldList()
        if (hasLoaded || signedOut()) return
        hasLoaded = true
        val owner = listOwner()
        loadedFor = owner
        viewModelScope.launch {
            val cached = cache.load()
            val fetchedAt = cache.loadFetchedAt()
            // Read for a list let go of meanwhile: the old account's or backend's.
            if (droppedAfterLetGo(owner)) return@launch
            _state.update { it.copy(syncedAtMs = fetchedAt) }
            if (cached.isNotEmpty()) {
                repository.putSummaries(cached)
                _state.update { applyFilters(it.copy(items = sortedUnique(cached))) }
            }
            // This view model is rebuilt on every visit, so each visit used
            // to refetch the first page and prefetch five more behind it,
            // only to replace the cached list with the same list. A return
            // the policy does not fetch for keeps what the last refresh
            // saved, and picks the cursor up where it stopped.
            val session = repository.listSession(_state.value.showDeleted)
            val policy = AnnouncementsRefreshPolicy
            val fetch = when {
                // Nothing to show: there is no list to keep.
                cached.isEmpty() -> true
                // The first visit since the app started.
                session == null -> policy.onLaunch
                else -> policy.onRevisit && RefreshPolicy.hasPassed(
                    session.fetchedAtMs, SystemClock.elapsedRealtime(), policy.minInterval,
                )
            }
            if (fetch) {
                refresh()
            } else {
                // Without a session (a policy that skips the launch) there is
                // no cursor either, so the cached list does not page on until
                // a pull.
                nextCursor = session?.nextCursor
                _state.update {
                    it.copy(loadState = LoadState.Loaded, hasMore = session?.nextCursor != null)
                }
                searchOlder()
            }
            launch {
                try {
                    fetchTaxonomyOnce(owner.signIn)
                } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Taxonomy is decorative (org/tag labels); the list works
                    // without it. Still log — a permanently failing taxonomy
                    // endpoint would otherwise be invisible.
                    android.util.Log.w("AnnouncementsVM", "Taxonomy fetch failed: ${e.logSummary()}")
                }
            }
        }
    }

    private suspend fun fetchTaxonomyOnce(signIn: SignIn) {
        if (_state.value.taxonomy != null) return
        val tax = repository.getOrFetchTaxonomy {
            runCatching { api.fetchTaxonomy(signIn) }.getOrNull()
        } ?: return
        _state.update {
            applyFilters(it.copy(taxonomy = tax, selectedOrgs = savedOrgs(tax), selectedTags = savedTags(tax)))
        }
        searchOlder()
    }

    /**
     * The departments this back-stack entry has selected, from [savedState]: a
     * selection belongs to the visit that made it, and when Android kills the
     * process while a bulletin is open, Back arrives in a recreated view model
     * that would otherwise start empty. None until the department list has
     * loaded, and only those it still lists — a filter with no chip on screen
     * to show it or turn it off is what this keeps out. A new entry has nothing
     * saved; its filters start empty, as the Remember bulletin filters option
     * once stopped doing (#376).
     */
    private fun savedOrgs(taxonomy: TaxonomyResponse?): Set<String> =
        savedState.ids(KEY_SELECTED_ORGS, taxonomy?.orgs?.map { it.id })

    /** The categories this entry has selected; see [savedOrgs]. */
    private fun savedTags(taxonomy: TaxonomyResponse?): Set<String> =
        savedState.ids(KEY_SELECTED_TAGS, taxonomy?.tags?.map { it.id })

    fun refresh() {
        // The demo account's bulletins are the ones its sign-in cached, and
        // DemoModeInterceptor refuses the fetch: the cached list is the loaded
        // one, with no page behind it, rather than a refresh that can only fail.
        if (sessions.school.isDemo) {
            _state.update { it.copy(loadState = LoadState.Loaded, hasMore = false) }
            return
        }
        if (signedOut()) return
        letGoOfOldList()
        inflight?.cancel()
        olderWalk?.cancel()
        nextCursor = null
        inflight = viewModelScope.launch {
            // Capture before any suspend so a concurrent toggle of showDeleted
            // can't desync the fetch filter from the UI state.
            val includeDeleted = _state.value.showDeleted
            _state.update { it.copy(loadState = LoadState.Loading, isPaginating = false, olderFailed = false) }
            // The school account and backend as they are now; a page that arrives for another is dropped.
            val owner = listOwner()
            loadedFor = owner
            try {
                val response = api.fetchList(
                    owner.signIn,
                    cursor = null,
                    includeDeleted = includeDeleted,
                )
                // Defend against a cancelled launch resuming past the network
                // call: writing nextCursor / items here would overwrite the
                // newer refresh that triggered our cancellation.
                coroutineContext.ensureActive()
                if (droppedAfterLetGo(owner)) return@launch
                // Wall clock, for the "Last synced" row and across restarts, unlike elapsedRealtime below.
                val fetchedAt = System.currentTimeMillis()
                val merged = sortedUnique(_state.value.items + response.items)
                nextCursor = response.nextCursor
                repository.putSummaries(merged)
                _state.update {
                    applyFilters(
                        it.copy(
                            items = merged,
                            loadState = LoadState.Loaded,
                            hasMore = response.nextCursor != null,
                            syncedAtMs = fetchedAt,
                        )
                    )
                }
                older.onRefreshed()
                // Before the save: a search with no match yet is still looking.
                showAwaited()
                if (!saveUnlessLetGo(merged, fetchedAt, owner)) return@launch
                repository.listRefreshed(
                    SystemClock.elapsedRealtime(), includeDeleted, response.nextCursor,
                )
                // Only prune when the cursor chain is exhausted — pruning on the
                // first page would drop read-IDs for older bulletins not yet
                // fetched (e.g., after Auto Backup restore on reinstall).
                if (response.nextCursor == null) {
                    val ids = merged.map { it.id }
                    readState.prune(ids)
                    cache.pruneDetails(ids.toSet())
                } else {
                    walkOlder(OlderBulletins.PAGE_REST_MS)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: BulletinsNeedSessionException) {
                // A refusal that lands after the cancel (a newer refresh's) closes nothing.
                coroutineContext.ensureActive()
                if (!droppedAfterLetGo(owner)) unavailable(owner)
            } catch (e: Exception) {
                // A failure that lands after the cancel (a sign-out's) is still thrown here: it shows nothing.
                coroutineContext.ensureActive()
                // Allow load() to retry on next screen entry if there's no cached data to fall back on.
                if (_state.value.items.isEmpty()) hasLoaded = false
                _state.update { it.copy(loadState = LoadState.Failed(isOffline(e)), isPaginating = false) }
            }
        }
    }

    /**
     * Loads older pages after [pause], one at a time, while [older] wants them. A walk whose request
     * is out goes on by itself and sees what is wanted now when its page lands, so no page is asked
     * for twice; one that is only waiting starts over.
     *
     * refresh() cancels it first, but a coroutine suspended in the OkHttp call hears of that only as
     * the network returns: the ensureActive() before each write keeps it from clobbering newer state.
     */
    private fun walkOlder(pause: Long) {
        showAwaited()
        if (askingWalk?.isActive == true) return
        olderWalk?.cancel()
        olderWalk = viewModelScope.launch {
            val owner = loadedFor ?: return@launch
            val includeDeleted = _state.value.showDeleted
            if (pause > 0) delay(pause)
            do {
                var landed = false
                while (older.wanted(_state.value)) {
                    val cursor = nextCursor ?: break
                    if (landed) delay(OlderBulletins.PAGE_REST_MS)
                    if (!olderPage(cursor, includeDeleted, owner)) return@launch
                    landed = true
                }
                // Once as the walk settles, rather than rewriting summaries.json on every page.
                if (!saveOlder(includeDeleted, owner)) return@launch
                // The search may have changed while the list was written.
            } while (nextCursor != null && older.wanted(_state.value))
        }
    }

    /** Loads the page at [cursor]; false when the list was let go of or the feed closed. A failure ends the walk. */
    private suspend fun olderPage(cursor: Int, includeDeleted: Boolean, owner: ListOwner): Boolean {
        val walk = currentCoroutineContext()[Job]
        askingWalk = walk
        try {
            val response = api.fetchList(owner.signIn, cursor = cursor, includeDeleted = includeDeleted)
            currentCoroutineContext().ensureActive()
            if (droppedAfterLetGo(owner)) return false
            val merged = sortedUnique(_state.value.items + response.items)
            nextCursor = response.nextCursor
            unsavedOlder = true
            repository.putSummaries(merged)
            _state.update { applyFilters(it.copy(items = merged, hasMore = response.nextCursor != null)) }
            older.onPage()
        } catch (e: CancellationException) {
            throw e
        } catch (_: BulletinsNeedSessionException) {
            // As the first page's refusal, so nothing asks for the refused page again.
            currentCoroutineContext().ensureActive()
            if (!droppedAfterLetGo(owner)) unavailable(owner)
            return false
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            older.onFailed()
            _state.update { it.copy(olderFailed = true) }
        } finally {
            if (askingWalk === walk) askingWalk = null
        }
        showAwaited()
        return true
    }

    /** Saves what the walk loaded, then moves the list's cursor on; false when the list was let go of. */
    private suspend fun saveOlder(includeDeleted: Boolean, owner: ListOwner): Boolean {
        if (!unsavedOlder) return true
        val items = _state.value.items
        val reached = nextCursor
        if (!saveUnlessLetGo(items, null, owner)) return false
        unsavedOlder = false
        repository.listAdvanced(includeDeleted, reached)
        if (reached == null) {
            val ids = items.map { it.id }
            readState.prune(ids)
            cache.pruneDetails(ids.toSet())
        }
        return true
    }

    /** The failed list's Retry: on from the older page that failed, or the first page again. */
    fun retry() {
        if (!_state.value.olderFailed || nextCursor == null) return refresh()
        older.onRetried()
        _state.update { it.copy(olderFailed = false) }
        walkOlder(pause = 0)
    }

    private fun showAwaited() = _state.update { it.copy(isPaginating = nextCursor != null && older.awaited(it)) }

    /** A changed search or filter: looks for its matches in older pages too, while there are few ([OlderBulletins]). */
    private fun searchOlder() {
        older.onNarrowed()
        _state.update { it.copy(olderFailed = false) }
        if (nextCursor != null && older.awaited(_state.value)) walkOlder(OlderBulletins.TYPING_REST_MS) else showAwaited()
    }

    /**
     * Asks for the next page once the list has been scrolled within five bulletins of the end.
     *
     * Takes the id rather than the bulletin, because the id is what the caller can be sure of:
     * it is the list item's key, and so survives anything the screen puts above the bulletins.
     */
    fun loadMoreIfNeeded(lastVisibleId: Int) {
        val s = _state.value
        if (!s.hasMore || s.isPaginating || nextCursor == null) return
        if (s.displayed.takeLast(5).any { it.id == lastVisibleId }) loadMore()
    }

    /** The next older page, asked for by hand: a search that rested goes on past it. */
    fun loadMore() {
        older.onMoreAsked(_state.value.displayed.size)
        _state.update { it.copy(olderFailed = false) }
        walkOlder(pause = 0)
    }

    /**
     * Whose list a fetch is for: the school's sign-in, and the backend, by
     * [BulletinRepository.generation], which each move of the API endpoint to another backend moves,
     * there and back again too. A school sign-out and an endpoint move each let go of the cached
     * list and its date ([org.ntust.app.tigerduck.auth.session.SignOutPlans], `EndpointChange`).
     */
    private data class ListOwner(val signIn: SignIn, val generation: Int)

    @OptIn(StartsAccountWork::class)
    private fun listOwner() = ListOwner(sessions.school.current, repository.generation)

    /** Whether the list [owner] read is still the one kept: no sign-out and no endpoint move since. */
    private fun keeps(owner: ListOwner) = owner.signIn.isCurrent && repository.generation == owner.generation

    /**
     * After an endpoint move: the departments and categories, and the ones this entry selected,
     * were the old backend's, whose ids the new one need not share. A selection left on would
     * hide every bulletin of the new backend.
     */
    private fun forgetTaxonomy() {
        savedState.remove<Array<String>>(KEY_SELECTED_ORGS)
        savedState.remove<Array<String>>(KEY_SELECTED_TAGS)
        _state.update { applyFilters(it.copy(taxonomy = null, selectedOrgs = emptySet(), selectedTags = emptySet())) }
    }

    // For a list held since a sign-out or an endpoint move, as the page is back or pulled: this view
    // model outlives a tab switch when its tab is the first, which never leaves the back stack.
    private fun letGoOfOldList() {
        val held = loadedFor ?: return
        if (held.generation != repository.generation) forgetTaxonomy()
        if (!keeps(held)) startOver()
    }

    /**
     * Whether the list [owner] read has been let go of since, before a fetch: by a school
     * sign-out, or by an API endpoint move. A page that arrives after it would write the list
     * back -- the departing student's list would be the next one's first paint, and the old
     * backend's rows would take the new backend's by id. Bulletins are public, but the sign-out
     * is still where the list is let go of. So the page is dropped and the list starts over: the
     * next visit reads the cleared cache, then the feed, as on the iPhone. The write to the cache
     * that follows a page let through asks again, under the cache's lock; see [saveUnlessLetGo].
     */
    private fun droppedAfterLetGo(owner: ListOwner): Boolean {
        if (keeps(owner)) return false
        if (!signedOut()) startOver()
        return true
    }

    /**
     * Writes the list, and its date when given, unless it has been let go of since [owner] was
     * read -- asked under the cache's lock, which the sign-out's and the endpoint move's clear
     * take too, and both move what [keeps] reads before they start it: the check
     * [droppedAfterLetGo] made a moment earlier cannot be overtaken between it and the write.
     * Refused, the list starts over as there.
     */
    private suspend fun saveUnlessLetGo(items: List<BulletinSummary>, fetchedAt: Long?, owner: ListOwner): Boolean {
        // Asked again once the save is back: a list let go of while it was written is cleared
        // after it, and what follows the save -- the list session, the pruning, the walk through
        // older pages -- would act on the old list.
        if (cache.saveIf(items, fetchedAt) { keeps(owner) } && keeps(owner)) return true
        if (!signedOut()) startOver()
        return false
    }

    /**
     * Back to before the first visit: nothing in memory, and [load] seeds from the cache again. The
     * page shows [loadState] meanwhile: a closed feed's, or nothing yet.
     */
    private fun startOver(loadState: LoadState = LoadState.Idle) {
        olderWalk?.cancel()
        older = OlderBulletins()
        nextCursor = null
        hasLoaded = false
        _state.update {
            applyFilters(
                it.copy(items = emptyList(), loadState = loadState, isPaginating = false, olderFailed = false, hasMore = true, syncedAtMs = 0L)
            )
        }
    }

    /**
     * Whether the Play build is signed out, when it reads nothing, as the iPhone's: the feed goes
     * with the session alone. The list then says to sign in, and the next visit or the sign-in asks.
     */
    private fun signedOut(): Boolean {
        if (!api.feedsNeedSession || sessions.school.isSignedIn) return false
        inflight?.cancel()
        startOver(LoadState.SignedOut)
        return true
    }

    /**
     * F-Droid's reads refused for want of the session it never sends: the list says the feed is not
     * available at once, so no scroll asks again, and the cached one goes with its date, so no visit
     * paints it first. Plan Q3. The clear runs past [startOver]'s cancel of a later page's job, which
     * is the one running this then.
     */
    private suspend fun unavailable(owner: ListOwner) {
        startOver(LoadState.Unavailable)
        withContext(NonCancellable) { cache.saveIf(emptyList(), 0L) { keeps(owner) } }
    }

    fun setOrgFilter(orgs: Set<String>) {
        savedState[KEY_SELECTED_ORGS] = orgs.toTypedArray()
        _state.update { applyFilters(it.copy(selectedOrgs = orgs)) }
        searchOlder()
    }

    fun setTagFilter(tags: Set<String>) {
        savedState[KEY_SELECTED_TAGS] = tags.toTypedArray()
        _state.update { applyFilters(it.copy(selectedTags = tags)) }
        searchOlder()
    }

    fun setSearch(text: String) {
        _state.update { applyFilters(it.copy(searchText = text)) }
        searchOlder()
    }

    fun setUnreadOnly(value: Boolean) {
        _state.update { withDisplayed(it.copy(unreadOnly = value)) }
        searchOlder()
    }

    fun setShowDeleted(value: Boolean) {
        if (_state.value.showDeleted == value) return
        _state.update { applyFilters(it.copy(showDeleted = value)) }
        refresh()
    }

    fun toggleRead(id: Int) = readState.toggleRead(id)

    fun markAllRead() {
        val visibleIds = _state.value.filtered.map { it.id }
        readState.markAllRead(visibleIds)
    }

    private companion object {
        /** [SavedStateHandle] keys: the ids selected on this back-stack entry, as string arrays. */
        const val KEY_SELECTED_ORGS = "selectedOrgs"
        const val KEY_SELECTED_TAGS = "selectedTags"
    }
}
