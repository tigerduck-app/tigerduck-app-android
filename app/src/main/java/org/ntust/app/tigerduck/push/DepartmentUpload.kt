// The student's own department's upload, and the ledger of what the backend last accepted.

package org.ntust.app.tigerduck.push

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.BackendServices
import org.ntust.app.tigerduck.network.retryAfterMs
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.SyncPolicies

/** The department's upload, for [PushApiClient], which keeps it as a method of its own. */
internal class DepartmentUpload(
    private val api: BackendServices<PushApi>,
    private val prefs: AppPreferences,
    private val policies: SyncPolicies,
    private val baseUrl: () -> String,
    private val authHeader: suspend (SignIn) -> String,
) {
    private val ledger = UploadLedger(
        store = object : UploadLedgerStore {
            override val fingerprint: String? get() = prefs.school.departmentUploadFingerprint.get()
            override val acceptedAtMs: Long get() = 0L
        },
        clock = System::currentTimeMillis,
        resendAfterMs = null,
    )

    /**
     * Sends [name], the department the student is in, once and again only when it changes; the kinds
     * left out, double majors and minors, keep what the backend holds. Goes while the class table
     * syncs, read again right before the request: a switch turned off meanwhile keeps it here.
     */
    suspend fun upload(name: String, signIn: SignIn): Unit = withContext(Dispatchers.IO) {
        if (!policies.current.uploadsCourses) return@withContext
        val base = baseUrl()
        try {
            ledger.sendIfDue(
                fingerprint = uploadFingerprint(base, name),
                record = { fingerprint, _ -> prefs.school.departmentUploadFingerprint.set(fingerprint, signIn) },
                signIn = signIn,
            ) {
                val header = authHeader(signIn)
                if (!policies.current.uploadsCourses) throw SwitchedOff()
                api.at(base).departments(header, mapOf("major" to name)).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw PushApiException("uploadDepartment failed: HTTP ${response.code}", response.code, response.retryAfterMs())
                    }
                }
            }
        } catch (_: SwitchedOff) {
            // Nothing went, and the ledger recorded nothing.
        }
    }

    private class SwitchedOff : Exception()
}
