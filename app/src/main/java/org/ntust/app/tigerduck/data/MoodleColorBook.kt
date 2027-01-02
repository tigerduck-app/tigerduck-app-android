package org.ntust.app.tigerduck.data

import org.ntust.app.tigerduck.apphome.Greeting
import org.ntust.app.tigerduck.data.model.MoodleColorState
import org.ntust.app.tigerduck.network.MoodleCourseIds
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.shared.time.AcademicTerm
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Moodle's default course colors, and which courses take them.
 *
 * Moodle 4.5 draws a course's generated image in `coursecolor{(id % 10) + 1}`
 * (`core_course\output\course_image::get_generated_color_for_id`); the iPhone app gives courses
 * these colors too (tigerduck-app/tigerduck-app#928), and Android follows it
 * (tigerduck-app/tigerduck-app-android#638).
 *
 * A course takes its Moodle color only when it is new to the app: a course already colored when
 * this was added keeps its color, so nothing moves on an upgrade. A new course whose Moodle id is
 * not known yet, or that Moodle does not list, takes one of the ten by its course number
 * ([forCourseNo]), the same on every device, and waits ([MoodleColorState.awaiting]); when the id
 * map later holds its id, it moves. One that began to wait under an older build has no color kept
 * and shows the app's palette until then. A pick (its `customColorHex`) ends the wait, whether made here or
 * pulled from the server, and so does a reset. An automatic color goes to the backend too
 * (`AutomaticColors`), and comes back with every pull as a `customColorHex`, as another device's
 * does: one the book was told of ([noteFilled]) is no pick and ends no wait. A course that moves is kept until the backend
 * is seen holding its new color ([late]), and its old one shows nowhere meanwhile ([pinOf]).
 */
class MoodleColorBook {

    private var state = MoodleColorState()
    private var ids: Map<String, Int> = emptyMap()
    private var loaded = false
    private var onChange: ((MoodleColorState) -> Unit)? = null

    @Volatile
    private var load: suspend () -> Unit = {}

    @Synchronized
    fun isLoaded(): Boolean = loaded

    /** How the book is loaded, for [ensureLoaded]: `MoodleColorStore`'s to say, as the process starts. */
    fun loadWith(load: suspend () -> Unit) {
        this.load = load
    }

    /** Loads the book unless it is loaded: first of all, wherever courses' colors are read past the screens that show them. */
    suspend fun ensureLoaded() = load()

    /** Called, under the book's lock, with the state to keep each time it changes. */
    @Synchronized
    fun persistWith(listener: ((MoodleColorState) -> Unit)?) {
        onChange = listener
    }

    /**
     * Starts the book from the state kept, or from [legacyIdents] (see [identOf]), the courses
     * already colored when no state was kept yet. [upgradeTerm] is set for a signed-in student
     * with no state kept, an upgrade: see [MoodleColorState.upgradeTerm].
     */
    @Synchronized
    fun load(saved: MoodleColorState?, legacyIdents: Set<String>, upgradeTerm: String? = null) {
        state = saved ?: MoodleColorState(known = legacyIdents.sorted(), upgradeTerm = upgradeTerm)
        loaded = true
        if (saved == null && (legacyIdents.isNotEmpty() || upgradeTerm != null)) onChange?.invoke(state)
    }

    /** Forgets everything, at a sign-out: the next account starts with no course known. */
    @Synchronized
    fun clear() {
        state = MoodleColorState()
        ids = emptyMap()
        loaded = true
        onChange?.invoke(state)
    }

    /** The Moodle ids by normalized idnumber, as the deep links use them. */
    @Synchronized
    fun setIds(map: Map<String, Int>) {
        ids = map
    }

    /**
     * Gives each course new to the app its Moodle color or a wait, and moves each waiting course
     * whose id is known now. Returns whether any course's Moodle color changed. Does nothing
     * before [load], when nothing is known of which courses are new. Returns true when a color
     * moved, and the caller then lays its palette slots out afresh, as the widgets do: a course
     * leaving the app palette frees the slot another probed past. [term] is [courses]' own, where
     * the caller knows it: a course added by hand has no idnumber to be looked up by without it.
     */
    @Synchronized
    fun reconcile(courses: List<Course>, term: String? = null): Boolean {
        if (!loaded) return false
        val known = state.known.orEmpty().toMutableSet()
        val awaiting = state.awaiting.orEmpty().toMutableSet()
        val moodle = state.moodle.orEmpty().toMutableMap()
        val filled = state.filled.orEmpty().toMutableMap()
        val unsent = state.unsent.orEmpty().toMutableSet()
        val upgradeTerm = state.upgradeTerm?.let(AcademicTerm::parse)
        var colorsChanged = false
        for (course in courses) {
            val ident = identOf(course)
            val color = colorOf(course, term)?.let(::formatHex)
            // A course met before it had an idnumber was kept under its number: waiting, or in its Moodle color
            // already, as the ids are saved before the idnumber is on the course. In another color it is another term's,
            // which may keep the record in any color, so it stays there too: see forgetNumbers.
            val no = course.courseNo
            if (ident != no && ident !in known && (no in awaiting || no in known && color != null && moodle[no] == color)) {
                listOf(known, awaiting, unsent).forEach { if (no in it) it += ident }
                filled[no]?.let { filled[ident] = it }
                moodle[no]?.let { moodle[ident] = it }
            }
            when {
                ident !in known -> {
                    known += ident
                    // A pick came before the first automatic color, so there is none to give; so did
                    // the upgrade, whose courses keep the colors they have.
                    if (!hasPick(course) && !existedAtUpgrade(course, upgradeTerm)) {
                        moodle[ident] = color ?: formatHex(forCourseNo(course.courseNo))
                        if (color == null) awaiting += ident
                        colorsChanged = true
                    }
                }
                ident in awaiting -> {
                    if (hasPick(course) && hexOf(course) !in filled[ident].orEmpty()) {
                        awaiting -= ident
                    } else if (color != null) {
                        awaiting -= ident
                        moodle[ident] = color
                        unsent += ident
                        colorsChanged = true
                    }
                }
            }
        }
        val next = state.copy(
            known = known.sorted(),
            awaiting = awaiting.sorted(),
            moodle = moodle.toSortedMap(),
            filled = filled.kept(),
            unsent = unsent.sorted().ifEmpty { null },
        )
        change(next)
        return colorsChanged
    }

    /** Forgets what was kept under the number of a course that has its idnumber now, unless one of [courses], every term's, still has the number alone. */
    @Synchronized
    fun forgetNumbers(courses: List<Course>) {
        val numbers = courses.mapTo(mutableSetOf()) { it.courseNo } - courses.mapTo(mutableSetOf(), ::identOf)
        if (!loaded || numbers.isEmpty()) return
        change(
            state.copy(
                known = state.known?.filter { it !in numbers },
                awaiting = state.awaiting?.filter { it !in numbers },
                moodle = state.moodle?.minus(numbers),
                filled = state.filled?.minus(numbers)?.kept(),
                unsent = state.unsent?.minus(numbers)?.ifEmpty { null },
            ),
        )
    }

    /**
     * [course]'s own color, its `customColorHex`; null when it has none, or only an automatic one
     * while it is moved to its Moodle color.
     */
    @Synchronized
    fun pinOf(course: Course): String? =
        course.customColorHex?.takeIf {
            val ident = identOf(course)
            hasPick(course) && (ident !in state.unsent.orEmpty() || hexOf(course) !in state.filled?.get(ident).orEmpty())
        }

    /** Whether [course]'s color is one the student, here or on another device, chose. */
    @Synchronized
    fun isPicked(course: Course): Boolean {
        val pin = pinOf(course)?.uppercase() ?: return false
        val ident = identOf(course)
        return pin !in state.filled?.get(ident).orEmpty() && pin != state.moodle?.get(ident)
    }

    /**
     * Notes [colors] (course, as [identOf] names it, to `#RRGGBB`) as automatic ones the backend holds.
     * The ones before stay noted a while: a list read before the pull still has one.
     */
    @Synchronized
    fun noteFilled(colors: Map<String, String>) {
        if (!loaded || colors.isEmpty()) return
        val known = state.filled.orEmpty()
        change(state.copy(filled = (known + colors.mapValues { (ident, hex) -> (known[ident].orEmpty() - hex + hex).takeLast(KEPT_FILLS) }).kept()))
    }

    /** The courses a late Moodle id moved, with their color, until the backend is seen holding it ([settle]). */
    @Synchronized
    fun late(): Map<String, String> =
        state.unsent.orEmpty().mapNotNull { ident -> state.moodle?.get(ident)?.let { ident to it } }.toMap()

    /** A color was chosen for each of [idents], or the backend holds its move: it waits for nothing any more. */
    @Synchronized
    fun settle(idents: Set<String>) {
        if (!loaded || idents.isEmpty()) return
        change(
            state.copy(
                awaiting = state.awaiting?.filter { it !in idents },
                filled = state.filled?.minus(idents)?.kept(),
                unsent = state.unsent?.minus(idents)?.ifEmpty { null },
            ),
        )
    }

    private fun change(next: MoodleColorState) {
        if (next == state) return
        state = next
        onChange?.invoke(next)
    }

    /** The Moodle color, as RGB, of each of [courses] that takes it, by course number. */
    @Synchronized
    fun colorsFor(courses: List<Course>): Map<String, Int> {
        val kept = state.moodle.orEmpty()
        return courses.mapNotNull { course -> parseHex(kept[identOf(course)])?.let { course.courseNo to it } }.toMap()
    }

    /** [courses] with the Moodle color of each that has no pick of its own as its `customColorHex`, as the watch is sent them. */
    @Synchronized
    fun withColors(courses: List<Course>): List<Course> {
        val colors = colorsFor(courses)
        return courses.map { course ->
            val rgb = colors[course.courseNo]
            if (rgb == null || pinOf(course) != null) course else course.copy(customColorHex = formatHex(rgb))
        }
    }

    /**
     * A reset: the Moodle color of each of [courses], by course number, from the id map, else
     * the color the book remembers, else the id on the course itself, else the one its number
     * gives; and no course waits any longer. [term] is as [reconcile]'s.
     */
    @Synchronized
    fun reset(courses: List<Course>, term: String? = null): Map<String, Int> {
        val kept = state.moodle.orEmpty()
        val fresh = courses.associate { course ->
            course.courseNo to (colorOf(course, term) ?: parseHex(kept[identOf(course)]) ?: forCourseNo(course.courseNo))
        }
        if (!loaded) return fresh
        val idents = courses.map(::identOf).toSet()
        val next = state.copy(
            known = (state.known.orEmpty() + idents).distinct().sorted(),
            awaiting = state.awaiting.orEmpty().filter { it !in idents }.sorted(),
            moodle = (kept.filterKeys { it !in idents } +
                courses.associate { identOf(it) to formatHex(fresh.getValue(it.courseNo)) }).toSortedMap(),
            filled = state.filled?.minus(idents)?.kept(),
            unsent = state.unsent?.minus(idents)?.ifEmpty { null },
        )
        change(next)
        return fresh
    }

    // A course of the upgrade's term or an earlier one, or one with no idnumber to name its term. One
    // added by hand, here or on another device, is no roster's to fetch again: unknown, it is new.
    private fun existedAtUpgrade(course: Course, upgradeTerm: AcademicTerm?): Boolean {
        if (upgradeTerm == null || course.isManual) return false
        val term = course.moodleIdNumber?.let(MoodleCourseIds::semesterPrefix)?.let(AcademicTerm::parse)
        return term == null || term <= upgradeTerm
    }

    private fun colorOf(course: Course, term: String?): Int? {
        // The id map first; the numeric id a Home or background fetch put on the course otherwise.
        val idnumber = course.moodleIdNumber?.takeIf { it.isNotEmpty() } ?: term?.let { it + course.courseNo }
        val mapped = idnumber?.let { ids[MoodleCourseIds.normalizedIdnumber(it)] }
        return (mapped ?: course.moodleNumericCourseId?.takeIf { it > 0 })?.let(::forCourseId)
    }

    companion object {
        /**
         * What a course is to the book: its Moodle idnumber, which carries its term, so a course
         * number back in another term with another Moodle id is another course; its number while
         * it has no idnumber. Added by hand in two terms it is thus one course, in the color it
         * took first, as every course of one number is on the iPhone (`CourseColorStore`).
         */
        fun identOf(course: Course): String =
            course.moodleIdNumber?.takeIf { it.isNotEmpty() }?.let(MoodleCourseIds::normalizedIdnumber) ?: course.courseNo

        /** The one book the app reads and the screens share. */
        val shared = MoodleColorBook()

        /** Moodle's `coursecolor1` to `coursecolor10`, as NTUST's Moodle draws them. */
        val DEFAULTS: List<Int> = listOf(
            0x81ECEC, 0x74B9FF, 0xA29BFE, 0xDFE6E9, 0x00B894, 0x0984E3, 0xB2BEC3, 0xFDCB6E, 0xFD79A8, 0x6C5CE7,
        )

        /** [DEFAULTS], each made readable on both of the app's cards. */
        val READABLE: List<Int> = DEFAULTS.map(::readable)

        /** The color Moodle draws Moodle course [id] in, made readable. */
        fun forCourseId(id: Int): Int = READABLE[(abs(id.toLong()) % READABLE.size).toInt()]

        /**
         * The color of a course Moodle does not list: one of its ten by the course number as it is
         * kept, neither trimmed nor recased. The iPhone's `moodleCourseColor(forCourseNo:)`, and
         * every device must agree.
         */
        fun forCourseNo(courseNo: String): Int = READABLE[(Greeting.fnv1a(courseNo) % READABLE.size.toUInt()).toInt()]

        /** Whether [rgb] is one of the colors Moodle gives, which two courses may share. */
        fun isMoodleColor(rgb: Int): Boolean = rgb in READABLE

        /**
         * [READABLE]'s dark-mode variants, darkened as the preset palette's are
         * (`courseColorPaletteDark`): the same hue, saturation at about 0.93 and value at 0.6. Drawn
         * as is in dark mode, they glared beside the presets.
         */
        private val DARK: List<Int> = listOf(
            0x375F5F, 0x3D5C7C, 0x595586, 0x565859, 0x076451, 0x0F5388, 0x54595B, 0x695532, 0x87465D, 0x463D8B,
        )

        /** The dark-mode variant of Moodle color [rgb], or null for any other color. */
        fun darkFor(rgb: Int): Int? = READABLE.indexOf(rgb).takeIf { it >= 0 }?.let(DARK::get)

        // How many of a course's automatic colors are kept: a list on a screen may be a pull or two behind.
        private const val KEPT_FILLS = 4

        private const val DARK_CARD = 0x181818
        private const val LIGHT_CARD = 0xFCFCFD
        private const val MIN_CONTRAST = 3.0

        /**
         * [rgb] with a contrast ratio of at least 3.0 against both cards: if it fails on the dark
         * card, mixed toward white in 1% steps until it does; otherwise, if it fails on the light
         * card, mixed toward black in 1% steps. The iPhone app's rule, pinned by the same values.
         */
        internal fun readable(rgb: Int): Int {
            val target = when {
                contrast(rgb, DARK_CARD) < MIN_CONTRAST -> 255
                contrast(rgb, LIGHT_CARD) < MIN_CONTRAST -> 0
                else -> return rgb
            }
            val card = if (target == 255) DARK_CARD else LIGHT_CARD
            for (percent in 1..100) {
                val mixed = mix(rgb, target, percent / 100.0)
                if (contrast(mixed, card) >= MIN_CONTRAST) return mixed
            }
            return if (target == 255) 0xFFFFFF else 0x000000
        }

        private fun mix(rgb: Int, target: Int, amount: Double): Int {
            var out = 0
            for (shift in intArrayOf(16, 8, 0)) {
                val c = (rgb shr shift) and 0xFF
                out = out or ((c + (target - c) * amount).roundToInt() shl shift)
            }
            return out
        }

        private fun contrast(a: Int, b: Int): Double {
            val la = luminance(a) + 0.05
            val lb = luminance(b) + 0.05
            return maxOf(la, lb) / minOf(la, lb)
        }

        private fun luminance(rgb: Int): Double {
            fun linear(shift: Int): Double {
                val c = ((rgb shr shift) and 0xFF) / 255.0
                return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)
        }

        fun formatHex(rgb: Int): String = "#" + String.format(java.util.Locale.ROOT, "%06X", rgb and 0xFFFFFF)

        fun parseHex(hex: String?): Int? =
            hex?.removePrefix("#")?.takeIf { it.length == 6 }?.toIntOrNull(16)

        private fun hasPick(course: Course): Boolean = parseHex(course.customColorHex) != null

        // [course]'s `customColorHex` as the book keeps colors.
        private fun hexOf(course: Course): String? = parseHex(course.customColorHex)?.let(::formatHex)

        // Null for none, as in a file from before the field.
        private fun Map<String, List<String>>.kept(): Map<String, List<String>>? = takeIf { it.isNotEmpty() }?.toSortedMap()
    }
}
