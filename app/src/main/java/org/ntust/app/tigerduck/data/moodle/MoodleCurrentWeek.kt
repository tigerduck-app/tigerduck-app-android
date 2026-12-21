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
     * "Quiz 1/2", than a schedule, unless at least three rise and make up three quarters of them:
     * then the rest, such as a makeup week listed last, are the exceptions and lose only their own
     * dates. As iOS `datesByNames` (tigerduck-app#1237).
     */
    private fun datesByNames(sections: List<MoodleSectionName>, reference: LocalDate): Map<Int, Pair<LocalDate, LocalDate>> {
        val named = sections.filter { it.number != 0 }.mapNotNull { section ->
            val days = monthDays(section.name).mapNotNull { (month, day) -> date(month, day, reference) }
            val first = days.firstOrNull() ?: return@mapNotNull null
            DatedSection(section.id, first, maxOf(first.plusDays(7), days.last().plusDays(1)))
        }
        val dated = longestRise(named)
        if (dated.size != named.size && dated.size * 4 < named.size * 3) return emptyMap()
        return dated.mapIndexed { index, section ->
            val next = dated.getOrNull(index + 1)?.start ?: section.end
            section.id to (section.start to maxOf(section.start, minOf(section.end, next)))
        }.toMap()
    }

    /**
     * The longest run of [sections], in listed order, whose starts never fall. Of equal runs, the
     * one ending first, and within it the earlier listed section, wins.
     */
    private fun longestRise(sections: List<DatedSection>): List<DatedSection> {
        if (sections.isEmpty()) return emptyList()
        val length = IntArray(sections.size) { 1 }
        val previous = IntArray(sections.size) { -1 }
        for (index in sections.indices) {
            for (earlier in 0 until index) {
                if (sections[earlier].start <= sections[index].start && length[earlier] + 1 > length[index]) {
                    length[index] = length[earlier] + 1
                    previous[index] = earlier
                }
            }
        }
        val run = mutableListOf<DatedSection>()
        var index = length.indexOf(length.max())
        while (index >= 0) {
            run += sections[index]
            index = previous[index]
        }
        return run.asReversed()
    }

    /**
     * A month and day, in ASCII digits alone: Android's regex is ICU's, whose `\d` takes any digit,
     * such as a full-width one, as iOS's did.
     */
    internal val monthDay = Regex("""(?<![0-9])([0-9]{1,2})(?:[/／]|\s*月\s*)([0-9]{1,2})(?![0-9])""")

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
