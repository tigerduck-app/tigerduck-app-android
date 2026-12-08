package org.ntust.app.tigerduck.crash

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.ntust.app.tigerduck.auth.session.AccountScoped
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The F-Droid build's crash reports: none. It never collects a crash and never sends one, so it
 * installs no handler, reads no exit info, keeps nothing and uploads nothing, and is given nothing
 * it could do any of that with. The Play build's, at the same name, is the one that reports
 * (`app/src/play/.../crash/CrashReports.kt`); the app calls either the same way.
 */
@Singleton
class CrashReports @Inject constructor() : AccountScoped {
    /** The Play build installs its handler here; this build none. */
    fun install() = Unit

    /** The Play build takes up the last launches' crashes here and sends them; this build has none. */
    @Suppress("UNUSED_PARAMETER")
    fun start(scope: CoroutineScope, signIn: SignIn): Job = Job().apply { complete() }

    /** The Play build sends the reports waiting here; this build has none. */
    @Suppress("UNUSED_PARAMETER")
    suspend fun send(signIn: SignIn) = Unit

    /** The Play build drops the reports waiting at a sign-out here; this build keeps none. */
    override fun forgetAccount() = Unit
}
