package org.ntust.app.tigerduck.penpal

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.clubs.ClubFeeds
import org.ntust.app.tigerduck.data.preferences.UiLanguageMonitor
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.demo.DemoPenPals
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.push.PushRegistrationService
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.SyncPolicies
import org.ntust.app.tigerduck.sync.SyncPolicy
import org.ntust.app.tigerduck.sync.changes
import javax.inject.Inject
import javax.inject.Singleton

/**
 * When the pen pals are read, as the iPhone reads them: at the app's start and every return to
 * the foreground (SceneActivation.becameActive), at each backend sign-in (backendSignedIn), and as
 * TigerSync turns on, once the backend took it (AppEnvironment.cloudSyncEnabledDidChange reads
 * after followPreference): a read as the switch flips, before its PATCH lands, could find them
 * paused still, and drop what they share until the next one. A read that gives the account its
 * first reason to hold the club feed, a pen pal sharing clubs, starts the feed after it
 * (SchoolRefresh.penPalsRead). It also follows whether the device's own sync pauses the pen pals
 * ([PenPalGate.ownSyncPausesPenPals]), and draws the class tables again at each change. A change
 * of the app's language looks the courses the pen pals share up again, as the class tables' own are. A
 * push about a pen pal reads them too ([pushArrived]).
 */
@Singleton
class PenPalTriggers internal constructor(
    /** Reads the pen pals for a sign-in ([PenPalRefresh.refresh]). */
    private val refresh: suspend (SignIn) -> Unit,
    /** Whether the account holds the club feed now ([ClubFeeds.holdsFeed]). */
    private val holdsClubFeed: suspend () -> Boolean,
    /** Fetches the club feed while the account holds it ([ClubFeeds.refresh]). */
    private val refreshClubFeed: suspend (SignIn) -> Unit,
    /** Each reading of the switches, from one as collected ([SyncPolicies.changes]). */
    private val policies: Flow<SyncPolicy>,
    /** Each backend sign-in that stored a session ([AuthService.backendSignIns]). */
    private val backendSignIns: Flow<Unit>,
    /** Each sign-in under which the backend took TigerSync turned on ([PushRegistrationService.cloudSyncTakenOn]). */
    private val tigerSyncTakenOn: Flow<SignIn>,
    /** Each moment the demo may have come or gone ([DemoPenPals.changes]). */
    private val demoChanges: Flow<Unit>,
    private val gate: PenPalGate,
    /** Draws the class tables again ([ImportedClassTableStore.redraw]). */
    private val redraw: () -> Unit,
    /** Where a read asked for runs ([requestRead]). */
    private val scope: CoroutineScope,
    /** Each change of the app's language ([UiLanguageMonitor.changes]). */
    private val languageChanges: Flow<Unit> = emptyFlow(),
    /** Looks the pen pals' courses up again in it ([PenPalCourseLookups.lookUpAgain]). */
    private val lookUpAgain: (SignIn) -> Unit = {},
) {
    @Inject constructor(
        refresh: PenPalRefresh,
        clubFeeds: ClubFeeds,
        gate: PenPalGate,
        store: ImportedClassTableStore,
        policies: SyncPolicies,
        demo: DemoPenPals,
        authService: AuthService,
        registration: PushRegistrationService,
        @ApplicationContext context: Context,
        @ApplicationScope scope: CoroutineScope,
        uiLanguage: UiLanguageMonitor,
        lookups: PenPalCourseLookups,
    ) : this(
        refresh = refresh::refresh,
        holdsClubFeed = clubFeeds::holdsFeed,
        refreshClubFeed = clubFeeds::refresh,
        policies = policies.changes(context),
        backendSignIns = authService.backendSignIns,
        tigerSyncTakenOn = registration.cloudSyncTakenOn,
        demoChanges = demo.changes,
        gate = gate,
        redraw = store::redraw,
        scope = scope,
        languageChanges = uiLanguage.changes,
        // Never the demo's, whose pen pal has no school to be looked up at (PenPalGate.mayRead).
        lookUpAgain = { signIn -> lookups.lookUpAgain(signIn) { gate.mayRead(signIn) } },
    )

    // Dropped while nothing follows it: the read at the app's start covers that.
    private val pushes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** A push about a pen pal arrived: a request, or one accepted (iOS InboxNotifier.arrived). */
    fun pushArrived() {
        pushes.tryEmit(Unit)
    }

    /**
     * Starts every trigger on [scope] for the life of the process, each read for [currentSignIn] as
     * it fires. Called once, from the main thread, as the app starts.
     */
    fun start(scope: CoroutineScope, currentSignIn: () -> SignIn) =
        start(scope, currentSignIn, ProcessLifecycleOwner.get().lifecycle)

    internal fun start(scope: CoroutineScope, currentSignIn: () -> SignIn, lifecycle: Lifecycle) {
        scope.launch { gate.follow(merge(policies.map { }, demoChanges)) }
        scope.launch { gate.ownSyncPausesPenPals.collect { redraw() } }
        // Each read on its own, so one that fails ends no trigger, and none is cancelled by a trip
        // to the background, as the iPhone's tasks are not.
        fun startRead() {
            scope.launch { read(currentSignIn()) }
        }
        lifecycle.addObserver(LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_START) startRead() })
        scope.launch { backendSignIns.collect { startRead() } }
        scope.launch { pushes.collect { startRead() } }
        scope.launch { languageChanges.collect { lookUpAgain(currentSignIn()) } }
        scope.launch { tigerSyncTakenOn.collect { signIn -> scope.launch { read(signIn) } } }
    }

    /**
     * Reads the pen pals for [signIn], then fetches the club feed if the account held none before:
     * the clubs a pen pal comes to share can be its first reason to (iOS SchoolRefresh.swift:101-106).
     */
    suspend fun read(signIn: SignIn) {
        val heldTheFeed = holdsClubFeed()
        refresh(signIn)
        if (!heldTheFeed) refreshClubFeed(signIn)
    }

    /** [read] on the application's scope: Home's pull to refresh (iOS HomeBrowsePage.swift:50-58). */
    fun requestRead(signIn: SignIn) {
        scope.launch { read(signIn) }
    }
}
