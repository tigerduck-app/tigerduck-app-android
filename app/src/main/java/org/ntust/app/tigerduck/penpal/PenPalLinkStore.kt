package org.ntust.app.tigerduck.penpal

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.ntust.app.tigerduck.auth.session.AccountScoped
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.account.SignInBound
import org.ntust.app.tigerduck.util.logSummary
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The student's own pairing link, which stays the same until they reset it (iOS
 * PenPalLinkModel.swift). The last one read is kept, so it shows at once, and with no connection
 * too. Its callers ask [PenPalGate.blocked] first; the school's sign-out drops it.
 */
@Singleton
class PenPalLinkStore internal constructor(
    private val prefs: SharedPreferences,
    private val backend: PenPalBackend,
    /** Where a reset runs, past the page that asked for it. */
    private val scope: CoroutineScope,
) : AccountScoped {
    @Inject constructor(@ApplicationContext context: Context, backend: PenPalBackend, @ApplicationScope scope: CoroutineScope) :
        this(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE), backend, scope)

    private val _own = MutableStateFlow(stored())

    /** The link as last read; null before the first read. */
    val own: StateFlow<OwnPenPalLink?> = _own.asStateFlow()

    private val lock = Any()

    // Raised as a reset begins and as its link lands, so a link read before or during one, which may
    // be the old one, is dropped. Under [lock].
    private var resets = 0
    private val running = SignInBound<Deferred<PenPalPairingFailure?>?>(null)

    override fun forgetAccount() {
        prefs.edit().remove(KEY_LINK).apply()
        _own.value = null
    }

    /** Reads the link; answers why it could not, or null. A reset under way is waited for first. */
    suspend fun read(signIn: SignIn): PenPalPairingFailure? {
        while (true) {
            running.value?.join()
            val begun = synchronized(lock) { resets }
            val failure = try {
                val link = backend.link(signIn)
                val taken = synchronized(lock) { (begun == resets).also { if (it) take(link, signIn) } }
                if (taken) return null
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "pen pal link not read: ${e.logSummary()}")
                PenPalPairingFailure.of(e)
            }
            if (!signIn.isCurrent) return null
            if (synchronized(lock) { begun == resets }) return failure
        }
    }

    /** Puts another link in place of the one there is; answers why it could not, or null. A second call shares the first's answer. */
    suspend fun reset(signIn: SignIn): PenPalPairingFailure? = synchronized(lock) {
        running.value?.takeIf { it.isActive } ?: run {
            resets++
            scope.async {
                try {
                    val link = backend.resetLink(signIn)
                    synchronized(lock) { resets++; take(link, signIn) }
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "pen pal link not reset: ${e.logSummary()}")
                    if (signIn.isCurrent) PenPalPairingFailure.of(e) else null
                }
            }.also { running.set(it, signIn) }
        }
    }.await()

    /** Shows [link], which no backend gave: the demo's. It is not kept. */
    fun show(link: OwnPenPalLink, signIn: SignIn) {
        signIn.ifCurrent { _own.value = link }
    }

    private fun take(link: OwnPenPalLink, signIn: SignIn) {
        signIn.ifCurrent {
            prefs.edit().putString(KEY_LINK, json(link)).apply()
            _own.value = link
        }
    }

    private fun stored(): OwnPenPalLink? = prefs.getString(KEY_LINK, null)?.let { text ->
        try {
            val json = JsonParser.parseString(text).asJsonObject
            val student = PenPalStudent(json.get("student_id").asString, json.get("name")?.asString, json.get("moodle_user_id")?.asInt)
            OwnPenPalLink(json.get("link").asString, student)
        } catch (_: RuntimeException) {
            // Written by a build that kept it in another form: the next read keeps it again.
            null
        }
    }

    private companion object {
        const val TAG = "PenPalLink"
        const val PREFS_NAME = "pen_pal_link"
        const val KEY_LINK = "link"

        fun json(own: OwnPenPalLink): String = JsonObject().apply {
            addProperty("link", own.link)
            addProperty("student_id", own.student.studentId)
            own.student.name?.let { addProperty("name", it) }
            own.student.moodleUserId?.let { addProperty("moodle_user_id", it) }
        }.toString()
    }
}
