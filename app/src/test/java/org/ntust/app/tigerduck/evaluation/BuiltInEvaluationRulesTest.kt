package org.ntust.app.tigerduck.evaluation

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The built-in rules are the backend's document (`CourseEvaluationRules.json`, tigerduck-backend's
 * `server/course_evaluations/rules.json` at 4.17.0), and a served document is used only when it
 * reads strictly and passes the guard, as the iPhone's `CourseEvaluationRulesTests` holds it.
 */
class BuiltInEvaluationRulesTest {

    private val served = EvaluationFixtures.text("CourseEvaluationRules.json")

    private fun document(change: (JsonObject) -> Unit): String {
        val root = JsonParser.parseString(served).asJsonObject
        change(root)
        return Gson().toJson(root)
    }

    private fun changing(part: String, key: String, value: Any): String = document { it.getAsJsonObject(part).add(key, json(value)) }

    private fun json(value: Any): JsonElement = Gson().toJsonTree(value)

    private fun decode(body: String) = EvaluationRulesDocument.decode(body)

    @Test
    fun `the built-in rules are the backend's document`() {
        val rules = decode(served)
        assertEquals(BuiltInEvaluationRules.rules, rules)
        assertTrue(EvaluationRulesCheck.isUsable(rules))
    }

    @Test
    fun `rules the readers cannot go by are not used`() {
        val builtIn = BuiltInEvaluationRules.rules
        val documents = listOf(
            changing("form", "best_options", listOf(mapOf("options" to listOf("優", "差"), "best" to "好"))),
            changing("list", "headings", listOf(listOf("一般課程", "演講性質課程", "實務專題課程"))),
            changing("list", "headers", emptyList<List<String>>()),
            changing("form", "text_limit", 0),
            changing("list", "withdrawn_notes", listOf("")),
            changing("form", "check_attributes", builtIn.form.checkAttributes.filter { it != "checked" }),
            changing("form", "best_options", List(2) { mapOf("options" to listOf("優", "差"), "best" to "優") }),
            changing("form", "best_options", listOf(mapOf("options" to listOf("會", "不會", "沒意見"), "best" to "不會"))),
            changing("form", "best_checks", listOf(mapOf("options" to listOf("甲", "其他"), "checked" to listOf("其他")))),
            changing("form", "best_checks", listOf(mapOf("options" to listOf("甲", "乙"), "checked" to listOf("丙")))),
            changing("form", "layouts", mapOf("summer" to emptyList<String>())),
            // A known scale reversed, its worst option offered as the best.
            changing("form", "best_options", listOf(mapOf("options" to listOf("1(Poor)", "2", "3", "4", "5(Excellent)"), "best" to "1(Poor)"))),
            // One set twice, in another order: the backend refuses it, and so does the app.
            changing(
                "form", "best_options",
                listOf(mapOf("options" to listOf("甲", "乙"), "best" to "甲"), mapOf("options" to listOf("乙", "甲"), "best" to "乙")),
            ),
            document { it.addProperty("schema", 2) },
        )
        for (document in documents) assertFalse(document, EvaluationRulesCheck.isUsable(decode(document)))
    }

    @Test
    fun `a document missing or mistyping a field does not read`() {
        val documents = listOf(
            document { it.remove("form") },
            document { it.getAsJsonObject("form").remove("best_checks") },
            changing("form", "text_limit", "300"),
            document { it.getAsJsonObject("form").addProperty("text_limit", 300.0) },
            document { it.addProperty("schema", "1") },
            changing("form", "scripts", listOf(1, 2)),
            changing("list", "headings", listOf("一般課程")),
            document { it.getAsJsonObject("form").add("layouts", JsonArray()) },
            changing("form", "best_options", listOf(mapOf("options" to listOf("優", "差"), "best" to 1))),
            "{\"schema\": 1, \"list\": {}, \"form\": {}}",
            "not json",
            "$served trailing",
            "{schema: 1}",
        )
        for (document in documents) assertThrows(document.take(80), EvaluationRulesUnreadable::class.java) { decode(document) }
    }

    @Test
    fun `a field this build does not know is left alone`() {
        val rules = decode(document { it.getAsJsonObject("form").addProperty("added_later", true) })
        assertEquals(BuiltInEvaluationRules.rules, rules)
    }

    @Test
    fun `the captcha's words stay in the app`() {
        // The served table once carried them (`outcome.captcha_words`); a document that still does widens nothing.
        val widened = document { root ->
            root.add("outcome", JsonObject().apply { add("captcha_words", json(listOf("驗證碼", "captcha", "未填寫"))) })
        }
        assertEquals(BuiltInEvaluationRules.rules, decode(widened))
    }
}
