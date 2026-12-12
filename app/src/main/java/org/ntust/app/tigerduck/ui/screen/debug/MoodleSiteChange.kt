package org.ntust.app.tigerduck.ui.screen.debug

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import org.ntust.app.tigerduck.auth.session.Account
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.SignOutPlans
import org.ntust.app.tigerduck.auth.session.SignOutReason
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
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        signOutPlans: SignOutPlans,
        signOutLossCheck: SignOutLossCheck,
        school: AccountSession,
    ) : this(
        applied = { MoodleSite.local },
        store = { LocalMoodleStore.save(context, it) },
        holdsSchoolAccount = { signOutPlans.holds(Account.SCHOOL) },
        signOutLosses = signOutLossCheck::losses,
        signOutSchool = { signOutPlans.signOut(SignOutReason.SCHOOL) },
        awaitWipe = school::awaitOpen,
    )

    /** Whether [target] (null: NTUST's) is another site, or another token on the one in use. */
    fun moves(target: MoodleSite.LocalMoodle?): Boolean = keyOf(target) != keyOf(applied())

    /** Whether keeping [target] signs the school account out, and so asks first. */
    fun asks(target: MoodleSite.LocalMoodle?): Boolean = moves(target) && holdsSchoolAccount()

    /** What the sign-out deletes, for the question's lines: nothing without a school account. */
    suspend fun losses(): Set<SignOutLoss> = if (holdsSchoolAccount()) signOutLosses() else emptySet()

    /** Keeps [target] for the next start, once the user agreed when [asks]; true once it is on disk. */
    fun apply(target: MoodleSite.LocalMoodle?): Boolean {
        if (asks(target)) signOutSchool()
        return store(target)
    }

    /** Returns once the school's sign-out, if one ran, has wiped what it leaves for later. */
    suspend fun awaitSignOut() = awaitWipe()

    private fun keyOf(moodle: MoodleSite.LocalMoodle?): Pair<String, String>? = moodle?.let { MoodleSite.originOf(it.origin) to it.token }
}
