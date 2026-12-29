package org.ntust.app.tigerduck.network

import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import org.ntust.app.tigerduck.network.model.MoodleSubmissionStatusEnvelope
import org.ntust.app.tigerduck.network.model.MoodleTogetherEnvelope
import org.ntust.app.tigerduck.network.moodle.MoodleWebservice
import org.ntust.app.tigerduck.util.MAX_CONCURRENT_SCHOOL_REQUESTS
import org.ntust.app.tigerduck.util.mapAtMost

/**
 * A round's `mod_assign_get_submission_status` calls for [userId] under [token], several in one
 * request: each request to Moodle costs over 200 ms whatever it asks, and the function takes one
 * assignment. They go through Moodle's own `tool_mobile_call_external_functions`, as on the iPhone
 * (tigerduck-app#1319), at most [MOST_IN_A_REQUEST] to a request and
 * [MAX_CONCURRENT_SCHOOL_REQUESTS] requests at a time. Where Moodle refuses that function, each
 * assignment is asked about by itself, as before. It blocks: call it on IO.
 */
internal class MoodleStatusRequests(
    private val client: OkHttpClient,
    private val token: String,
    private val userId: Int,
    /** The monotonic clock the status ledger orders answers by. */
    private val now: () -> Long,
) {
    /** Moodle's [status], and [sentAtMs], when the request that brought it went out. */
    class Answer(val status: MoodleSubmissionStatusEnvelope, val sentAtMs: Long)

    /** Set once Moodle refuses the function that takes several calls: the round's others go singly at once. */
    @Volatile private var singly = false

    /** The answers by assignment id. One Moodle refused, or whose request failed, is left out. */
    suspend fun ask(assignIds: List<Int>): Map<Int, Answer> {
        if (assignIds.isEmpty()) return emptyMap()
        // Few enough go one to a request, side by side, as that answers soonest.
        val requests = maxOf(MAX_CONCURRENT_SCHOOL_REQUESTS, (assignIds.size + MOST_IN_A_REQUEST - 1) / MOST_IN_A_REQUEST)
        val groups = assignIds.withIndex().groupBy({ it.index % requests }, { it.value }).values.toList()
        return mapAtMost(MAX_CONCURRENT_SCHOOL_REQUESTS, groups, ::askGroup).fold(emptyMap()) { all, some -> all + some }
    }

    private suspend fun askGroup(assignIds: List<Int>): Map<Int, Answer> {
        val answers = mutableMapOf<Int, Answer>()
        // Moodle runs none after a call that fails, so those are asked again without it.
        var rest = assignIds
        while (rest.size > 1 && !singly) {
            currentCoroutineContext().ensureActive()
            val sentAt = now()
            val answered = try {
                askTogether(rest)
            } catch (e: Exception) {
                if (isRefusal(e)) singly = true else return answers
                break
            }
            rest.zip(answered).forEach { (id, status) -> if (status != null) answers[id] = Answer(status, sentAt) }
            rest = rest.drop(answered.size)
        }
        for (id in rest) {
            currentCoroutineContext().ensureActive()
            val sentAt = now()
            runCatching { MoodleService.requestSubmissionStatus(client, token, id, userId) }
                .onSuccess { answers[id] = Answer(it, sentAt) }
        }
        return answers
    }

    /** The answers to the first of [assignIds], at least one, in their order; null for one Moodle refused. */
    private fun askTogether(assignIds: List<Int>): List<MoodleSubmissionStatusEnvelope?> {
        val params = assignIds.flatMapIndexed { i, id ->
            val arguments = JsonObject().apply {
                addProperty("assignid", id)
                addProperty("userid", userId)
            }
            listOf("requests[$i][function]" to STATUS_FUNCTION, "requests[$i][arguments]" to arguments.toString())
        }
        val body = MoodleWebservice.execute(client, MoodleWebservice.request(TOGETHER_FUNCTION, token, params))
        MoodleWebserviceError.fromJsonBody(body)?.let { throw it }
        val responses = runCatching { gson.fromJson(body, MoodleTogetherEnvelope::class.java) }.getOrNull()?.responses
        if (responses.isNullOrEmpty()) throw MoodleWebserviceError.MalformedResponse("no answer in $TOGETHER_FUNCTION")
        return responses.map { response ->
            response?.data?.takeIf { response.error != true }
                ?.let { runCatching { MoodleService.decodeSubmissionStatus(it) }.getOrNull() }
        }
    }

    /** Whether [error] is Moodle's word on the function rather than on the token, the site or the network. */
    private fun isRefusal(error: Exception): Boolean = error is MoodleWebserviceError.AccessDenied ||
        error is MoodleWebserviceError.WebserviceDisabled || error is MoodleWebserviceError.MalformedResponse

    private companion object {
        const val TOGETHER_FUNCTION = "tool_mobile_call_external_functions"
        const val STATUS_FUNCTION = "mod_assign_get_submission_status"
        const val MOST_IN_A_REQUEST = 10
        val gson = Gson()
    }
}
