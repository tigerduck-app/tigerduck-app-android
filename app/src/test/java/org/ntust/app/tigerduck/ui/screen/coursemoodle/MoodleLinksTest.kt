package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MoodleLinksTest {

    @Test
    fun `a page with two parameters keeps both inside the Moodle app's redirect`() {
        assertEquals(
            "moodlemobile://https://moodle2.ntust.edu.tw?redirect=/user/view.php?id%3D7%26course%3D5",
            MoodlePage.deepLink(MoodlePage.profile(userId = 7, courseId = 5)),
        )
        assertEquals(
            "https://moodle2.ntust.edu.tw/user/view.php?id=7&course=5",
            MoodlePage.webUrl(MoodlePage.profile(userId = 7, courseId = 5)),
        )
    }

    @Test
    fun `each screen opens its own page`() {
        assertEquals("/course/view.php?id=5", MoodlePage.course(5))
        assertEquals("/mod/forum/view.php?id=12", MoodlePage.forum(12))
        assertEquals("/mod/forum/discuss.php?d=77", MoodlePage.discussion(77))
        assertEquals("/grade/report/user/index.php?id=5", MoodlePage.gradeReport(5))
        assertEquals("/user/index.php?id=5", MoodlePage.participants(5))
    }

    @Test
    fun `a link on the site in use is its page, any other none`() {
        assertEquals("/mod/assign/view.php?id=890", MoodlePage.pathOf("https://moodle2.ntust.edu.tw/mod/assign/view.php?id=890"))
        assertEquals(null, MoodlePage.pathOf("https://example.com/mod/assign/view.php?id=890"))
        assertEquals(null, MoodlePage.pathOf("https://moodle2.ntust.edu.tw.example.com/mod/assign/view.php?id=890"))
        assertEquals(null, MoodlePage.pathOf(""))
        assertEquals(null, MoodlePage.pathOf(null))
    }

    @Test
    fun `a web-service file link opens on the website without its token`() {
        assertEquals(
            "https://moodle2.ntust.edu.tw/pluginfile.php/1/mod_forum/attachment/2/a.pdf?forcedownload=1",
            moodleWebLink(
                "https://moodle2.ntust.edu.tw/webservice/pluginfile.php/1/mod_forum/attachment/2/a.pdf?token=secret&forcedownload=1",
            ),
        )
        val page = "https://moodle2.ntust.edu.tw/mod/page/view.php?id=1"
        assertEquals("any other link is left alone", page, moodleWebLink(page))
    }

    @Test
    fun `a link whose host a backslash ends opens on that host, the one a browser reads, without its token or key`() {
        assertEquals("https://moodle2.ntust.edu.tw/@evil.example/", moodleWebLink("https://moodle2.ntust.edu.tw\\@evil.example/?token=S1"))
        assertEquals(
            "https://moodle2.ntust.edu.tw/@evil.example/pluginfile.php/1/a.pdf",
            moodleWebLink("https://moodle2.ntust.edu.tw\\@evil.example/tokenpluginfile.php/KEY2/1/a.pdf"),
        )
    }

    @Test
    fun `a link whose path a backslash separates opens without its wstoken or key`() {
        assertEquals("https://moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf", moodleWebLink("https://moodle2.ntust.edu.tw/pluginfile.php\\wstoken\\SECRET1/1/a.pdf"))
        assertEquals("https://moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf", moodleWebLink("https://moodle2.ntust.edu.tw/tokenpluginfile.php\\KEY2\\1/a.pdf"))
        assertEquals(
            "https://moodle2.ntust.edu.tw/",
            moodleWebLink("https://moodle2.ntust.edu.tw/webservice\\pluginfile.php/wstoken%5CSECRET3\\1/a.pdf"),
        )
    }

    @Test
    fun `an autologin link opens the page it goes on to, which the app signs in to itself, without the link's key`() {
        val link = moodleWebLink("https://moodle2.ntust.edu.tw/admin/tool/mobile/autologin.php?userid=7&key=S1&urltogo=https%3A%2F%2Fmoodle2.ntust.edu.tw%2Fmod%2Fpage%2Fview.php%3Fid%3D3")
        assertEquals("https://moodle2.ntust.edu.tw/mod/page/view.php?id=3", link)
        assertEquals(true, org.ntust.app.tigerduck.network.moodle.MoodleAutologin.isSignInTarget(link))
    }

    @Test
    fun `a link of the site's host, any port, loses wstoken in any case or escape, a wstoken segment and its user`() {
        assertEquals(
            "http://moodle2.ntust.edu.tw:8443/pluginfile.php/1/a.pdf?x=1",
            moodleWebLink("http://u:p@moodle2.ntust.edu.tw:8443/webservice/pluginfile.php/1/a.pdf?WSTOKEN=S1&x=1&w%73token=S2&%252574oken=S3"),
        )
        assertEquals(
            "https://moodle2.ntust.edu.tw/mod/page/view.php?id=1",
            moodleWebLink("https://moodle2.ntust.edu.tw/mod/page/view.php?id=1&wstoken=S4"),
        )
        assertEquals(
            "https://moodle2.ntust.edu.tw/pluginfile.php/1/a.pdf",
            moodleWebLink("https://moodle2.ntust.edu.tw/tokenpluginfile.php/KEY5/1/a.pdf"),
        )
    }
}
