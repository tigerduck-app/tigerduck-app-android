package org.ntust.app.tigerduck.ui.screen.informationsystem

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
}
