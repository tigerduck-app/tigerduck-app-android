package org.ntust.app.tigerduck.liveactivity

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject

/**
 * The student swiped the Live Update away, which Android 14 and later let them do with an ongoing
 * notification: it stays away for what it was about ([dismissalKey]), where the next redraw, two
 * minutes on during a class, would bring it back.
 */
@AndroidEntryPoint
class LiveUpdateDismissedReceiver : BroadcastReceiver() {

    @Inject
    lateinit var preferences: LiveActivityPreferences

    override fun onReceive(context: Context, intent: Intent) = note(intent, preferences)

    internal companion object {
        private const val EXTRA_KEY = "key"
        private const val EXTRA_UNTIL_MS = "until"

        fun note(intent: Intent, preferences: LiveActivityPreferences) {
            val key = intent.getStringExtra(EXTRA_KEY) ?: return
            val now = AppClock.nowMillis()
            // Past its countdown it may be the post's own timeout, told the same way: nobody swiped
            // it, and a class whose lead-in timed out still shows as it starts.
            if (now >= intent.getLongExtra(EXTRA_UNTIL_MS, Long.MAX_VALUE)) return
            preferences.dismiss(key, today = taipeiDay(now).toString())
        }

        /** What [snapshot]'s post tells as it is swiped away; the one post there is, so each replaces the last. */
        fun pendingIntent(context: Context, snapshot: LiveActivitySnapshot): PendingIntent = PendingIntent.getBroadcast(
            context,
            LiveActivityNotifier.NOTIFICATION_ID,
            Intent(context, LiveUpdateDismissedReceiver::class.java)
                .putExtra(EXTRA_KEY, snapshot.dismissalKey())
                .putExtra(EXTRA_UNTIL_MS, snapshot.countdownTarget?.time ?: Long.MAX_VALUE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

/**
 * What a swipe takes away: this class on this day, its lead-in and the class itself alike, or this
 * deadline. Starts with the day, as the same class next week has the same [LiveActivitySnapshot.sourceId].
 */
internal fun LiveActivitySnapshot.dismissalKey(): String {
    val day = taipeiDay(countdownTarget?.time ?: AppClock.nowMillis())
    return "$day/${sourceId.removePrefix(LiveActivityResolver.PREPARING_PREFIX).removePrefix(LiveActivityResolver.IN_CLASS_PREFIX)}"
}

private fun taipeiDay(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(TaipeiClock.zone).toLocalDate()
