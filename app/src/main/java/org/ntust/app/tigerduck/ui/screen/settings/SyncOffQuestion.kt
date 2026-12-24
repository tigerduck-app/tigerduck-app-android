package org.ntust.app.tigerduck.ui.screen.settings

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.penpal.PausingSwitchSender
import org.ntust.app.tigerduck.penpal.PenPalChanges
import org.ntust.app.tigerduck.penpal.PenPalPausingSwitch
import org.ntust.app.tigerduck.penpal.PenPalTriggers
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.sync.SyncPolicies
import org.ntust.app.tigerduck.sync.changes
import org.ntust.app.tigerduck.util.replaceIosArg
import javax.inject.Inject

/**
 * Turning TigerSync or course sync off on the last device that has both on pauses every pen pal,
 * so a student who has one is asked first there, and the switch goes off only once the backend
 * took the change (iOS SyncOffQuestion.swift). One per screen with such a switch. iOS also names
 * Live Activities and assignment reminders here, which its backend sends: this phone raises both
 * from its own class table and assignments, so neither stops, and nothing says it does.
 */
@HiltViewModel
class SyncOffQuestion internal constructor(
    /** Whether the student has a pen pal ([ImportedClassTableStore]'s list, loaded). */
    private val hasPenPals: suspend () -> Boolean,
    /** [PenPalChanges.isLastSharingDevice]: null when the backend did not say. */
    private val isLastSharingDevice: suspend (SignIn) -> Boolean?,
    /** [PausingSwitchSender.confirmOff]. */
    private val send: suspend (PenPalPausingSwitch, SignIn) -> Unit,
    /** Reads the pen pals on the application's scope ([PenPalTriggers.requestRead]). */
    private val read: (SignIn) -> Unit,
    /** Whether a switch is on as stored ([SyncPolicies.current]): the screen's, which it writes. */
    private val isOn: (PenPalPausingSwitch) -> Boolean,
    /** Each write to where the switches are stored, from the start of a collection ([SyncPolicies.changes]). */
    private val stores: Flow<Unit>,
    /** Whoever is signed in now. */
    private val currentSignIn: () -> SignIn,
    /**
     * Where the read of whether to ask, a confirmed turn-off and the wait before a read run, on the
     * main thread: past this screen, which the student may leave while the backend answers.
     */
    private val scope: CoroutineScope,
) : ViewModel() {
    @Inject constructor(
        @ApplicationContext context: Context,
        store: ImportedClassTableStore,
        changes: PenPalChanges,
        sender: PausingSwitchSender,
        triggers: PenPalTriggers,
        policies: SyncPolicies,
        sessions: AccountSessions,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        hasPenPals = { store.load().hasPenPals },
        isLastSharingDevice = changes::isLastSharingDevice,
        send = sender::confirmOff,
        read = triggers::requestRead,
        isOn = { which ->
            val policy = policies.current
            when (which) {
                PenPalPausingSwitch.TIGER_SYNC -> policy.tigerSyncOn
                PenPalPausingSwitch.COURSES -> SyncCategory.COURSES in policy.switchedOn
            }
        },
        stores = policies.changes(context).map { },
        currentSignIn = schoolSignIn(sessions),
        scope = CoroutineScope(scope.coroutineContext + Dispatchers.Main.immediate),
    )

    /**
     * The question about [which], titled by [name], for [signIn]; [turnOff] turns the switch off on
     * its screen once the backend took the change.
     */
    class Asked(val which: PenPalPausingSwitch, @param:StringRes val name: Int, val signIn: SignIn, val turnOff: () -> Unit)

    private val _asked = MutableStateFlow<Asked?>(null)
    private val _isSending = MutableStateFlow(false)
    private val _showsFailed = MutableStateFlow(false)
    private val _readingOff = MutableStateFlow<PenPalPausingSwitch?>(null)

    /** The question shown, null while none is. */
    val asked: StateFlow<Asked?> = _asked.asStateFlow()

    /** Whether a confirmed turn-off is out; the TigerSync switch waits for it. */
    val isSending: StateFlow<Boolean> = _isSending.asStateFlow()

    /** Whether a confirmed turn-off failed, which the network alert says. */
    val showsFailed: StateFlow<Boolean> = _showsFailed.asStateFlow()

    /** The switch shown off while whether to ask is read, its stored value still on. */
    val readingOff: StateFlow<PenPalPausingSwitch?> = _readingOff.asStateFlow()

    private var reads = 0
    private var reading: Job? = null

    /**
     * Whether [which] is on as stored, now and at each change: a turn-off confirmed after its
     * screen was built again from the switch still on (a rotation, a return) is stored once the
     * backend took it, and the screen follows it, as iOS's toggles are bound to the stored switch.
     */
    fun stored(which: PenPalPausingSwitch): Flow<Boolean> = stores.map { isOn(which) }.distinctUntilChanged()

    /**
     * [which]'s switch flipped to [on] on its screen, which stores a flip with [store]
     * (iOS SyncOffQuestion.binding). Turning it on, or off with no pen pal, is stored as it
     * is; turning it on while whether to ask is read calls the read off, and stores nothing.
     * Otherwise the switch shows off while the backend says whether this is the last device sharing
     * the student's courses: not, and it goes off; the last, or not said, and the student is asked.
     * An answer that comes after a sign-out, or after the switch went off another way, does nothing.
     */
    fun set(which: PenPalPausingSwitch, on: Boolean, store: (Boolean) -> Unit) {
        if (on && _readingOff.value == which) {
            reading?.cancel()
            return endRead()
        }
        if (on || !isOn(which)) return store(on)
        if (_isSending.value || _readingOff.value != null) return
        val signIn = currentSignIn()
        val question = Asked(which, which.title, signIn) { store(false) }
        _readingOff.value = which
        val started = ++reads
        // Past this screen, as iOS's own task: a switch with no question goes off though the student left.
        reading = scope.launch {
            val asks = hasPenPals() && isLastSharingDevice(signIn) != false
            if (started != reads) return@launch
            endRead()
            if (!signIn.isCurrent || !isOn(which)) return@launch
            if (asks) _asked.value = question else question.turnOff()
        }
    }

    private fun endRead() {
        reads++
        _readingOff.value = null
    }

    /**
     * Sends the switch [asked] about off, and turns it off on its screen once the backend took it;
     * a failure keeps it on and shows. Null when nothing was sent: one is out already, or the
     * sign-in it was asked for has ended.
     */
    fun confirm(asked: Asked): Job? {
        _asked.value = null
        val signIn = asked.signIn
        if (_isSending.value || !signIn.isCurrent) return null
        _isSending.value = true
        return scope.launch {
            try {
                send(asked.which, signIn)
                if (signIn.isCurrent) asked.turnOff()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _showsFailed.value = signIn.isCurrent
            } finally {
                _isSending.value = false
            }
        }
    }

    /** The question answered with Cancel, or dismissed: the switch stays on. */
    fun dismiss() {
        _asked.value = null
    }

    fun dismissFailure() {
        _showsFailed.value = false
    }

    /**
     * Reads the pen pals once [after], the PATCH that carries a switch's change, has ended: the
     * backend pauses and resumes them by the switches it holds for this device
     * (iOS SyncOffQuestion.readPenPals). Only for a student who has one.
     */
    fun readPenPals(after: Job) {
        val signIn = currentSignIn()
        scope.launch {
            after.join()
            if (hasPenPals()) read(signIn)
        }
    }

    private companion object {
        @OptIn(StartsAccountWork::class)
        fun schoolSignIn(sessions: AccountSessions): () -> SignIn = { sessions.school.current }
    }
}

/** The name a question about this switch gives it: the switch's own title. */
@get:StringRes
internal val PenPalPausingSwitch.title: Int
    get() = when (this) {
        PenPalPausingSwitch.TIGER_SYNC -> R.string.sync_courses_toggle
        PenPalPausingSwitch.COURSES -> R.string.cloud_sync_class_table
    }

/**
 * [question]'s dialogs (iOS View.syncOffQuestion): whether to turn the switch off, which pauses
 * every pen pal, with Turn off the destructive answer, and the network alert after a failure.
 */
@Composable
internal fun SyncOffDialogs(question: SyncOffQuestion) {
    val asked by question.asked.collectAsState()
    val failed by question.showsFailed.collectAsState()
    asked?.let { shown ->
        AlertDialog(
            onDismissRequest = question::dismiss,
            title = { Text(stringResource(R.string.sync_off_title).replaceIosArg(1, stringResource(shown.name))) },
            text = { Text(stringResource(R.string.sync_off_pen_pals_message)) },
            confirmButton = {
                TextButton(
                    onClick = { question.confirm(shown) },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.action_turn_off)) }
            },
            dismissButton = {
                TextButton(onClick = question::dismiss) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
    if (failed) {
        AlertDialog(
            onDismissRequest = question::dismissFailure,
            title = { Text(stringResource(R.string.error_network_unavailable)) },
            confirmButton = {
                TextButton(onClick = question::dismissFailure) { Text(stringResource(R.string.action_confirm)) }
            },
        )
    }
}
