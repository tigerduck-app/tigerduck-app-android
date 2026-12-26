package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.appicon.AppIcon
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.demo.DemoPenPals
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.penpal.PenPalBackend
import org.ntust.app.tigerduck.penpal.PenPalCodeModel
import org.ntust.app.tigerduck.penpal.PenPalGate
import org.ntust.app.tigerduck.penpal.PenPalRefresh
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.ui.navigation.SyncSettingsTrip
import javax.inject.Inject

/**
 * The pairing code on screen, held at the activity, as the class table import is: a rotation or a
 * trip to the background keeps the code, and only the sheet's dismissal takes it back ([dismiss]).
 * A sign-out ends it, as the code is the account's that left. Its sign-in has ended by then, so no
 * take-back reaches the backend, as iOS sends none (PenPalCodeSheet.swift:132): the code pairs
 * nobody without this student's accept, and ends in 10 minutes.
 */
@HiltViewModel
class PenPalCodeViewModel internal constructor(
    /** Whether this build can pair ([PenPalGate.buildPairs]). */
    private val buildPairs: () -> Boolean,
    /** A model for whoever is signed in now; null with no one, or no student ID. */
    private val newModel: () -> PenPalCodeModel?,
    /** The school account's sign-ins and sign-outs ([org.ntust.app.tigerduck.auth.session.AccountSession.changes]). */
    schoolChanges: Flow<Boolean>,
    launcherIcon: Flow<AppIcon>,
    /** Where an answer runs, past the sheet and this view model. */
    private val scope: CoroutineScope,
) : ViewModel() {
    @Inject constructor(
        backend: PenPalBackend,
        gate: PenPalGate,
        refresh: PenPalRefresh,
        demo: DemoPenPals,
        authService: AuthService,
        sessions: AccountSessions,
        prefs: AppPreferences,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        buildPairs = { gate.buildPairs },
        newModel = { codeModel(backend, gate, refresh, demo, authService, sessions, scope) },
        schoolChanges = sessions.school.changes,
        launcherIcon = prefs.appIcon.launcherIcon,
        scope = scope,
    )

    private val _model = MutableStateFlow<PenPalCodeModel?>(null)

    /** The code shown, null while none is. */
    val model: StateFlow<PenPalCodeModel?> = _model.asStateFlow()

    private val _trip = MutableStateFlow<SyncSettingsTrip?>(null)

    /** The visit to TigerSync's page that Go to settings began, over which the sheet has closed; null while none is. */
    val trip: StateFlow<SyncSettingsTrip?> = _trip.asStateFlow()

    /** The launcher's icon, which the code's center shows (iOS PenPalCodeSheet.swift:89). */
    val icon: StateFlow<AppIcon> = launcherIcon.stateIn(viewModelScope, SharingStarted.Eagerly, AppIcon.DEFAULT)

    /** Whether this build can pair: not F-Droid's, whose Share opens the share code instead (plan Q2). */
    val pairs: Boolean get() = buildPairs()

    init {
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            schoolChanges.collect { signedIn -> if (!signedIn) dismiss() }
        }
    }

    /** Shows a code for whoever is signed in; nothing signed out, on a build that cannot pair, or with one shown. */
    fun open() {
        if (_model.value != null || !pairs) return
        _trip.value = null
        _model.value = newModel()
    }

    /** Go to settings has opened TigerSync's page: the sheet waits for [trip] to end. */
    fun tripStarted(trip: SyncSettingsTrip?) {
        _trip.value = trip
    }

    /**
     * TigerSync's page has closed. When the student [cameBack], a sheet with a code opens again if
     * this device may pair now, as iOS's then clears its failure (PenPalCodeSheet.swift:66); with
     * sync still off it stays gone, as iOS closes it.
     */
    fun tripEnded(cameBack: Boolean) {
        if (_trip.value == null) return
        _trip.value = null
        if (cameBack && _model.value == null) _model.value = newModel()?.takeIf { it.mayPairNow }
    }

    /**
     * The sheet is gone: the model is closed, which takes the code back unless it paired. So is the
     * wait for a [trip], as a link, an import or a sign-out ends it.
     */
    fun dismiss() {
        _trip.value = null
        _model.value?.close()
        _model.value = null
    }

    /**
     * What [answer] does to the code shown (iOS PenPalCodeSheet.swift:60-72); true when the sheet
     * closes with it. Each request runs on the application's scope, so a sheet closing meanwhile
     * calls none of them off; an accept or a refusal starts at once, so a close right after it, as
     * a link's, waits for it rather than taking the code back beside it.
     */
    internal fun answer(answer: PenPalAnswer): Boolean {
        val model = _model.value ?: return true
        when (answer) {
            PenPalAnswer.Accept -> scope.launch(start = CoroutineStart.UNDISPATCHED) { model.accept() }
            PenPalAnswer.Refuse -> scope.launch(start = CoroutineStart.UNDISPATCHED) { model.refuse() }
            is PenPalAnswer.Name -> {
                scope.launch { model.name(answer.nickname) }
                return true
            }
            PenPalAnswer.OpenSyncSettings -> return true
            is PenPalAnswer.Dismissed -> if (answer.failure.closesCodeSheet) return true else model.dismissFailure()
            // The requester's answers.
            PenPalAnswer.Invite, PenPalAnswer.Cancel -> Unit
        }
        return false
    }

    // An activity finishing takes its code back, as a dismissal does.
    override fun onCleared() = dismiss()

    private companion object {
        @OptIn(StartsAccountWork::class)
        fun codeModel(
            backend: PenPalBackend,
            gate: PenPalGate,
            refresh: PenPalRefresh,
            demo: DemoPenPals,
            authService: AuthService,
            sessions: AccountSessions,
            scope: CoroutineScope,
        ): PenPalCodeModel? {
            if (!authService.authState.value) return null
            val studentId = authService.storedStudentId ?: return null
            return PenPalCodeModel(
                sessions.school.current, studentId, backend, gate, refresh, demo, { authService.authState.value }, AppClock::instant, scope,
            )
        }
    }
}
