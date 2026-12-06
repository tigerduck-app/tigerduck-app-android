package org.ntust.app.tigerduck.liveactivity

import org.ntust.app.tigerduck.AppLink
import org.ntust.app.tigerduck.shared.AccentGradient
import java.util.Date

enum class LiveActivityScenario { IN_CLASS, CLASS_PREPARING, ASSIGNMENT_URGENT }

/**
 * Minimum payload the Live Update notification needs to render. Kept narrow on
 * purpose so the resolver stays pure and easy to test.
 */
data class LiveActivitySnapshot(
    val scenario: LiveActivityScenario,
    val title: String,
    val subtitle: String,
    val locationText: String?,
    val instructor: String?,
    /** Target date used as the "chronometer" countdown end. Null means no countdown. */
    val countdownTarget: Date?,
    /** 0.0 ... 1.0 for progress bars (null when N/A). */
    val progress: Double?,
    val accentHex: Int,
    val sourceId: String,
    /**
     * What a tap on the Live Update opens: the assignment for the due-soon
     * scenario, as iOS's `deepLink` does, and the class table for a class.
     * Null opens the app where it was left.
     */
    val link: AppLink? = null,
    /**
     * A class is going on at the moment this was resolved: always for the
     * class itself, and for a deadline shown over one. LiveActivityNotifier
     * keeps a swap between the two quiet only while it holds.
     */
    val duringClass: Boolean = false,
    /**
     * The accent's gradient, light palette hexes, while Settings' Live Updates switch is on; null
     * for a single color and the switch off, when the Live Update draws as before. Held in memory
     * only, as the rest of this is.
     */
    val accentGradient: AccentGradient? = null,
    /** The class has an assessment, which marks its title; see [liveUpdateTitle]. As iOS's `assessment`. */
    val assessment: Boolean = false,
    /**
     * The latest of the day's scenario boundaries at or before the moment this was resolved; see
     * [LiveActivityResolver.resolve]. What this shows began then or earlier, which
     * [changedLongAgo] reads. Null when none is known to have passed.
     */
    val lastBoundary: Date? = null,
)
