package org.ntust.app.tigerduck.ui.screen.classtable.clubs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.clubs.ClubActivities
import org.ntust.app.tigerduck.clubs.ClubActivity
import org.ntust.app.tigerduck.clubs.ClubCard
import org.ntust.app.tigerduck.clubs.ClubColors
import org.ntust.app.tigerduck.clubs.ClubDirectory
import org.ntust.app.tigerduck.clubs.ClubDirectoryState
import org.ntust.app.tigerduck.clubs.ClubEdits
import org.ntust.app.tigerduck.clubs.ClubFeeds
import org.ntust.app.tigerduck.clubs.ClubOccurrence
import org.ntust.app.tigerduck.clubs.ClubStores
import org.ntust.app.tigerduck.clubs.ClubSubscriptions
import org.ntust.app.tigerduck.clubs.ClubSubscriptionsDocument
import org.ntust.app.tigerduck.clubs.SubscribedClub
import org.ntust.app.tigerduck.data.preferences.UiLanguageMonitor
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import org.ntust.app.tigerduck.ui.screen.classtable.ClassTableClubLayout
import org.ntust.app.tigerduck.ui.screen.classtable.ShownClassTable
import java.time.LocalDate
import javax.inject.Inject

/**
 * The class table's clubs: the subscribed clubs' activities in the week from today, by the weekday
 * whose column stands for their date, and the subscribe screen's list and edits. Each edit is made
 * under the sign-in as it is when the user makes it.
 *
 * The page opens on the main thread, so the stores are built off it as it opens ([ClubStores]), and
 * no club shows until they are in. What the page asks of a club it shows, its name or color, came
 * from them, so they are in by then.
 */
@HiltViewModel
class ClassTableClubsViewModel @Inject constructor(
    private val stores: ClubStores,
    private val edits: ClubEdits,
    private val feeds: ClubFeeds,
    private val sessions: AccountSessions,
    private val uiLanguage: UiLanguageMonitor,
) : ViewModel() {

    private class Stores(val subscriptions: ClubSubscriptions, val directory: ClubDirectory, val activities: ClubActivities)

    @Volatile
    private var ready: Stores? = null
    private val built = viewModelScope.async {
        Stores(stores.subscriptions(), stores.directory(), stores.activities()).also { ready = it }
    }

    private val today = TaipeiClock.minuteTicks().map { it.toLocalDate() }.distinctUntilChanged()

    init {
        // The class table's load: the ignores whose day has passed leave storage, as on the iPhone.
        @OptIn(StartsAccountWork::class)
        val signIn = sessions.school.current
        viewModelScope.launch { built.await().activities.dropPassedIgnores(signIn) }
    }

    /** The activities by weekday, 1 = Monday … 7 = Sunday, for the dates the columns stand for. */
    val week: StateFlow<Map<Int, List<ClubOccurrence>>> = flow {
        with(built.await()) {
            val names = directory::displayName
            emitAll(week(activities.activities, activities.ignored, subscriptions.document, directory.state, today, uiLanguage.changes, subscriptions::subscribed, names))
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /**
     * The clubs a pen pal's class table draws, by weekday as [week]: those [shown] shares
     * ([ShownClassTable.sharedClubs]), on the term clubs are drawn on alone, with the clubs they were
     * drawn for ([PenPalClubWeek.on]). Kept while the page collects it.
     */
    fun penPalWeek(shown: Flow<ShownClassTable>): StateFlow<PenPalClubWeek> = flow {
        with(built.await()) {
            emitAll(penPalWeek(activities.activities, shown, directory.state, today, uiLanguage.changes, directory::displayName))
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), PenPalClubWeek())

    val document: StateFlow<ClubSubscriptionsDocument> =
        flow { emitAll(built.await().subscriptions.document) }.stateIn(viewModelScope, SharingStarted.Eagerly, ClubSubscriptionsDocument())

    val directoryState: StateFlow<ClubDirectoryState> =
        flow { emitAll(built.await().directory.state) }.stateIn(viewModelScope, SharingStarted.Eagerly, ClubDirectoryState())

    fun displayName(club: ClubCard): String = ready?.directory?.displayName(club) ?: club.name

    fun search(query: String) = ClubDirectory.matching(query, directoryState.value.clubs)

    fun color(id: Int): Int = ready?.subscriptions?.color(id) ?: ClubColors.defaultColor(id)

    /** The directory, at the subscribe screen's opening: fetched only once its `max-age` is over. */
    suspend fun refreshDirectory() = stores.directory().refresh()

    /** The feeds, as the class table's own refresh fetches them, while the account has subscriptions. */
    @OptIn(StartsAccountWork::class)
    fun refreshFeeds() {
        val signIn = sessions.school.current
        viewModelScope.launch { feeds.refresh(signIn) }
    }

    @OptIn(StartsAccountWork::class)
    fun subscribe(id: Int) = edits.subscribe(id, sessions.school.current)

    @OptIn(StartsAccountWork::class)
    fun unsubscribe(id: Int) = edits.unsubscribe(id, sessions.school.current)

    /** Ignores [occurrence] on its day, or stops, from its block's menu; on this device alone. */
    @OptIn(StartsAccountWork::class)
    fun setIgnored(ignore: Boolean, occurrence: ClubOccurrence) {
        val signIn = sessions.school.current
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { built.await().activities.setIgnored(ignore, occurrence, signIn) }
    }

    /** [ids] is the subscribed clubs in their new order. */
    @OptIn(StartsAccountWork::class)
    fun reorder(ids: List<Int>) = edits.reorder(ids, sessions.school.current)

    @OptIn(StartsAccountWork::class)
    fun setColor(id: Int, color: Int) = edits.setColor(color, id, sessions.school.current)

    companion object {
        /**
         * The week's occurrences, rebuilt on each input. The ViewModel outlives the Activity a language
         * switch recreates, so [language] (`UiLanguageMonitor.changes`) is an input too: the clubs' names
         * are read through [name] again on it.
         */
        internal fun week(
            feed: Flow<List<ClubActivity>>,
            ignored: Flow<Map<Int, String>>,
            document: Flow<ClubSubscriptionsDocument>,
            clubs: Flow<ClubDirectoryState>,
            today: Flow<LocalDate>,
            language: Flow<Unit>,
            subscribed: (ClubSubscriptionsDocument) -> List<SubscribedClub>,
            name: (ClubCard) -> String,
        ): Flow<Map<Int, List<ClubOccurrence>>> = combine(
            combine(feed, ignored, ::Pair), document, clubs, today, language.onStart { emit(Unit) },
        ) { (activities, ignores), doc, directory, day, _ ->
            val names = directory.clubs.associate { it.id to name(it) }
            val applying = ClubActivities.unpassed(ignores, day)
            val shown = ClubActivities.occurrences(activities, ClassTableClubLayout.weekDays(day), subscribed(doc), names, applying)
            ClassTableClubLayout.byWeekday(shown, day)
        }

        /**
         * A pen pal's week, rebuilt on each input as [week] is: the clubs [shown] shares, in their
         * order and colors, none ignored, for the ignores are the user's own (iOS
         * ClubActivities.occurrences(on:of:)).
         */
        internal fun penPalWeek(
            feed: Flow<List<ClubActivity>>,
            shown: Flow<ShownClassTable>,
            clubs: Flow<ClubDirectoryState>,
            today: Flow<LocalDate>,
            language: Flow<Unit>,
            name: (ClubCard) -> String,
        ): Flow<PenPalClubWeek> = combine(
            feed, shown.map { it.sharedClubs }.distinctUntilChanged(), clubs, today, language.onStart { emit(Unit) },
        ) { activities, shared, directory, day, _ ->
            if (shared.isEmpty()) return@combine PenPalClubWeek(shared)
            val names = directory.clubs.associate { it.id to name(it) }
            val occurrences = ClubActivities.occurrences(activities, ClassTableClubLayout.weekDays(day), shared, names, ignored = emptyMap())
            PenPalClubWeek(shared, ClassTableClubLayout.byWeekday(occurrences, day))
        }
    }
}

/**
 * A pen pal's [week] ([ClassTableClubsViewModel.penPalWeek]), and the clubs [shared] it was drawn
 * for. The page collects it apart from the class table it draws, which can move to someone else
 * or another term first.
 */
data class PenPalClubWeek(
    val shared: List<SubscribedClub> = emptyList(),
    val week: Map<Int, List<ClubOccurrence>> = emptyMap(),
) {
    /** [week] on [shown], or none while [shown] shares other clubs than it was drawn for: not yet followed. */
    fun on(shown: ShownClassTable): Map<Int, List<ClubOccurrence>> = if (shown.sharedClubs == shared) week else emptyMap()
}
