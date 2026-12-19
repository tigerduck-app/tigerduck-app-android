package org.ntust.app.tigerduck.ui.screen.debug

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.ntust.app.tigerduck.auth.session.Account
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.SignOutPlans
import org.ntust.app.tigerduck.auth.session.SignOutReason
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.network.moodle.LocalMoodleStore
import org.ntust.app.tigerduck.network.moodle.MoodleSite
import org.ntust.app.tigerduck.ui.screen.settings.SignOutLoss
import org.ntust.app.tigerduck.ui.screen.settings.SignOutLossCheck
import javax.inject.Inject

/**
 * A change of the Moodle backend a debug build uses (Settings › Developer › Moodle backend, or
 * `DebugMoodleReceiver`), kept for the next start ([LocalMoodleStore]): the site applies only as the
 * process starts, so the caller restarts it after [apply]. As an API endpoint change does
 * ([EndpointChange]), a move signs the school account out before the change is kept: another site,
 * or another account's token on the same one, would leave NTUST's and the local site's records to
 * mix. The school's sign-out is the one place that clears every store of them: the assignments,
 * Moodle's course copies, member pictures and downloads, the course-id map, the unsent marks and
 * edits, the reminders, the browser's cookies and the backend session that would sync any of it.
 * A move with no school account signed in, and any other change, keeps it and nothing more.
 *
 * [switchTo] runs the whole of it, keep, wipe and restart, on the application's [scope]: leaving
 * the page, or the activity going, never stops it halfway, with the new site kept while the process
 * goes on under the old one and the next sign-in carries across. A process killed in it finishes the
 * owed sign-out at the next start, as any.
 */
class MoodleSiteChange internal constructor(
    /** The local Moodle this process applied at its start; null for NTUST's. */
    private val applied: () -> MoodleSite.LocalMoodle?,
    /** Keeps the setting on disk; true once it is there. */
    private val store: (MoodleSite.LocalMoodle?) -> Boolean,
    private val holdsSchoolAccount: () -> Boolean,
    private val signOutLosses: suspend () -> Set<SignOutLoss>,
    private val signOutSchool: () -> Unit,
    /** Returns once a sign-out's wipe is done, so a restart does not cut it short. */
    private val awaitWipe: suspend () -> Unit,
    /** The application's scope, on the main thread, where a switch runs to its end. */
    private val scope: CoroutineScope,
) {
    /** What [apply] did: whether the setting is on disk, and whether the school account signed out first. */
    data class Applied(val kept: Boolean, val signedOut: Boolean)

    @Inject
    constructor(
        @ApplicationContext context: Context,
        signOutPlans: SignOutPlans,
        signOutLossCheck: SignOutLossCheck,
        school: AccountSession,
        @ApplicationScope appScope: CoroutineScope,
    ) : this(
        applied = { MoodleSite.local },
        store = { LocalMoodleStore.save(context, it) },
        holdsSchoolAccount = { signOutPlans.holds(Account.SCHOOL) },
        signOutLosses = signOutLossCheck::losses,
        signOutSchool = { signOutPlans.signOut(SignOutReason.SCHOOL) },
        awaitWipe = school::awaitOpen,
        scope = CoroutineScope(appScope.coroutineContext + Dispatchers.Main.immediate),
    )

    /** Whether [target] (null: NTUST's) is another site, or another token on the one in use. */
    fun moves(target: MoodleSite.LocalMoodle?): Boolean = keyOf(target) != keyOf(applied())

    /** Whether keeping [target] signs the school account out, and so asks first. */
    fun asks(target: MoodleSite.LocalMoodle?): Boolean = moves(target) && holdsSchoolAccount()

    /** What the sign-out deletes, for the question's lines: nothing without a school account. */
    suspend fun losses(): Set<SignOutLoss> = if (holdsSchoolAccount()) signOutLosses() else emptySet()

    /** Keeps [target] for the next start, once the user agreed when [asks]. */
    fun apply(target: MoodleSite.LocalMoodle?): Applied {
        val signsOut = asks(target)
        if (signsOut) signOutSchool()
        return Applied(kept = store(target), signedOut = signsOut)
    }

    /**
     * Keeps [target], waits out the sign-out's wipe (up to [WIPE_WAIT_MS]; the next start finishes
     * the rest) and [restart]s, on the application's scope; [failed] hears of a change not kept.
     */
    fun switchTo(target: MoodleSite.LocalMoodle?, restart: () -> Unit, failed: (Applied) -> Unit): Job = scope.launch {
        val applied = apply(target)
        if (!applied.kept) return@launch failed(applied)
        withTimeoutOrNull(WIPE_WAIT_MS) { awaitWipe() }
        restart()
    }

    private companion object {
        const val WIPE_WAIT_MS = 10_000L
    }

    private fun keyOf(moodle: MoodleSite.LocalMoodle?): Pair<String, String>? = moodle?.let { MoodleSite.originOf(it.origin) to it.token }
}
