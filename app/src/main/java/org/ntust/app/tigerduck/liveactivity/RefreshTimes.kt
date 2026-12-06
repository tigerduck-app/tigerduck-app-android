package org.ntust.app.tigerduck.liveactivity

import org.ntust.app.tigerduck.data.model.Assignment
import java.util.Date

/**
 * How often to redraw a live progress bar. Two minutes puts a 50-minute
 * period in 4% steps, which reads as movement without spending an exact
 * alarm a minute on a bar nobody is watching that closely — the exact
 * remaining time is already on screen as a free system-drawn chronometer.
 */
internal const val PROGRESS_TICK_MS = 2 * 60_000L

/**
 * Minimum delay enforced by [boundaryTriggerAt] and [reminderWakeAt] so a
 * near-instant boundary does not wake the phone in a tight loop.
 */
internal const val BOUNDARY_FLOOR_MS = 30_000L

/**
 * How long a Live Update counting down is left up past the later of its end
 * and the 30s floor on the refresh that replaces it ([BOUNDARY_FLOOR_MS])
 * before Android's NotificationManagerService drops it on its own;
 * [liveUpdateTimeoutMs] has what that comes to past the countdown's end.
 * Normally the boundary alarm transitions or cancels first; this only fires
 * when an OEM process freezer defers the alarm, preventing an ongoing
 * chronometer from counting into negative hours indefinitely.
 */
internal const val LIVE_UPDATE_TIMEOUT_GRACE_MS = 10_000L

/** Fallback alarm delay when a boundary refresh fails or times out. */
internal const val LIVE_UPDATE_RETRY_DELAY_MS = 60_000L

/**
 * How long before a redraw as the screen comes on what it shows has to have
 * begun for it to post that without a chime; see [changedLongAgo].
 */
internal const val MISSED_CHANGE_MS = 60_000L

/**
 * Whether what [snapshot] shows began more than [MISSED_CHANGE_MS] before
 * [now], going by its [LiveActivitySnapshot.lastBoundary]: a change of scenario
 * a redraw finds then happened while the phone slept, and a chime for it would
 * announce nothing. One only just crossed is not: Android 14 and newer hold a
 * screen-on for a cached process, and it can land seconds after a class started
 * with the screen on. False when that is not known, so a change of unknown age
 * still sounds rather than going by unheard.
 */
internal fun changedLongAgo(snapshot: LiveActivitySnapshot?, now: Date): Boolean {
    val since = snapshot?.lastBoundary ?: return false
    return now.time - since.time > MISSED_CHANGE_MS
}

/**
 * Value for `NotificationCompat.Builder.setTimeoutAfter` on a Live Update
 * counting down to [targetMs], or null when no timeout should be set (target
 * already passed, or the debug clock is frozen so real wall time should not
 * dismiss a held preview).
 *
 * The post expires at `max(target, now + 30s) + 10s`: 10s past the countdown's
 * end when posted 30s or more before it, and up to 40s past it when posted
 * later, since [boundaryTriggerAt] floors the refresh that replaces it at 30s
 * ([BOUNDARY_FLOOR_MS]) and expiring before that would leave the island blank
 * until it fires. Either way it expires 9 to 10s after that refresh's alarm.
 */
internal fun liveUpdateTimeoutMs(targetMs: Long, nowMs: Long, frozen: Boolean): Long? {
    if (frozen || targetMs <= nowMs) return null
    return maxOf(targetMs - nowMs, BOUNDARY_FLOOR_MS) + LIVE_UPDATE_TIMEOUT_GRACE_MS
}

/**
 * Collects the upcoming timestamps the Live Update boundary alarm needs to
 * wake for: the current countdown's end, the next progress-bar tick, the next
 * class's lead-in / start / end, and the next assignment's lead-in / deadline.
 */
internal fun boundaryCandidates(
    snapshot: LiveActivitySnapshot?,
    firstSlot: LiveActivityResolver.Slot?,
    assignments: List<Assignment>,
    now: Date,
    classPrepLeadMs: Long,
    assignmentLeadMs: Long,
): List<Long> {
    val candidates = mutableListOf<Long>()
    snapshot?.countdownTarget?.time?.let { candidates += it }
    if (snapshot?.progress != null) candidates += now.time + PROGRESS_TICK_MS
    if (firstSlot != null) {
        (firstSlot.start.time - classPrepLeadMs).takeIf { it > now.time }?.let { candidates += it }
        firstSlot.start.time.takeIf { it > now.time }?.let { candidates += it }
        firstSlot.end.time.takeIf { it > now.time }?.let { candidates += it }
    }
    assignments.asSequence()
        .mapNotNull { a -> a.studentDueDate?.takeIf { !a.isCompleted && it.after(now) } }
        .minOrNull()?.let { due ->
            candidates += due.time - assignmentLeadMs
            candidates += due.time
        }
    return candidates
}

/**
 * When the boundary alarm fires with no Live Update to follow: just after the
 * class reminders next need a refresh ([remindersWakeMs], see
 * armClassReminders), padded and floored as [boundaryTriggerAt] does, or null
 * for none.
 */
internal fun reminderWakeAt(nowMs: Long, remindersWakeMs: Long?): Long? =
    remindersWakeMs?.takeIf { it > nowMs }?.let { (it + 1_000L).coerceAtLeast(nowMs + BOUNDARY_FLOOR_MS) }

/**
 * When the boundary alarm fires: the earliest of [candidates] still ahead of
 * [nowMs], or the next of [termFlips] if that comes first.
 */
internal fun boundaryTriggerAt(nowMs: Long, candidates: List<Long>, termFlips: List<Long> = emptyList()): Long {
    // Pad by 1s to make sure we land *after* the boundary tick, not on it,
    // so the resolver sees the new state instead of the prior one.
    val futureCandidates = candidates.filter { it > nowMs }.map { it + 1_000L }
    // Floor at 30s so a near-instant boundary doesn't burn battery, and
    // ceil at 30 min so a long-idle stretch still gets a watchdog refresh.
    val nextBoundary = futureCandidates.minOrNull() ?: (nowMs + 30 * 60_000L)
    // A term flip only ever brings the alarm forward, as it does the
    // widgets' (WidgetBoundaryScheduler.chooseTriggerMillis): taken as a
    // candidate, one months away would stand in for the watchdog.
    val nextFlip = termFlips.filter { it > nowMs }.minOrNull()?.plus(1_000L) ?: nextBoundary
    return minOf(nextBoundary, nextFlip).coerceAtLeast(nowMs + BOUNDARY_FLOOR_MS)
}

/**
 * When the minute alarm fires for a countdown to [targetMs]: just after its
 * minute next changes, padded like the boundaries above. No floor: a post
 * landing just before the change would otherwise leave the island a minute
 * behind for up to half a minute, and a running clock brings the change
 * round only once a minute.
 */
internal fun minuteChangeTriggerAt(targetMs: Long, nowMs: Long): Long =
    StaticCountdown.nextChangeAt(targetMs, nowMs) + 1_000L
