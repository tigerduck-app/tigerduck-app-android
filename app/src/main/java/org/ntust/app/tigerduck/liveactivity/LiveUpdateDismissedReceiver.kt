package org.ntust.app.tigerduck.liveactivity

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import dagger.hilt.android.AndroidEntryPoint
import org.ntust.app.tigerduck.data.model.Assignment
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import org.ntust.app.tigerduck.shared.timeline.ClassSlot
import java.time.Instant
import java.time.LocalDate
import java.util.Date
import javax.inject.Inject

/**
 * The student swiped the Live Update away, which Android 14 and later let them do with an ongoing
 * notification: it stays away for what it was about ([dismissalKey]), where the next redraw, two
 * minutes on during a class, would bring it back. What it hid, such as the class under a deadline,
 * shows in its place.
 */
@AndroidEntryPoint
class LiveUpdateDismissedReceiver : BroadcastReceiver() {

    @Inject
    lateinit var preferences: LiveActivityPreferences

    override fun onReceive(context: Context, intent: Intent) {
        if (!note(intent, preferences)) return
        context.sendBroadcast(Intent(context, LiveActivityBoundaryReceiver::class.java).setAction(LiveActivityBoundaryReceiver.ACTION_SWIPED))
    }

    internal companion object {
        private const val EXTRA_KEY = "key"
        private const val EXTRA_UNDER = "under"
        private const val EXTRA_TIMES_OUT_AT = "times_out_at"

        /** Keeps the swipe [intent] tells of; false when there was none to keep. */
        fun note(intent: Intent, preferences: LiveActivityPreferences): Boolean {
            val key = intent.getStringExtra(EXTRA_KEY) ?: return false
            val under = intent.getStringExtra(EXTRA_UNDER) ?: return false
            // The post's own timeout is told the same way: nobody swiped it, and a class whose
            // lead-in timed out still shows as it starts.
            if (SystemClock.elapsedRealtime() >= intent.getLongExtra(EXTRA_TIMES_OUT_AT, Long.MAX_VALUE)) return false
            return preferences.dismiss(key, under, today = taipeiDay(AppClock.nowMillis()).toString())
        }

        /**
         * What [snapshot]'s post tells as it is swiped away, [under] the sign-in it is posted for
         * ([LiveActivityPreferences.swipedUnder]), unless it is gone after [timeoutMs], 0 for never. One
         * of its own for each sign-in, class and scenario, by the identifier: the post still up keeps
         * telling its own while the next one's is made.
         */
        fun pendingIntent(context: Context, snapshot: LiveActivitySnapshot, under: String, timeoutMs: Long): PendingIntent {
            val key = snapshot.dismissalKey()
            return PendingIntent.getBroadcast(
                context,
                LiveActivityNotifier.NOTIFICATION_ID,
                Intent(context, LiveUpdateDismissedReceiver::class.java)
                    .setIdentifier("$under/$key/${snapshot.scenario}")
                    .putExtra(EXTRA_KEY, key)
                    .putExtra(EXTRA_UNDER, under)
                    .putExtra(EXTRA_TIMES_OUT_AT, if (timeoutMs > 0) SystemClock.elapsedRealtime() + timeoutMs else Long.MAX_VALUE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}

/**
 * What a swipe takes away: this class on this day, its lead-in and the class itself alike, or this
 * deadline. Starts with the day, as the same class next week has the same [LiveActivitySnapshot.sourceId].
 */
internal fun LiveActivitySnapshot.dismissalKey(): String = dismissalKey(
    sourceId.removePrefix(LiveActivityResolver.PREPARING_PREFIX).removePrefix(LiveActivityResolver.IN_CLASS_PREFIX),
    countdownTarget?.time ?: AppClock.nowMillis(),
)

/** As the class's snapshot has it. */
internal fun ClassSlot.dismissalKey(): String = LiveActivityResolver.Slot(this).let { dismissalKey(it.id, it.start.time) }

/** As the deadline at [due]'s snapshot has it. */
internal fun Assignment.dismissalKey(due: Date): String = dismissalKey("${LiveActivityResolver.DEADLINE_PREFIX}$assignmentId", due.time)

private fun dismissalKey(what: String, at: Long) = "${taipeiDay(at)}/$what"

private fun taipeiDay(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(TaipeiClock.zone).toLocalDate()
