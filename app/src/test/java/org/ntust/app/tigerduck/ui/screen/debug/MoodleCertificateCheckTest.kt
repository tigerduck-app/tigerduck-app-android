package org.ntust.app.tigerduck.ui.screen.debug

import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.shared.tls.TrustedLeaf
import java.io.IOException
import java.net.ConnectException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * The Moodle backend page's certificate check: what the probe saw becomes trusted by the device,
 * not trusted (with the leaf's fingerprint, subject, issuer and expiry, and a button to trust it),
 * or unreachable; a pinned site shows its pin, with a way to forget it.
 */
class MoodleCertificateCheckTest {

    private val leaf = HeldCertificate.Builder().commonName("moodle-dev").build().certificate
    private val sha = TrustedLeaf.sha256Of(leaf)

    @Test
    fun `a handshake that went through is trusted by the device`() {
        val check = CertificateCheck.of(leaf, failure = null)

        assertTrue(check is CertificateCheck.Trusted)
        val lines = CertificateLines.of(check, pin = null)
        assertTrue(lines.text, lines.text.startsWith("Trusted by the device"))
        assertFalse(lines.offersTrust)
    }

    @Test
    fun `a refused certificate or name shows the leaf, with a button to trust it`() {
        listOf(SSLHandshakeException("refused"), SSLPeerUnverifiedException("Hostname not verified")).forEach { failure ->
            val check = CertificateCheck.of(leaf, failure)
            assertEquals(CertificateCheck.Untrusted(LeafInfo.of(leaf)), check)

            val lines = CertificateLines.of(check, pin = null)
            assertTrue(lines.text, lines.text.contains(LeafInfo.grouped(sha)))
            assertTrue(lines.text, lines.text.contains("moodle-dev"))
            assertTrue(lines.text, lines.text.contains("./moodle cert"))
            assertTrue(lines.offersTrust)
        }
    }

    @Test
    fun `no certificate at all is unreachable, and offers nothing`() {
        val check = CertificateCheck.of(null, ConnectException("Connection refused"))

        assertEquals(CertificateCheck.Unreachable("ConnectException: Connection refused"), check)
        assertFalse(CertificateLines.of(check, pin = null).offersTrust)
        assertEquals(CertificateCheck.Unreachable("no certificate"), CertificateCheck.of(null, null))
    }

    @Test
    fun `a request that failed after its handshake still says the device trusts the certificate`() {
        assertTrue(CertificateCheck.of(leaf, IOException("unexpected end of stream")) is CertificateCheck.Trusted)
    }

    @Test
    fun `a pinned certificate says so, and offers no second pin`() {
        val lines = CertificateLines.of(CertificateCheck.Untrusted(LeafInfo.of(leaf)), pin = sha)

        assertTrue(lines.text, lines.text.contains("Pinned"))
        assertFalse(lines.offersTrust)
    }

    @Test
    fun `a fingerprint reads as openssl and the moodle cert command print it`() {
        assertEquals("AB:CD:" + "00:".repeat(29) + "FF", LeafInfo.grouped("abcd" + "00".repeat(29) + "ff"))
    }
}
