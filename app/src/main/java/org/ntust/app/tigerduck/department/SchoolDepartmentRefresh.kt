package org.ntust.app.tigerduck.department

import android.util.Log
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.StoredPasswordLatch
import org.ntust.app.tigerduck.data.preferences.AccountKey
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.finishedCurrentOnboarding
import org.ntust.app.tigerduck.push.PushApiClient
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.SchoolUploads
import org.ntust.app.tigerduck.sync.SyncPolicies
import org.ntust.app.tigerduck.util.logSummary
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The student's own department, read from the school after a refresh once it is due
 * ([SchoolDepartment.isDue]) and sent to TigerSync under the class table's switch, with which the
 * backend deletes it. F-Droid's build, which has no TigerSync, reads it and sends nothing. As iOS
 * `SceneActivation.refreshDepartment` (tigerduck-app#1318).
 */
@Singleton
class SchoolDepartmentRefresh internal constructor(
    private val kept: AccountKey<SchoolDepartment?>,
    private val studentId: () -> String?,
    private val fetch: suspend (studentId: String, signIn: SignIn) -> String?,
    private val upload: suspend (name: String, signIn: SignIn) -> Unit,
    /** What holds a read back: onboarding, a sign-in under way, a refused password. */
    private val mayRead: () -> Boolean = { true },
    private val now: () -> Long = System::currentTimeMillis,
) {
    @Inject constructor(
        prefs: AppPreferences,
        auth: AuthService,
        latch: StoredPasswordLatch,
        service: StudentDepartmentService,
        policies: SyncPolicies,
        uploads: SchoolUploads,
        pushApi: PushApiClient,
    ) : this(
        kept = prefs.school.department,
        studentId = { auth.storedStudentId },
        fetch = service::fetch,
        upload = { name, signIn ->
            // Not waited for while the switch is off: a build without TigerSync never pulls.
            if (policies.current.uploadsCourses) {
                uploads.afterFirstPull(
                    signIn, "department",
                    now = { pushApi.uploadDepartment(name, signIn) },
                    later = { pushApi.uploadDepartment(name, it) },
                )
            }
        },
        mayRead = { prefs.finishedCurrentOnboarding && !auth.isLoggingIn.value && latch.rejection.value == null },
    )

    private val oneAtATime = Mutex()

    /** Runs after each of [syncs], the refreshes that ended, while the app is in front ([lifecycle]). */
    fun start(scope: CoroutineScope, currentSignIn: () -> SignIn, syncs: Flow<Int>, lifecycle: Lifecycle): Job = scope.launch {
        syncs.drop(1).collect { if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) run(currentSignIn()) }
    }

    internal suspend fun run(signIn: SignIn) = oneAtATime.withLock {
        if (!signIn.isCurrent || !mayRead()) return@withLock
        read(signIn)
        val name = kept.get()?.name ?: return@withLock
        try {
            upload(name, signIn)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "the department was not sent: ${e.logSummary()}")
        }
    }

    /** An answer that names no department, and a server's failure, keep the name known and wait. */
    private suspend fun read(signIn: SignIn) {
        val id = studentId() ?: return
        val last = kept.get()
        val at = now()
        if (!SchoolDepartment.isDue(last, at)) return
        val name = try {
            fetch(id, signIn)
        } catch (e: CancellationException) {
            throw e
        } catch (_: DepartmentServerError) {
            null
        } catch (e: Exception) {
            Log.i(TAG, "the department was not read: ${e.logSummary()}")
            return
        }
        kept.set(SchoolDepartment(name ?: last?.name, at, confirmed = name != null), signIn)
    }

    private companion object {
        const val TAG = "SchoolDepartment"
    }
}
