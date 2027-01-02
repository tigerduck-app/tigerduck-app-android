package org.ntust.app.tigerduck.evaluation

/**
 * Reads the term's list page: four tables under their headings, a row per course with nine cells,
 * the done column a disabled checkbox, and a pending course's `post(...)` link. Anything else
 * throws [EvaluationPageChanged]. As the iPhone's `CourseEvaluationList.parse`.
 *
 * A course withdrawn in the second drop period stays on the list unchecked, without a link, with
 * the rules' note (`二次退選`, in Chinese on the English page too); a row with no link and any other
 * note still means the page changed.
 */
internal object EvaluationListPage {
    private val HEADING = Regex("""</span>\[(.*?)]</h2>""")
    private val HEAD = Regex("<thead>(.*?)</thead>", RegexOption.DOT_MATCHES_ALL)
    private val HEADER = Regex("<th[^>]*>(.*?)</th>", RegexOption.DOT_MATCHES_ALL)
    private val TOKEN = Regex("""<input[^>]*name="__RequestVerificationToken"[^>]*value="([^"]*)"""")
    private val ROW = Regex("<tr>(.*?)</tr>", RegexOption.DOT_MATCHES_ALL)
    private val CELL = Regex("""<td class="center">(.*?)</td>""", RegexOption.DOT_MATCHES_ALL)
    private val COURSE_NO = Regex("[A-Z0-9]{9}")
    private val LINK = Regex("""post\('([^']*)',\{courseNo:'([^']*)',subKind:'([^']*)',givelessonteach:'([^']*)'\}\)""")
    private val ANY_ROW = Regex("""<tr[\s>]""")

    fun parse(page: String, term: EvaluationTerm, rules: EvaluationRules = BuiltInEvaluationRules.rules): EvaluationList {
        val html = Markup.withoutComments(Markup.unixLines(page))
        val headingMatches = HEADING.findAll(html).toList()
        val headings = headingMatches.map { Markup.text(it.groupValues[1]) }
        if (headings !in rules.list.headings) throw EvaluationPageChanged(listOf("sections ${quoted(headings)}"))
        val problems = mutableListOf<String>()
        val heads = HEAD.findAll(html).map { head ->
            HEADER.findAll(head.groupValues[1]).map { Markup.text(it.groupValues[1]) }.toList()
        }.toList()
        if (heads.isEmpty() || heads.any { it !in rules.list.headers }) problems += "headers"
        val tokens = TOKEN.findAll(html).map { Markup.unescape(it.groupValues[1]) }.toList()
        if (tokens.size != headings.size || tokens.any { it.isEmpty() }) {
            problems += "${tokens.size} tokens for ${headings.size} tables"
        }
        val courses = mutableListOf<EvaluationCourse>()
        for (row in ROW.findAll(html)) {
            val content = row.groupValues[1]
            val cells = CELL.findAll(content).map { it.groupValues[1] }.toList()
            if (cells.size < 3) continue
            val courseNo = cells[0].trim()
            val heading = headingMatches.indexOfLast { it.range.first < row.range.first }
            val section = EvaluationSection.entries.getOrNull(heading)
            if (cells.size != 9 || !COURSE_NO.matches(courseNo) || section == null) {
                problems += "row ${courses.size}"
                continue
            }
            courses += course(content, cells, courseNo, section, term, rules, problems)
        }
        if (ANY_ROW.findAll(html).count() != courses.size + heads.size) problems += "rows this parser skipped"
        if (courses.map { it.courseNo }.toSet().size != courses.size) problems += "a course listed twice"
        val token = tokens.firstOrNull()
        if (problems.isNotEmpty() || token == null) throw EvaluationPageChanged(problems)
        return EvaluationList(term, courses, token)
    }

    private fun course(
        row: String,
        cells: List<String>,
        courseNo: String,
        section: EvaluationSection,
        term: EvaluationTerm,
        rules: EvaluationRules,
        problems: MutableList<String>,
    ): EvaluationCourse {
        val links = LINK.findAll(row).toList()
        val state = doneState(cells[2])
        val isDone = state == true
        val posts = row.split("post(").size - 1
        val isWithdrawn = !isDone && links.isEmpty() && Markup.text(cells[7]) in rules.list.withdrawnNotes
        if (state == null || links.size > 1 || posts != links.size || (isDone == (links.size == 1) && !isWithdrawn)) {
            problems += "$courseNo has ${links.size} links, done $state"
        }
        val link = links.firstOrNull()
        if (link != null && (link.groupValues[1] != term.formPath || link.groupValues[2] != courseNo)) {
            problems += "$courseNo opens another form"
        }
        return EvaluationCourse(
            courseNo = courseNo,
            name = Markup.text(cells[1]),
            teacher = Markup.text(cells[3]),
            section = section,
            isDone = isDone,
            opening = link?.let { EvaluationCourse.Opening(subKind = it.groupValues[3], givelessonteach = it.groupValues[4]) },
        )
    }

    /** The done column, a lone disabled checkbox: whether it is checked, or null for anything else. */
    private fun doneState(cell: String): Boolean? {
        val events = Markup.events(cell).filter { it !is Markup.Event.Text || !it.text.all(Char::isWhitespace) }
        val input = events.singleOrNull() as? Markup.Event.Start ?: return null
        val attributes = input.attributes
        if (input.tag != "input" || attributes["type"]?.lowercase() != "checkbox" || "disabled" !in attributes) return null
        if (!setOf("type", "disabled", "checked", "class").containsAll(attributes.keys)) return null
        return "checked" in attributes
    }
}
