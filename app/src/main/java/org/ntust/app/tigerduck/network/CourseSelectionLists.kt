// Course selection's two lists of a student's courses (選課清單), and which one a term's courses
// are read from. On 2026-12-21 the site split its list: D01 now lists the term in session, and
// D03, whose link the menu labels with its term, 選課清單(1152), lists the term selection is open
// for (querycourse's LoginEnable). As iOS `CourseSelectionService` (tigerduck-app#1246).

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

    /** The list a term's courses are on: D01, or D03; iOS `ListPage`. */
    enum class Page { TERM_IN_SESSION, NEXT_TERM }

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
        var linked = html.contains(nextPath, ignoreCase = true)
        for (anchor in ANCHOR.findAll(html)) {
            if (!goesToNextList(anchor.groupValues[1], base)) continue
            linked = true
            termIn(anchor.groupValues[2])?.let { return NextList.Of(it) }
        }
        return if (linked) NextList.Of(null) else NextList.Absent
    }

    private fun goesToNextList(attributes: String, base: HttpUrl): Boolean {
        val href = HREF.find(attributes)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() } ?: return false
        return isNextList(base.resolve(href.trim().decodeHtmlEntities()) ?: return false)
    }

    private fun isNextList(url: HttpUrl): Boolean = isPage(url, nextPath)

    private fun isPage(url: HttpUrl, path: String): Boolean =
        url.host == current.host && url.encodedPath.trimEnd('/').equals(path, ignoreCase = true)

    // The brackets hold a term's four-character code and nothing else, as iOS's `\d{3}[12H]`.
    private fun termIn(content: String): AcademicTerm? {
        val text = content.replace(TAG, " ").decodeHtmlEntities().replace(SPACES, "")
        return AcademicTerm.parseExact(FIRST_BRACKETS.find(text)?.groupValues?.get(1) ?: return null)
    }

    /**
     * Which list holds [term], by [nextTerm], the term the menu gives D03, null while there is no
     * D03: D03 for that term; D01 for the regular term before it (1151 before 1152), which D01
     * keeps in session, and for every term while there is no D03; null, no list, for any other
     * term. As iOS `page(for:nextTerm:)`.
     */
    fun pageFor(term: String, nextTerm: AcademicTerm?): Page? {
        nextTerm ?: return Page.TERM_IN_SESSION
        val asked = AcademicTerm.parse(term)
        return when (asked) {
            nextTerm -> Page.NEXT_TERM
            nextTerm.previous() -> Page.TERM_IN_SESSION
            else -> null
        }
    }

    /**
     * The course numbers course selection lists for [term], each page asked for through [read]:
     * D01 first, whose menu says which term D03 lists, then D03 when [pageFor] says. None, with
     * D03 not asked for, when neither list holds the term: no failure, and as course selection's
     * empty answer, no answer, which takes no course off the term. Throws
     * [CourseServiceError.NoCourseData] for a menu that links D03 without a term to read: either
     * list may then hold either term, and D01 is not read for one (iOS: `noCourseData`). And for
     * a request the site sent to the other list, or one for D03 it sent anywhere else: the rows
     * carry no term, so the page they came from is all that says whose they are. A request for D01
     * sent to any other page, such as the site's front page, is no answer either, and no failure.
     */
    suspend fun courseNosFor(term: String, read: suspend (url: String) -> ListAnswer): ListedCourses {
        val currentAnswer = read(CURRENT_LIST_URL)
        if (isNextList(currentAnswer.landedAt)) throw elsewhere("D01", term)
        val currentPage = currentAnswer.html
        if (!isPage(currentAnswer.landedAt, current.encodedPath)) {
            Log.w(LOG_TAG, "D01 was answered with another page; no list is read for $term")
            return ListedCourses(emptyList())
        }
        val next = nextListIn(currentPage, currentAnswer.landedAt)
        if (next is NextList.Of && next.term == null) {
            Log.w(LOG_TAG, "D03 is linked with no term to read; no list is read for $term")
            throw CourseServiceError.NoCourseData()
        }
        val nextTerm = (next as? NextList.Of)?.term
        val page = pageFor(term, nextTerm)
        if (nextTerm != null) Log.i(LOG_TAG, "D03 lists ${nextTerm.code}; $term is read from ${page ?: "neither list"}")
        return when (page) {
            Page.TERM_IN_SESSION -> CourseService.courseNosInListPage(currentPage)
            Page.NEXT_TERM -> {
                val nextAnswer = read(NEXT_LIST_URL)
                if (!isNextList(nextAnswer.landedAt)) throw elsewhere("D03", term)
                CourseService.courseNosInListPage(nextAnswer.html)
            }
            null -> ListedCourses(emptyList())
        }
    }

    private fun elsewhere(list: String, term: String): CourseServiceError {
        Log.w(LOG_TAG, "$list was answered with another page; no list is read for $term")
        return CourseServiceError.NoCourseData()
    }

    private const val LOG_TAG = "CourseSelectionLists"
}
