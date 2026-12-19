package org.ntust.app.tigerduck.evaluation

import org.ntust.app.tigerduck.evaluation.BuiltInEvaluationQuestions as Q
import org.ntust.app.tigerduck.evaluation.EvaluationRules.BestOption

/**
 * The rules this app's readers were checked against on the school's live pages, for when the
 * backend's copy is out of reach and as the guard a served copy is held to ([EvaluationRulesCheck]).
 * tigerduck-backend's `server/course_evaluations/rules.json` holds the same, which
 * `BuiltInEvaluationRulesTest` checks. As the iPhone's `CourseEvaluationBuiltInRules`.
 */
internal object BuiltInEvaluationRules {
    private const val FINAL_NOTICE = "★特別注意： 1.題目中若有問及『助教』或『實習設備』，但所修習課程並無『助教』或『實習設備』，" +
        "則該題可省略不勾選；若不小心勾選且存檔，則該題不予列計。 " +
        "2.為維持教學品質,請同學提供正向教學建言,請勿填寫謾罵言語及人身攻擊字眼。 " +
        "3.問答題，每題輸入以300字(中英文)為限。 4.輸入完教學評量問卷後，請點選問卷左下角之『儲存問卷結果』。"

    private const val ENGLISH_FINAL_NOTICE = "★Note： 1.If there is no TA or internship equipment in the course, please skip the relevant " +
        "questions. It will not be scored when you accidentally fill in the question. " +
        "2.Please give constructive feedback and avoid using emotional expressions or words. " +
        "3.Due to system limitation, only 300 letters (including spaces) are allowed for comments. If there are any problems, " +
        "please contact with Curriculum Development Section or Computer Center. " +
        "4.Please click on the “Save” button after fill out the evaluation."

    private const val ENGLISH_SURVEY_NOTICE = ENGLISH_FINAL_NOTICE +
        " We conduct this survey to understand the effectiveness of the course’s content and teaching methods in order to " +
        "improve the teaching of the course in the future. " +
        "Please answer the following questions based on your experience in the course. " +
        "Your identity will not be revealed and your answers will be treated with utmost confidentiality. "

    val rules = EvaluationRules(
        schema = EvaluationRules.SCHEMA,
        list = EvaluationRules.ListRules(
            headings = listOf(
                listOf("一般課程", "演講性質課程", "實務專題課程", "校外實習課程"),
                listOf("General Course", "Speech Course", "Research Projects Course", "Extramural Internship Courses"),
            ),
            headers = listOf(
                listOf("課程代碼", "課程名稱", "是否已填寫", "授課教師", "學分數", "選/必", "全半學年", "備註說明", ""),
                listOf(
                    "Course Number", "Course Title", "Writed", "Faculty", "Credits",
                    "Required Curriculum / Elective Curriculum", "Half / Full Semester", "Note", "",
                ),
            ),
            // In Chinese on the English page too.
            withdrawnNotes = listOf("二次退選"),
        ),
        form = FormRules(
            scripts = listOf("jquery-3.3.1.js", "bootstrap.min.js", "modernizr-2.8.3.js", "jquery.blockUI.js", "bootstrap-notify.min.js")
                .map { "/JudgeCourseServ/Scripts/$it" },
            inlineScripts = listOf(
                "function refreshCaptcha() { var captchaImage = document.getElementById(\"captchaImage\"); " +
                    "captchaImage.src = '/JudgeCourseServ/Captcha/GenerateCaptcha' + '?t=' + new Date().getTime(); }",
            ),
            checkAttributes = listOf(
                "required", "maxlength", "minlength", "pattern", "min", "max", "disabled", "readonly",
                "checked", "selected", "form", "formaction", "formmethod", "formenctype", "formnovalidate",
            ),
            formKeys = listOf("__RequestVerificationToken", "courseNo", "givelessonteach", "subKind"),
            hiddenKeys = listOf("Kind", "SubKind", "Semester", "CourseNo", "TitleNo", "QuestionNo"),
            layouts = mapOf(
                EvaluationTerm.FINAL.raw to listOf(
                    "s1.1 s1.2 s1.3 s1.4 s1.5 s1.6 s1.7 s1.8 t2.",
                    "s1.1 s1.2 s1.3 s2.4 s2.5 s2.6 s2.7 s3.8 t3.9",
                    "s1.1 s1.2 s1.3 s2.4 s2.5 s2.6 s2.7 s3.8 t3.9 sX.1 sX.2 tX.3",
                    "s1.1 s1.2 s1.3 s1.4 s1.5 s1.6 s1.7 s1.8 s1.9 s1.10 t2.",
                    "s1.1 s1.2 s1.3 s1.4 s1.5 t2. s3.6 s3.7 t4.",
                    "s1.1 s1.2 s1.3 s1.4 s2.5 s2.6 s2.7 s2.8 t3.",
                    "s1.1 s1.2 s1.3 s2.4 s2.5 s2.6 s2.7 s3.8 t3.9 sZ.1 sZ.2 sZ.3 sZ.4 sZ.5 sZ.6 sZ.7 tZ.8",
                    "s1.1 s1.2 s1.3 s1.4 s1.5 s1.6 s1.7 s1.8 t2. sZ.1 sZ.2 sZ.3 sZ.4 sZ.5 sZ.6 sZ.7 tZ.8",
                    "s1.1 s1.2 s1.3 s1.4 s2.5 t2.6",
                    "s1.1 s1.2 s2.3 s2.4 s2.5 t3.",
                ),
                EvaluationTerm.MIDTERM.raw to emptyList(),
            ),
            notices = listOf(
                FINAL_NOTICE,
                "$FINAL_NOTICE 本評估結果將提供為改進本教學之參考，請各位同學依據本學期個人之感受，據實填寫無需具名，謝謝您的合作。",
                ENGLISH_FINAL_NOTICE,
                "$ENGLISH_FINAL_NOTICE The result of this evaluation form will be used as a reference in order to improve teacher's " +
                    "teaching. Please fill in this form (tick) according to your real personal feeling during this semester, and it " +
                    "will be anonymously collected. Thanks for your cooperation.",
                "$FINAL_NOTICE 為瞭解本課程之教學內容與效果，以作為日後教學改進之參考，特舉行本調查。" +
                    "請同學們依據你個人的上課心得，不具名回答下列各項問題（請於每一問題後之適當空格內勾選）。" +
                    "調查結果將於學期成績評定後，轉送任課教師及教學單位主管參考。",
                ENGLISH_SURVEY_NOTICE + "The results of this evaluation will be sent to the course instructor and department chair for reference",
                ENGLISH_SURVEY_NOTICE + "This evaluation result will be sent to the course instructor and department chair for reference.",
            ),
            questions = Q.all,
            bestOptions = listOf(
                BestOption(Q.GOOD_FAIR, "優"),
                BestOption(Q.GOOD_PASSABLE, "優"),
                BestOption(Q.BETTER_FAIR, "優"),
                BestOption(Q.BETTER_WORST, "優"),
                BestOption(Q.AGREE_ORDINARY, "非常同意"),
                BestOption(Q.WOULD, "會"),
                BestOption(Q.ABSENCES, "從不缺課"),
                // The fourth option has an en dash where the others have a hyphen.
                BestOption(Q.HOURS, "超過4小時"),
                BestOption(Q.FIVE_AGREE_ZH, "5(同意)"),
                BestOption(Q.NONE_SOME, "無"),
                BestOption(Q.ABSENCES_EN, "Never"),
                BestOption(Q.HOURS_EN, "More Than Four Hours"),
                BestOption(Q.STRONGLY_AGREE_CAPITAL, "Strongly agree"),
                BestOption(Q.FIVE_AGREE, "5(Agree)"),
                BestOption(Q.WOULD_EN, "Yes"),
                BestOption(Q.FIVE_EXCELLENT, "5(Excellent)"),
                // Questions 6 and 7 ask about exams: no written test, no cheating (xinshou's decision).
                BestOption(Q.NO_STOP, "No(stop here)"),
                BestOption(Q.FIVE_GOOD, "5(Good)"),
                BestOption(Q.AGREE_NO_OPINION, "非常同意"),
                BestOption(Q.STRONGLY_AGREE, "Strongly agree"),
            ),
            bestChecks = emptyList(),
            otherLabels = listOf("其他", "Other reason"),
            textLimit = 300,
        ),
    )
}
