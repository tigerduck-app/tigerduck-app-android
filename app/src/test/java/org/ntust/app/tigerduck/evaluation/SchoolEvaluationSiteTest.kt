package org.ntust.app.tigerduck.evaluation

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.evaluation.EvaluationFixtures.page
import org.ntust.app.tigerduck.network.isTransientFailure
import org.ntust.app.tigerduck.network.retryAfterMs
import org.ntust.app.tigerduck.shared.RequestsStoppedException
import org.ntust.app.tigerduck.shared.account.SignInSeries
import org.ntust.app.tigerduck.util.JvmContext
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/**
 * [SchoolEvaluationSite] against the school's pages served by an interceptor: nothing leaves the
 * JVM, and above all no evaluation is posted anywhere.
 */
class SchoolEvaluationSiteTest {

    private class Served(
        val url: String,
        val code: Int,
        val body: String,
        val type: String = "text/html",
        val retryAfter: String? = null,
        val location: String? = null,
        val bytes: ByteArray? = null,
    )

    private val origin = EvaluationTerm.ORIGIN
    private val requests = CopyOnWriteArrayList<Request>()
    private val bodies = CopyOnWriteArrayList<String>()
    private val events = CopyOnWriteArrayList<String>()
    private val reports = CopyOnWriteArrayList<Pair<EvaluationReport.Kind, List<String>>>()
    private var serve: (Request) -> Served = { Served(it.url.toString(), 404, "") }
    private var signIns = 0
    private val series = SignInSeries()
    private var memory = EvaluationMemory(JvmContext())

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        requests += request
        bodies += request.body?.let { Buffer().also(it::writeTo).readUtf8() }.orEmpty()
        val served = serve(request)
        Response.Builder()
            .request(request.newBuilder().url(served.url).build())
            .protocol(Protocol.HTTP_1_1)
            .code(served.code)
            .message("")
            .apply { served.location?.let { header("Location", it) } }
            .apply { served.retryAfter?.let { header("Retry-After", it) } }
            .body(served.bytes?.toResponseBody(served.type.toMediaType()) ?: served.body.toResponseBody(served.type.toMediaType()))
            .build()
    }.build()

    private fun TestScope.site(english: Boolean = false) = SchoolEvaluationSite(
        school = SchoolSession(
            client = client,
            sessionWarm = { true },
            useLanguage = { en, service: HttpUrl -> events += "language ${if (en) "en" else "zh"} ${service.encodedPath}" },
            keepSitesChinese = { events += "keep chinese" },
            dropCookies = { events += "drop $it" },
            signIn = { _, _, _, _ -> signIns++.let { true } },
        ),
        signIn = series.current,
        studentId = "B11015000",
        password = "not-a-password",
        english = english,
        rules = EvaluationRulesStore(JvmContext().getSharedPreferences("r", 0), { "http://127.0.0.1:9/api" }, { _, _ -> RulesAnswer.NotModified }, backgroundScope),
        report = { kind, _, problems, _, _ -> reports += kind to problems },
        memory = memory,
        sleep = { events += "wait $it" },
    )

    private val listUrl = origin + EvaluationTerm.FINAL.listPath
    private val list get() = EvaluationFixtures.list()

    /** The list with [courseNo] done, as the school shows it after a saved post. */
    private fun listWithDone(courseNo: String): String {
        val page = page("CourseEvaluationList")
        val row = Regex("""<tr>\s*<td class="center">$courseNo</td>.*?</tr>""", RegexOption.DOT_MATCHES_ALL).find(page)!!
        val done = row.value.replace(Regex("<a .*?</a>", RegexOption.DOT_MATCHES_ALL), "").replace("type=\"checkbox\"", "type=\"checkbox\" checked=\"checked\"")
        return page.replaceRange(row.range, done)
    }

    private fun posts() = requests.filter { it.method == "POST" && it.url.encodedPath == EvaluationTerm.FINAL.submitPath }

    @Test
    fun `the entry page sends an open evaluation to its term's list, read in the site's language`() = runTest {
        serve = { if (it.url.encodedPath == "/JudgeCourseServ/") Served(listUrl, 200, page("CourseEvaluationList")) else error("unexpected $it") }
        val read = site(english = true).openList()
        assertEquals(list, read)
        assertEquals(listOf("language en /JudgeCourseServ/", "keep chinese"), events)
    }

    @Test
    fun `an entry page elsewhere means no evaluation is open, and a 5xx is a passing failure`() = runTest {
        serve = { Served("$origin/JudgeCourseServ/Home/Index", 200, "<html></html>") }
        assertNull(site().openList())
        serve = { Served("$origin/JudgeCourseServ/", 503, "busy") }
        val failure = runCatching { site().openList() }.exceptionOrNull()
        assertTrue(failure is CourseEvaluationError.ServerError)
        assertTrue(isTransientFailure(failure!!))
        assertTrue(reports.isEmpty())

        serve = { Served("$origin/JudgeCourseServ/", 503, "busy", retryAfter = "60") }
        for (read in listOf<suspend () -> Any?>({ site().openList() }, { site().list(EvaluationTerm.FINAL) }, { site().form(list.courses.first { it.opening != null }, list) })) {
            assertEquals(60_000L, retryAfterMs(runCatching { read() }.exceptionOrNull()!!))
        }
    }

    @Test
    fun `an entry page answering anything but 2xx is a failed read, not a closed evaluation`() = runTest {
        for (status in listOf(302, 403, 404, 429)) {
            serve = { Served("$origin/JudgeCourseServ/", status, "") }
            val read = runCatching { site().openList() }
            assertTrue("$status", read.exceptionOrNull() is CourseEvaluationError.InvalidResponse)
        }
        // While none is open, the service answers 200 at the entry page itself.
        serve = { Served("$origin/JudgeCourseServ/", 200, "<html></html>") }
        assertNull(site().openList())
    }

    @Test
    fun `a list that changed is reported only when it came back 2xx`() = runTest {
        val changed = page("CourseEvaluationList").replace("[一般課程]", "[一般]")
        serve = { Served(listUrl, 200, changed) }
        assertTrue(runCatching { site().list(EvaluationTerm.FINAL) }.exceptionOrNull() is CourseEvaluationError.PageChanged)
        assertEquals(EvaluationReport.Kind.LIST, reports.single().first)
        serve = { Served(listUrl, 404, changed) }
        assertTrue(runCatching { site().list(EvaluationTerm.FINAL) }.exceptionOrNull() is CourseEvaluationError.PageChanged)
        assertEquals(1, reports.size)
    }

    @Test
    fun `a page that bounced to SSO signs the service in again once`() = runTest {
        var bounced = false
        serve = {
            if (!bounced) {
                bounced = true
                Served("https://ssoam2.ntust.edu.tw/account/login", 200, "<form id=\"loginForm\"></form>")
            } else {
                Served(listUrl, 200, page("CourseEvaluationList"))
            }
        }
        assertEquals(list, site().list(EvaluationTerm.FINAL))
        assertEquals(1, signIns)
        assertTrue("drop ${EvaluationTerm.HOST}" in events)
    }

    @Test
    fun `a form opens as the list's link posts it, and a form the rules do not fully list is reported`() = runTest {
        val course = list.courses.first()
        serve = { Served(origin + EvaluationTerm.FINAL.formPath, 200, page("CourseEvaluationFormA").replace("★特別注意：", "★ Notes:")) }
        val form = site().form(course, list)
        assertEquals(course.courseNo, form.courseNo)
        val request = requests.single()
        assertEquals("POST", request.method)
        assertEquals(origin, request.header("Origin"))
        assertEquals(origin + EvaluationTerm.FINAL.listPath, request.header("Referer"))
        assertEquals("courseNo=CC9901101&subKind=0&givelessonteach=T002&__RequestVerificationToken=REDACTED-1", bodies.single())
        assertEquals(EvaluationReport.Kind.UNKNOWN_FORM, reports.single().first)
    }

    /** Answers the form's posts with [forms] in turn, and the list with [listed]. */
    private fun serveForms(vararg forms: Served, listed: String) {
        val answers = ArrayDeque(forms.toList())
        serve = { if (it.method == "POST") answers.removeFirst() else Served(listUrl, 200, listed) }
    }

    @Test
    fun `a form the school asked to sign in for again is opened with the token and row of the list read after it`() = runTest {
        val course = list.courses.first()
        val opened = Served(origin + EvaluationTerm.FINAL.formPath, 200, page("CourseEvaluationFormA").replace("T002", "T902"))
        val signInPage = Served("https://ssoam2.ntust.edu.tw/account/login", 200, "<form id=\"loginForm\"></form>")
        for (bounce in listOf(signInPage, Served(origin + EvaluationTerm.FINAL.formPath, 400, ""))) {
            requests.clear()
            bodies.clear()
            serveForms(bounce, opened, listed = page("CourseEvaluationList").replace(list.token, "RENEWED").replace("T002", "T902"))
            assertEquals(course.courseNo, site().form(course, list).courseNo)
            assertEquals(listOf("POST", "GET", "POST"), requests.map { it.method })
            assertEquals("courseNo=CC9901101&subKind=0&givelessonteach=T002&__RequestVerificationToken=REDACTED-1", bodies.first())
            assertEquals("courseNo=CC9901101&subKind=0&givelessonteach=T902&__RequestVerificationToken=RENEWED", bodies.last())
        }
    }

    @Test
    fun `a form whose course the list read again leaves out, or that bounces twice, fails and is asked no more`() = runTest {
        val course = list.courses.first()
        val bounce = Served(origin + EvaluationTerm.FINAL.formPath, 400, "")
        serveForms(bounce, listed = page("CourseEvaluationList").replace(course.courseNo, "CC9901999"))
        assertTrue(runCatching { site().form(course, list) }.exceptionOrNull() is CourseEvaluationError.InvalidResponse)
        serveForms(bounce, bounce, listed = page("CourseEvaluationList"))
        assertTrue(runCatching { site().form(course, list) }.exceptionOrNull() is CourseEvaluationError.NotAuthenticated)
    }

    @Test
    fun `a post goes once, unfollowed, and is judged on the list read after it`() = runTest {
        val form = EvaluationFixtures.form("CourseEvaluationFormA")
        serve = {
            if (it.method == "POST") Served(origin + EvaluationTerm.FINAL.submitPath, 302, "", location = EvaluationTerm.FINAL.listPath)
            else Served(listUrl, 200, listWithDone(form.courseNo))
        }
        val answer = site().submit("x=1", form, list)
        assertEquals(EvaluationOutcome.Accepted, answer.outcome)
        assertTrue(answer.list!!.courses.single { it.courseNo == form.courseNo }.isDone)
        val post = posts().single()
        assertTrue("OkHttp never sends the body again", post.body!!.isOneShot())
        assertEquals(origin + EvaluationTerm.FINAL.formPath, post.header("Referer"))
        assertTrue(memory.unsure.value.isEmpty())
    }

    @Test
    fun `the unsure mark is on disk before the post leaves, so a process killed meanwhile still holds the course`() = runTest {
        val prefs = RecordingPreferences()
        memory = EvaluationMemory(prefs)
        val form = EvaluationFixtures.form("CourseEvaluationFormA")
        var heldOnDisk: Set<String>? = null
        serve = {
            if (it.method == "POST") {
                // What the next start would read, were the process killed as the post goes.
                heldOnDisk = EvaluationMemory(prefs.disk).unsure.value
                throw IOException("connection reset")
            }
            Served(listUrl, 200, page("CourseEvaluationList"))
        }
        site().submit("x=1", form, list)
        assertEquals(setOf(form.courseNo), heldOnDisk)
    }

    @Test
    fun `a mark the disk refused sends nothing, and the course is as it was`() = runTest {
        val prefs = RecordingPreferences()
        memory = EvaluationMemory(prefs)
        prefs.diskFull = true
        val form = EvaluationFixtures.form("CourseEvaluationFormA")
        serve = {
            if (it.method == "POST") Served(origin + EvaluationTerm.FINAL.submitPath, 302, "", location = EvaluationTerm.FINAL.listPath)
            else Served(listUrl, 200, listWithDone(form.courseNo))
        }
        val answer = site().submit("x=1", form, list)
        assertEquals(EvaluationOutcome.NotSent, answer.outcome)
        assertNull(answer.list)
        assertTrue(requests.isEmpty())
        assertTrue(memory.unsure.value.isEmpty())
        assertTrue(EvaluationMemory(prefs.disk).unsure.value.isEmpty())
    }

    @Test
    fun `a post whose answer was lost is unsure, never sent again, and the course stays held`() = runTest {
        val form = EvaluationFixtures.form("CourseEvaluationFormA")
        serve = { if (it.method == "POST") throw IOException("connection reset") else Served(listUrl, 200, page("CourseEvaluationList")) }
        val answer = site().submit("x=1", form, list)
        assertEquals(EvaluationOutcome.Unknown, answer.outcome)
        assertEquals(1, posts().size)
        assertEquals(setOf(form.courseNo), memory.unsure.value)
    }

    @Test
    fun `a post after which the list cannot be read is unsure, never sent again, and the course stays held`() = runTest {
        val form = EvaluationFixtures.form("CourseEvaluationFormA")
        serve = {
            if (it.method == "POST") Served(origin + EvaluationTerm.FINAL.submitPath, 302, "", location = EvaluationTerm.FINAL.listPath)
            else Served(listUrl, 503, "busy")
        }
        val answer = site().submit("x=1", form, list)
        assertEquals(EvaluationOutcome.Unknown, answer.outcome)
        assertNull(answer.list)
        assertEquals(1, posts().size)
        assertEquals(setOf(form.courseNo), memory.unsure.value)
    }

    @Test
    fun `a post that certainly never left lets go of the mark it set, and only that`() = runTest {
        val form = EvaluationFixtures.form("CourseEvaluationFormA")
        for (failure in listOf(java.net.UnknownHostException("no name"), java.net.ConnectException("refused"), RequestsStoppedException())) {
            serve = { if (it.method == "POST") throw failure else Served(listUrl, 200, page("CourseEvaluationList")) }
            assertEquals(EvaluationOutcome.Unknown, site().submit("x=1", form, list).outcome)
            assertTrue("$failure", memory.unsure.value.isEmpty())
        }
        // A course a post before left unsure stays so, whatever this one met.
        memory.markUnsure(form.courseNo, series.current)
        assertEquals(EvaluationOutcome.Unknown, site().submit("x=1", form, list).outcome)
        assertEquals(setOf(form.courseNo), memory.unsure.value)
        assertEquals(4, posts().size)
    }

    @Test
    fun `a post the list does not show done, with no rejection to read, stays unsure`() = runTest {
        val form = EvaluationFixtures.form("CourseEvaluationFormA")
        serve = {
            if (it.method == "POST") Served(origin + EvaluationTerm.FINAL.submitPath, 302, "", location = EvaluationTerm.FINAL.listPath)
            else Served(listUrl, 200, page("CourseEvaluationList"))
        }
        assertEquals(EvaluationOutcome.Unknown, site().submit("x=1", form, list).outcome)
        assertEquals(setOf(form.courseNo), memory.unsure.value)
        assertEquals(1, posts().size)
    }

    @Test
    fun `a rejection counts once a later read still shows the course pending`() = runTest {
        // The school's refusal serves the course's own form again, CS9902202's here.
        val form = EvaluationFixtures.form("CourseEvaluationFormB")
        val rejected = page("CourseEvaluationRejectCaptcha")
        serve = {
            if (it.method == "POST") Served(origin + EvaluationTerm.FINAL.submitPath, 200, rejected)
            else Served(listUrl, 200, page("CourseEvaluationList"))
        }
        val answer = site().submit("x=1", form, list)
        assertEquals(EvaluationOutcome.Rejected(captcha = true), answer.outcome)
        assertTrue("wait 3000" in events)
        assertTrue(memory.unsure.value.isEmpty())
        assertEquals(1, posts().size)
    }

    @Test
    fun `a refusal page naming another course is no refusal of this one`() = runTest {
        val form = EvaluationFixtures.form("CourseEvaluationFormA")
        serve = {
            if (it.method == "POST") Served(origin + EvaluationTerm.FINAL.submitPath, 200, page("CourseEvaluationRejectCaptcha"))
            else Served(listUrl, 200, page("CourseEvaluationList"))
        }
        assertEquals(EvaluationOutcome.Unknown, site().submit("x=1", form, list).outcome)
        assertEquals(setOf(form.courseNo), memory.unsure.value)
    }

    @Test
    fun `a form read in another language than the site's, or under a sign-in that ended, is not posted`() = runTest {
        val form = EvaluationFixtures.form("CourseEvaluationFormA")
        assertEquals(EvaluationOutcome.Unknown, site(english = true).submit("x=1", form, list).outcome)
        val site = site()
        series.end()
        assertEquals(EvaluationOutcome.Unknown, site.submit("x=1", form, list).outcome)
        assertTrue(requests.isEmpty())
        assertTrue(memory.unsure.value.isEmpty())
    }

    @Test
    fun `a sign-in that ended before the mark is no storage failure, whatever the disk takes`() = runTest {
        val prefs = RecordingPreferences()
        memory = EvaluationMemory(prefs)
        prefs.diskFull = true
        val form = EvaluationFixtures.form("CourseEvaluationFormA")
        val site = site()
        series.end()
        assertEquals(EvaluationOutcome.Unknown, site.submit("x=1", form, list).outcome)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `a captcha is a small PNG or nothing`() = runTest {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
        serve = { Served(it.url.toString(), 200, "", type = "image/png", bytes = png) }
        assertTrue(site().captcha().contentEquals(png))
        assertEquals("/JudgeCourseServ/Captcha/GenerateCaptcha", requests.single().url.encodedPath)
        serve = { Served(it.url.toString(), 200, "", type = "image/png", bytes = ByteArray(64 * 1024 + 1) { i -> png.getOrElse(i) { 0 } }) }
        assertTrue(runCatching { site().captcha() }.exceptionOrNull() is CourseEvaluationError.InvalidResponse)
        serve = { Served(it.url.toString(), 200, "<html>", type = "text/html") }
        assertTrue(runCatching { site().captcha() }.exceptionOrNull() is CourseEvaluationError.InvalidResponse)
    }
}
