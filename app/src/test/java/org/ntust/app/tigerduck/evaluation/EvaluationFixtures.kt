package org.ntust.app.tigerduck.evaluation

import com.google.gson.JsonParser

/**
 * The course evaluation pages as the school served them on 2026-12-15 to 2026-12-17, with made-up
 * course numbers, names, teacher codes and tokens, and the student's name as `學生` (`src/test/resources/
 * course_evaluation/`, copied from the iPhone app's tests). `CourseEvaluationBodies.json` holds the
 * bodies the proof of concept built from the same pages, which posted every course of two accounts.
 */
internal object EvaluationFixtures {
    fun text(name: String): String =
        requireNotNull(javaClass.getResource("/course_evaluation/$name")) { "missing fixture $name" }.readText()

    fun page(name: String): String = text("$name.html")

    fun list(): EvaluationList = EvaluationListPage.parse(page("CourseEvaluationList"), EvaluationTerm.FINAL)

    fun course(courseNo: String = "CC9901101"): EvaluationCourse = list().courses.single { it.courseNo == courseNo }

    data class Bodies(val courseNo: String, val best: String, val bestWithComment: String)

    fun bodies(name: String): Bodies {
        val entry = JsonParser.parseString(text("CourseEvaluationBodies.json")).asJsonObject.getAsJsonObject("$name.html")
        return Bodies(entry["course_no"].asString, entry["best"].asString, entry["best_with_comment"].asString)
    }

    /** The form [name], read for the course its bodies name, as the proof of concept read it. */
    fun form(name: String): EvaluationForm =
        EvaluationFormPage.parse(page(name), EvaluationTerm.FINAL, course(bodies(name).courseNo))
}
