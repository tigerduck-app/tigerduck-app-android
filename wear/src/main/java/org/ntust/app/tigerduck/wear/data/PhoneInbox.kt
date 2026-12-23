package org.ntust.app.tigerduck.wear.data

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.ntust.app.tigerduck.shared.WearProtocol

/** A Data Layer item from the phone, copied out of the platform's buffer. */
internal class PhoneItem(val path: String?, val map: DataMap)

/** [item] copied out of its buffer, or null for one that is no data map. */
internal fun phoneItem(item: DataItem): PhoneItem? = try {
    PhoneItem(item.uri.path, DataMapItem.fromDataItem(item.freeze()).dataMap)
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

    /** Stores [items] as they came. */
    fun receive(items: List<PhoneItem>) {
        inOrder.submit { items.forEach { store(it, told = true) } }
    }

    /**
     * Stores what the Data Layer holds and the watch does not. Read in its turn, so a change told
     * meanwhile is stored after it. Phones the watch was paired with before may still have items:
     * the library credentials' and TLS pins' versions tell the newest, and the schedule's date does.
     */
    fun catchUp() {
        inOrder.submit {
            // Bounded: a Data Layer that never answers must not hold back what comes after.
            val items = withTimeoutOrNull(READ_TIMEOUT_MS) { held() } ?: return@submit
            val (schedules, others) = items.partition { it.path == WearProtocol.Schedule.PATH }
            others.forEach { store(it, told = false) }
            schedules.maxByOrNull { it.syncedAt }?.let { store(it, told = false) }
        }
    }

    /** One item that fails stops none of the others. [told] of a change, rather than found by [catchUp]. */
    private suspend fun store(item: PhoneItem, told: Boolean) {
        try {
            when (item.path) {
                WearProtocol.Schedule.PATH -> if (told || !holdsSchedule(item)) storeSchedule(item.map)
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

    private val PhoneItem.syncedAt: Long get() = map.getLong(WearProtocol.Schedule.KEY_SYNCED_AT)

    private suspend fun holdsSchedule(item: PhoneItem): Boolean = schedule().flow.first().syncedAtMs == item.syncedAt

    private suspend fun storeSchedule(map: DataMap) {
        val courses = map.getByteArray(WearProtocol.Schedule.KEY_COURSES) ?: return
        val syncedAt = map.getLong(WearProtocol.Schedule.KEY_SYNCED_AT)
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
            held = {
                val buffer = Wearable.getDataClient(app).dataItems.await()
                try {
                    buffer.mapNotNull(::phoneItem)
                } finally {
                    buffer.release()
                }
            },
            onSchedule = { notifyTileAndComplication(app) },
        )
    }
}

private fun logFailure(e: Exception) {
    Log.e(TAG, "failed to apply a payload: ${e.javaClass.simpleName}")
}

private const val TAG = "WearBridge"
