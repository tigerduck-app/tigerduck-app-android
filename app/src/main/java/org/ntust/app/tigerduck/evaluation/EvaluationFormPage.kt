package org.ntust.app.tigerduck.evaluation

/**
 * Reads a course's answer form ([EvaluationFormReader]) and checks it against what the readers
 * were written for: the scripts, the fields and the hidden fields, Kind/SubKind/CourseNo, the
 * captcha box, a radio's label equal to its value, and the page's language. Anything else throws
 * [EvaluationPageChanged], and nothing is posted from it. As the iPhone's
 * `CourseEvaluationForm.parse` and `CourseEvaluationFormReader.form`.
 */
internal object EvaluationFormPage {
    private val QUESTION_FIELD = Regex("""qs\[(\d+)]\.(?:Options\[(\d+)]\.)?(\w+)""")
    private val QUESTION_NAME = Regex("""qs\[.*""")
    private val SEMESTER = Regex("[0-9]{4}")
    private val LANGUAGE_LINK = Regex("""href="/JudgeCourseServ/\?ntustLan=([A-Za-z-]+)""")
    private val NOTICE = Regex("""<h4 class="alert-heading">(.*?)</h4>\s*<p class="mb-1">(.*?)</p>""", RegexOption.DOT_MATCHES_ALL)

    fun parse(
        page: String,
        term: EvaluationTerm,
        course: EvaluationCourse,
        english: Boolean = false,
        rules: EvaluationRules = BuiltInEvaluationRules.rules,
    ): EvaluationForm {
        val html = Markup.unixLines(page)
        val reader = EvaluationFormReader(term, rules.form)
        Markup.events(html).forEach(reader::read)
        if (!reader.inFormSeen) throw EvaluationPageChanged(listOf("no answer form"))
        return form(reader, term, course, html, english, rules.form)
    }

    private class Draft {
        var title = ""
        var section = ""
        var type = "text"
        val fields = LinkedHashMap<String, String>()
        val options = mutableListOf<EvaluationForm.Option>()
        var hasText = false
    }

    private fun form(
        reader: EvaluationFormReader,
        term: EvaluationTerm,
        course: EvaluationCourse,
        html: String,
        english: Boolean,
        rules: FormRules,
    ): EvaluationForm {
        val problems = reader.checks.toMutableList()
        problems += reader.scripts.filter { it !in rules.scripts }.map { "script ${it.takeWhile { c -> c != '?' && c != '#' }}" }
        problems += reader.inline.filter { it !in rules.inlineScripts }.map { "inline script of ${it.length} characters" }
        val drafts = sortedMapOf<Int, Draft>()
        val built = reader.controls.map { control -> draft(control, drafts, problems) }
        problems += fieldProblems(reader.controls, term, course, rules)
        val questions = questions(drafts, rules, problems)
        problems += questionProblems(questions, term, course)
        // The menu's one language link goes to the language the page is not in.
        val languages = LANGUAGE_LINK.findAll(Markup.withoutComments(html)).map { it.groupValues[1] }.toList()
        if (languages != listOf(if (english) "zh-TW" else "en-US")) {
            problems += if (english) "not served in English" else "not served in Chinese"
        }
        if (questions.isEmpty()) problems += "no questions"
        if (problems.isNotEmpty()) throw EvaluationPageChanged(problems)
        val notices = NOTICE.findAll(html).map { Markup.text(it.groupValues[1] + " " + it.groupValues[2]) }.toSet()
        return EvaluationForm(
            term = term,
            courseNo = course.courseNo,
            controls = built,
            questions = questions,
            hasCaptcha = reader.controls.any { it.name == "captcha" },
            isEnglish = english,
            unknown = rules.unknown(questions, built, term),
            unseen = rules.unseen(questions, notices, term),
            rules = rules,
        )
    }

    /** [control] as the post echoes it, added to its question's draft when it is one of a question's. */
    private fun draft(
        control: EvaluationFormReader.Control,
        drafts: MutableMap<Int, Draft>,
        problems: MutableList<String>,
    ): EvaluationForm.Control {
        val match = QUESTION_FIELD.matchEntire(control.name)
        val index = match?.groupValues?.get(1)?.toIntOrNull()
            ?: return EvaluationForm.Control(control.type, control.name, control.value, question = null, position = null)
        val option = match.groups[2]
        val field = match.groupValues[3]
        val draft = drafts.getOrPut(index) { Draft() }
        var position: Int? = null
        if (control.type == "hidden" && option == null) {
            draft.fields[field] = control.value
        } else {
            if (draft.title.isEmpty()) {
                draft.title = control.title
                draft.section = control.section
            }
            when {
                control.type == "checkbox" || control.type == "radio" -> {
                    // Every option of a choice posts under the question's one answer name.
                    if (control.type == "radio" && (option != null || field != "Value")) problems += "choice ${control.name}"
                    draft.type = if (control.type == "checkbox") "multiple" else "single"
                    position = draft.options.size
                    draft.options += EvaluationForm.Option(label = control.label, value = control.value)
                }
                control.type == "textarea" -> draft.hasText = true
                control.type == "hidden" && field == "OIsChecked" -> Unit
                else -> problems += "control ${control.type} ${control.name}"
            }
        }
        return EvaluationForm.Control(control.type, control.name, control.value, question = index, position = position)
    }

    /** The fields outside the questions, the captcha box among them, against the list's link. */
    private fun fieldProblems(
        controls: List<EvaluationFormReader.Control>,
        term: EvaluationTerm,
        course: EvaluationCourse,
        rules: FormRules,
    ): List<String> {
        val problems = mutableListOf<String>()
        val allowed = rules.formKeys.toSet() + if (term == EvaluationTerm.FINAL) setOf("captcha") else emptySet()
        val plain = controls.map { it.name }.filter { !QUESTION_NAME.matches(it) }
        if (plain.any { it !in allowed } || plain.toSet().size != plain.size) problems += "fields ${quoted(plain)}"
        val typesByName = controls.groupBy({ it.name }, { it.type })
        val repeated = typesByName.filter { (_, types) ->
            types.size > 1 && types.toSet() != setOf("radio") && types != listOf("checkbox", "hidden")
        }
        if (repeated.isNotEmpty()) problems += "repeated fields ${quoted(repeated.keys.sorted())}"
        if (controls.any { (it.type == "textarea" || it.type == "text") && it.value.isNotEmpty() }) {
            problems += "text boxes arrive filled in"
        }
        val captchas = controls.filter { it.name == "captcha" }
        if (term == EvaluationTerm.FINAL && (captchas.size != 1 || captchas[0].type != "text")) problems += "no captcha box"
        val params = LinkedHashMap<String, String>()
        controls.filter { it.name in rules.formKeys }.forEach { params.putIfAbsent(it.name, it.value) }
        if (params["courseNo"] != course.courseNo || params["subKind"] != course.opening?.subKind ||
            params["givelessonteach"] != course.opening?.givelessonteach
        ) {
            problems += "hidden fields differ from the list's"
        }
        return problems
    }

    private fun questions(drafts: Map<Int, Draft>, rules: FormRules, problems: MutableList<String>): List<EvaluationForm.Question> {
        val indexes = drafts.keys.toList()
        if (indexes != indexes.indices.toList()) problems += "question indexes"
        var section = ""
        return indexes.map { index ->
            val draft = drafts.getValue(index)
            if (draft.fields.keys != rules.hiddenKeys.toSet()) problems += "qs[$index] hidden fields"
            if (draft.section.isNotEmpty()) section = draft.section
            val kind = when (draft.type) {
                "single" -> EvaluationForm.Kind.SINGLE
                "multiple" -> EvaluationForm.Kind.MULTIPLE
                else -> EvaluationForm.Kind.TEXT
            }
            EvaluationForm.Question(index, draft.title, section, kind, draft.options.toList(), draft.hasText, draft.fields.toMap())
        }
    }

    /** Kind/SubKind/Semester shared by every question, CourseNo by block, and each option's value. */
    private fun questionProblems(questions: List<EvaluationForm.Question>, term: EvaluationTerm, course: EvaluationCourse): List<String> {
        val problems = mutableListOf<String>()
        val shared = questions.map { q -> listOf("Kind", "SubKind", "Semester").map { q.fields[it].orEmpty() } }.toSet()
        val only = shared.singleOrNull()
        if (only == null) {
            problems += "questions differ in Kind/SubKind/Semester"
        } else if (only[0] != (if (term == EvaluationTerm.FINAL) "1" else "0") || only[1] != course.opening?.subKind ||
            !SEMESTER.matches(only[2])
        ) {
            problems += "Kind/SubKind/Semester ${quoted(only)}"
        }
        val prefix = if (term == EvaluationTerm.FINAL) course.courseNo.take(2) else ""
        // An added block's questions, numbered by a letter (X, Z), carry that letter twice as CourseNo.
        if (questions.any { question ->
                val block = question.fields["TitleNo"].orEmpty().firstOrNull()?.takeIf { it.isLetter() }
                question.fields["CourseNo"] != (block?.let { "$it$it" } ?: prefix)
            }
        ) {
            problems += "CourseNo values"
        }
        // A radio posts the text it shows, in the page's language; a checkbox posts "true".
        if (questions.any { q -> q.options.any { if (q.kind == EvaluationForm.Kind.MULTIPLE) it.value != "true" else it.label != it.value } }) {
            problems += "an option shows text other than the value it posts"
        }
        return problems
    }
}
