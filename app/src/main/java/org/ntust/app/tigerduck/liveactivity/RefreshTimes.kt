package org.ntust.app.tigerduck.liveactivity

import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import org.ntust.app.tigerduck.shared.timeline.ClassSlot
import java.util.Date

/**
 * How often to redraw a live progress bar. Two minutes puts a 50-minute
 * period in 4% steps, which reads as movement without spending an exact
 * alarm a minute on a bar nobody is watching that closely — the exact
 * remaining time is already on screen as a free system-drawn chronometer.
 */
internal const val PROGRESS_TICK_MS = 2 * 60_000L

/**
 * Minimum delay enforced by [boundaryTriggerAt] so a near-instant boundary
 * does not wake the phone in a tight loop. live-updates-compat leaves a post
 * counting down the same 30 s at least before its timeout may take it down,
 * so the refresh that replaces it comes first.
 */
internal const val BOUNDARY_FLOOR_MS = 30_000L

/** How many days past today the next class is looked for: the same weekday next week is the last. */
internal const val NEXT_CLASS_DAYS_AHEAD = 7

/** Fallback alarm delay when a boundary refresh fails or times out. */
internal const val LIVE_UPDATE_RETRY_DELAY_MS = 60_000L

/**
 * Collects the upcoming timestamps the Live Update boundary alarm needs to
 * wake for: the current countdown's end, the next progress-bar tick, the next
 * class's lead-in / start / end, and the next assignment's lead-in / deadline.
 *
 * [firstSlot] is today's first class not yet over, [nextClass] the next to start, on a later
 * day once today's are done, so its lead-in is woken for too. With none within
 * [NEXT_CLASS_DAYS_AHEAD] days, a break, Taipei's next midnight stands in: one look a day, until
 * a class is near enough, even with a deadline further off.
 */
internal fun boundaryCandidates(
    snapshot: LiveActivitySnapshot?,
    firstSlot: LiveActivityResolver.Slot?,
    nextClass: ClassSlot?,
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
    if (nextClass != null) {
        val start = nextClass.startsAt.toEpochMilli()
        candidates += start - classPrepLeadMs
        candidates += start
    } else {
        candidates += now.toInstant().atZone(TaipeiClock.zone).toLocalDate().plusDays(1)
            .atStartOfDay(TaipeiClock.zone).toInstant().toEpochMilli()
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
 * When the boundary alarm fires: the earliest of [candidates] still ahead of
 * [nowMs], or the next of [termFlips] if that comes first.
 */
internal fun boundaryTriggerAt(nowMs: Long, candidates: List<Long>, termFlips: List<Long> = emptyList()): Long {
    // Pad by 1s to make sure we land *after* the boundary tick, not on it,
    // so the resolver sees the new state instead of the prior one.
    val futureCandidates = candidates.filter { it > nowMs }.map { it + 1_000L }
    // Floor at 30s so a near-instant boundary doesn't burn battery. With no
    // boundary ahead at all, look again in 30 min, so the chain never ends.
    val nextBoundary = futureCandidates.minOrNull() ?: (nowMs + 30 * 60_000L)
    // A term flip only ever brings the alarm forward, as it does the
    // widgets' (WidgetBoundaryScheduler.chooseTriggerMillis): taken as a
    // candidate, one months away would stand in for that look.
    val nextFlip = termFlips.filter { it > nowMs }.minOrNull()?.plus(1_000L) ?: nextBoundary
    return minOf(nextBoundary, nextFlip).coerceAtLeast(nowMs + BOUNDARY_FLOOR_MS)
}
