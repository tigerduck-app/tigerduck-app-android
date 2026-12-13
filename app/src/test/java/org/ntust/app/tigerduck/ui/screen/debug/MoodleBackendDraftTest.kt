package org.ntust.app.tigerduck.ui.screen.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.network.moodle.MoodleLaunchToken
import org.ntust.app.tigerduck.network.moodle.MoodleSite

/**
 * What the Moodle backend page holds as it is filled in. Tokens from the browser sign-in belong to
 * the site they were signed for: editing the site to another one drops them, and Save refuses them
 * for another site. Pasted tokens are the developer's to pair with a site.
 */
class MoodleBackendDraftTest {

    private val site = "https://localhost:8443"

    private fun signedIn(at: String = site, signedFor: String = site) = MoodleBackendDraft(null).apply {
        editSite(at)
        signedIn(MoodleLaunchToken.Launch.Tokens("browser-token", "browser-private"), signedFor)
    }

    @Test
    fun `tokens from the browser stay while the site stays the same, however it is written`() {
        val draft = signedIn()
        draft.editSite("https://LOCALHOST:8443/")

        assertEquals("browser-token", draft.token)
        assertNotNull(draft.target())
    }

    @Test
    fun `another site drops the browser's tokens`() {
        val draft = signedIn()
        draft.editSite("https://192.168.1.20:8443")

        assertEquals("", draft.token)
        assertEquals("", draft.privateToken)
        assertNull(draft.target())
    }

    @Test
    fun `Save refuses tokens the browser signed for another site`() {
        val draft = signedIn(at = site, signedFor = "https://localhost:9443")

        assertNull(draft.target())
        assertTrue(draft.error.orEmpty(), draft.error.orEmpty().contains("signed for https://localhost:9443"))
    }

    @Test
    fun `pasted tokens stay with an edited site`() {
        val draft = MoodleBackendDraft(null).apply {
            editSite(site)
            typeToken("pasted-token pasted-private")
            editSite("https://192.168.1.20:8443")
        }

        assertEquals("pasted-token", draft.token)
        assertEquals("pasted-private", draft.privateToken)
        assertEquals("https://192.168.1.20:8443", draft.target()?.let { MoodleSite.originOf(it.origin) })
    }

    @Test
    fun `a token edited by hand stays with a new site, the browser's private token does not`() {
        val draft = signedIn()
        draft.typeToken("edited-token")
        draft.editSite("https://192.168.1.20:8443")

        assertEquals("edited-token", draft.token)
        assertEquals("", draft.privateToken)
    }

    @Test
    fun `an edit that leaves a browser-issued value as it was keeps its binding`() {
        val draft = signedIn()
        draft.typeToken(" browser-token ")
        draft.typePrivateToken("browser-private\n")
        draft.editSite("https://192.168.1.20:8443")

        assertEquals("", draft.token)
        assertEquals("", draft.privateToken)
    }

    @Test
    fun `a token typed back to the one the browser issued is bound to its site again`() {
        val draft = signedIn()
        draft.typeToken("browser-tokenx")
        draft.typeToken("browser-token")

        assertEquals("browser-token", draft.token)
        assertNotNull("the same site still takes it", draft.target())

        draft.editSite("https://192.168.1.20:8443")
        assertEquals("", draft.token)
        assertNull(draft.target())
    }

    @Test
    fun `a paste of both values as they were keeps both bindings`() {
        val draft = signedIn()
        draft.typeToken("browser-token browser-private")
        draft.editSite("https://192.168.1.20:8443")

        assertEquals("", draft.token)
        assertEquals("", draft.privateToken)
    }

    @Test
    fun `a private token edited by hand stays with a new site, the browser's token does not`() {
        val draft = signedIn()
        draft.typePrivateToken("edited-private")
        draft.editSite("https://192.168.1.20:8443")

        assertEquals("", draft.token)
        assertEquals("edited-private", draft.privateToken)
    }

    @Test
    fun `NTUST's or TigerDuck's site is no local Moodle to save`() {
        val draft = MoodleBackendDraft(null).apply {
            editSite("https://moodle2.ntust.edu.tw")
            typeToken("t p")
        }

        assertNull(draft.target())
        assertTrue(draft.error.orEmpty(), draft.error.orEmpty().contains("not NTUST's"))
    }

    @Test
    fun `a sign-in without a private token says why, and keeps no token`() {
        val draft = MoodleBackendDraft(null).apply {
            editSite(site)
            signedIn(MoodleLaunchToken.Launch.NoPrivateToken, site)
        }

        assertEquals("", draft.token)
        assertTrue(draft.error.orEmpty().contains("not an admin"))
    }
}
