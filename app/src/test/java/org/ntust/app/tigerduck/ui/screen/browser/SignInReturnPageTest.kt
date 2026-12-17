package org.ntust.app.tigerduck.ui.screen.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.ntust.app.tigerduck.browser.MoodleBrowserSignIn
import org.ntust.app.tigerduck.browser.SchoolBrowserSignIn

/**
 * The page a sign-in goes back to, as the WebView reports a navigation: as the iPhone's
 * (tigerduck-app#1172, `BrowserSignInReturnTests`), the first school or Moodle page of the
 * navigation, kept through the redirects on its way to a sign-in page.
 */
class SignInReturnPageTest {

    /** The school's sites, as far as which pages a sign-in goes back to; the sign-in itself never runs here. */
    private val school = SchoolBrowserSignIn(
        run = { error("no sign-in here") },
        warm = { false },
        usable = { true },
        generation = { 0 },
        writeCookie = { _, _ -> },
        flush = {},
    )

    /** A school page off SSO, or a Moodle page, as the browser's two providers take them. */
    private val returnPage = SignInReturnPage(
        isReturnPage = { url -> MoodleBrowserSignIn.isMoodleReturnPage(url) || school.isReturnPage(url) },
        isSignInLink = MoodleBrowserSignIn::isMoodleSignInLink,
    )

    @Test
    fun `a sign-in goes back to the page asked for, not to the site's sign-in route it was redirected through`() {
        returnPage.started(LIST)
        returnPage.redirected(LIST_LOGIN)
        returnPage.redirected(AUTHORIZE)
        returnPage.redirected(SSO_FORM)

        assertEquals(LIST, returnPage.page)
    }

    @Test
    fun `a redirect to another site goes back to that site's page, as Moodle's sign-in takes only a Moodle page`() {
        returnPage.started(STUDENT_INFO)
        returnPage.redirected(COURSE)
        returnPage.redirected(MOODLE_SIGN_IN)

        assertEquals(COURSE, returnPage.page)
    }

    @Test
    fun `a link tapped while a page loads starts a new navigation, whose page a sign-in goes back to`() {
        returnPage.started(LIST)
        returnPage.started(STUDENT_INFO)
        returnPage.redirected(SSO_FORM)

        assertEquals(STUDENT_INFO, returnPage.page)
    }

    @Test
    fun `the failure of a navigation a tap replaced keeps the tapped page`() {
        returnPage.started(STUDENT_INFO)
        returnPage.started(LIST)
        // The replaced navigation's cancellation comes after the new one has started.
        returnPage.failed(STUDENT_INFO)
        returnPage.redirected(LIST_LOGIN)
        returnPage.redirected(SSO_FORM)

        assertEquals(LIST, returnPage.page)
    }

    @Test
    fun `a navigation that committed leaves nothing for the next, such as a page's script`() {
        returnPage.started(LIST)
        returnPage.committed()

        assertNull(returnPage.page)
        // Nothing the browser was asked about comes first: the next page reached is the next one's.
        returnPage.redirected(STUDENT_INFO)
        assertEquals(STUDENT_INFO, returnPage.page)
    }

    @Test
    fun `a navigation that failed or turned into a download leaves nothing for the next`() {
        returnPage.started(LIST)
        returnPage.redirected(LIST_LOGIN)
        returnPage.failed(LIST_LOGIN)

        assertNull(returnPage.page)
        returnPage.redirected(STUDENT_INFO)
        assertEquals(STUDENT_INFO, returnPage.page)

        returnPage.started(LIST)
        returnPage.downloaded(LIST)
        assertNull(returnPage.page)
    }

    @Test
    fun `the request of the navigation under way starts nothing new, its redirects' included`() {
        // A tap: the browser is asked, then the request goes out.
        returnPage.started(LIST)
        returnPage.requested(LIST)
        returnPage.redirected(LIST_LOGIN)
        // Were the WebView to report a redirect's request too.
        returnPage.requested(LIST_LOGIN)
        returnPage.redirected(SSO_FORM)

        assertEquals(LIST, returnPage.page)
    }

    @Test
    fun `a request the browser was not asked about starts a navigation, as a form's POST, a reload or history do`() {
        returnPage.started(STUDENT_INFO)
        returnPage.committed()
        returnPage.requested(LIST)
        returnPage.redirected(LIST_LOGIN)

        assertEquals(LIST, returnPage.page)

        // Back while it loads: another address, so another navigation.
        returnPage.requested(STUDENT_INFO)
        assertEquals(STUDENT_INFO, returnPage.page)
    }

    @Test
    fun `a navigation to a page no sign-in goes back to leaves none`() {
        returnPage.started(LIST)
        returnPage.started("https://example.com/")

        assertNull(returnPage.page)

        returnPage.started(AUTHORIZE)
        returnPage.redirected(SSO_FORM)
        assertNull(returnPage.page)
    }

    // --- the page a sign-in under way goes on to ---

    @Test
    fun `a sign-in's target holds through its own loads, its page and the site's sign-in links, and their redirects`() {
        returnPage.signInTarget = COURSE
        returnPage.started(SIGNED_IN)
        returnPage.redirected(MOODLE_SIGN_IN)
        returnPage.started(COURSE)
        returnPage.requested(COURSE)
        returnPage.redirected(MOODLE_SIGN_IN)

        assertEquals(COURSE, returnPage.signInTarget)
    }

    @Test
    fun `any other navigation drops a sign-in's target, one the browser was not asked about included`() {
        returnPage.signInTarget = COURSE
        returnPage.started(STUDENT_INFO)
        assertNull(returnPage.signInTarget)

        returnPage.signInTarget = COURSE
        returnPage.started(COURSE)
        // Back, a reload or a form's POST: only its request comes.
        returnPage.requested(LIST)
        assertNull(returnPage.signInTarget)
    }

    @Test
    fun `a sign-in whose navigation turned into a download is done, and one that failed is kept for Retry`() {
        returnPage.signInTarget = FILE
        returnPage.started(FILE)
        returnPage.failed(FILE)
        assertEquals(FILE, returnPage.signInTarget)

        returnPage.started(FILE)
        returnPage.downloaded(FILE)
        assertNull(returnPage.signInTarget)
    }

    @Test
    fun `a download that is not the navigation under way leaves the sign-in's target`() {
        returnPage.signInTarget = COURSE
        returnPage.started(SIGNED_IN)
        returnPage.downloaded(FILE)

        assertEquals(COURSE, returnPage.signInTarget)
    }

    private companion object {
        const val LIST = "https://stuinfosys.ntust.edu.tw/JudgeCourseServ/"
        const val LIST_LOGIN = "https://stuinfosys.ntust.edu.tw/JudgeCourseServ/Home/Login?ReturnUrl=%2fJudgeCourseServ%2f"
        const val AUTHORIZE = "https://ssoam2.ntust.edu.tw/connect/authorize?client_id=JudgeCourseServ"
        const val SSO_FORM = "https://ssoam2.ntust.edu.tw/account/login?ReturnUrl=%2Fconnect%2Fauthorize"
        const val STUDENT_INFO = "https://stuinfosys.ntust.edu.tw/StudentInformation/"
        const val COURSE = "https://moodle2.ntust.edu.tw/course/view.php?id=2"
        const val MOODLE_SIGN_IN = "https://moodle2.ntust.edu.tw/login/index.php"
        const val SIGNED_IN = "https://moodle2.ntust.edu.tw/admin/tool/mobile/autologin.php?key=k&urltogo=x"
        const val FILE = "https://moodle2.ntust.edu.tw/pluginfile.php/1/mod_resource/content/1/week3.pdf"
    }
}
