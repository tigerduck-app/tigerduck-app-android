package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.appicon.AppIcon
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.di.IoDispatcher
import org.ntust.app.tigerduck.penpal.PenPalGate
import org.ntust.app.tigerduck.penpal.PenPalLinkModel
import org.ntust.app.tigerduck.penpal.PenPalLinkModels
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.ntust.app.tigerduck.ui.navigation.SyncSettingsTrip
import javax.inject.Inject

/**
 * The student's own QR code on screen, held at the activity, as the class table import is, so that
 * the class table's Share, the scanner and the pen pals page open the same one over any page. A
 * sign-out closes it, as the code is the account's that left.
 */
@HiltViewModel
class PenPalCodeViewModel internal constructor(
    /** Whether this build can pair ([PenPalGate.buildPairs]). */
    private val buildPairs: () -> Boolean,
    /** A model for whoever is signed in now; null with no one, or no student ID. */
    private val newModel: () -> PenPalLinkModel?,
    /** The school account's sign-ins and sign-outs ([org.ntust.app.tigerduck.auth.session.AccountSession.changes]). */
    schoolChanges: Flow<Boolean>,
    launcherIcon: Flow<AppIcon>,
    /** Draws the picture of a link and its owner, and saves it; answers whether it is there. */
    private val save: suspend (link: String, owner: PenPalStudent?, icon: AppIcon) -> Boolean,
) : ViewModel() {
    @Inject constructor(
        @ApplicationContext context: Context,
        @IoDispatcher io: CoroutineDispatcher,
        gate: PenPalGate,
        links: PenPalLinkModels,
        authService: AuthService,
        sessions: AccountSessions,
        prefs: AppPreferences,
    ) : this(
        buildPairs = { gate.buildPairs },
        newModel = { linkModel(links, authService, sessions) },
        schoolChanges = sessions.school.changes,
        launcherIcon = prefs.appIcon.launcherIcon,
        save = { link, owner, icon ->
            withContext(io) { PenPalCodePicture.draw(context, link, owner, icon)?.let { PenPalCodePicture.save(context, it) } == true }
        },
    )

    private val _model = MutableStateFlow<PenPalLinkModel?>(null)

    /** The code shown, null while none is. */
    val model: StateFlow<PenPalLinkModel?> = _model.asStateFlow()

    private val _trip = MutableStateFlow<SyncSettingsTrip?>(null)

    /** The visit to TigerSync's page that Go to settings began, over which the sheet has closed; null while none is. */
    val trip: StateFlow<SyncSettingsTrip?> = _trip.asStateFlow()

    /** The launcher's icon, which the code's center shows. */
    val icon: StateFlow<AppIcon> = launcherIcon.stateIn(viewModelScope, SharingStarted.Eagerly, AppIcon.DEFAULT)

    /** Whether this build can pair: not F-Droid's, whose Share opens the share code instead (plan Q2). */
    val pairs: Boolean get() = buildPairs()

    init {
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            schoolChanges.collect { signedIn -> if (!signedIn) dismiss() }
        }
    }

    /** Shows the code of whoever is signed in; nothing signed out, on a build that cannot pair, or with one shown. */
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
     * TigerSync's page has closed. When the student [cameBack], the code shows again if this device
     * may pair now; with sync still off it stays gone, as iOS closes it.
     */
    fun tripEnded(cameBack: Boolean) {
        if (_trip.value == null) return
        _trip.value = null
        if (cameBack && _model.value == null) _model.value = newModel()?.takeIf { it.mayPairNow }
    }

    /** The sheet is gone. So is the wait for a [trip], as a link, an import or a sign-out ends it. */
    fun dismiss() {
        _trip.value = null
        _model.value = null
    }

    /** Saves the picture of [link] among the phone's pictures; answers whether it is there. */
    suspend fun savePicture(link: String, owner: PenPalStudent?): Boolean = save(link, owner, icon.value)

    private companion object {
        @OptIn(StartsAccountWork::class)
        fun linkModel(links: PenPalLinkModels, authService: AuthService, sessions: AccountSessions): PenPalLinkModel? {
            if (!authService.authState.value) return null
            val studentId = authService.storedStudentId ?: return null
            return links.of(sessions.school.current, studentId) { authService.authState.value }
        }
    }
}
