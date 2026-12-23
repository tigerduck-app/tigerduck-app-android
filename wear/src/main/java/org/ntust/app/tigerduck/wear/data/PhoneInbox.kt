package org.ntust.app.tigerduck.wear.data

import android.content.Context
import android.util.Log
import com.google.android.gms.common.api.Releasable
import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.ntust.app.tigerduck.shared.WearProtocol
import java.util.concurrent.atomic.AtomicBoolean

/** A Data Layer item copied out of the platform's buffer, and the phone it is from ([node], the Data Layer's name for it). */
internal class PhoneItem(val node: String?, val path: String?, val map: DataMap)

/** [item] copied out of its buffer, or null for one that is no data map. */
internal fun phoneItem(item: DataItem): PhoneItem? = try {
    PhoneItem(item.uri.host, item.uri.path, DataMapItem.fromDataItem(item.freeze()).dataMap)
} catch (e: Exception) {
    Log.e(TAG, "unreadable item: ${e.javaClass.simpleName}")
    null
}

/**
 * Stores what the phone sends, for the whole process, one payload at a time in the order it came,
 * so an older one's write never lands over a newer one's.
 *
 * The Data Layer tells the watch of a change once, and a change told as the process ends, or while
 * the watch's storage could not be opened, is not told again. A library sign-out lost that way
 * would leave the account on the watch. The items themselves stay in the Data Layer, the newest of
 * each path, so [catchUp] reads them as the app starts and stores what was missed, with no need of
 * the phone.
 */
internal class PhoneInbox(
    scope: CoroutineScope,
    private val schedule: () -> SchedulePersistence,
    private val credentials: () -> WatchLibraryCredentialStore,
    private val pins: () -> WatchTlsPins,
    /** The items the Data Layer holds now. */
    private val held: suspend () -> List<PhoneItem>,
    private val onSchedule: () -> Unit,
) {
    private val inOrder = InArrivalOrder(scope, ::logFailure)

    private val catchingUp = AtomicBoolean()

    /** The phone last told of a schedule, stored or not: one whose write failed is still the watch's phone. */
    @Volatile
    private var toldBy: String? = null

    /**
     * Stores [items], which the watch was just told of. A schedule is stored as its phone's item
     * stands now: by its turn the one told of may be older than what [catchUp] has read, and their
     * dates cannot say so, as a phone's clock can move back. When that item cannot be read the dates
     * are all there is: one older than the phone's stored one waits for the next [catchUp].
     */
    fun receive(items: List<PhoneItem>) {
        inOrder.submit {
            val now = if (items.any { it.isSchedule }) readHeld() else emptyList()
            items.forEach { told ->
                if (told.isSchedule) {
                    toldBy = told.node
                    if (now == null && isOlderThanStored(told)) return@forEach
                }
                store(now?.find { told.isSchedule && it.isSchedule && it.node == told.node } ?: told, told = true)
            }
        }
    }

    /**
     * Stores what the Data Layer holds and the watch does not; one at a time, so a call made during
     * another is that one's. Phones the watch was paired with before may still have items. The
     * library credentials' and TLS pins' versions tell the newest; a schedule is taken only from the
     * phone the watch last had one from, or from the only one there is, and any other phone's when told.
     */
    fun catchUp() {
        if (!catchingUp.compareAndSet(false, true)) return
        inOrder.submit {
            try {
                val (schedules, others) = readHeld().orEmpty().partition { it.isSchedule }
                others.forEach { store(it, told = false) }
                if (schedules.isEmpty()) return@submit
                val phone = toldBy ?: schedule().flow.first().phoneNode
                val item = if (phone == null) schedules.singleOrNull() else schedules.find { it.node == phone }
                if (item != null) store(item, told = false)
            } finally {
                catchingUp.set(false)
            }
        }
    }

    /** What the Data Layer holds, or null when it fails or, so as not to hold back what comes after, is slow. */
    private suspend fun readHeld(): List<PhoneItem>? = try {
        withTimeoutOrNull(READ_TIMEOUT_MS) { held() }
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        logFailure(e)
        null
    }

    /** No when what is stored cannot be read: that must not stop the items beside [told]. */
    private suspend fun isOlderThanStored(told: PhoneItem): Boolean = try {
        val stored = schedule().flow.first()
        stored.phoneNode == told.node && told.map.getLong(WearProtocol.Schedule.KEY_SYNCED_AT) < (stored.syncedAtMs ?: 0L)
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        logFailure(e)
        false
    }

    private val PhoneItem.isSchedule: Boolean get() = path == WearProtocol.Schedule.PATH

    /** One item that fails stops none of the others. [told] of a change, rather than found by [catchUp]. */
    private suspend fun store(item: PhoneItem, told: Boolean) {
        try {
            when (item.path) {
                WearProtocol.Schedule.PATH -> storeSchedule(item)
                WearProtocol.LibraryCredentials.PATH -> storeLibraryCredentials(item.map, told)
                WearProtocol.TlsPins.PATH -> storeTlsPins(item.map)
            }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            logFailure(e)
        } catch (e: Exception) {
            // Such as a truncated gzip payload, or encrypted storage that would not open.
            logFailure(e)
        }
    }

    /** Not one the watch holds already: a change that starts the process is found by [catchUp] and told as well. */
    private suspend fun storeSchedule(item: PhoneItem) {
        val map = item.map
        val courses = map.getByteArray(WearProtocol.Schedule.KEY_COURSES) ?: return
        val syncedAt = map.getLong(WearProtocol.Schedule.KEY_SYNCED_AT)
        val stored = schedule().flow.first()
        if (stored.phoneNode == item.node && stored.syncedAtMs == syncedAt) return
        schedule().write(
            coursesGzipped = courses,
            accentHex = map.getString(WearProtocol.Schedule.KEY_ACCENT) ?: SchedulePersistence.DEFAULT_ACCENT,
            accentGradient = accentGradientOf(map),
            syncedAtMs = syncedAt,
            loggedIn = map.getBoolean(WearProtocol.Schedule.KEY_LOGGED_IN),
            languageTag = map.getString(WearProtocol.Schedule.KEY_LANGUAGE),
            // Older phones predate this key — DataMap.getBoolean defaults to
            // false in that case, which matches the safe "protection on" path.
            disableScreenCaptureProtection = map.getBoolean(WearProtocol.Schedule.KEY_DISABLE_SCREEN_CAPTURE_PROTECTION),
            // Null from a phone that predates the key: no quiet days.
            quietDays = map.getStringArrayList(WearProtocol.Schedule.KEY_QUIET_DAYS),
            // Null from a phone that predates the key: TigerDuck's cards.
            visualPreset = map.getString(WearProtocol.Schedule.KEY_VISUAL_PRESET),
            // Null from a phone that predates the key: every class as the timetable has it.
            courseChanges = map.getString(WearProtocol.Schedule.KEY_COURSE_CHANGES),
            phoneNode = item.node,
        )
        Log.d(TAG, "received snapshot, lag=${System.currentTimeMillis() - syncedAt} ms")
        onSchedule()
    }

    private fun storeLibraryCredentials(map: DataMap, told: Boolean) {
        val hasCredentials = map.getBoolean(WearProtocol.LibraryCredentials.KEY_HAS_CREDENTIALS)
        val version = map.getLong(WearProtocol.LibraryCredentials.KEY_VERSION)
        val sentAt = map.getLong(WearProtocol.LibraryCredentials.KEY_ISSUED_AT_MS)
        // An account with no date, from a phone older than this watch build, counts its days on the
        // watch from when it came. One found later has no such day: each start would begin them anew.
        if (hasCredentials && sentAt <= 0L && !told) return
        val result = credentials().applyPush(
            hasCredentials = hasCredentials,
            username = map.getString(WearProtocol.LibraryCredentials.KEY_USERNAME),
            password = map.getString(WearProtocol.LibraryCredentials.KEY_PASSWORD),
            token = map.getString(WearProtocol.LibraryCredentials.KEY_TOKEN),
            tokenExpiry = map.getLong(WearProtocol.LibraryCredentials.KEY_TOKEN_EXPIRY),
            version = version,
            issuedAtMs = sentAt.takeIf { it > 0L } ?: System.currentTimeMillis(),
        )
        Log.d(TAG, "library credentials push: $result (version=$version, has=$hasCredentials)")
    }

    private fun storeTlsPins(map: DataMap) = pins().applyPush(
        envelope = map.getByteArray(WearProtocol.TlsPins.KEY_ENVELOPE),
        acceptances = map.getString(WearProtocol.TlsPins.KEY_ACCEPTANCES),
        version = map.getLong(WearProtocol.TlsPins.KEY_VERSION),
    )

    companion object {
        private const val READ_TIMEOUT_MS = 10_000L

        @Volatile
        private var instance: PhoneInbox? = null

        fun get(context: Context): PhoneInbox = instance ?: synchronized(this) {
            instance ?: of(context.applicationContext).also { instance = it }
        }

        private fun of(app: Context) = PhoneInbox(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            schedule = { SchedulePersistenceHolder.get(app) },
            credentials = { WatchLibraryCredentialStore.get(app) },
            pins = { WatchTlsPins.get(app) },
            held = { Wearable.getDataClient(app).dataItems.copied { it.mapNotNull(::phoneItem) }.await() },
            onSchedule = { notifyTileAndComplication(app) },
        )
    }
}

/** The buffer's contents through [copy], and the buffer released, also when no one waits for them any more. */
internal fun <B : Releasable, T> Task<B>.copied(copy: (B) -> T): Task<T> = continueWith(Dispatchers.IO.asExecutor()) { read ->
    val buffer = read.result
    try {
        copy(buffer)
    } finally {
        buffer.release()
    }
}

private fun logFailure(e: Exception) {
    Log.e(TAG, "failed to apply a payload: ${e.javaClass.simpleName}")
}

private const val TAG = "WearBridge"
