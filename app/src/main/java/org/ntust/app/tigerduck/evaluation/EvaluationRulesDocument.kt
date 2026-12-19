package org.ntust.app.tigerduck.evaluation

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.IOException
import java.io.StringReader

/**
 * The backend's rules document (`GET /v4/course-evaluations/rules`) read strictly: every field the
 * readers use present, with its own type, nothing coerced (a number for a string, `300.0` for a
 * count). A field this build does not know is left alone, as the iPhone's decoder leaves it: one
 * added within schema 1 means nothing new to the readers. A document that does not read is
 * [EvaluationRulesUnreadable]; one that reads may still fail [EvaluationRulesCheck].
 */
internal object EvaluationRulesDocument {
    fun decode(body: String): EvaluationRules {
        val root = try {
            JsonReader(StringReader(body)).use { reader ->
                reader.strictness = Strictness.STRICT
                JsonParser.parseReader(reader).also { if (reader.peek() != JsonToken.END_DOCUMENT) throw unreadable("document") }
            }
        } catch (e: RuntimeException) {
            throw e as? EvaluationRulesUnreadable ?: unreadable("document")
        } catch (_: IOException) {
            throw unreadable("document")
        }
        val document = root.objectOr("document")
        val list = document.objectAt("list")
        val form = document.objectAt("form")
        return EvaluationRules(
            schema = document.int("schema"),
            list = EvaluationRules.ListRules(
                headings = list.arrayAt("headings").map { it.strings("headings") },
                headers = list.arrayAt("headers").map { it.strings("headers") },
                withdrawnNotes = list.strings("withdrawn_notes"),
            ),
            form = FormRules(
                scripts = form.strings("scripts"),
                inlineScripts = form.strings("inline_scripts"),
                checkAttributes = form.strings("check_attributes"),
                formKeys = form.strings("form_keys"),
                hiddenKeys = form.strings("hidden_keys"),
                layouts = form.objectAt("layouts").entrySet().associate { (term, layouts) -> term to layouts.strings("layouts") },
                notices = form.strings("notices"),
                questions = form.objectAt("questions").entrySet().associate { (title, options) -> title to options.strings("questions") },
                bestOptions = form.arrayAt("best_options").map {
                    val option = it.objectOr("best_options")
                    EvaluationRules.BestOption(option.strings("options"), option.string("best"))
                },
                bestChecks = form.arrayAt("best_checks").map {
                    val check = it.objectOr("best_checks")
                    EvaluationRules.BestChecks(check.strings("options"), check.strings("checked"))
                },
                otherLabels = form.strings("other_labels"),
                textLimit = form.int("text_limit"),
            ),
        )
    }

    private fun unreadable(key: String) = EvaluationRulesUnreadable(key)

    private fun JsonElement.objectOr(key: String): JsonObject = if (isJsonObject) asJsonObject else throw unreadable(key)

    private fun JsonObject.objectAt(key: String): JsonObject = (get(key) ?: throw unreadable(key)).objectOr(key)

    private fun JsonObject.arrayAt(key: String): JsonArray = get(key)?.takeIf { it.isJsonArray }?.asJsonArray ?: throw unreadable(key)

    private fun JsonElement.strings(key: String): List<String> {
        if (!isJsonArray) throw unreadable(key)
        return asJsonArray.map { item -> if (item.isString()) item.asString else throw unreadable(key) }
    }

    private fun JsonObject.strings(key: String): List<String> = (get(key) ?: throw unreadable(key)).strings(key)

    private fun JsonObject.string(key: String): String = get(key)?.takeIf { it.isString() }?.asString ?: throw unreadable(key)

    /** A whole number written as one: `1`, not `1.0`, `"1"` or `1e0`. */
    private fun JsonObject.int(key: String): Int {
        val value = get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber } ?: throw unreadable(key)
        val written = value.asJsonPrimitive.asNumber.toString()
        if (!INTEGER.matches(written)) throw unreadable(key)
        return written.toIntOrNull() ?: throw unreadable(key)
    }

    private fun JsonElement.isString() = isJsonPrimitive && asJsonPrimitive.isString

    private val INTEGER = Regex("-?[0-9]+")
}

/** A rules document that does not read: [key] names the first field that does not, never its value. */
class EvaluationRulesUnreadable(val key: String) : RuntimeException("course evaluation rules: unreadable $key")

/**
 * Whether the readers can go by [EvaluationRules], as the backend's model checks them: the schema
 * they were written for, the four sections and nine columns they read, one best option offered by
 * each set (a set given twice, in any order, as the backend refuses it), a sane text limit. And the built-in guard: a form is refused for at least every
 * attribute the built-in rules refuse it for, and a set the built-in rules know, in any order, keeps
 * its best option, so a served copy can neither let a form through nor reverse a scale. As the
 * iPhone's `CourseEvaluationRules.isUsable`.
 */
internal object EvaluationRulesCheck {
    fun isUsable(rules: EvaluationRules, builtIn: EvaluationRules = BuiltInEvaluationRules.rules): Boolean {
        val list = rules.list
        val form = rules.form
        val texts = list.withdrawnNotes + form.scripts + form.inlineScripts + form.checkAttributes + form.formKeys +
            form.hiddenKeys + form.layouts.values.flatten() + form.notices + form.otherLabels
        return rules.schema == EvaluationRules.SCHEMA && "" !in texts &&
            list.headings.isNotEmpty() && list.headings.all { it.size == 4 && "" !in it } &&
            list.headers.isNotEmpty() && list.headers.all { it.size == 9 } &&
            form.checkAttributes.containsAll(builtIn.form.checkAttributes) &&
            form.formKeys.isNotEmpty() && form.hiddenKeys.isNotEmpty() &&
            form.bestOptions.all { it.options.size >= 2 && it.best in it.options } &&
            form.bestOptions.map { it.options.toSet() }.toSet().size == form.bestOptions.size &&
            EvaluationTerm.entries.map { it.raw }.containsAll(form.layouts.keys) &&
            form.bestChecks.all { check ->
                check.checked.isNotEmpty() && check.options.containsAll(check.checked) && check.checked.none { it in form.otherLabels }
            } &&
            form.bestChecks.map { it.options.toSet() }.toSet().size == form.bestChecks.size &&
            form.bestOptions.all { option ->
                val known = builtIn.form.bestOptions.firstOrNull { it.options.toSet() == option.options.toSet() }
                known == null || known.best == option.best
            } &&
            form.textLimit in 1..10_000
    }
}
