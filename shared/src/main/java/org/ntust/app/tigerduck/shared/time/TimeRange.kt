package org.ntust.app.tigerduck.shared.time

/** A class's times as a range on a screen, as iOS `TimeRange`. */
object TimeRange {
    /** `09:10 – 12:10`, with thin spaces, the first a no-break one, so a line breaks only after the dash. */
    fun text(start: String, end: String): String = "$start – $end"

    /** [text], or the one end known: `09:10`, or `–12:10`; null for neither. */
    fun partial(start: String?, end: String?): String? = when {
        start != null && end != null -> text(start, end)
        start != null -> start
        end != null -> "–$end"
        else -> null
    }
}
