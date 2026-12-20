package org.ntust.app.tigerduck.data.moodle

import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseMaterials
import org.ntust.app.tigerduck.network.model.moodle.MoodleMaterialSection
import org.ntust.app.tigerduck.network.model.moodle.MoodleSectionName
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Which of a course's material sections is this week's. Moodle numbers a weekly course's
 * sections from its start date, so those need no dates. Any other format leaves the week to the
 * section names, the only place a teacher writes it. Sections are dated among every section Moodle
 * listed, those with nothing to show included, so an empty dated week still ends the one before;
 * section 0, the general one, is never dated. Ported from iOS `MoodleCurrentWeek`, whose cases
 * `MoodleSectionDates.json` shares with the backend.
 */
object MoodleCurrentWeek {
    const val WEEKLY_FORMAT = "weeks"

    /** The shown section today falls in, dated among every listed one; null for none. [startDate] is in Unix seconds. */
    fun sectionId(materials: MoodleCourseMaterials, format: String?, startDate: Long?, now: Instant, zone: ZoneId): Int? {
        val names = materials.sectionNames ?: materials.sections.map { MoodleSectionName(it.id, it.number, it.name) }
        val id = current(names, format, startDate, now, zone) ?: return null
        return id.takeIf { materials.sections.any { it.id == id } }
    }

    fun sectionId(sections: List<MoodleMaterialSection>, format: String?, startDate: Long?, now: Instant, zone: ZoneId): Int? =
        sectionId(MoodleCourseMaterials(sections), format, startDate, now, zone)

    /** The listed section today falls in; null for none. */
    fun current(sections: List<MoodleSectionName>, format: String?, startDate: Long?, now: Instant, zone: ZoneId): Int? {
        val today = now.atZone(zone).toLocalDate()
        val dates = dates(sections, format, startDate, today, zone)
        return sections.firstOrNull { section -> dates[section.id]?.let { (start, end) -> today >= start && today < end } == true }?.id
    }

    /** Each dated section's days, as its first and the day after its last. Section 0 has none. */
    fun dates(
        sections: List<MoodleSectionName>,
        format: String?,
        startDate: Long?,
        reference: LocalDate,
        zone: ZoneId,
    ): Map<Int, Pair<LocalDate, LocalDate>> {
        if (format != WEEKLY_FORMAT || startDate == null) return datesByNames(sections, reference)
        val first = Instant.ofEpochSecond(startDate).atZone(zone).toLocalDate()
        return sections.mapNotNull { section ->
            val number = section.number?.takeIf { it > 0 } ?: return@mapNotNull null
            val start = first.plusDays((number - 1) * 7L)
            section.id to (start to start.plusDays(7))
        }.toMap()
    }

    private class DatedSection(val id: Int, val start: LocalDate, val end: LocalDate)

    /**
     * A name often gives only its week's first day, so a section lasts at least a week, and stops
     * at the next dated section. Dates that do not rise are likelier other numbers, such as
     * "Quiz 1/2", than a schedule.
     */
    private fun datesByNames(sections: List<MoodleSectionName>, reference: LocalDate): Map<Int, Pair<LocalDate, LocalDate>> {
        val dated = sections.filter { it.number != 0 }.mapNotNull { section ->
            val days = monthDays(section.name).mapNotNull { (month, day) -> date(month, day, reference) }
            val first = days.firstOrNull() ?: return@mapNotNull null
            DatedSection(section.id, first, maxOf(first.plusDays(7), days.last().plusDays(1)))
        }
        if (dated.zipWithNext().any { (a, b) -> a.start > b.start }) return emptyMap()
        return dated.mapIndexed { index, section ->
            val next = dated.getOrNull(index + 1)?.start ?: section.end
            section.id to (section.start to maxOf(section.start, minOf(section.end, next)))
        }.toMap()
    }

    private val monthDay = Regex("""(?<!\d)(\d{1,2})(?:[/／]|\s*月\s*)(\d{1,2})(?!\d)""")

    private fun monthDays(name: String): List<Pair<Int, Int>> =
        monthDay.findAll(name).map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toList()

    /**
     * The date with that month and day nearest [reference], which puts a December section of a term
     * across New Year in the year before its January ones. Null for a day no year has, as 2/30.
     */
    private fun date(month: Int, day: Int, reference: LocalDate): LocalDate? =
        (reference.year - 1..reference.year + 1)
            .mapNotNull { year ->
                try {
                    LocalDate.of(year, month, day)
                } catch (_: DateTimeException) {
                    null
                }
            }
            .minByOrNull { abs(ChronoUnit.DAYS.between(reference, it)) }
}
