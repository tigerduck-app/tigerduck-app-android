// The assignment list's upload, and the ledger of what the backend last accepted.

package org.ntust.app.tigerduck.push

import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.BackendServices
import org.ntust.app.tigerduck.network.retryAfterMs
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.sync.SyncPolicies
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Hears each assignment upload that landed: the ids that went, under the sign-in they went with. */
fun interface AssignmentUploadListener {
    suspend fun landed(assignmentIds: Set<String>, signIn: SignIn)
}

/** The assignment list's upload, for [PushApiClient], which keeps it as a method of its own. */
internal class AssignmentUploads(
    private val api: BackendServices<PushApi>,
    private val prefs: AppPreferences,
    private val policies: SyncPolicies,
    private val baseUrl: () -> String,
    private val authHeader: suspend (SignIn) -> String,
    // Told of each upload that landed; none for a client a test builds alone.
    private val news: dagger.Lazy<AssignmentUploadListener>? = null,
) {
    private val gson = Gson()
    private val jsonType = "application/json".toMediaType()

    private val ledger = UploadLedger(
        store = object : UploadLedgerStore {
            override val fingerprint: String? get() = prefs.school.assignmentsUploadFingerprint.get()
            override val acceptedAtMs: Long get() = prefs.school.assignmentsUploadedAtMs.get()
        },
        clock = System::currentTimeMillis,
    )

    /**
     * Fire-and-forget upload of the user's assignment list so the backend can
     * persist it for cross-device sync. Callers wrap this in `runCatching`
     * — a failure here must never block the normal fetch/save flow.
     *
     * A list the backend already accepted goes again only once it changes,
     * or six hours on ([UploadLedger]); each upload defers the server's own
     * Moodle sync by two hours. Pinned to [signIn], the sign-in the list was made under.
     *
     * Whether assignments sync is read again right before the request goes, after the upload before
     * it and the session it may wait for: a switch turned off meanwhile keeps the list here.
     */
    suspend fun upload(assignments: List<Assignment>, signIn: SignIn) = withContext(Dispatchers.IO) {
        if (!policies.current.syncs(SyncCategory.ASSIGNMENTS)) return@withContext
        val iso8601 = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val items = assignments.sortedBy { it.assignmentId.toIntOrNull() ?: 0 }.map { a ->
            listOfNotNull(
                "moodle_assignment_id" to (a.assignmentId.toIntOrNull() ?: 0),
                "course_no" to a.courseNo,
                "course_name" to a.courseName,
                "title" to a.title,
                // The date the student's work is due, a teacher's extension included: what iOS
                // uploads, and what the backend's own Moodle fetch writes (tigerduck-backend#82).
                // Left out with none, which the backend stores as null and its reminders skip.
                a.studentDueDate?.let { "due_at" to iso8601.format(it) },
                "moodle_url" to a.moodleUrl,
                "is_submitted" to a.isCompleted,
                "grade" to null,
            ).toMap()
        }
        val json = gson.toJson(mapOf("assignments" to items))
        // Resolved once, for the fingerprint and the request alike, so the
        // ledger remembers what this backend accepted; see uploadFingerprint.
        val base = baseUrl()
        val landed = try {
            ledger.sendIfDue(
                fingerprint = uploadFingerprint(base, json),
                // The pair in one step, so a sign-out's clear cannot fall between the check and the
                // record, or between the two; see UploadLedger.sendIfDue.
                record = { fingerprint, atMs ->
                    signIn.ifCurrent {
                        prefs.school.assignmentsUploadFingerprint.set(fingerprint, signIn)
                        prefs.school.assignmentsUploadedAtMs.set(atMs, signIn)
                    }
                },
                signIn = signIn,
            ) {
                val service = api.at(base)
                val header = authHeader(signIn)
                if (!policies.current.syncs(SyncCategory.ASSIGNMENTS)) throw SwitchedOff()
                service.assignmentsUpload(header, json.toRequestBody(jsonType)).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw PushApiException("uploadAssignments failed: HTTP ${response.code}", response.code, response.retryAfterMs())
                    }
                }
            }
        } catch (e: SwitchedOff) {
            // Nothing went, and the ledger recorded nothing.
            false
        }
        // Told though the caller is called off: the ledger skips this list for hours, so no later upload would tell.
        if (landed) withContext(NonCancellable) { news?.get()?.landed(assignments.mapTo(HashSet()) { it.assignmentId }, signIn) }
    }

    // Assignments went off while the upload waited: thrown so the ledger records nothing.
    private class SwitchedOff : Exception()
}
