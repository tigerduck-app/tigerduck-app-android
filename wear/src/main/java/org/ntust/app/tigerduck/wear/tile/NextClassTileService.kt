package org.ntust.app.tigerduck.wear.tile

import android.content.Context
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.shared.TodayClassEntry
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import org.ntust.app.tigerduck.wear.data.SchedulePersistenceHolder
import org.ntust.app.tigerduck.wear.data.WatchSnapshot
import org.ntust.app.tigerduck.wear.inLanguage
import java.time.LocalDateTime
import kotlin.coroutines.cancellation.CancellationException

/**
 * The minutes after [minuteOfDay] at which the tile's state changes, earliest first: each block's
 * start, and its end, the minute the class is over (start <= now < end). Classes can overlap, so the
 * blocks' order doesn't give these in order.
 */
internal fun tileTransitionMinutes(blocks: List<TodayClassEntry>, minuteOfDay: Int): List<Int> {
    val transitions = mutableListOf<Int>()
    for (block in blocks) {
        if (block.startMinute > minuteOfDay) transitions += block.startMinute
        transitions += block.endMinute
    }
    return transitions.distinct().sorted()
}

private const val END_OF_DAY_MINUTE = 24 * 60

/**
 * The tile's timeline from [now]: what it shows now, then, once a class is synced, what it shows
 * from each minute today its state changes ([tileTransitionMinutes]), so the platform swaps the
 * layout at each class's start and end without waking the service. Worded in the language the phone
 * synced, which is resolved once for every entry ([inLanguage]).
 */
internal fun tileTimeline(context: Context, snapshot: WatchSnapshot, now: LocalDateTime): TimelineBuilders.Timeline {
    val today = now.toLocalDate()
    val minuteOfDay = now.hour * 60 + now.minute
    // Each entry's [tileText] then keeps it as it is.
    val words = context.inLanguage(snapshot.languageTag)
    fun layoutAt(minute: Int) = tileLayout(tileText(words, snapshot, today, minute), context.packageName)

    val timeline = TimelineBuilders.Timeline.Builder()
        .addTimelineEntry(TimelineBuilders.TimelineEntry.Builder().setLayout(layoutAt(minuteOfDay)).build())
    if (snapshot.syncedAtMs == null || snapshot.courses.isEmpty()) return timeline.build()

    val todayBaseMs = today.atStartOfDay(TaipeiClock.zone).toInstant().toEpochMilli()
    val blocks = snapshot.todaysClasses(today, minuteOfDay).filter { it.endMinute > minuteOfDay }
    val transitions = tileTransitionMinutes(blocks, minuteOfDay)
    for ((i, from) in transitions.withIndex()) {
        val to = transitions.getOrElse(i + 1) { END_OF_DAY_MINUTE }
        if (from >= to) continue
        val validity = TimelineBuilders.TimeInterval.Builder()
            .setStartMillis(todayBaseMs + from.toLong() * 60_000L)
            .setEndMillis(todayBaseMs + to.toLong() * 60_000L)
            .build()
        timeline.addTimelineEntry(
            TimelineBuilders.TimelineEntry.Builder().setValidity(validity).setLayout(layoutAt(from)).build(),
        )
    }
    return timeline.build()
}

class NextClassTileService : TileService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    override fun onTileRequest(
        request: RequestBuilders.TileRequest,
    ): ListenableFuture<TileBuilders.Tile> {
        return CallbackToFutureAdapter.getFuture { completer ->
            serviceScope.launch {
                try {
                    val snapshot = SchedulePersistenceHolder.get(this@NextClassTileService).flow.first()
                    completer.set(buildTile(snapshot))
                } catch (e: CancellationException) {
                    // The service went away first: cancelled rather than left waiting forever.
                    completer.setCancelled()
                    throw e
                } catch (e: Exception) {
                    completer.setException(e)
                }
            }
            "NextClassTileService.onTileRequest"
        }
    }

    override fun onTileResourcesRequest(
        request: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> {
        val resources = ResourceBuilders.Resources.Builder().setVersion(RESOURCES_VERSION).build()
        return CallbackToFutureAdapter.getFuture { completer ->
            completer.set(resources)
            "NextClassTileService.onTileResourcesRequest"
        }
    }

    private fun buildTile(snapshot: WatchSnapshot): TileBuilders.Tile =
        TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
            .setTileTimeline(tileTimeline(this, snapshot, AppClock.localDateTime()))
            .setFreshnessIntervalMillis(FALLBACK_FRESHNESS_MS)
            .build()

    companion object {
        private const val RESOURCES_VERSION = "1"
        private const val FALLBACK_FRESHNESS_MS = 3_600_000L

        fun requestUpdate(context: Context) {
            getUpdater(context).requestUpdate(NextClassTileService::class.java)
        }
    }
}
