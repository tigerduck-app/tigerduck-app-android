package org.ntust.app.tigerduck.network.moodle

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64

/**
 * Reading a local Moodle's tokens off its `launch.php`, as the Moodle app signs in: the link it
 * answers with, `moodlemobile://token=<base64>`, holds `md5(site + passport):::token:::privatetoken`,
 * taken only when signed for the very site and passport asked with, and only with both tokens.
 */
class MoodleLaunchTokenTest {

    private val origin = "https://localhost:8443"
    private val passport = "0123456789abcdef0123456789abcdef"

    private fun md5(text: String) = MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun link(payload: String) = "moodlemobile://token=" + Base64.getEncoder().encodeToString(payload.toByteArray())

    private fun read(link: String) = MoodleLaunchToken.read(link, origin, passport)

    @Test
    fun `the launch page asks for the Moodle app's service with the passport`() {
        val url = MoodleLaunchToken.launchUrl(origin.toHttpUrl(), passport).toHttpUrl()

        assertEquals("https://localhost:8443/admin/tool/mobile/launch.php", url.newBuilder().query(null).build().toString())
        assertEquals("moodle_mobile_app", url.queryParameter("service"))
        assertEquals(passport, url.queryParameter("passport"))
        assertEquals("moodlemobile", url.queryParameter("urlscheme"))
    }

    @Test
    fun `a passport is 128 random bits in hex`() {
        val one = MoodleLaunchToken.newPassport()

        assertTrue(one, Regex("[0-9a-f]{32}").matches(one))
        assertNotEquals(one, MoodleLaunchToken.newPassport())
    }

    @Test
    fun `a link signed for the site and passport gives both tokens`() {
        val read = read(link("${md5(origin + passport)}:::the-token:::the-private-token"))

        assertEquals(MoodleLaunchToken.Launch.Tokens("the-token", "the-private-token"), read)
    }

    @Test
    fun `a link with its base64 percent-encoded reads the same`() {
        val base64 = Base64.getEncoder().encodeToString("${md5(origin + passport)}:::t+/:::p".toByteArray())
        val encoded = "moodlemobile://token=" + base64.replace("+", "%2B").replace("/", "%2F").replace("=", "%3D")

        assertEquals(MoodleLaunchToken.Launch.Tokens("t+/", "p"), read(encoded))
    }

    @Test
    fun `a link signed for another site or passport is refused`() {
        assertEquals(MoodleLaunchToken.Launch.OtherSite, read(link("${md5("https://localhost" + passport)}:::t:::p")))
        assertEquals(MoodleLaunchToken.Launch.OtherSite, read(link("${md5(origin + "another")}:::t:::p")))
    }

    @Test
    fun `a link with no private token says so, as an admin's or one with no fresh sign-in has none`() {
        assertEquals(MoodleLaunchToken.Launch.NoPrivateToken, read(link("${md5(origin + passport)}:::t")))
        assertEquals(MoodleLaunchToken.Launch.NoPrivateToken, read(link("${md5(origin + passport)}:::t:::")))
    }

    @Test
    fun `anything else is unreadable`() {
        listOf("moodlemobile://token=%%%", "moodlemobile://other", link("just-one-part"), link("${md5(origin + passport)}::: :::p")).forEach {
            assertEquals(it, MoodleLaunchToken.Launch.Unreadable, read(it))
        }
    }

    @Test
    fun `the Moodle app's links are told apart from pages`() {
        assertTrue(MoodleLaunchToken.isAppLink("moodlemobile://token=x"))
        assertTrue(MoodleLaunchToken.isAppLink("MoodleMobile://token=x"))
        assertFalse(MoodleLaunchToken.isAppLink("https://localhost:8443/login/index.php"))
    }

    @Test
    fun `a pasted line splits into the token and the private token`() {
        assertEquals("tok" to "priv", MoodleLaunchToken.pasted("tok priv"))
        assertEquals("tok" to "priv", MoodleLaunchToken.pasted("  tok\tpriv\n"))
        assertEquals("tok" to null, MoodleLaunchToken.pasted(" tok "))
        assertEquals("" to null, MoodleLaunchToken.pasted("   "))
    }

    @Test
    fun `tokens never show in what they say of themselves`() {
        val said = MoodleLaunchToken.Launch.Tokens("secret-token", "secret-private").toString()

        assertFalse(said, "secret" in said)
    }
}
