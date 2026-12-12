// The stamps of the settings documents whose values each carry the time they were set (the club
// subscriptions, and the pen pals' document after them), as iOS's DocumentStamp and StampedValue
// (StampedDocument.swift; the Apple repo's docs/decisions/0030).

package org.ntust.app.tigerduck.push

import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/** When a value was set: the text as written, which a write sends back unchanged, and its time. */
class DocumentStamp private constructor(val text: String, val instant: Instant) {
    override fun equals(other: Any?): Boolean = other is DocumentStamp && other.text == text && other.instant == instant
    override fun hashCode(): Int = text.hashCode()
    override fun toString(): String = text

    companion object {
        /** In UTC to the millisecond with a `Z`, as the app's other sync stamps are written. */
        private val written = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

        /** [text] as an ISO 8601 time with any offset and precision; null for one that is not. */
        fun read(text: String): DocumentStamp? = try {
            DocumentStamp(text, OffsetDateTime.parse(text, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant())
        } catch (e: DateTimeParseException) {
            null
        }

        /** [instant] to the millisecond, as written. */
        fun of(instant: Instant): DocumentStamp {
            val millis = instant.truncatedTo(ChronoUnit.MILLIS)
            return DocumentStamp(written.format(millis), millis)
        }

        /**
         * The stamp of an edit made at [now] to a document whose values carry [stamps]: [now], or
         * 1 ms after the latest of them when that is later, so a value another device stamped
         * ahead by a wrong clock cannot outlast the edits made after it.
         */
        fun after(stamps: Iterable<DocumentStamp>, now: Instant): DocumentStamp {
            val latest = stamps.maxOfOrNull { it.instant } ?: return of(now)
            return of(maxOf(now, latest.plusMillis(1)))
        }
    }
}

/** A document's value with the time it was set. */
data class Stamped<T>(val value: T, val at: DocumentStamp)

/** The side that set its value later; a tie keeps the server's. */
fun <T> later(local: Stamped<T>?, server: Stamped<T>?): Stamped<T>? {
    if (local == null || server == null) return local ?: server
    return if (local.at.instant.isAfter(server.at.instant)) local else server
}
