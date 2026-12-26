package org.ntust.app.tigerduck.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Which CAs each network config trusts, read over the whole XML tree, nested domain-configs
 * included. A debug build trusts user-installed CAs for hosts without a domain-config, so a
 * developer's own Moodle signed by a local CA can be reached; NTUST's hosts keep the system's CAs
 * alone there, stated outright, as a domain-config inherits what it leaves out from the base. A
 * release build trusts no user CA anywhere.
 */
class DebugTrustAnchorsTest {

    private fun config(property: String): Element {
        val path = checkNotNull(System.getProperty(property)) { "$property is not set: declare it in app/build.gradle.kts" }
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(path)).documentElement
    }

    private fun Element.children(tag: String): List<Element> =
        (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>().filter { it.tagName == tag }

    /** Every `<certificates>` anywhere under this element, however deep. */
    private fun Element.allCertificates(): List<Element> =
        getElementsByTagName("certificates").let { list -> (0 until list.length).map { list.item(it) as Element } }

    /** The `src` of each `<certificates>` this config element states itself, not a nested config's. */
    private fun Element.ownAnchors(): List<String> =
        children("trust-anchors").flatMap { it.children("certificates") }.map { it.getAttribute("src") }

    /** The tags of the elements above this one, nearest first. */
    private fun Element.ancestors(): List<String> =
        generateSequence(parentNode) { it.parentNode }.filter { it.nodeType == Node.ELEMENT_NODE }.map { (it as Element).tagName }.toList()

    @Test
    fun `a debug build trusts user CAs in its base-config alone`() {
        val debug = config("tigerduck.nsc.debug")

        assertEquals(listOf("system", "user"), debug.children("base-config").single().ownAnchors())
        debug.allCertificates().filter { it.getAttribute("src") == "user" }.forEach { user ->
            val above = user.ancestors()
            assertTrue(above.toString(), "base-config" in above && "domain-config" !in above)
        }
    }

    @Test
    fun `a debug build's NTUST hosts trust the system's CAs alone, nested configs included`() {
        val domainConfigs = config("tigerduck.nsc.debug").getElementsByTagName("domain-config")
        val byDomain = (0 until domainConfigs.length).map { domainConfigs.item(it) as Element }
            .associate { it.children("domain").single().textContent.trim() to it.allCertificates().map { anchor -> anchor.getAttribute("src") } }

        assertEquals(mapOf("ntust.edu.tw" to listOf("system"), "api.lib.ntust.edu.tw" to listOf("system")), byDomain)
    }

    @Test
    fun `a debug build's NTUST domain-configs cover their subdomains, Moodle's among them`() {
        val domains = config("tigerduck.nsc.debug").getElementsByTagName("domain")
        val scope = (0 until domains.length).map { domains.item(it) as Element }
            .associate { it.textContent.trim() to it.getAttribute("includeSubdomains") }

        assertEquals(mapOf("ntust.edu.tw" to "true", "api.lib.ntust.edu.tw" to "true"), scope)
    }

    @Test
    fun `a release build trusts no user CA anywhere`() {
        val anchors = config("tigerduck.nsc.release").allCertificates().map { it.getAttribute("src") }

        assertEquals(emptyList<String>(), anchors.filter { it == "user" })
    }
}
