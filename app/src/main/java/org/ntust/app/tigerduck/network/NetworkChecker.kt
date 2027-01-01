package org.ntust.app.tigerduck.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.flowWithLifecycle
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeoutOrNull
import org.ntust.app.tigerduck.di.ApplicationScope
import org.ntust.app.tigerduck.shared.RequestStop
import org.ntust.app.tigerduck.util.SharedFetch
import org.ntust.app.tigerduck.util.logSummary

/**
 * Whether the device can reach the internet.
 *
 * Android's own answer is its validation: the system reached Google's check page over the network.
 * A yes stands. A no may be wrong for as long as the network lasts, where that page is blocked or
 * its check failed once, while the school and the backend answer; the app then said there was no
 * connection until the network changed. So a no is asked again with a request of our own
 * ([ReachabilityProbe]), and only one that got through turns it into a yes (as iOS's
 * `NetworkMonitor`, tigerduck-app#1249). A probe that failed is never kept.
 */
@Singleton
class NetworkChecker internal constructor(
    private val context: Context,
    scope: CoroutineScope,
    private val now: () -> Long,
    private val probe: suspend () -> Boolean,
) {
    @Inject constructor(
        @ApplicationContext context: Context,
        @ApplicationScope scope: CoroutineScope,
        probe: ReachabilityProbe,
    ) : this(context, scope, SystemClock::elapsedRealtime, probe::answered)

    private class Reached(val network: Long, val atMs: Long)

    /** The network the last probe got through, null once one did not. Written by the probe alone ([ask]). */
    @Volatile
    private var reached: Reached? = null

    /** Counts the probes that got through a network none had, which the system tells nothing of. */
    private val gotThrough = MutableStateFlow(0)

    /** One probe per network at a time, which every caller meanwhile waits on; no answer is kept here. */
    private val probes = SharedFetch<Long, Boolean>(scope, windowMs = 0L, now = now)

    private val connectivity: ConnectivityManager
        get() = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    /** Whether the phone saves data on the network it is on, so nothing should load before it is asked for. */
    fun savesData(): Boolean =
        connectivity.isActiveNetworkMetered && connectivity.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED

    /**
     * What is known without asking anything: the system validated the network, or a probe got
     * through this one in the last [KNOWN_FOR_MS]. For a caller that cannot wait.
     */
    fun isAvailable(): Boolean = isKnown(KNOWN_FOR_MS)

    /**
     * Whether there is a network, asked with a probe unless the system says so or one got through in
     * the last [REACHED_FOR_MS]. A network that changed, or was validated, meanwhile is asked about
     * anew; all of it takes [ANSWER_WITHIN_MS] at most, and what is known by then is the answer.
     */
    suspend fun isReachable(): Boolean = !RequestStop.isStopped && withTimeoutOrNull(ANSWER_WITHIN_MS) {
        while (!isKnown(REACHED_FOR_MS)) {
            if (RequestStop.isStopped) return@withTimeoutOrNull false
            val network = activeNetwork()
            val answered = probes.get(network) { ask(network) }
            if (!answered && activeNetwork() == network && !isValidated()) return@withTimeoutOrNull false
        }
        true
    } ?: isKnown(REACHED_FOR_MS)

    // Kept here, as the probe ends, not by its callers: one resumed late would put an older answer over a newer.
    private suspend fun ask(network: Long): Boolean = probe().also { answered ->
        if (activeNetwork() != network) return@also
        val isNews = answered && reached?.network != network
        reached = if (answered) Reached(network, now()) else null
        if (isNews) gotThrough.value++
    }

    // None while requests are stopped (RequestStop), so nothing is asked that could not go out.
    private fun isKnown(withinMs: Long): Boolean = !RequestStop.isStopped &&
        (isValidated() || reached?.let { it.network == activeNetwork() && now() - it.atMs < withinMs } == true)

    /**
     * Emits each time a request that found no network is worth another try, while the app is in
     * front: on the return to it, which may bring no network change, and as the network changes,
     * is validated, leaves its sign-in page or is no longer blocked. And as anyone's probe gets
     * through where the last one did not, and once requests are no longer stopped.
     */
    val returns: Flow<Unit> get() = changes().flowWithLifecycle(ProcessLifecycleOwner.get().lifecycle)

    /** [returns], for as long as it is collected. */
    internal fun changes(): Flow<Unit> = merge(
        systemChanges(),
        gotThrough.drop(1).map { },
        RequestStop.stopped.drop(1).filter { !it }.map { },
    )

    private fun systemChanges(): Flow<Unit> = callbackFlow {
        trySend(Unit)
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var last: Any? = null

            // Called for each change of signal or speed too, which is no news.
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                val captive = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
                val state = Triple(network, networkCapabilities.isValidated, captive)
                if (state != last) trySend(Unit)
                last = state
            }

            override fun onLost(network: Network) {
                last = null
            }

            override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
                if (!blocked) trySend(Unit)
            }
        }
        val registered = runCatching { connectivity.registerDefaultNetworkCallback(callback) }
            .onFailure { Log.w(TAG, "could not watch the network: ${it.logSummary()}") }.isSuccess
        awaitClose { if (registered) connectivity.unregisterNetworkCallback(callback) }
    }.conflate()

    private fun isValidated(): Boolean {
        val manager = connectivity
        return manager.getNetworkCapabilities(manager.activeNetwork ?: return false)?.isValidated == true
    }

    /** The default network's handle; [NO_NETWORK] when the system names none, which a probe may prove wrong too. */
    private fun activeNetwork(): Long = connectivity.activeNetwork?.networkHandle ?: NO_NETWORK

    private val NetworkCapabilities.isValidated: Boolean
        get() = hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

    private companion object {
        const val TAG = "NetworkChecker"

        /** As long as iOS trusts a probe that got through. */
        const val REACHED_FOR_MS = 30_000L

        /** Longer, for the callers that do not ask: between two of the probes that keep it fresh. */
        const val KNOWN_FOR_MS = 5 * 60_000L

        /** As long as iOS waits for its probe. */
        const val ANSWER_WITHIN_MS = 3_000L
        const val NO_NETWORK = 0L
    }
}
