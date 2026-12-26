package org.ntust.app.tigerduck.push

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.DepartingRefresh
import org.ntust.app.tigerduck.auth.DepartingSession
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.network.backend.ApiBase
import org.ntust.app.tigerduck.network.resolveAnnouncementEndpoint
import org.ntust.app.tigerduck.shared.RequestStop
import org.ntust.app.tigerduck.util.logSummary
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** The device unregister a sign-out still owes the backend, with the session it goes out as. */
class PendingUnregister(
    val deviceId: String,
    val session: DepartingSession,
    /** When the sign-out owed it, epoch ms. */
    val owedAt: Long,
    /**
     * How many sends of [session]'s refresh token may have reached the backend without a pair
     * coming back (no reply, or a 5xx), raised on disk before each goes out: kept across
     * launches, so a process ended during a send cannot lead to a third. Only a send the backend
     * certainly did not use ([DepartingRefresh.Unused]) is taken off again.
     */
    val unansweredRefreshes: Int = 0,
) {
    fun with(session: DepartingSession = this.session, unansweredRefreshes: Int = this.unansweredRefreshes) =
        PendingUnregister(deviceId, session, owedAt, unansweredRefreshes)
}

/** Keeps one owed unregister per backend between launches. It holds tokens, so it is stored encrypted. */
interface PendingUnregisterStore {
    fun load(): List<PendingUnregister>

    /** Replaces only this backend's entry; says whether the disk took it before a counted send. */
    fun save(pending: PendingUnregister): Boolean

    /** Clears only [base]'s backend, or every debt when null. */
    fun clear(base: String? = null)
}

/**
 * Sends the device unregister (`DELETE /devices/{id}`) a sign-out owes, as the account that
 * signed out, until the server has it. The server keeps a device registered to the account
 * otherwise, and goes on sending that account's reminders to the phone.
 *
 * It used to go out once, fire and forget, with the access token as it stood at sign-out: an
 * expired one was turned down, and offline nothing went out at all. Now the unregister is kept
 * with the departing session until it lands; an access token that will not last is refreshed
 * first, and the pair that brings is kept with it rather than stored as the session.
 *
 * A backend sign-in since the sign-out, at the backend the debt is owed to, ends the debt: logging
 * in moves the device to the account that signed in, and the server deletes its rows under every
 * other account then. Sent after a sign-in of the same account, the unregister would delete that
 * session's device instead. A sign-in at another backend, which the API endpoint setting can name
 * since the sign-out, moves nothing at this one, and the debt still goes to the backend it is owed
 * to: its tokens are that backend's, whatever the setting names. A backend is one across its API
 * versions ([ApiBase.sameBackend]), and the debt goes at the API the app speaks ([ApiBase.of]):
 * one an older build stored for `/v3` is still that backend's after the move to `/v4`.
 */
@Singleton
class DepartingDeviceUnregister internal constructor(
    private val owed: OwedUnregister,
    /**
     * [PushApiClient.deleteDevice]: the HTTP status; throws [IOException] when no reply came
     * back, or when its last argument, asked right before the request goes, says no.
     */
    private val deleteDevice: suspend (base: String, deviceId: String, accessToken: String, mayDepart: () -> Boolean) -> Int,
    /** [AuthTokenManager.refreshDeparting]: sends nothing once its last argument says no. */
    private val refresh: suspend (DepartingSession, sendsWithoutReply: Int, mayDepart: () -> Boolean) -> DepartingRefresh,
    /** Whether this phone has a session from the backend it is given. */
    private val sessionAt: (base: String) -> Boolean,
    private val now: () -> Long,
    /** The backend the API endpoint setting names now. */
    private val endpoint: () -> String,
) {
    @Inject
    constructor(
        owed: OwedUnregister,
        api: PushApiClient,
        authTokenManager: AuthTokenManager,
        prefs: AppPreferences,
    ) : this(
        owed = owed,
        deleteDevice = api::deleteDevice,
        refresh = authTokenManager::refreshDeparting,
        sessionAt = authTokenManager::hasSessionAt,
        now = System::currentTimeMillis,
        endpoint = { resolveAnnouncementEndpoint(prefs).url },
    )

    enum class Outcome {
        /** Nothing is owed any more: sent, or past sending. */
        DONE,

        /** Still owed: try again later, once there is a network. */
        RETRY,
    }

    private val store = owed.store

    // Shared with a backend sign-in; see OwedUnregister.signingIn.
    private val mutex = owed.mutex

    /** Keeps [deviceId]'s unregister as [session], replacing only what its backend was owed before. */
    suspend fun owe(deviceId: String, session: DepartingSession) =
        mutex.withLock { store.save(PendingUnregister(deviceId, session, now(), session.sendsWithoutReply)) }

    /** Gives up on the debt, dropping the tokens it is kept with. */
    suspend fun abandon() = mutex.withLock { drop() }

    /**
     * Waited for before each send, outside the lock, so a debt is kept meanwhile: the version
     * report's registration on the wire ([VersionReport.awaitAnswered]), whose upsert landing after
     * the DELETE would bring the row back. Set by [PushRegistrationService].
     */
    @Volatile
    internal var awaitBeforeSending: suspend () -> Unit = {}

    suspend fun send(): Outcome {
        awaitBeforeSending()
        return sendOwed()
    }

    private suspend fun sendOwed(): Outcome = mutex.withLock {
        val pending = load() ?: return@withLock Outcome.RETRY
        for (debt in pending.sortedBy { it.owedAt }) {
            if (sendDebt(debt) == Outcome.DONE) drop(debt.session.baseUrl)
        }
        if (load()?.isEmpty() == true) Outcome.DONE else Outcome.RETRY
    }

    private fun load(): List<PendingUnregister>? =
        try {
            store.load()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "owed unregister unreadable: ${e.javaClass.simpleName}")
            null
        }

    private suspend fun sendDebt(pending: PendingUnregister): Outcome {
        if (sessionAt(pending.session.baseUrl)) {
            // See the class comment: a sign-in since moved the device to its account.
            return Outcome.DONE
        }
        if (now() - pending.owedAt >= OWED_AT_MOST_MS) {
            // Past the refresh token's lifetime nothing can go out as the account any more.
            Log.w(TAG, "the unregister was owed past the session's lifetime; it is dropped")
            return Outcome.DONE
        }
        if (heldBack(pending.session.baseUrl)) return Outcome.RETRY
        return try {
            sendAs(pending)
        } catch (e: CancellationException) {
            throw e
        } catch (_: UnregisterHeldBack) {
            // An http backend the setting moved off while the DELETE waited to go: see heldBack.
            Outcome.RETRY
        } catch (e: IOException) {
            Log.w(TAG, "unregister got no reply: ${e.logSummary()}")
            Outcome.RETRY
        } catch (e: Exception) {
            // A reply that could not be read, say. Named by class alone: a message about a
            // refresh reply could quote the tokens in it.
            Log.w(TAG, "unregister failed: ${e.javaClass.simpleName}")
            Outcome.RETRY
        }
    }

    /**
     * Whether the debt waits rather than go to [base]: a plain http backend, which the endpoint
     * setting takes on a private address, that the setting no longer names. On the network the
     * phone is on now, that address may be another host, and the refresh token would reach it in
     * cleartext (#593). The debt is kept, not dropped: it goes out once the setting names that
     * backend again, the only way the backend learns the device left, or is dropped at the end of
     * its lifetime. As the iPhone's retriesKeptSession (tigerduck-app#908). And any backend while
     * requests are stopped, so no send counts that could not go out.
     */
    private fun heldBack(base: String): Boolean = RequestStop.isStopped ||
        base.startsWith("http://", ignoreCase = true) && !ApiBase.sameBackend(base, endpoint())

    // Under the mutex.
    private fun drop(base: String? = null) {
        runCatching { store.clear(base) }
            .onFailure { Log.w(TAG, "owed unregister not cleared: ${it.javaClass.simpleName}") }
    }

    // Checked again right before each DELETE as well as before anything is sent: a session that
    // appeared meanwhile is a sign-in's, which moved the device to its account (class comment).
    // Its login waits for this lock, so this is a second line rather than the first.
    private suspend fun sendAs(pending: PendingUnregister): Outcome {
        var current = pending
        var refreshed = false
        if (current.session.accessExpiresAt - now() < MIN_TOKEN_LIFE_MS) {
            current = renew(current) ?: return afterFailedRefresh()
            refreshed = true
        }
        if (sessionAt(current.session.baseUrl)) return Outcome.DONE
        // A stop that came during the refresh ends here, with the rotated pair kept.
        currentCoroutineContext().ensureActive()
        // Asked again before each send: the setting can move while a refresh or a DELETE is out.
        if (heldBack(current.session.baseUrl)) return Outcome.RETRY
        val base = ApiBase.of(current.session.baseUrl)
        var status = deleteDevice(base, current.deviceId, current.session.accessToken) { !heldBack(base) }
        if (status == 401 && !refreshed) {
            // Turned down before its time, a revoked token, say: a refreshed one may still go out.
            current = renew(current) ?: return afterFailedRefresh()
            if (sessionAt(current.session.baseUrl)) return Outcome.DONE
            if (heldBack(current.session.baseUrl)) return Outcome.RETRY
            status = deleteDevice(base, current.deviceId, current.session.accessToken) { !heldBack(base) }
        }
        return when {
            // 404: the device is not registered to the account any more.
            status in 200..299 || status == 404 -> Outcome.DONE
            status == 429 || status >= 500 -> Outcome.RETRY
            else -> {
                // Turned down for good: sent again it would only be turned down again.
                Log.w(TAG, "unregister refused: HTTP $status")
                Outcome.DONE
            }
        }
    }

    // Under the mutex, written by renew() for afterFailedRefresh() to read.
    private var refreshUnavailable = false

    /**
     * [pending] with a refreshed session, kept before it is used; null when the refresh failed.
     * Finishes even when the caller is cancelled, as a WorkManager stop does, as the session's own
     * refresh does: stopped between the send and the save, the pair the server rotated to would
     * be lost, and the token kept is one the server would take for reuse.
     */
    private suspend fun renew(pending: PendingUnregister): PendingUnregister? = withContext(NonCancellable) {
        var current = pending
        var reply: DepartingRefresh
        do {
            // Held back since the last send, an http backend the setting moved off: left for a
            // later try, with the count and any pair already kept.
            if (heldBack(current.session.baseUrl)) {
                refreshUnavailable = true
                return@withContext null
            }
            // Counted on disk before it goes out: a process ended during the send has it counted.
            // A reply that cannot be read throws, and stays counted, as one that never came.
            val sending = current.with(unansweredRefreshes = current.unansweredRefreshes + 1)
            if (!store.save(sending)) {
                // Counted in memory only, a process ended during the send would come back with
                // the count before it, and a later launch could make the token's third send.
                // SharedPreferences keeps the refused edit in memory, so the count before is
                // written again: left, two refused tries would read as two sends made, and the
                // next try would give up a debt still owed.
                store.save(current)
                Log.w(TAG, "the refresh's send was not counted on disk; it is left for a later try")
                refreshUnavailable = true
                return@withContext null
            }
            // Asked again right before the token goes out: the refresh may first wait for the
            // session's own, and the setting may move meanwhile.
            val base = current.session.baseUrl
            reply = refresh(current.session, current.unansweredRefreshes) { !heldBack(base) }
            // Sent once more at most: the next call refuses at two.
            if (reply == DepartingRefresh.NoReply) current = sending
        } while (reply == DepartingRefresh.NoReply)
        refreshUnavailable = reply == DepartingRefresh.Unavailable || reply == DepartingRefresh.Unused
        when (reply) {
            // Kept before the DELETE: the server rotated the refresh token, and would take the one
            // it replaced for reuse if a later retry sent it.
            is DepartingRefresh.Refreshed ->
                current.with(session = reply.session, unansweredRefreshes = 0).also(store::save)
            // A 5xx: the send stays counted, as the backend may have rotated before a gateway
            // answered. The count on disk is already the send's.
            DepartingRefresh.Unavailable -> null
            DepartingRefresh.Unused -> {
                // Turned away, or never sent: the backend did not use the token, so the count
                // stands as it was. A put-back the disk refuses only leaves the send counted.
                store.save(current)
                null
            }
            else -> null
        }
    }

    private fun afterFailedRefresh(): Outcome =
        if (refreshUnavailable) {
            Outcome.RETRY
        } else {
            Log.w(TAG, "the departing session was turned down; the unregister cannot go out")
            Outcome.DONE
        }

    private companion object {
        const val TAG = "DepartingUnregister"

        // The access token must outlast the DELETE: a minute is ample for one request.
        const val MIN_TOKEN_LIFE_MS = 60_000L

        // The backend's refresh token lifetime (auth_refresh_token_ttl_days in its config).
        const val OWED_AT_MOST_MS = 90L * 24 * 60 * 60 * 1000
    }
}
