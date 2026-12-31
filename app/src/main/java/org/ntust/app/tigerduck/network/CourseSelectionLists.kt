// Course selection's two lists of a student's courses (選課清單), and which one a term's courses
// are read from. On 2026-12-21 the site split its list: D01 now lists the term in session, and
// D03, whose link the menu labels with its term, 選課清單(1152), lists the term selection is open
// for (querycourse's LoginEnable). A summer term's list is D02, 暑期選課清單, which the menu has given no
// term so far. Any list the menu labels with a term is that term's. As iOS `CourseSelectionService`
// (tigerduck-app#1246).

package org.ntust.app.tigerduck.network

import android.util.Log
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Response
import org.ntust.app.tigerduck.shared.time.AcademicTerm

internal object CourseSelectionLists {
    /** The list the site has always had: since the split, the term in session's. */
    const val CURRENT_LIST_URL = "https://courseselection.ntust.edu.tw/ChooseList/D01/D01"

    /** The list of the term the menu names, the term selection is open for. */
    const val NEXT_LIST_URL = "https://courseselection.ntust.edu.tw/ChooseList/D03/D03"

    /** A summer term's list. */
    const val SUMMER_LIST_URL = "https://courseselection.ntust.edu.tw/ChooseList/D02/D02"

    /** The list a term's courses are on: D01, D02 or D03; iOS `ListPage`. */
    enum class Page(val url: String) {
        TERM_IN_SESSION(CURRENT_LIST_URL),
        SUMMER(SUMMER_LIST_URL),
        NEXT_TERM(NEXT_LIST_URL),
    }

    /** What D01's menu says of D03: no link to it, or a link naming the [term] it lists, null when it names none. */
    sealed interface NextList {
        data object Absent : NextList
        data class Of(val term: AcademicTerm?) : NextList
    }

    /** A list page's [html], and [landedAt], the page the request for it ended on: another one after a redirect. */
    class ListAnswer(val landedAt: HttpUrl, val html: String)

    /**
     * What a request for a list page was answered with; null when it was bounced off the site, to
     * SSO or to the campus portal, where a session of the site's that lapsed is sent. A status
     * that says "not now" is the failure of whoever gave it, read before the body: an error page
     * read as a list is one with no course on it (#884).
     */
    fun answerOf(response: Response): ListAnswer? {
        if (isTransientStatus(response.code)) throw CourseServiceError.HttpStatus(response.code, response.retryAfterMs())
        if (response.request.url.host != current.host) return null
        return ListAnswer(response.request.url, response.body.string())
    }

    private val current = CURRENT_LIST_URL.toHttpUrl()
    private val nextPath = NEXT_LIST_URL.toHttpUrl().encodedPath

    // A comment, up to the page's end when it is never closed, as a browser reads one.
    private val COMMENT = Regex("""<!--(?:-?>|.*?(?:--!?>|\z))""", RegexOption.DOT_MATCHES_ALL)

    // An <a> tag, its attributes, a quoted value holding a '>' too, and what it holds up to its </a>.
    private val ANCHOR = Regex(
        """<a\b((?:[^>"']|"[^"]*"|'[^']*')*)>(.*?)</a\s*>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    // An href attribute's value, in double quotes, single quotes or none.
    private val HREF = Regex("""(?:^|\s)href\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))""", RegexOption.IGNORE_CASE)

    private val TAG = Regex("<[^>]*>")

    // Spaces of any kind, the no-break and the ideographic ones too.
    private val SPACES = Regex("[\\s\\u00A0\\u3000]+")

    // The text's first brackets, half or full width, and what they hold: 選課清單(1152), 選課清單（1152）.
    private val FIRST_BRACKETS = Regex("""^[^(（]*[(（]([^()（）]*)[)）]""")

    /**
     * What [page], a list page's HTML, says of D03: [NextList.Of] once a link goes to D03 on the course
     * selection site, however its href is written (quoted or not, absolute or relative), with
     * the term the first such link's text holds in its first brackets, as iOS reads
     * `選課清單(1152)`; [NextList.Of] with no term too for a page that names D03's path in any other
     * way, as iOS's check does; [NextList.Absent] for a page that names it nowhere. A link in a
     * comment counts only when it holds a term and nothing outside one names D03: iOS reads it,
     * and to take D03 for gone would file D01 under its term. [base] is the page the links are relative to.
     */
    fun nextListIn(page: String, base: HttpUrl = current): NextList {
        val live = nextListInHtml(page.replace(COMMENT, ""), base)
        if (live !is NextList.Absent) return live
        return (nextListInHtml(page, base) as? NextList.Of)?.takeIf { it.term != null } ?: live
    }

    private fun nextListInHtml(html: String, base: HttpUrl): NextList {
        val links = linksTo(nextPath, html, base)
        links.firstNotNullOfOrNull { it.term }?.let { return NextList.Of(it) }
        return if (links.isNotEmpty() || html.contains(nextPath, ignoreCase = true)) NextList.Of(null) else NextList.Absent
    }

    /**
     * The lists [page]'s menu links, each with the term its link names, null when it names none: D03 as
     * [nextListIn] reads it, D01 and D02 by their links outside comments. As iOS `linkedLists(inListPage:)`.
     */
    fun linkedLists(page: String, base: HttpUrl = current): Map<Page, AcademicTerm?> = buildMap {
        val live = page.replace(COMMENT, "")
        for (list in listOf(Page.TERM_IN_SESSION, Page.SUMMER)) {
            val links = linksTo(list.url.toHttpUrl().encodedPath, live, base)
            if (links.isNotEmpty()) put(list, links.firstNotNullOfOrNull { it.term })
        }
        (nextListIn(page, base) as? NextList.Of)?.let { put(Page.NEXT_TERM, it.term) }
    }

    private class Link(val term: AcademicTerm?)

    private fun linksTo(path: String, html: String, base: HttpUrl): List<Link> =
        ANCHOR.findAll(html).filter { goesTo(path, it.groupValues[1], base) }.map { Link(termIn(it.groupValues[2])) }.toList()

    private fun goesTo(path: String, attributes: String, base: HttpUrl): Boolean {
        val href = HREF.find(attributes)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() } ?: return false
        return isPage(base.resolve(href.trim().decodeHtmlEntities()) ?: return false, path)
    }

    private fun isPage(url: HttpUrl, path: String): Boolean =
        url.host == current.host && url.encodedPath.trimEnd('/').equals(path, ignoreCase = true)

    // The brackets hold a term's four-character code and nothing else, as iOS's `\d{3}[12H]`.
    private fun termIn(content: String): AcademicTerm? {
        val text = content.replace(TAG, " ").decodeHtmlEntities().replace(SPACES, "")
        return AcademicTerm.parseExact(FIRST_BRACKETS.find(text)?.groupValues?.get(1) ?: return null)
    }

    /**
     * Which list holds [term], by the lists the menu links ([linkedLists]): the one it names [term];
     * for a summer term D02, unless the menu names it another summer; none when D01 is named another
     * term; D01 while there is no D03 with a term, and beside one for the regular term before it
     * (1151 before 1152), which D01 keeps in session; null, no list, for any other term. As iOS
     * `page(for:linked:)`.
     */
    fun pageFor(term: String, linked: Map<Page, AcademicTerm?>): Page? {
        val asked = AcademicTerm.parse(term)
        if (asked != null) Page.entries.firstOrNull { linked[it] == asked }?.let { return it }
        if (asked?.part == 'H' && Page.SUMMER in linked) return Page.SUMMER.takeIf { linked[it] == null }
        if (linked[Page.TERM_IN_SESSION] != null) return null
        val nextTerm = linked[Page.NEXT_TERM] ?: return Page.TERM_IN_SESSION
        return Page.TERM_IN_SESSION.takeIf { asked == nextTerm.previous() }
    }

    /**
     * The course numbers course selection lists for [term], each page asked for through [read]:
     * D01 first, whose menu says which lists there are and of which term, then the one [pageFor]
     * says. None, with no other asked for, when no list holds the term: no failure, and as course selection's
     * empty answer, no answer, which takes no course off the term. Throws
     * [CourseServiceError.NoCourseData] for a menu that links D03 without a term to read, unless
     * it names another list [term], or [term] is a summer's on D02: either list may then hold either term, and D01 is not read for one
     * (iOS: `noCourseData`). And for a request the site sent to another list, or one for D02 or D03 it
     * sent anywhere else: the rows carry no term, so the page they came from is all that says whose
     * they are. A request for D01 sent to any other page, such as the site's front page, is no
     * answer either, and no failure.
     */
    suspend fun courseNosFor(term: String, read: suspend (url: String) -> ListAnswer): ListedCourses {
        val currentAnswer = read(CURRENT_LIST_URL)
        if (listOf(Page.SUMMER, Page.NEXT_TERM).any { isPage(currentAnswer.landedAt, it.url.toHttpUrl().encodedPath) }) throw elsewhere("D01", term)
        val currentPage = currentAnswer.html
        if (!isPage(currentAnswer.landedAt, current.encodedPath)) {
            Log.w(LOG_TAG, "D01 was answered with another page; no list is read for $term")
            return ListedCourses(emptyList())
        }
        val linked = linkedLists(currentPage, currentAnswer.landedAt)
        val page = pageFor(term, linked)
        val known = page == Page.SUMMER || (page != null && linked[page] != null)
        if (!known && Page.NEXT_TERM in linked && linked[Page.NEXT_TERM] == null) {
            Log.w(LOG_TAG, "D03 is linked with no term to read; no list is read for $term")
            throw CourseServiceError.NoCourseData()
        }
        Log.i(LOG_TAG, "The menu lists ${linked.map { (list, of) -> "$list ${of?.code}" }}; $term is read from ${page ?: "no list"}")
        return when (page) {
            Page.TERM_IN_SESSION -> CourseService.courseNosInListPage(currentPage)
            null -> ListedCourses(emptyList())
            else -> {
                val answer = read(page.url)
                if (!isPage(answer.landedAt, page.url.toHttpUrl().encodedPath)) throw elsewhere(page.name, term)
                CourseService.courseNosInListPage(answer.html)
            }
        }
    }

    private fun elsewhere(list: String, term: String): CourseServiceError {
        Log.w(LOG_TAG, "$list was answered with another page; no list is read for $term")
        return CourseServiceError.NoCourseData()
    }

    private const val LOG_TAG = "CourseSelectionLists"
}
