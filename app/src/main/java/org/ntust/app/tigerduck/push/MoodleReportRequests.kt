// The two requests behind a Moodle report (`docs/api-v4.md` on tigerduck-backend, "Moodle bulletins").

package org.ntust.app.tigerduck.push

import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import org.ntust.app.tigerduck.network.BackendServices
import org.ntust.app.tigerduck.network.moodle.MoodleNotification
import org.ntust.app.tigerduck.network.retryAfterMs
import org.ntust.app.tigerduck.shared.account.SignIn

/**
 * Tells the backend which course announcements the student's own Moodle notifications name, as
 * iOS's `MoodleReports`: it reads a course with a new one at once, and asks Moodle less often about
 * the others.
 */
internal class MoodleReportRequests(
    private val api: BackendServices<PushApi>,
    private val baseUrl: () -> String,
    private val authHeader: suspend (SignIn) -> String,
) {
    /** Whether the backend takes [signIn]'s reports; an answer without the flag is off. */
    suspend fun areOn(signIn: SignIn): Boolean = withContext(Dispatchers.IO) {
        val flags = JsonParser.parseString(answer("flags", api.at(baseUrl()).flags(authHeader(signIn)))).asJsonObject["flags"]
        flags?.takeIf { it.isJsonObject }?.asJsonObject?.get("moodle_reports")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
    }

    suspend fun send(discussions: List<MoodleNotification.Subject.Discussion>, signIn: SignIn) {
        val report = mapOf("discussions" to discussions.map { mapOf("forum_id" to it.forumId, "discussion_id" to it.id) })
        withContext(Dispatchers.IO) { answer("moodle report", api.at(baseUrl()).moodleReport(authHeader(signIn), report)) }
    }

    private fun answer(what: String, call: Call): String = call.execute().use { response ->
        if (!response.isSuccessful) throw PushApiException("$what failed: HTTP ${response.code}", response.code, response.retryAfterMs())
        response.body.string()
    }
}
