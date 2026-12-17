package org.ntust.app.tigerduck.evaluation

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.util.SharedFetch

/** The rules and the ETag they came with, null for the built-in copy. */
data class CurrentRules(val rules: EvaluationRules, val etag: String?)

/** The backend's answer to a revalidation of the rules: unchanged, or a document and its ETag. */
sealed interface RulesAnswer {
    data object NotModified : RulesAnswer

    data class Document(val body: String, val etag: String?) : RulesAnswer
}

/**
 * The rules the evaluation pages are read by ([current]): the copy the backend sent last, when it
 * reads ([EvaluationRulesDocument]) and passes [EvaluationRulesCheck], else the app's own
 * ([BuiltInEvaluationRules]). [refresh] asks the backend whether its rules changed, sending the
 * copy's ETag; a document that does not read or does not pass is never kept, so the copy before it
 * stays. Another endpoint's copy is not used, nor its ETag sent (the debug endpoint override). As
 * the iPhone's `CourseEvaluationRulesStore`.
 */
@Singleton
class EvaluationRulesStore internal constructor(
    private val prefs: SharedPreferences,
    private val endpoint: () -> String,
    private val fetch: suspend (base: String, etag: String?) -> RulesAnswer,
    scope: CoroutineScope,
) {
    @Inject constructor(
        @ApplicationContext context: Context,
        appPreferences: AppPreferences,
        backend: EvaluationBackend,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        { resolveAnnouncementEndpoint(appPreferences).url },
        backend::rules,
        scope,
    )

    private val lock = Any()

    /** The stored copy decoded, by what it was decoded from, so each read does not decode it again. */
    private var decoded: Pair<String, CurrentRules?>? = null

    /** One revalidation per endpoint at a time, which every caller meanwhile waits on. */
    private val refreshes = SharedFetch<String, Unit>(scope, windowMs = 0L, now = System::currentTimeMillis)

    fun current(): CurrentRules = synchronized(lock) { stored(endpoint()) } ?: CurrentRules(BuiltInEvaluationRules.rules, etag = null)

    /**
     * Asks the backend whether its rules changed. Any failure keeps the rules there are, so a page
     * waits at most [TIMEOUT_MS] for them.
     */
    suspend fun refresh() {
        val base = endpoint()
        refreshes.get(base) {
            try {
                withTimeoutOrNull(TIMEOUT_MS) {
                    val etag = synchronized(lock) { stored(base)?.etag }
                    val answer = fetch(base, etag)
                    if (answer is RulesAnswer.Document) keep(base, answer)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.i(TAG, "course evaluation rules fetch failed: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun keep(base: String, answer: RulesAnswer.Document) {
        val rules = try {
            EvaluationRulesDocument.decode(answer.body)
        } catch (e: EvaluationRulesUnreadable) {
            Log.i(TAG, "course evaluation rules unreadable: ${e.key}")
            return
        }
        if (!EvaluationRulesCheck.isUsable(rules)) return
        synchronized(lock) {
            if (endpoint() != base) return
            prefs.edit()
                .putString(KEY_PAYLOAD, answer.body)
                .putString(KEY_ETAG, answer.etag.orEmpty())
                .putString(KEY_ENDPOINT, base)
                .apply()
            decoded = null
        }
    }

    // The stored copy if it is [base]'s and the readers can go by it. Called under [lock].
    private fun stored(base: String): CurrentRules? {
        val payload = prefs.getString(KEY_PAYLOAD, null) ?: return null
        if (prefs.getString(KEY_ENDPOINT, null) != base) return null
        val etag = prefs.getString(KEY_ETAG, null)?.takeIf { it.isNotEmpty() }
        val key = "$base\n$etag\n$payload"
        decoded?.takeIf { it.first == key }?.let { return it.second }
        val copy = runCatching { EvaluationRulesDocument.decode(payload) }.getOrNull()
            ?.takeIf { EvaluationRulesCheck.isUsable(it) }
            ?.let { CurrentRules(it, etag) }
        decoded = key to copy
        return copy
    }

    companion object {
        /** How long a page waits for the backend's rules before it reads by the ones there are. */
        const val TIMEOUT_MS = 5_000L

        private const val TAG = "EvaluationRules"
        private const val PREFS_NAME = "course_evaluation_rules"
        private const val KEY_PAYLOAD = "payload"
        private const val KEY_ETAG = "etag"
        private const val KEY_ENDPOINT = "endpoint"
    }
}
