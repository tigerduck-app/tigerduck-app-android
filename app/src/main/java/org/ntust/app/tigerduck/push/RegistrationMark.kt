package org.ntust.app.tigerduck.push

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The last registration of this device that landed: what it said, as a digest, and when (#1051).
 *
 * The app registers at every start of its process, which the hourly background work starts too. One
 * that would say the same again within [VALID_MS] is skipped, so a phone nobody uses tells the
 * backend once a day that it is still there. The digest covers the backend's address, whether an
 * account is signed in, the push token and every field sent, so any change goes out at once. A
 * sign-in ([signedIn]) and a sign-out [clear] it. A change of the device's preferences that fails
 * makes it [lapse] at once, as the backend may then hold another value than it says, or no row of
 * this device's: a process that stays up registers again too then ([hasLapsed]).
 */
@Singleton
class RegistrationMark internal constructor(private val prefs: SharedPreferences, private val nowMs: () -> Long) {
    @Inject constructor(@ApplicationContext context: Context) :
        this(context.getSharedPreferences("push_diagnostics", Context.MODE_PRIVATE), System::currentTimeMillis)

    /** Whether a registration of [content] landed less than a day ago. A clock set back counts as longer. */
    fun covers(content: String): Boolean {
        val age = nowMs() - prefs.getLong("registered_at", 0)
        return age in 0 until VALID_MS && prefs.getString("registered_content", null) == content
    }

    // Which of this process's logins (V3TokenStore.logins) the registration kept went under.
    @Volatile private var keptLogin: Int? = null
    // The one the last sign-in told of here went with.
    @Volatile private var toldLogin = 0

    /** [login] is the one whose session registered the account; null when none did. */
    fun keep(content: String, login: Int?) {
        prefs.edit().putString("registered_content", content).putLong("registered_at", nowMs()).apply()
        keptLogin = login
    }

    /**
     * A sign-in asks for a registration, [login] being the last that stored a session: it goes out
     * whatever the last one said, unless that one waited for this very login and went under it.
     * Once for each login: a sign-in after it that stored no session of its own registers again.
     */
    fun signedIn(login: Int) {
        if (login == toldLogin || login != keptLogin) clear()
        toldLogin = login
    }

    fun clear() = prefs.edit().remove("registered_content").remove("registered_at").apply()

    /** Whether the device was registered and is due again: a day has gone by, or it was made to [lapse]. */
    fun hasLapsed(): Boolean =
        prefs.contains("registered_content") && nowMs() - prefs.getLong("registered_at", 0) !in 0 until VALID_MS

    /** Makes the registration due again, as what the backend holds may not be what it said. */
    fun lapse() = prefs.edit().remove("registered_at").apply()

    companion object {
        const val VALID_MS = 24 * 60 * 60 * 1000L

        /** The digest of a registration of [request] at [backend]. Its token and secret are not kept as they are. */
        internal fun content(backend: String, withAccount: Boolean, serverPush: Boolean, request: DeviceRegisterRequest): String =
            MessageDigest.getInstance("SHA-256")
                .digest(listOf(backend, withAccount, serverPush, Gson().toJson(request)).joinToString("\n").toByteArray())
                .joinToString("") { "%02x".format(it) }
    }
}
