package org.ntust.app.tigerduck.network

import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.ntust.app.tigerduck.network.CourseSelectionLists.CURRENT_LIST_URL
import org.ntust.app.tigerduck.network.CourseSelectionLists.ListAnswer
import org.ntust.app.tigerduck.network.CourseSelectionLists.NEXT_LIST_URL
import org.ntust.app.tigerduck.network.CourseSelectionLists.NextList
import org.ntust.app.tigerduck.network.CourseSelectionLists.Page
import org.ntust.app.tigerduck.network.CourseSelectionLists.SUMMER_LIST_URL
import org.ntust.app.tigerduck.shared.time.AcademicTerm
import org.ntust.app.tigerduck.ui.screen.classtable.ClassTableTermSource

/**
 * Course selection's list split on 2026-12-21: D01 lists the term in session (1151), and D03,
 * whose link the menu labels 選課清單(1152), the term selection is open for. Which list a term's
 * courses are read from, as iOS reads them (tigerduck-app#1246): the term D03 names reads D03,
 * the regular term before it D01, any other neither, and a page with no D03 link D01 as before.
 * The pages are the list's own fixture (CourseNoRuleTest) with iOS's menu around it.
 */
class CourseSelectionListsTest {

    private val d01 = page("D01.html")
    private val d03 = page("D03.html")

    private val d01Courses = listOf("CS1010001", "3CS1010002", "3N1010003", "3T1010004")
    private val d03Courses = listOf("CS2020001", "3EE2020002", "3N2020003")

    private val summer = "<html><body><table><tr><td>CS4040004</td><td>課程</td></tr></table></body></html>"
    private val summerCourses = listOf("CS4040004")

    /** A list page with the menu's links, each list with the text its link has, and D01's courses. */
    private fun menuPage(vararg links: Pair<String, String>) =
        links.joinToString("", "<html><body>", "<table><tr><td>CS1010001</td><td>課程</td></tr></table></body></html>") { (list, text) ->
            """<li> <a Style="font-size:18px;" href="/ChooseList/$list/$list">$text</a></li>"""
        }

    /** The pages asked for, in order. */
    private val asked = mutableListOf<String>()

    /** [currentAt] and [nextAt] are where the requests for D01 and D03 end, elsewhere after a redirect. */
    private suspend fun courseNosFor(
        term: String,
        current: String = d01,
        next: String = d03,
        currentAt: String = CURRENT_LIST_URL,
        nextAt: String = NEXT_LIST_URL,
        summerAt: String = SUMMER_LIST_URL,
    ): List<String> = CourseSelectionLists.courseNosFor(term) { url ->
        asked += url
        when (url) {
            CURRENT_LIST_URL -> ListAnswer(currentAt.toHttpUrl(), current)
            NEXT_LIST_URL -> ListAnswer(nextAt.toHttpUrl(), next)
            SUMMER_LIST_URL -> ListAnswer(summerAt.toHttpUrl(), summer)
            else -> error("asked for $url")
        }
    }.enrolled

    private suspend fun assertNoAnswer(message: String, ask: suspend () -> List<String>) {
        val answer = try {
            ask()
        } catch (expected: CourseServiceError.NoCourseData) {
            return
        }
        fail("$message had an answer: $answer")
    }

    /** iOS `SSOServiceLoginTests.listPage`: the menu's D03 link with [nextTerm], or with none when empty. */
    private fun iosListPage(nextTerm: String, courseNo: String) = """
        <html><body>
        <a href="/ChooseList/D01/D01">選課清單</a>
        <a href="/ChooseList/D03/D03">選課清單${if (nextTerm.isEmpty()) "" else "($nextTerm)"}</a>
        <table><tr><td>$courseNo</td><td>課程</td></tr></table>
        </body></html>
    """.trimIndent()

    @Test
    fun `the term D03 names is read from D03`() = runTest {
        assertEquals(d03Courses, courseNosFor("1152"))
        assertEquals(listOf(CURRENT_LIST_URL, NEXT_LIST_URL), asked)
    }

    @Test
    fun `the regular term before D03's keeps D01`() = runTest {
        assertEquals(d01Courses, courseNosFor("1151"))
        assertEquals(listOf(CURRENT_LIST_URL), asked)
    }

    /** No failure, and as course selection's empty answer, no answer: the term keeps its courses. */
    @Test
    fun `any other regular term reads no list, and is no failure`() = runTest {
        for (term in listOf("1142", "1161", "1162", "1141")) {
            assertEquals(term, emptyList<String>(), courseNosFor(term))
        }
        assertEquals("D03 is never asked for", setOf(CURRENT_LIST_URL), asked.toSet())
    }

    @Test
    fun `a page with no D03 link keeps D01, whatever the term`() = runTest {
        val noLink = d01.lines().filterNot { "D03" in it }.joinToString("\n")
        assertTrue("the fixture lost its link", "D03" !in noLink)

        assertEquals(d01Courses, courseNosFor("1152", current = noLink))
        assertEquals(d01Courses, courseNosFor("1161", current = noLink))
        assertEquals(listOf(CURRENT_LIST_URL, CURRENT_LIST_URL), asked)
    }

    /** iOS's review: either list may then hold either term, and D01 read for it brings the bug back. */
    @Test
    fun `a D03 link whose term cannot be read is no answer, and D01 is not read for it`() = runTest {
        for (term in listOf("1152", "1151", "1142")) {
            assertNoAnswer(term) { courseNosFor(term, current = iosListPage(nextTerm = "", courseNo = "CS3009301")) }
        }
        assertEquals(listOf(CURRENT_LIST_URL, CURRENT_LIST_URL, CURRENT_LIST_URL), asked)
    }

    /** Else the term in session's courses on D01 would be filed under the next term again. */
    @Test
    fun `a request for D03 that ends on another page is no answer`() = runTest {
        for (landed in listOf(
            CURRENT_LIST_URL,
            "https://courseselection.ntust.edu.tw/",
            "https://courseselection.ntust.edu.tw/Home/Index",
            "https://example.com/ChooseList/D03/D03",
        )) {
            assertNoAnswer(landed) { courseNosFor("1152", next = d01, nextAt = landed) }
        }
    }

    @Test
    fun `a request for D01 that ends on D02 or D03 is no answer`() = runTest {
        for (term in listOf("1151", "1152")) {
            assertNoAnswer(term) { courseNosFor(term, current = d03, currentAt = NEXT_LIST_URL) }
            assertNoAnswer(term) { courseNosFor(term, current = summer, currentAt = SUMMER_LIST_URL) }
        }
        assertEquals(setOf(CURRENT_LIST_URL), asked.toSet())
    }

    /** With selection closed the site may send D01 elsewhere: no courses, and no failure, as before. */
    @Test
    fun `a request for D01 that ends on a page with no list has no courses`() = runTest {
        val home = "<html><body><p>選課系統</p></body></html>"
        assertEquals(emptyList<String>(), courseNosFor("1151", current = home, currentAt = "https://courseselection.ntust.edu.tw/Home/Index"))
        // Nor when that page has courses of its own: they are no term's that was asked for.
        val front = "https://courseselection.ntust.edu.tw/"
        assertEquals(emptyList<String>(), courseNosFor("1151", current = d01, currentAt = front))
    }

    @Test
    fun `a relative D03 link is read from the page the request ended on`() = runTest {
        val menu = """<a href="../../D03/D03">選課清單(1152)</a>"""
        assertEquals(d03Courses, courseNosFor("1152", current = menu, currentAt = "$CURRENT_LIST_URL/"))
    }

    @Test
    fun `D03 is known by its path however the site spells it`() = runTest {
        for (landed in listOf("$NEXT_LIST_URL/", "$NEXT_LIST_URL?tab=1", "https://courseselection.ntust.edu.tw/chooselist/d03/d03")) {
            assertEquals(landed, d03Courses, courseNosFor("1152", nextAt = landed))
        }
    }

    @Test
    fun `a commented-out D03 link counts only when no other names D03`() = runTest {
        val live = """<a href="/ChooseList/D03/D03">選課清單(1152)</a>"""
        val old = """<a href="/ChooseList/D03/D03">選課清單(1161)</a>"""
        for (html in listOf("<!-- $old -->$live", "<!--\n$old\n-->\n$live", "<!--$old-->$live<!--$old-->", "<!-->$live<!--$old", "$live<!-- $old")) {
            assertEquals(html, "1152", listedIn(html))
        }
        for (html in listOf("<!-- $live -->", "<!-- $live", "<!--[if IE]>$live<![endif]-->")) {
            assertEquals(html, "1152", listedIn(html))
        }
        for (html in listOf("<!-- /ChooseList/D03/D03 -->", """<!-- <a href="/ChooseList/D03/D03">選課清單</a> -->""")) {
            assertEquals(html, NextList.Absent, CourseSelectionLists.nextListIn(html))
        }
        val menu = d01.replace("""<li> <a Style="font-size:18px;" href="/ChooseList/D03""", """<!-- $old --><li> <a Style="font-size:18px;" href="/ChooseList/D03""")
        assertTrue("the fixture's menu changed", old in menu)
        assertEquals(d03Courses, courseNosFor("1152", current = menu))
    }

    /** iOS `nextTermCoursesComeFromItsList` and `unreadOrUnservedTermReadsNoList`, on their pages. */
    @Test
    fun `iOS's pages answer as on iOS`() = runTest {
        val pages = mapOf(
            CURRENT_LIST_URL to iosListPage(nextTerm = "1152", courseNo = "CS3009301"),
            NEXT_LIST_URL to iosListPage(nextTerm = "1152", courseNo = "CS3010301"),
        )
        assertEquals(listOf("CS3010301"), CourseSelectionLists.courseNosFor("1152") { ListAnswer(it.toHttpUrl(), pages.getValue(it)) }.enrolled)

        val unserved = iosListPage(nextTerm = "0992", courseNo = "CS3009301")
        assertEquals(emptyList<String>(), CourseSelectionLists.courseNosFor("1152") { url ->
            if (url == NEXT_LIST_URL) error("D03 asked for") else ListAnswer(url.toHttpUrl(), unserved)
        }.enrolled)
    }

    /** iOS `listPageOfTerm`. */
    @Test
    fun `the next term reads its own list, the term before it the first one, and another term neither`() {
        val next = linked(null, summer = "", next = "1152")
        assertEquals(Page.NEXT_TERM, CourseSelectionLists.pageFor("1152", next))
        assertEquals(Page.TERM_IN_SESSION, CourseSelectionLists.pageFor("1151", next))
        assertEquals(Page.TERM_IN_SESSION, CourseSelectionLists.pageFor("1152", linked(null)))
        assertNull(CourseSelectionLists.pageFor("1142", next))
        // A summer term has no regular term before it here: only itself reads D03.
        assertEquals(Page.NEXT_TERM, CourseSelectionLists.pageFor("115H", linked(null, next = "115H")))
        assertNull(CourseSelectionLists.pageFor("1152", linked(null, next = "115H")))
        assertNull(CourseSelectionLists.pageFor("not a term", next))
    }

    /** iOS `listPageOfASummerTerm`. */
    @Test
    fun `a summer term reads the summer list, unless the menu names it another summer or has none beside D03`() {
        assertEquals(Page.SUMMER, CourseSelectionLists.pageFor("115H", linked(null, summer = "")))
        assertEquals(Page.SUMMER, CourseSelectionLists.pageFor("115H", linked(null, summer = "115H", next = "1161")))
        assertNull(CourseSelectionLists.pageFor("115H", linked(null, summer = "114H", next = "1161")))
        assertNull(CourseSelectionLists.pageFor("115H", linked(null, next = "1161")))
        assertEquals(Page.TERM_IN_SESSION, CourseSelectionLists.pageFor("115H", linked(null)))
        assertNull(CourseSelectionLists.pageFor("115H", linked("1152")))
    }

    /** What xinshou expects once the term changes: D01 named 1152 and D03 1161. */
    @Test
    fun `once the term changes, each list is read for the term the menu names it`() = runTest {
        val menu = menuPage("D01" to "選課清單(1152)", "D03" to "選課清單(1161)", "D02" to "暑期選課清單")
        assertEquals(listOf("CS1010001"), courseNosFor("1152", current = menu))
        assertEquals(d03Courses, courseNosFor("1161", current = menu))
        assertEquals("1151 is on neither", emptyList<String>(), courseNosFor("1151", current = menu))
        // And as today, with no term on D01.
        assertEquals(listOf("CS1010001"), courseNosFor("1152", current = menuPage("D01" to "選課清單", "D03" to "選課清單(1161)")))
    }

    @Test
    fun `D01 named a term is read for that one alone, with no D03 or one that names none`() = runTest {
        val alone = menuPage("D01" to "選課清單(1152)")
        assertEquals(listOf("CS1010001"), courseNosFor("1152", current = alone))
        assertEquals(emptyList<String>(), courseNosFor("1161", current = alone))

        val unnamed = menuPage("D01" to "選課清單(1152)", "D03" to "選課清單")
        assertEquals(listOf("CS1010001"), courseNosFor("1152", current = unnamed))
        assertNoAnswer("1161") { courseNosFor("1161", current = unnamed) }
        val withSummer = menuPage("D01" to "選課清單", "D02" to "暑期選課清單", "D03" to "選課清單")
        assertEquals(summerCourses, courseNosFor("115H", current = withSummer))
        assertNoAnswer("1152") { courseNosFor("1152", current = withSummer) }
    }

    @Test
    fun `a summer term's courses come from D02, and never from D01 in its place`() = runTest {
        val menu = menuPage("D01" to "選課清單", "D02" to "暑期選課清單")
        assertEquals(summerCourses, courseNosFor("115H", current = menu))
        assertEquals(listOf(CURRENT_LIST_URL, SUMMER_LIST_URL), asked)
        assertEquals("a regular term keeps D01", listOf("CS1010001"), courseNosFor("1152", current = menu))
        for (landed in listOf(CURRENT_LIST_URL, NEXT_LIST_URL, "https://courseselection.ntust.edu.tw/")) {
            assertNoAnswer(landed) { courseNosFor("115H", current = menu, summerAt = landed) }
        }
    }

    /** iOS `listsInTheMenu`. */
    @Test
    fun `the menu links the lists there are, each with the term its link names`() {
        val menu = menuPage("D01" to "選課清單", "D03" to "選課清單(1152)", "D02" to "暑期選課清單")
        assertEquals(linked(null, summer = "", next = "1152"), CourseSelectionLists.linkedLists(menu))
        assertEquals(emptyMap<Page, AcademicTerm?>(), CourseSelectionLists.linkedLists("""<a href="/Add/D03/D03">加選(1152)</a>"""))
        val old = """<!-- <a href="/ChooseList/D01/D01">選課清單(1142)</a> --><a href="/ChooseList/D01/D01">選課清單</a>"""
        assertEquals("a commented-out link names D01 nothing", linked(null), CourseSelectionLists.linkedLists(old))
    }

    /** The menu's lists with their terms; one left null is not linked, but D01, which is, and "" names no term. */
    private fun linked(current: String?, summer: String? = null, next: String? = null): Map<Page, AcademicTerm?> = buildMap {
        put(Page.TERM_IN_SESSION, AcademicTerm.parse(current))
        summer?.let { put(Page.SUMMER, AcademicTerm.parse(it)) }
        next?.let { put(Page.NEXT_TERM, AcademicTerm.parse(it)) }
    }

    /** iOS `nextTermInMenu`. */
    @Test
    fun `the menu names the next term's list by its term`() {
        val menu = """
            <li> <a Style="font-size:18px;" href="/ChooseList/D01/D01">選課清單</a></li>
            <li> <a Style="font-size:18px;" href="/ChooseList/D03/D03">選課清單(1152)</a></li>
            <li> <a Style="font-size:18px;" href="/ChooseList/D02/D02">暑期選課清單</a></li>
        """.trimIndent()
        assertEquals("1152", listedIn(menu))
        assertEquals(NextList.Absent, CourseSelectionLists.nextListIn("""<a href="/ChooseList/D01/D01">選課清單</a>"""))
    }

    /** The class table's source for 1152 after the split: D03's courses, and none of 1151's on D01. */
    @Test
    fun `the class table's 1152 is D03's courses, not 1151's`() = runTest {
        val source = ClassTableTermSource.of("1152", courseNosFor("1152"), report = null, servedBySelection = true, cached = emptyList())

        assertEquals(ClassTableTermSource.Selection(d03Courses), source)
        assertTrue(source.rosterNos.none { it in d01Courses })
    }

    @Test
    fun `the D03 link is found however its attributes are written`() {
        val links = listOf(
            """<a href="/ChooseList/D03/D03">選課清單(1152)</a>""",
            """<a href='/ChooseList/D03/D03'>選課清單(1152)</a>""",
            """<a href=/ChooseList/D03/D03>選課清單(1152)</a>""",
            """<a Style="font-size:18px;" href="/ChooseList/D03/D03">選課清單(1152)</a>""",
            """<a class="nav-link" id="d03" href="/ChooseList/D03/D03">選課清單(1152)</a>""",
            """<a href="/ChooseList/D03/D03" class="nav-link" title="1 > 0">選課清單(1152)</a>""",
            """<a title="1 > 0" href = "/ChooseList/D03/D03" >選課清單(1152)</a>""",
            """<A HREF="/ChooseList/D03/D03">選課清單(1152)</A>""",
            "<a\n    class=\"nav-link\"\n    href=\"/ChooseList/D03/D03\"\n>選課清單(1152)</a\n>",
        )
        for (link in links) assertEquals(link, "1152", listedIn(link))
    }

    @Test
    fun `the D03 link is found by where it goes, absolute or relative`() {
        val hrefs = listOf(
            "/ChooseList/D03/D03",
            "https://courseselection.ntust.edu.tw/ChooseList/D03/D03",
            "http://courseselection.ntust.edu.tw/ChooseList/D03/D03",
            "//courseselection.ntust.edu.tw/ChooseList/D03/D03",
            "../D03/D03",
            "/chooselist/d03/d03",
            "/ChooseList/D03/D03/",
            "/ChooseList/D03/D03?tab=1",
            "/ChooseList/D03/D03#list",
        )
        for (href in hrefs) assertEquals(href, "1152", listedIn("""<a href="$href">選課清單(1152)</a>"""))
    }

    /** As iOS's check: a page naming D03's path in any other way gives no term, so no answer, never D01. */
    @Test
    fun `a link elsewhere gives no term, and one naming D03's path no answer`() {
        for (href in listOf("/ChooseList/D01/D01", "/ChooseList/D03", "javascript:void(0)", "https://example.com/D03/D03")) {
            assertEquals(href, NextList.Absent, CourseSelectionLists.nextListIn("""<a href="$href">選課清單(1152)</a>"""))
        }
        for (html in listOf(
            """<a href="https://example.com/ChooseList/D03/D03">選課清單(1152)</a>""",
            """<link href="/ChooseList/D03/D03">選課清單(1152)""",
            """<li onclick="location.href='/ChooseList/D03/D03'">選課清單(1152)</li>""",
        )) {
            assertEquals(html, NextList.Of(null), CourseSelectionLists.nextListIn(html))
        }
    }

    @Test
    fun `the term is read off the link's first brackets, in either width`() {
        val texts = mapOf(
            "選課清單(1152)" to "1152",
            "選課清單（1152）" to "1152",
            "選課清單（1152)" to "1152",
            "選課清單 ( 1152 ) " to "1152",
            "\n    選課清單(1152)\n" to "1152",
            "選課清單&nbsp;(1152)" to "1152",
            "<i class=\"fa fa-list\"></i> <span>選課清單</span><span>(1152)</span>" to "1152",
            "選課清單(&#49;152)" to "1152",
            "選課清單(1152) 加退選" to "1152",
            "選課清單(115H)" to "115H",
            "選課清單(1161)" to "1161",
        )
        for ((text, term) in texts) assertEquals(text, term, listedIn("""<a href="/ChooseList/D03/D03">$text</a>"""))
    }

    @Test
    fun `a link whose first brackets hold no term names none`() {
        for (text in listOf("選課清單", "選課清單(115-2)", "選課清單(abcd)", "選課清單()", "選課清單(加退選)(1152)", "(1152", "1152", "選課清單(11502)", "選課清單(115h)", "選課清單(1153)")) {
            assertEquals(text, NextList.Of(null), CourseSelectionLists.nextListIn("""<a href="/ChooseList/D03/D03">$text</a>"""))
        }
    }

    @Test
    fun `of two D03 links the first that names a term is taken`() {
        val html = """
            <a href="/ChooseList/D03/D03"><i class="icon"></i></a>
            <a href="/ChooseList/D01/D01">選課清單(1151)</a>
            <a href="/ChooseList/D03/D03">選課清單(1152)</a>
            <a href="/ChooseList/D03/D03">選課清單(1161)</a>
        """.trimIndent()
        assertEquals("1152", listedIn(html))
    }

    @Test
    fun `the fixture pages' own menus name 1152`() {
        assertEquals("1152", listedIn(d01))
        assertEquals("1152", listedIn(d03))
    }

    private fun listedIn(html: String): String? =
        (CourseSelectionLists.nextListIn(html) as? NextList.Of)?.term?.code

    private fun page(name: String) =
        requireNotNull(javaClass.getResource("/courseselection/$name")) { "missing fixture courseselection/$name" }.readText()

    private fun response(code: Int, url: String = CourseSelectionLists.CURRENT_LIST_URL, retryAfter: String? = null): Response =
        Response.Builder().request(Request.Builder().url(url).build()).protocol(Protocol.HTTP_1_1).code(code).message("")
            .apply { if (retryAfter != null) header("Retry-After", retryAfter) }
            .body("<html><body>Service Unavailable</body></html>".toResponseBody()).build()

    /** Read as a page, an outage was a list with no course on it, and the dot stayed green or red at once (#884). */
    @Test
    fun `a 5xx in place of a list page is the server's failure, not a page with no courses`() {
        for (code in listOf(500, 502, 503, 408, 429)) {
            val error = runCatching { CourseSelectionLists.answerOf(response(code, retryAfter = "4")) }.exceptionOrNull()
            assertEquals(CourseServiceError.HttpStatus(code, 4_000L), error)
        }
        // SSO away as a lapsed session is sent to it: no reason to sign in again.
        val sso = runCatching { CourseSelectionLists.answerOf(response(503, "https://ssoam2.ntust.edu.tw/account/login")) }.exceptionOrNull()
        assertEquals(CourseServiceError.HttpStatus(503), sso)
    }

    @Test
    fun `any other list answer is read as before, and SSO's page is a bounce`() {
        assertEquals("<html><body>Service Unavailable</body></html>", CourseSelectionLists.answerOf(response(200))?.html)
        assertEquals("<html><body>Service Unavailable</body></html>", CourseSelectionLists.answerOf(response(404))?.html)
        assertEquals(null, CourseSelectionLists.answerOf(response(200, "https://ssoam2.ntust.edu.tw/account/login")))
        // A lapsed session of the site's own lands on the campus portal, which read as a list had no courses.
        assertEquals(null, CourseSelectionLists.answerOf(response(200, "https://i.ntust.edu.tw/student")))
    }
}
