package org.ntust.app.tigerduck.demo

import android.content.Context
import android.util.Log
import androidx.core.os.ConfigurationCompat
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dagger.hilt.android.qualifiers.ApplicationContext
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.evaluation.BuiltInEvaluationRules
import org.ntust.app.tigerduck.evaluation.EvaluationCourse
import org.ntust.app.tigerduck.evaluation.EvaluationForm
import org.ntust.app.tigerduck.evaluation.EvaluationList
import org.ntust.app.tigerduck.evaluation.EvaluationSection
import org.ntust.app.tigerduck.evaluation.EvaluationTerm
import org.ntust.app.tigerduck.util.logSummary
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The demo account's course evaluation, from `assets/demo.json`'s `courseEvaluations` section: a
 * list of made-up courses, some done and one withdrawn, and one form for every course, the school's own form B word
 * for word in the app's language. Courses the demo sends are marked done on the device only;
 * nothing reaches the school, nor the backend. As the iPhone's `CourseEvaluationDemo`, which reads
 * its questions in Chinese alone.
 */
@Singleton
class EvaluationDemo @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val session: AccountSession,
    private val appPreferences: AppPreferences,
) {
    @Volatile
    private var loaded: Pair<String, DemoEvaluations?>? = null

    /** Whether the account is the demo, whose evaluation this is. */
    fun active(): Boolean = session.isDemo

    /** The demo's list with [done] marked done, while the demo account is signed in; else null. */
    fun list(done: Set<String>): EvaluationList? {
        if (!active()) return null
        return demoEvaluations()?.list(done)
    }

    fun form(course: EvaluationCourse): EvaluationForm =
        demoEvaluations()?.form(course) ?: DemoEvaluations(emptyList(), emptyList(), english = currentLang() == DemoFixture.LANG_EN).form(course)

    private fun demoEvaluations(): DemoEvaluations? {
        val lang = currentLang()
        return loaded?.takeIf { it.first == lang }?.second ?: load(lang).also { loaded = lang to it }
    }

    private fun load(lang: String): DemoEvaluations? = runCatching {
        DemoEvaluations.parse(DemoDates.read(context), lang)
    }.onFailure { Log.e("EvaluationDemo", "cannot read demo.json: ${it.logSummary()}") }.getOrNull()

    private fun currentLang(): String {
        val locale = AppLanguageManager.resolveExplicitLocale(appPreferences.appLanguage)
            ?: ConfigurationCompat.getLocales(context.resources.configuration)[0]
        return if (locale?.language == "zh") DemoFixture.LANG_ZH else DemoFixture.LANG_EN
    }
}

/** The demo's courses and questions, in one language: English when [english], and its form reads so. */
data class DemoEvaluations(val courses: List<Course>, val questions: List<Question>, val english: Boolean = false) {
    data class Course(val courseNo: String, val name: String, val teacher: String, val done: Boolean, val withdrawn: Boolean = false)

    data class Question(val section: String, val title: String, val options: List<String>)

    fun list(done: Set<String>): EvaluationList = EvaluationList(
        term = EvaluationTerm.FINAL,
        courses = courses.mapIndexed { index, course ->
            val isDone = course.done || course.courseNo in done
            EvaluationCourse(
                courseNo = course.courseNo, name = course.name, teacher = course.teacher, section = EvaluationSection.GENERAL,
                isDone = isDone, opening = if (isDone || course.withdrawn) null else EvaluationCourse.Opening("0", "T00$index"),
            )
        },
        token = "demo",
    )

    fun form(course: EvaluationCourse): EvaluationForm = EvaluationForm(
        term = EvaluationTerm.FINAL,
        courseNo = course.courseNo,
        controls = emptyList(),
        questions = questions.mapIndexed { index, question ->
            EvaluationForm.Question(
                index = index, title = question.title, section = question.section,
                kind = if (question.options.isEmpty()) EvaluationForm.Kind.TEXT else EvaluationForm.Kind.SINGLE,
                options = question.options.map { EvaluationForm.Option(it, it) }, hasText = question.options.isEmpty(), fields = emptyMap(),
            )
        },
        hasCaptcha = false,
        isEnglish = english,
        unknown = emptyList(),
        unseen = emptyList(),
        rules = BuiltInEvaluationRules.rules.form,
    )

    companion object {
        /** Null when the file has no `courseEvaluations` section. Throws when [json] is not a JSON object. */
        fun parse(json: String, lang: String): DemoEvaluations? {
            val section = JsonParser.parseString(json).asJsonObject.get("courseEvaluations") as? JsonObject ?: return null
            val courses = (section.get("courses") as? JsonArray).orEmpty().mapNotNull { element ->
                val course = element as? JsonObject ?: return@mapNotNull null
                val courseNo = course.text("courseNo") ?: return@mapNotNull null
                Course(
                    courseNo, localized(course, "name", lang), localized(course, "teacher", lang), course.get("done")?.asBoolean == true,
                    withdrawn = course.get("withdrawn")?.asBoolean == true,
                )
            }
            val questions = (section.get("questions") as? JsonArray).orEmpty().mapNotNull { element ->
                val question = element as? JsonObject ?: return@mapNotNull null
                val options = (question.get("options") as? JsonArray).orEmpty().mapNotNull { localized(it, lang) }
                val title = localized(question.get("title"), lang) ?: return@mapNotNull null
                Question(localized(question.get("section"), lang).orEmpty(), title, options)
            }
            return DemoEvaluations(courses, questions, english = lang == DemoFixture.LANG_EN)
        }

        private fun JsonArray?.orEmpty(): List<com.google.gson.JsonElement> = this?.toList() ?: emptyList()

        private fun JsonObject.text(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive }?.asString

        /** A plain string, or a `{"zh", "en"}` pair read in [lang], the other language when it lacks one. */
        private fun localized(json: JsonObject, key: String, lang: String): String = localized(json.get(key), lang).orEmpty()

        /** [element] as [localized] reads it; null when it is neither a string nor such a pair. */
        private fun localized(element: com.google.gson.JsonElement?, lang: String): String? {
            if (element != null && element.isJsonPrimitive) return element.asString
            val pair = element as? JsonObject ?: return null
            return pair.text(lang) ?: pair.text(if (lang == DemoFixture.LANG_ZH) DemoFixture.LANG_EN else DemoFixture.LANG_ZH)
        }
    }
}
