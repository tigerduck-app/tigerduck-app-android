package org.ntust.app.tigerduck.evaluation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A reported page as the iPhone's `CourseEvaluationReportsTests` holds it, character for character. */
class EvaluationRedactionTest {

    private val knownScript = BuiltInEvaluationRules.rules.form.inlineScripts[0]
    private val tokenInput = """<input name="__RequestVerificationToken" type="hidden" value=""""

    private fun page(token: String, rn: String) = """
        <a href="#" class="nav-link">王小明</a> 王小明 同學
        <a href="/JudgeCourseServ/?ntustLan=en-US&amp;rn=$rn">English</a> 學號 b11015000
        $tokenInput$token" />
        <input type='hidden' NAME='__RequestVerificationToken' value='$token'>
        <INPUT type="text" name="captcha" value="1234" maxlength="4" />
        <input name="courseNo" type="hidden" value="CC9901101" />
        <input name="qs[0].TitleNo" type="hidden" value="1" /><input name="qs[0].Options[1].OIsChecked" type="hidden" value="false" />
        <input name="SessionKey" type="hidden" value="$token" /><textarea name="qs[2].Value">$token < $token</textarea>
        <input type="text" name="email" value="$token@example.edu"><input type="hidden" data-note="a > b" name="Key" value="$token">
        <input data-type="radio" type="hidden" name="Other" value="$token">
        <script src="/JudgeCourseServ/Scripts/jquery-3.3.1.js"></script><script>$knownScript</script>
        <script type="text/javascript">var key = "$token";</script>
        <textarea data-note="a > b" placeholder='$token' name="qs[3].Value">$token</textarea>
        <form data-request-verification-token="$token" action="/JudgeCourseServ/JudgeCourse/Save"><a href="/Fill?RN=$rn">Fill</a>
        <span title="&#29579;&#23567;&#26126;">&#x738b;&#x5c0f;&#x660e;</span>
        <script>var box = $('<textarea>');</script><textarea name="qs[4].Value">$token</textarea><input name="subKind" type="hidden" value="0" />
        <script src="/x.js?sessionKey=$token" data-session="$token"></script><script>var k = "$token";
    """.trimIndent()

    @Test
    fun `a text box left open is emptied to the end of the page`() {
        val page = """<p>a</p><textarea name="qs[3].Value">abc-1 < b"""
        assertEquals("""<p>a</p><textarea name="qs[3].Value"></textarea>""", EvaluationRedaction.redacted(page, "", ""))
    }

    @Test
    fun `a reported page leaves out the session and the student, and reads the same on every visit`() {
        val first = page("abc-1-session-token", "6HWRZ")
        val name = EvaluationRedaction.studentName(first)!!
        val redacted = EvaluationRedaction.redacted(first, "B11015000", name)
        assertEquals(redacted, EvaluationRedaction.redacted(page("xyz-2-session-token", "Q9P0A"), "B11015000", name))
        val expected = """
            <a href="#" class="nav-link">STUDENT_NAME</a> STUDENT_NAME 同學
            <a href="/JudgeCourseServ/?ntustLan=en-US&amp;rn=">English</a> 學號 STUDENT_ID
            <input type="hidden" name="__RequestVerificationToken" value="">
            <input type="hidden" name="__RequestVerificationToken" value="">
            <input type="text" name="captcha" maxlength value="">
            <input name="courseNo" type="hidden" value="CC9901101" />
            <input name="qs[0].TitleNo" type="hidden" value="1" /><input name="qs[0].Options[1].OIsChecked" type="hidden" value="false" />
            <input type="hidden" name="SessionKey" value=""><textarea name="qs[2].Value"></textarea>
            <input type="text" name="email" value=""><input type="hidden" name="Key" data-note value="">
            <input type="hidden" name="Other" data-type value="">
            <script src="/JudgeCourseServ/Scripts/jquery-3.3.1.js"></script><script>$knownScript</script>
            <script type></script>
            <textarea data-note placeholder name="qs[3].Value"></textarea>
            <form data-request-verification-token="" action="/JudgeCourseServ/JudgeCourse/Save"><a href="/Fill?RN=">Fill</a>
            <span title="STUDENT_NAME">STUDENT_NAME</span>
            <script></script><textarea name="qs[4].Value"></textarea><input name="subKind" type="hidden" value="0" />
            <script src="/x.js" data-session></script><script></script>
        """.trimIndent()
        assertEquals(expected, redacted)
    }

    @Test
    fun `a page without the menu's one name is not sent`() {
        assertNull(EvaluationRedaction.studentName("<p>學號 B11015000</p>"))
        assertNull(EvaluationRedaction.studentName("""<a href="#" class="nav-link"> </a>"""))
        val twice = """<a href="#" class="nav-link">王小明</a><a href="#" class="nav-link">王大明</a>"""
        assertNull(EvaluationRedaction.studentName(twice))
    }

    @Test
    fun `problems fit the backend's limits`() {
        val lines = EvaluationRedaction.lines(listOf("a\nb\u007Fc​d", "優".repeat(400)) + List(70) { "x" })
        assertEquals(64, lines.size)
        assertEquals("abcd", lines[0])
        assertEquals(300, lines[1].codePointCount(0, lines[1].length))
    }

    @Test
    fun `every page the school served reads without its session or its student`() {
        val pages = listOf(
            "CourseEvaluationList", "CourseEvaluationFormA", "CourseEvaluationFormAEnglish", "CourseEvaluationFormBZEnglish",
            "CourseEvaluationFormSpeech", "CourseEvaluationRejectCaptcha",
        )
        for (name in pages) {
            val page = EvaluationFixtures.page(name)
            val student = EvaluationRedaction.studentName(page)!!
            val redacted = EvaluationRedaction.redacted(page, "B11015000", student)
            assertTrue(name, "STUDENT_NAME" in redacted)
            assertFalse(name, ">$student<" in redacted)
            for (token in listOf("REDACTED-1", "FIXTURE-TOKEN")) assertFalse(name, token in redacted)
            assertFalse(name, Regex("""rn=[A-Z0-9]""", RegexOption.IGNORE_CASE).containsMatchIn(redacted))
            assertFalse(name, Regex("""<textarea[^>]*>[^<]""").containsMatchIn(redacted))
        }
    }
}
