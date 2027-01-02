package org.ntust.app.tigerduck.ui.screen.browser

import android.app.Application
import android.webkit.WebResourceResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** What the browser answers a page's requests with in the demo (tigerduck-app#1385): none of the school's goes out. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DemoBrowserPagesTest {

    private val context = RuntimeEnvironment.getApplication()
    private val store = DebugFixtureStore(context)
    private var unreachable = 0

    private fun answer(url: String, mainFrame: Boolean = true): WebResourceResponse? =
        DemoBrowserPages.answer(context, url, mainFrame) { unreachable++ }

    private fun WebResourceResponse.text() = data.readBytes().decodeToString()

    private val moodle = "https://moodle2.ntust.edu.tw/course/view.php?id=17301"
    private val noSample = "https://ssoam2.ntust.edu.tw/account/login"

    @Before
    fun inTheDemo() {
        store.demoMode = true
    }

    @Test
    fun `a Moodle page is answered with the demo's own`() {
        val page = answer(moodle)!!

        assertEquals("text/html", page.mimeType)
        assertEquals("utf-8", page.encoding)
        assertTrue("<h1>Moodle</h1>" in page.text())
        assertEquals(0, unreachable)
    }

    @Test
    fun `a school page the demo has none of does not load, and says so`() {
        val blocked = answer(noSample)!!

        assertEquals(204, blocked.statusCode)
        assertEquals("", blocked.text())
        assertEquals(1, unreachable)
    }

    @Test
    fun `a frame, a script or an image of the school's gets nothing, on any page, without a word`() {
        for (url in listOf(moodle, noSample, "https://www.ntust.edu.tw/favicon.ico")) {
            val blocked = answer(url, mainFrame = false)

            assertNotNull(url, blocked)
            assertEquals(url, 204, blocked!!.statusCode)
        }
        assertEquals(0, unreachable)
    }

    @Test
    fun `another site's requests go out as before`() {
        assertNull(answer("https://pandas.pydata.org/docs/user_guide/10min.html"))
        assertNull(answer("https://pandas.pydata.org/logo.svg", mainFrame = false))
    }

    @Test
    fun `outside the demo every request goes out`() {
        store.demoMode = false

        listOf(moodle, noSample).forEach {
            assertNull(it, answer(it))
            assertNull(it, answer(it, mainFrame = false))
        }
        assertEquals(0, unreachable)
    }

    /** The activity takes Hilt's graph and a WebView: read from the source, as DemoReadsTheSessionTest does. */
    @Test
    fun `the browser asks it before every request, and wherever none of its callbacks would`() {
        val activity = File("src/main/java/org/ntust/app/tigerduck/ui/screen/browser/InAppBrowserActivity.kt").readText()
        val intercept = activity.substringAfter("override fun shouldInterceptRequest(").substringBefore("override fun onPageStarted(")
        assertTrue("return DemoBrowserPages.answer(" in intercept)
        assertTrue("the only request let go", "return null" !in intercept)
        // A redirect is never put to shouldInterceptRequest: the browser loads it anew, or not at all in a frame.
        val navigation = activity.substringAfter("private fun handleNavigation(").substringBefore("private fun onPageStart(")
        assertTrue("redirect && DemoSchoolPages.holds(" in navigation)
        val frames = activity.substringAfter("override fun shouldOverrideUrlLoading(").substringBefore("override fun shouldInterceptRequest(")
        assertTrue("|| DemoSchoolPages.holds(" in frames)
        // Signed in to nothing, and no cookie readied.
        assertTrue("BrowserOpening.of(intent, inDemo(this))" in activity)
    }
}
