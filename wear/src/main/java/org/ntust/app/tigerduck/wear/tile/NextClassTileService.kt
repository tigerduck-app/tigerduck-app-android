package org.ntust.app.tigerduck.wear.tile

import android.content.Context
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.LayoutElementBuilders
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
import java.time.LocalDate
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

    private fun buildTile(snapshot: WatchSnapshot): TileBuilders.Tile {
        val now = AppClock.localDateTime()
        val today = now.toLocalDate()
        val minuteOfDay = now.hour * 60 + now.minute

        val timeline = TimelineBuilders.Timeline.Builder()

        timeline.addTimelineEntry(
            TimelineBuilders.TimelineEntry.Builder()
                .setLayout(layoutFor(snapshot, today, minuteOfDay))
                .build()
        )

        if (snapshot.syncedAtMs != null && snapshot.courses.isNotEmpty()) {
            addFutureEntries(timeline, snapshot, today, minuteOfDay)
        }

        return TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
            .setTileTimeline(timeline.build())
            .setFreshnessIntervalMillis(FALLBACK_FRESHNESS_MS)
            .build()
    }

    /**
     * Pre-compute timeline entries for each future class-state transition today
     * so the platform swaps layouts at class boundaries without waking the service.
     */
    private fun addFutureEntries(
        timeline: TimelineBuilders.Timeline.Builder,
        snapshot: WatchSnapshot,
        today: LocalDate,
        minuteOfDay: Int,
    ) {
        val todayBaseMs = today
            .atStartOfDay(TaipeiClock.zone)
            .toInstant().toEpochMilli()

        val blocks = snapshot.todaysClasses(today, minuteOfDay)
            .filter { it.endMinute > minuteOfDay }

        val transitions = tileTransitionMinutes(blocks, minuteOfDay)

        for (i in transitions.indices) {
            val from = transitions[i]
            val to = transitions.getOrElse(i + 1) { END_OF_DAY_MINUTE }
            if (from >= to) continue

            timeline.addTimelineEntry(
                TimelineBuilders.TimelineEntry.Builder()
                    .setValidity(
                        TimelineBuilders.TimeInterval.Builder()
                            .setStartMillis(todayBaseMs + from.toLong() * 60_000L)
                            .setEndMillis(todayBaseMs + to.toLong() * 60_000L)
                            .build()
                    )
                    .setLayout(layoutFor(snapshot, today, from))
                    .build()
            )
        }
    }

    private fun layoutFor(snapshot: WatchSnapshot, today: LocalDate, minuteOfDay: Int): LayoutElementBuilders.Layout =
        tileLayout(tileText(this, snapshot, today, minuteOfDay), packageName)

    companion object {
        private const val RESOURCES_VERSION = "1"
        private const val END_OF_DAY_MINUTE = 24 * 60
        private const val FALLBACK_FRESHNESS_MS = 3_600_000L

        fun requestUpdate(context: Context) {
            getUpdater(context).requestUpdate(NextClassTileService::class.java)
        }
    }
}
