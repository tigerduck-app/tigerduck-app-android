package org.ntust.app.tigerduck.demo

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.ui.screen.announcements.testSessions
import org.ntust.app.tigerduck.ui.screen.coursemoodle.MoodlePage
import org.ntust.app.tigerduck.ui.screen.informationsystem.displayNameRes
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The pages the demo shows in place of the school's (tigerduck-app#1385), and which addresses those are. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DemoSchoolPagesTest {

    private val context = RuntimeEnvironment.getApplication()
    private val store = DebugFixtureStore(context)

    private val school = listOf(
        "https://moodle2.ntust.edu.tw/mod/assign/view.php?id=9001011",
        "https://MOODLE2.ntust.edu.tw./my/",
        "https://moodle2.ntust.edu.tw:8443/my/",
        "https://ssoam2.ntust.edu.tw/account/login",
        "https://www.ntust.edu.tw/",
        "https://ntust.edu.tw/",
        "http://www.ntust.edu.tw/p/412-1000.php",
        // As a browser reads it: extra slashes, and a user before the host.
        "https:///moodle2.ntust.edu.tw/my/",
        "https://example.com@moodle2.ntust.edu.tw/my/",
    )
    private val others = listOf(
        "https://example.com/",
        "https://ntust.edu.tw.example.com/",
        "https://notntust.edu.tw/",
        "https://example.com/?u=https://moodle2.ntust.edu.tw/",
        "mailto:ta@mail.ntust.edu.tw",
        "about:blank",
        "nonsense",
    )

    @Before
    fun inTheDemo() {
        store.demoMode = true
    }

    @Test
    fun `the demo holds every address of the school's, whatever its scheme, port or spelling, and no other`() {
        school.forEach { assertTrue(it, DemoSchoolPages.holds(context, it)) }
        others.forEach { assertFalse(it, DemoSchoolPages.holds(context, it)) }
    }

    @Test
    fun `outside the demo no address is held`() {
        store.demoMode = false

        assertFalse(inDemo(context))
        (school + others).forEach { assertFalse(it, DemoSchoolPages.holds(context, it)) }
    }

    @Test
    fun `every Moodle page is one made on the device`() {
        val pages = listOf(
            MoodlePage.assignment(9001011), MoodlePage.course(17301), MoodlePage.gradeReport(17301),
            MoodlePage.module("resource", 5), MoodlePage.PROFILE_EDITOR, "/",
        )
        for (path in pages) {
            val page = DemoSchoolPages.page(context, MoodlePage.webUrl(path))

            assertNotNull(path, page)
            assertTrue(path, "<h1>Moodle</h1>" in page!!)
            assertTrue(path, "<title>Moodle</title>" in page)
        }
    }

    @Test
    fun `each of the demo's Information System services has a page with its name and category`() = assertServicePages(DemoFixture.LANG_EN)

    @Test
    @Config(qualifiers = "zh-rTW")
    fun `a service's page is in the app's language`() = assertServicePages(DemoFixture.LANG_ZH)

    private fun assertServicePages(lang: String) {
        val links = DemoFixture.parse(DemoDates.read(context), lang).informationSystem!!.getValue(lang)
        assertTrue(links.isNotEmpty())
        for (link in links) {
            val page = DemoSchoolPages.page(context, link.url)

            assertNotNull(link.url, page)
            assertTrue(link.url, "<h1>${link.name}</h1>" in page!!)
            assertTrue(link.url, "<p>${context.getString(link.category.displayNameRes)}</p>" in page)
        }
    }

    @Test
    fun `a page made on the device asks for nothing`() {
        for (url in listOf(MoodlePage.webUrl("/my/"), "https://courseselection.ntust.edu.tw/")) {
            val page = DemoSchoolPages.page(context, url)!!

            listOf("src=", "href=", "url(", "<script", "http").forEach { assertFalse("$url: $it", it in page) }
        }
    }

    @Test
    fun `any other page has none`() {
        listOf(
            "https://ssoam2.ntust.edu.tw/account/login", "https://www.ntust.edu.tw/p/412-1000.php",
            "https://courseselection.ntust.edu.tw/ChooseList/D01/D01", "https://example.com/", "nonsense",
        ).forEach { assertNull(it, DemoSchoolPages.page(context, it)) }
    }

    @Test
    fun `the opener of a link and the school's session give one answer`() {
        for (demo in listOf(true, false)) {
            store.demoMode = demo

            assertEquals(demo, inDemo(context))
            assertEquals(testSessions(context).school.isDemo, inDemo(context))
        }
    }
}
