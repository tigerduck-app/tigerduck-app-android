// The portal's greetings on Home (MOCK-SPEC 3.4), as the iPhone's Greeting.swift: a rule that
// matches now, drawn by weight and kept for the day while the same rules match, else the built-in
// greeting. The portal's preview draws the same way (tigerduck-backend's
// portal/web/src/pages/home/greeting.ts), and GreetingVectors.json in the tests holds its answers.

package org.ntust.app.tigerduck.apphome

import org.json.JSONArray
import org.json.JSONObject
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.util.Locale

/**
 * A greeting rule of `GET /v4/app-home`'s `greetings` (docs/api-v4.md), as the iPhone's
 * `GreetingRule`. [start] and [end] are Taipei `HH:MM`; an end before the start runs past midnight
 * and an equal one is all day. [weekdays] are ISO 1 to 7, empty for every day; the dates are
 * inclusive `yyyy-MM-dd`. Read from the stored answer each time, never stored on its own.
 */
data class GreetingRule(
    val id: Long,
    val start: String,
    val end: String,
    val weekdays: List<Long>,
    val dateFrom: String?,
    val dateTo: String?,
    val weight: Long,
    val textZh: String,
    val textEn: String,
) {
    companion object {
        /** The weights the portal accepts; a rule outside them is never drawn. */
        val WEIGHTS = 1L..100L

        /** The answer's rules, in its order; one this build cannot read is left out, not the answer. */
        fun list(rules: JSONArray?): List<GreetingRule> =
            if (rules == null) emptyList() else (0 until rules.length()).mapNotNull { decode(rules.optJSONObject(it)) }

        /**
         * [json] as a rule: every field the iPhone requires there and of its type, a date absent,
         * null or a string. Other fields are ignored. Null for anything else.
         */
        fun decode(json: JSONObject?): GreetingRule? {
            json ?: return null
            val weekdays = json.opt("weekdays") as? JSONArray ?: return null
            return GreetingRule(
                id = integral(json.opt("id")) ?: return null,
                start = json.opt("start") as? String ?: return null,
                end = json.opt("end") as? String ?: return null,
                weekdays = (0 until weekdays.length()).map { integral(weekdays.opt(it)) ?: return null },
                dateFrom = json.opt("date_from").let { if (it == null || it == JSONObject.NULL) null else it as? String ?: return null },
                dateTo = json.opt("date_to").let { if (it == null || it == JSONObject.NULL) null else it as? String ?: return null },
                weight = integral(json.opt("weight")) ?: return null,
                textZh = json.opt("text_zh") as? String ?: return null,
                textEn = json.opt("text_en") as? String ?: return null,
            )
        }

        /** A JSON whole number, which org.json hands back as one of several types. */
        private fun integral(value: Any?): Long? = when (value) {
            is Int -> value.toLong()
            is Long -> value
            is BigInteger -> runCatching { value.longValueExact() }.getOrNull()
            is BigDecimal -> runCatching { value.longValueExact() }.getOrNull()
            is Double -> value.takeIf { it % 1.0 == 0.0 && it >= -9.2e18 && it <= 9.2e18 }?.toLong()
            else -> null
        }
    }
}

/** Which portal rule Home's greeting shows, if any: [text]. */
object Greeting {
    enum class Language { ZH, EN }

    /** A Taipei day (`yyyy-MM-dd`) and its minute. */
    data class Moment(val day: String, val minute: Int) {
        companion object {
            fun at(instant: Instant): Moment =
                Moment(instant.atZone(TaipeiClock.zone).toLocalDate().toString(), TaipeiClock.minuteOfDay(instant))
        }
    }

    private val MINUTES_OF_A_DAY = 0L until 24L * 60

    /**
     * The text of the rule [home] draws at [moment] for [device], in [language]; null, for the
     * built-in greeting, with no answer, no rule matching, a language with no text of its own, or
     * an empty text. [home] is the answer still fresh ([AppHomeStore.fresh]).
     */
    fun text(moment: Moment, home: AppHome?, device: String, language: Language?): String? {
        language ?: return null
        val rule = draw(home?.greetings ?: return null, moment, device) ?: return null
        return (if (language == Language.ZH) rule.textZh else rule.textEn).ifEmpty { null }
    }

    /**
     * Chinese and Cantonese show a rule's Chinese text, English its English text; any other
     * language, null, keeps the built-in greeting. [tag] is the language the app shows.
     */
    fun language(tag: String): Language? = when (Locale.forLanguageTag(tag).language) {
        "zh", "yue" -> Language.ZH
        "en" -> Language.EN
        else -> null
    }

    /**
     * Among [rules] matching [moment], one drawn by weight: the draw is seeded by [device], the
     * day the earliest matching window began and the sorted ids of the matching rules, so it
     * holds for the day while the same rules match.
     */
    fun draw(rules: List<GreetingRule>, moment: Moment, device: String): GreetingRule? {
        val found = rules.filter { it.weight in GreetingRule.WEIGHTS && matches(it, moment) }
        val total = found.sumOf { it.weight }
        if (total <= 0) return null
        val day = found.mapNotNull { windowDay(it, moment) }.minOrNull() ?: return null
        val ids = found.map { it.id }.sorted().joinToString(",")
        var roll = (fnv1a("$device|$day|$ids").toLong() % total)
        for (rule in found) {
            roll -= rule.weight
            if (roll < 0) return rule
        }
        return null
    }

    /** Whether [moment] is in [rule]'s window, on a weekday and between dates the rule takes, read on the day the window began. */
    fun matches(rule: GreetingRule, moment: Moment): Boolean {
        val day = windowDay(rule, moment) ?: return false
        if (rule.weekdays.isNotEmpty() && isoWeekday(day) !in rule.weekdays) return false
        if (rule.dateFrom != null && day < rule.dateFrom) return false
        if (rule.dateTo != null && day > rule.dateTo) return false
        return true
    }

    /**
     * The day [rule]'s window began, whose weekday and dates it is checked on: a window that runs
     * past midnight belongs to the day it began. Null when [moment] is outside the window, or a
     * time of the rule cannot be read.
     */
    fun windowDay(rule: GreetingRule, moment: Moment): String? {
        val start = minutes(rule.start)?.takeIf { it in MINUTES_OF_A_DAY } ?: return null
        val end = minutes(rule.end)?.takeIf { it in MINUTES_OF_A_DAY } ?: return null
        val now = moment.minute.toLong()
        return when {
            start == end -> moment.day
            start < end -> moment.day.takeIf { now >= start && now < end }
            now >= start -> moment.day
            now < end -> dayBefore(moment.day)
            else -> null
        }
    }

    /** 32-bit FNV-1a over [text]'s code points, as the iPhone's `TigerDuckTheme.fnv1a` over its Unicode scalars. */
    fun fnv1a(text: String): UInt {
        var hash = 2_166_136_261u
        text.codePoints().forEach { hash = (hash xor it.toUInt()) * 16_777_619u }
        return hash
    }

    /**
     * `HH:MM` in minutes, as the iPhone's `ClassTimeline.minutes(of:)` reads it: split at colons,
     * empty parts dropped, two whole numbers each with an optional sign; null for anything else.
     */
    private fun minutes(hhmm: String): Long? {
        val parts = hhmm.split(':').filter { it.isNotEmpty() }
        if (parts.size != 2 || parts.any { !WHOLE_NUMBER.matches(it) }) return null
        val hour = parts[0].toLongOrNull() ?: return null
        val minute = parts[1].toLongOrNull() ?: return null
        return runCatching { Math.addExact(Math.multiplyExact(hour, 60L), minute) }.getOrNull()
    }

    private val WHOLE_NUMBER = Regex("[+-]?[0-9]+")

    /** ISO 1 for Monday to 7 for Sunday; 0 for a day that cannot be read. */
    private fun isoWeekday(day: String): Long =
        runCatching { LocalDate.parse(day).dayOfWeek.value.toLong() }.getOrDefault(0L)

    private fun dayBefore(day: String): String = runCatching { LocalDate.parse(day).minusDays(1).toString() }.getOrDefault(day)
}
