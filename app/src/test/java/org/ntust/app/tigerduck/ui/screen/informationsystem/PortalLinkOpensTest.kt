package org.ntust.app.tigerduck.ui.screen.informationsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.network.model.PortalCategory
import org.ntust.app.tigerduck.network.model.PortalLink

/** The iPhone's cases for which portal services open (tigerduck-app 7e75845a). */
class PortalLinkOpensTest {
    private fun opens(address: String) = PortalLink(PortalCategory.PERSON_INFO, "x", address).opens

    @Test
    fun `only the graduates' leaving form, however the portal writes its address, does not open`() {
        assertFalse(opens("https://StuInfoSys.ntust.edu.tw/SAGraduatesServ/SAGraduates"))
        assertFalse(opens("https://stuinfosys.ntust.edu.tw/sagraduatesserv/"))
        assertTrue(opens("https://stuinfosys.ntust.edu.tw/StudentInformation"))
        assertTrue(opens("https://StuInfoSys.ntust.edu.tw/StuScoreQueryServ/StuScoreQuery"))
        assertTrue(opens("https://example.ntust.edu.tw/SAGraduatesServ/SAGraduates"))
    }

    @Test
    fun `an address that is no web address still opens, as it did`() {
        assertTrue(opens("not an address"))
        assertTrue(opens("https://stuinfosys.ntust.edu.tw"))
    }

    @Test
    fun `the campus software site and the campus documents are marked as on the campus network only`() {
        fun isCampusOnly(address: String) = PortalLink(PortalCategory.RESOURCES, "x", address).isCampusOnly
        assertTrue(isCampusOnly("https://Software.ntust.edu.tw/websoftware/login.aspx"))
        assertTrue(isCampusOnly("https://ccdoc.ntust.edu.tw/docmgsystem/login.aspx"))
        assertTrue(isCampusOnly("https://www.cc.ntust.edu.tw/p/412-1050-8352.php?Lang=zh-tw"))
        assertFalse(isCampusOnly("https://www.cc.ntust.edu.tw/"))
        assertFalse(isCampusOnly("https://studentpay.ntust.edu.tw/"))
        assertFalse(isCampusOnly("not an address"))
    }

    @Test
    fun `the page about campus software opens the download site's sign-in, in either language`() {
        fun address(url: String) = PortalLink(PortalCategory.RESOURCES, "x", url).address
        val signIn = "https://software.ntust.edu.tw/websoftware/login.aspx"
        assertEquals(signIn, address("https://www.cc.ntust.edu.tw/p/412-1050-8352.php?Lang=zh-tw"))
        assertEquals(signIn, address("https://www.cc.ntust.edu.tw/p/412-1050-8701.php?Lang=en"))
        assertEquals("https://www.cc.ntust.edu.tw/", address("https://www.cc.ntust.edu.tw/"))
    }
}
