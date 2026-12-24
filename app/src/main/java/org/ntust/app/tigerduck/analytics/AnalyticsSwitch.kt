package org.ntust.app.tigerduck.analytics

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.ntust.app.tigerduck.shared.RequestStop

/**
 * Whether analytics are collected: while the student has them on, and never while requests are
 * stopped (#611), as Firebase sends on a connection of its own. [setting] is the student's choice as
 * stored, [collect] tells Firebase, and [forget] drops what it kept, at an opt-out alone: a stop is none.
 */
internal class AnalyticsSwitch(
    private val setting: () -> Boolean,
    private val collect: (Boolean) -> Unit,
    private val forget: () -> Unit,
) {
    private var lastChosen: Boolean? = null

    /** The student's choice, as the app starts and each time it changes. */
    @Synchronized
    fun chosen(enabled: Boolean) {
        val before = lastChosen
        lastChosen = enabled
        collect(enabled && !RequestStop.isStopped)
        if (!enabled && before == true) forget()
    }

    /** Follows each stop and its end in [scope], for the life of the process, by the choice stored then. */
    fun followStop(scope: CoroutineScope): Job = scope.launch {
        RequestStop.stopped.collect { again() }
    }

    @Synchronized
    private fun again() = collect(setting() && !RequestStop.isStopped)
}
