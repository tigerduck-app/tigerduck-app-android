package org.ntust.app.tigerduck.ui.screen.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.clubs.ClubActivities
import org.ntust.app.tigerduck.clubs.ClubDirectory
import org.ntust.app.tigerduck.clubs.ClubOccurrence
import org.ntust.app.tigerduck.clubs.ClubStores
import org.ntust.app.tigerduck.clubs.ClubSubscriptions
import org.ntust.app.tigerduck.data.preferences.UiLanguageMonitor
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import java.time.LocalDate
import java.util.Date
import javax.inject.Inject

/** What Home's time machine reads of the clubs: the subscribed clubs' activities, and when they change. */
interface HomeClubs {
    /** The activities on [days] (`yyyy-MM-dd`), with the colors, ranks and names as they are now. */
    fun occurrences(days: Set<String>): List<ClubOccurrence>

    /** Emits at the start and each time what [occurrences] answers may have changed. */
    val changes: Flow<Unit>

    /** Emits when the school account signed out or in, whose clubs and details are not the next one's. */
    val accountChanges: Flow<Unit> get() = emptyFlow()

    /** The activities on the [radius] days before and after [center]'s Taipei day. */
    fun around(center: Date, radius: Int): List<ClubOccurrence> = occurrences(days(center, -radius..radius))

    /** Whether there is an activity on [now]'s Taipei day or the [radius] days after it. */
    fun hasActivities(now: Date, radius: Int): Boolean = occurrences(days(now, 0..radius)).isNotEmpty()

    private fun days(center: Date, offsets: IntRange): Set<String> {
        val day = center.toInstant().atZone(TaipeiClock.zone).toLocalDate()
        return offsets.mapTo(HashSet()) { day.plusDays(it.toLong()).toString() }
    }

    companion object {
        /** No clubs. */
        val None: HomeClubs = object : HomeClubs {
            override fun occurrences(days: Set<String>) = emptyList<ClubOccurrence>()
            override val changes: Flow<Unit> = emptyFlow()
        }
    }
}

/**
 * The feed filtered to the subscribed clubs, the class table's way ([ClubActivities.occurrences]),
 * less the activities the student ignores, as the iPhone's time machine leaves them out; an ignore
 * whose day has passed no longer counts ([ClubActivities.ignoredNow]). A change of the feed, the
 * ignores, the subscriptions (which carry the colors and ranks), the directory (the names), the
 * interface's [language] or Taipei's day, which ends the ignores of the day before, is a change.
 */
class FeedHomeClubs(
    private val activities: ClubActivities,
    private val subscriptions: ClubSubscriptions,
    private val directory: ClubDirectory,
    language: Flow<Unit>,
    /** The school account's [AccountSession.changes][org.ntust.app.tigerduck.auth.session.AccountSession.changes]. */
    account: Flow<Boolean> = emptyFlow(),
    /** Taipei's day, which ends the ignores of the day before. */
    days: Flow<LocalDate> = TaipeiClock.minuteTicks().map { it.toLocalDate() }.distinctUntilChanged(),
) : HomeClubs {
    override val accountChanges: Flow<Unit> = account.map { }

    override fun occurrences(days: Set<String>): List<ClubOccurrence> {
        val names = directory.state.value.clubs.associate { it.id to directory.displayName(it) }
        return ClubActivities.occurrences(activities.activities.value, days, subscriptions.subscribed(), names, activities.ignoredNow())
            .filterNot { it.isIgnored }
    }

    override val changes: Flow<Unit> = combine(
        combine(activities.activities, activities.ignored, ::Pair), subscriptions.document, directory.state,
        language.onStart { emit(Unit) }, days,
    ) { _, _, _, _, _ -> }
}

/**
 * The clubs [build] makes on [scope], once, as this is made, and none until then: [build] waits for
 * the stores. [changes] emits once they are in, as at the start of every collection, so the time
 * machine draws them then.
 */
internal class LateHomeClubs(scope: CoroutineScope, build: suspend () -> HomeClubs) : HomeClubs {
    @Volatile
    private var built: HomeClubs? = null
    private val ready = scope.async { build().also { built = it } }

    override fun occurrences(days: Set<String>): List<ClubOccurrence> = built?.occurrences(days).orEmpty()

    override val changes: Flow<Unit> = flow { emitAll(ready.await().changes) }

    override val accountChanges: Flow<Unit> = flow { emitAll(ready.await().accountChanges) }
}

/**
 * Home's clubs from [stores], which are built off the thread that makes them ([ClubStores]): Home
 * opens on the main thread, and its first frame waits for none of them.
 */
internal fun storeHomeClubs(scope: CoroutineScope, stores: ClubStores, language: Flow<Unit>, account: Flow<Boolean>): HomeClubs =
    LateHomeClubs(scope) { FeedHomeClubs(stores.activities(), stores.subscriptions(), stores.directory(), language, account) }

/** Holds [clubs] across the Activity a language switch recreates. */
@HiltViewModel
class HomeClubsViewModel @Inject constructor(
    stores: ClubStores,
    uiLanguage: UiLanguageMonitor,
    sessions: AccountSessions,
) : ViewModel() {
    val clubs: HomeClubs = storeHomeClubs(viewModelScope, stores, uiLanguage.changes, sessions.school.changes)
}

/**
 * Home's time machine, rebuilt as the clubs change while Home is shown, whether or not the section
 * is: Home draws the section when a club has an activity out of term.
 */
@Composable
fun rememberTimeSliderViewModel(): TimeSliderViewModel {
    val clubs = hiltViewModel<HomeClubsViewModel>().clubs
    val slider = remember(clubs) { TimeSliderViewModel(clubs) }
    LaunchedEffect(slider) { slider.followClubs() }
    return slider
}
