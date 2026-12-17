package org.ntust.app.tigerduck.network

import okhttp3.Response
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * A server answered 2xx with a page the app cannot read in place of what it asked for: a captive
 * portal's, a proxy's or a maintenance page, or a page cut short. The server is away for a while,
 * which [isTransientFailure] asks again for, and reads as the network's; never a credentials
 * problem (#928). [what] says what was asked, for the log.
 */
class UnreadableAnswerException(what: String) : IOException("unreadable answer: $what")

/** What this response's `Retry-After` asks to wait, in milliseconds; see [parseRetryAfter]. */
internal fun Response.retryAfterMs(nowMs: Long = System.currentTimeMillis()): Long? =
    parseRetryAfter(header("Retry-After"), nowMs)

/**
 * A `Retry-After` [value] as the milliseconds it asks to wait from [nowMs]: its seconds, or the
 * time until its HTTP date, never below 0. Null without one, or for one that reads as neither.
 */
internal fun parseRetryAfter(value: String?, nowMs: Long): Long? {
    val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    text.toLongOrNull()?.let { seconds ->
        return when {
            seconds < 0 -> null
            // As long as a Long holds, rather than wrapping round to a wait gone by.
            seconds > Long.MAX_VALUE / MS_PER_SECOND -> Long.MAX_VALUE
            else -> seconds * MS_PER_SECOND
        }
    }
    val at = try {
        ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
    } catch (_: DateTimeParseException) {
        return null
    }
    return (at - nowMs).coerceAtLeast(0)
}

private const val MS_PER_SECOND = 1_000L
