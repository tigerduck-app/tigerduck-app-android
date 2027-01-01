package org.ntust.app.tigerduck.ui.screen.mail

import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.time.DateText
import org.ntust.app.tigerduck.ui.component.SpokenDates
import java.time.Instant
import java.util.Locale

/** A mail's date, empty for one with none: a list's on its row, in full on its page and in a reply's quote. */
object MailDateFormat {
    fun short(instant: Instant?, now: Instant = AppClock.instant()): String = instant?.let { DateText.listDate(it, now) }.orEmpty()

    fun full(instant: Instant?): String = instant?.let(DateText::fullDateTime).orEmpty()

    /** What TalkBack says for [short]. */
    fun spokenShort(instant: Instant?, locale: Locale, now: Instant = AppClock.instant()): String =
        instant?.let { SpokenDates.listDate(it, now, locale) }.orEmpty()

    /** What TalkBack says for [full]. */
    fun spokenFull(instant: Instant?, locale: Locale): String = instant?.let { SpokenDates.fullDateTime(it, locale) }.orEmpty()
}
