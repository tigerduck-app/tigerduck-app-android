package org.ntust.app.tigerduck.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.delay
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.shared.clock.AppClock
import java.util.Date

/** The clock a Home row reads its time by: the app's, which a test may run with its own. */
internal val LocalAssignmentRowClock = staticCompositionLocalOf<() -> Long> { AppClock::nowMillis }

/**
 * The time [assignment]'s row reads at: the app clock's, read again at each minute, debug change and
 * return to the front ([rememberAppClockVersion]), and at each moment the row would read
 * differently in between ([untilRowChanges]).
 */
@Composable
internal fun rememberRowNow(assignment: Assignment): Date {
    val clock = LocalAssignmentRowClock.current
    val clockVersion by rememberAppClockVersion()
    var changes by remember { mutableIntStateOf(0) }
    val now = remember(clockVersion, changes) { Date(clock()) }
    LaunchedEffect(assignment, now) {
        // A frozen debug clock moves only when it is set again, which the version follows.
        if (AppClock.isFrozen()) return@LaunchedEffect
        val wait = untilRowChanges(assignment, now.time) ?: return@LaunchedEffect
        delay(wait)
        changes++
    }
    return now
}

/**
 * How long after [nowMillis] [assignment]'s row first reads differently by the clock alone, or null
 * when it never will. Its time left, rounded down ([resolveRelativeTime]), steps down as the unit it
 * reads in runs out: each second while it reads seconds, else once a minute, an hour or a day, and
 * its last step is its date passing ([untilDatePasses]). A cutoff after the due date closes an
 * overdue one when it passes. A submitted or undated row reads the same whatever the time.
 */
internal fun untilRowChanges(assignment: Assignment, nowMillis: Long): Long? {
    val now = Date(nowMillis)
    val timeLeft = assignment.listedDate?.takeIf { it.after(now) }?.let { date ->
        (date.time - nowMillis) % resolveRelativeTime(date, now).unit.millis + 1
    }
    val due = assignment.studentDueDate
    val closes = assignment.studentCutoffDate
        ?.takeIf { !assignment.isCompleted && due != null && it.after(due) && !it.before(now) }
        ?.let { it.time - nowMillis + 1 }
    return listOfNotNull(timeLeft, untilDatePasses(assignment, nowMillis), closes).minOrNull()
}

/**
 * How long after [nowMillis] [assignment]'s listed date passes, or null once it has, or with none:
 * when its row turns to the date alone and an open one past due, read at its very date too, as a
 * minute tick reads a row due on the minute; and when Home's 全部 moves it among the past ones
 * (`HomeAssignmentFilters.untilReorder`), so the row turns and moves at once.
 */
internal fun untilDatePasses(assignment: Assignment, nowMillis: Long): Long? = untilPassed(assignment.listedDate, nowMillis)

/** How long after [nowMillis] [date] is past, or null once it is, or with none. */
internal fun untilPassed(date: Date?, nowMillis: Long): Long? = date?.let { it.time - nowMillis + 1 }?.takeIf { it > 0 }
