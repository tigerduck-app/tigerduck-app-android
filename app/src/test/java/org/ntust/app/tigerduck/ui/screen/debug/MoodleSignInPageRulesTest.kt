package org.ntust.app.tigerduck.ui.screen.debug

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What the Moodle sign-in page loads as a page: https on the very origin it was opened for, GET or
 * POST alike, and nothing else; the Moodle app's link is caught apart from this.
 */
class MoodleSignInPageRulesTest {

    private val origin = "https://localhost:8443"

    @Test
    fun `only https pages of the entered origin load`() {
        mapOf(
            "https://localhost:8443/login/index.php" to true,
            "https://LOCALHOST:8443/admin/tool/mobile/launch.php?passport=x" to true,
            "http://localhost:8443/login/index.php" to false,
            "https://localhost:9443/login/index.php" to false,
            "https://localhost/login/index.php" to false,
            "https://example.org/login/index.php" to false,
            "moodlemobile://token=abc" to false,
            "about:blank" to false,
        ).forEach { (url, loads) -> assertEquals(url, loads, signInPageLoads(url, origin)) }
    }

    @Test
    fun `a page navigation goes to the entered origin alone, a redirect's too`() {
        mapOf(
            "https://localhost:8443/login/index.php" to true,
            "https://example.org/login/index.php" to false,
            "https://localhost:9443/" to false,
            "http://localhost:8443/" to false,
            "intent://scan/#Intent;end" to false,
        ).forEach { (url, goes) -> assertEquals(url, goes, signInPageGoes(url, mainFrame = true, origin)) }
        // A frame inside the page loads any https page, as before; no other scheme.
        assertEquals(true, signInPageGoes("https://example.org/frame", mainFrame = false, origin))
        assertEquals(false, signInPageGoes("intent://scan/#Intent;end", mainFrame = false, origin))
    }
}
