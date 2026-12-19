package org.ntust.app.tigerduck.evaluation

/**
 * Reads the answer form as the school's page lays it out: a question is its six hidden fields, then
 * its controls, with the heading above them as its title. Whatever the page holds that the readers
 * were not written against is noted, for [EvaluationFormPage] to refuse the page. As the iPhone's
 * `CourseEvaluationFormReader`.
 */
internal class EvaluationFormReader(private val term: EvaluationTerm, private val rules: FormRules) {
    private enum class Collecting { TITLE, OPTION }

    class Control(
        val type: String,
        val name: String,
        var value: String,
        val title: String,
        val section: String,
        var label: String = "",
    )

    var inFormSeen = false
        private set
    private var inForm = false
    private var inScript = false
    val controls = mutableListOf<Control>()
    val scripts = mutableListOf<String>()
    val inline = mutableListOf<String>()
    val checks = mutableListOf<String>()
    private val headings = mutableListOf<String>()
    private val loose = StringBuilder()
    private var buffer: StringBuilder? = null
    private var collecting: Collecting? = null
    private var labelStart = 0

    fun read(event: Markup.Event) {
        when (event) {
            is Markup.Event.Start -> start(event.tag, event.attributes)
            is Markup.Event.End -> end(event.tag)
            is Markup.Event.Text -> {
                buffer?.append(event.text)
                if (inForm && !inScript) loose.append(event.text)
            }
        }
    }

    private fun start(tag: String, a: Map<String, String>) {
        if (tag == "script") {
            val source = a["src"]
            if (!source.isNullOrEmpty()) scripts += source else {
                inScript = true
                buffer = StringBuilder()
            }
            return
        }
        if (tag == "form" && a["action"] == term.submitPath) {
            inForm = true
            inFormSeen = true
            val enctype = a["enctype"]
            if (a["method"]?.lowercase() != "post" || (enctype != null && enctype != "application/x-www-form-urlencoded")) {
                checks += "form method"
            }
        }
        if (!inForm) {
            if (a.keys.any { it.startsWith("on") }) checks += "<$tag> handler outside the form"
            return
        }
        noteChecks(tag, a)
        val classes = a["class"].orEmpty().split(' ')
        when {
            tag == "h5" || (tag == "label" && "control" in classes) -> {
                collecting = if (tag == "label") Collecting.TITLE else null
                buffer = StringBuilder()
            }
            tag == "label" -> {
                collecting = Collecting.OPTION
                buffer = StringBuilder()
                labelStart = controls.size
            }
            tag in CONTROL_TAGS && !a["name"].isNullOrEmpty() -> control(tag, a.getValue("name"), a)
        }
    }

    private fun control(tag: String, name: String, a: Map<String, String>) {
        val type = if (tag != "input") tag else (a["type"]?.takeIf { it.isNotEmpty() } ?: "text").lowercase()
        if (type == "hidden" && name.endsWith("].Kind")) {
            headings.clear()
            loose.clear()
        }
        controls += Control(
            type = type,
            name = name,
            value = a["value"].orEmpty(),
            title = headings.lastOrNull() ?: Markup.collapsed(loose.toString()),
            section = if (headings.size > 1) headings[0] else "",
        )
        if (tag == "textarea") buffer = StringBuilder()
    }

    private fun noteChecks(tag: String, a: Map<String, String>) {
        val found = a.keys.filter { it in rules.checkAttributes || it.startsWith("data-val") || it.startsWith("on") }.toMutableSet()
        if (tag == "input" && a["type"] == "checkbox") found -= setOf("data-val", "data-val-required")
        if (tag == "button" && a["type"] == "button" && a["onclick"] == "refreshCaptcha()") found -= "onclick"
        if (tag == "input" && a["id"] == "captchaInput" && a["maxlength"] == "4" &&
            a["name"] == (if (term == EvaluationTerm.FINAL) "captcha" else null)
        ) {
            found -= "maxlength"
        }
        if (tag == "button" && !a["name"].isNullOrEmpty()) found += "name"
        if (found.isNotEmpty()) checks += "<$tag ${a["name"].orEmpty()}> ${quoted(found.sorted())}"
    }

    private fun end(tag: String) {
        if (tag == "script" && inScript) {
            inline += Markup.collapsed(buffer?.toString().orEmpty())
            inScript = false
            buffer = null
            return
        }
        if (tag == "form") inForm = false
        val text = buffer?.toString() ?: return
        when {
            tag == "textarea" && controls.isNotEmpty() -> {
                controls.last().value = text.removePrefix("\n")
                buffer = null
            }
            tag == "h5" || (tag == "label" && collecting == Collecting.TITLE) -> {
                if (text.isNotBlank()) headings += Markup.collapsed(text)
                buffer = null
                collecting = null
            }
            tag == "label" && collecting == Collecting.OPTION -> {
                val last = (labelStart until controls.size).lastOrNull { controls[it].type == "checkbox" || controls[it].type == "radio" }
                if (last != null) controls[last].label = Markup.collapsed(text)
                buffer = null
                collecting = null
            }
        }
    }

    private companion object {
        val CONTROL_TAGS = setOf("input", "textarea", "select")
    }
}
