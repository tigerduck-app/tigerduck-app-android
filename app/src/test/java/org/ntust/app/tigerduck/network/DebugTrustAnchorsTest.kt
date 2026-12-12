package org.ntust.app.tigerduck.network

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Which CAs each network config trusts. A debug build trusts user-installed CAs for hosts without
 * a domain-config, so a developer's own Moodle signed by a local CA can be reached; NTUST's hosts
 * keep the system's CAs alone there, stated outright, as a domain-config inherits what it leaves
 * out from the base. A release build trusts no user CA anywhere.
 */
class DebugTrustAnchorsTest {

    private fun config(property: String): Element {
        val path = checkNotNull(System.getProperty(property)) { "$property is not set: declare it in app/build.gradle.kts" }
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(path)).documentElement
    }

    private fun Element.children(tag: String): List<Element> =
        (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>().filter { it.tagName == tag }

    /** The `src` of each `<certificates>` a config element states, empty when it states none. */
    private fun Element.anchors(): List<String> =
        children("trust-anchors").flatMap { it.children("certificates") }.map { it.getAttribute("src") }

    @Test
    fun `a debug build trusts user CAs for hosts without a domain-config`() {
        val base = config("tigerduck.nsc.debug").children("base-config").single()

        assertEquals(listOf("system", "user"), base.anchors())
    }

    @Test
    fun `a debug build's NTUST hosts trust the system's CAs alone`() {
        val domainConfigs = config("tigerduck.nsc.debug").children("domain-config")
        val byDomain = domainConfigs.associate { it.children("domain").single().textContent.trim() to it.anchors() }

        assertEquals(mapOf("ntust.edu.tw" to listOf("system"), "api.lib.ntust.edu.tw" to listOf("system")), byDomain)
    }

    @Test
    fun `a release build trusts no user CA`() {
        val release = config("tigerduck.nsc.release")
        val anchors = (release.children("base-config") + release.children("domain-config")).flatMap { it.anchors() }

        assertEquals(emptyList<String>(), anchors.filter { it == "user" })
    }
}
