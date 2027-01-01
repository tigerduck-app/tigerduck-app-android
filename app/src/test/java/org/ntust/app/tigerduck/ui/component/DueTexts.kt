package org.ntust.app.tigerduck.ui.component

import java.time.Instant
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.time.DateText
import java.util.Date
import java.util.Locale

/** [due] as an assignment's row draws it now, and as TalkBack reads it there. */
internal fun drawnDue(due: Date): String = DateText.dateTime(due.toInstant(), AppClock.instant())

internal fun spokenDue(due: Date, now: Instant = AppClock.instant()): String =
    SpokenDates.dateTime(due.toInstant(), now, Locale.getDefault())
