package org.ntust.app.tigerduck.shared.tls

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.net.ssl.X509ExtendedTrustManager

/**
 * A debug build's one exception to certificate trust ([TrustedLeaf]): a local Moodle's own leaf,
 * pinned by its SHA-256, is taken at that very host and port when the platform refuses its chain,
 * and its name need not match the host. Never at another host or port, never another leaf, never
 * a host a pin set covers, and never with no pin; a chain the platform trusts is as before.
 */
class TrustedLeafTest {

    private val root = HeldCertificate.Builder().certificateAuthority(0).commonName("Test Root").build()

    /** What a developer's Moodle on an IP serves: self-signed, naming no host the client asks for. */
    private val selfSigned = HeldCertificate.Builder().commonName("moodle-dev").build()
    private val another = HeldCertificate.Builder().commonName("moodle-other").build()

    /** Under the trusted root, but naming another host. */
    private val misnamed = HeldCertificate.Builder().addSubjectAlternativeName("elsewhere.test").signedBy(root).build()
    private val named = HeldCertificate.Builder().addSubjectAlternativeName(HOST).signedBy(root).build()

    private val systemTrust: X509ExtendedTrustManager =
        HandshakeCertificates.Builder().addTrustedCertificate(root.certificate).build().trustManager as X509ExtendedTrustManager

    private val servers = mutableListOf<LocalTlsServer>()
    private val served = mutableListOf<String>()

    @After
    fun closeServers() = servers.forEach { it.close() }

    private fun serve(leaf: HeldCertificate) = LocalTlsServer(leaf, emptyList()).also { servers += it }

    private fun sha256(certificate: HeldCertificate) =
        MessageDigest.getInstance("SHA-256").digest(certificate.certificate.encoded).joinToString("") { "%02x".format(it) }

    private fun client(pin: TrustedLeaf?, policy: PinPolicy = PinPolicy(builtIn = emptyList(), appVersion = 1)): OkHttpClient {
        val trust = PinnedTrustManager(
            platform = systemTrust,
            validator = AnchoringValidator(systemTrust),
            policy = { policy },
            onMismatch = {},
            now = { Instant.parse("2026-10-25T00:00:00Z") },
            localLeaf = { pin },
            served = { host, port, chain -> served += "$host:$port ${chain.size}" },
        )
        return pinnedClientBuilder(PinnedTls(trust))
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false).dns(LOOPBACK_DNS)
            .build()
    }

    private fun OkHttpClient.get(host: String, server: LocalTlsServer): String =
        newCall(Request.Builder().url("https://$host:${server.port}/code").build()).execute().use { it.body.string() }

    /** The call fails, and not a byte of its request reaches [server]. */
    private fun OkHttpClient.refuses(host: String, server: LocalTlsServer) {
        val before = server.requestBytes.get()
        try {
            get(host, server)
            fail("the call went through")
        } catch (_: IOException) {
        }
        assertEquals(before, server.requestBytes.get())
    }

    @Test
    fun `the pinned leaf is taken at its very host and port, its name unchecked`() {
        val server = serve(selfSigned)

        assertEquals("ok", client(TrustedLeaf(HOST, server.port, sha256(selfSigned))).get(HOST, server))
    }

    @Test
    fun `the same leaf at another port or host is refused`() {
        val server = serve(selfSigned)
        val other = serve(selfSigned)
        val pin = TrustedLeaf(HOST, server.port, sha256(selfSigned))

        client(pin).refuses(HOST, other)
        client(pin).refuses("other.test", server)
    }

    @Test
    fun `another leaf, or no pin at all, is refused`() {
        val server = serve(selfSigned)

        client(TrustedLeaf(HOST, server.port, sha256(another))).refuses(HOST, server)
        client(null).refuses(HOST, server)
    }

    @Test
    fun `a host a pin set covers never takes the exception`() {
        val server = serve(selfSigned)
        val covered = PinPolicy(
            builtIn = listOf(PinSet("test", listOf(PinDomain(HOST, includeSubdomains = false)), setOf(root.certificate.spki), Instant.parse("2027-01-01T00:00:00Z"))),
            appVersion = 1,
        )

        client(TrustedLeaf(HOST, server.port, sha256(selfSigned)), covered).refuses(HOST, server)
    }

    @Test
    fun `a chain the platform trusts goes as before, pin or not`() {
        val server = serve(named)

        assertEquals("ok", client(null).get(HOST, server))
        assertEquals("ok", client(TrustedLeaf(HOST, server.port, sha256(another))).get(HOST, server))
    }

    @Test
    fun `a trusted chain naming another host passes only as the pinned leaf at its host and port`() {
        val server = serve(misnamed)
        val other = serve(misnamed)
        val pin = TrustedLeaf(HOST, server.port, sha256(misnamed))

        assertEquals("ok", client(pin).get(HOST, server))
        client(null).refuses(HOST, server)
        client(pin).refuses(HOST, other)
        client(TrustedLeaf(HOST, server.port, sha256(another))).refuses(HOST, server)
    }

    @Test
    fun `every handshake's chain is told with its host and port, a refused one too`() {
        val server = serve(selfSigned)

        client(null).refuses(HOST, server)

        assertEquals(listOf("$HOST:${server.port} 1"), served)
    }

    @Test
    fun `a pin is a SHA-256 in lowercase hex, and names a host as the pin matcher does`() {
        assertTrue(TrustedLeaf.isSha256("a".repeat(64)))
        assertFalse(TrustedLeaf.isSha256("A".repeat(64)))
        assertFalse(TrustedLeaf.isSha256("a".repeat(63)))
        assertEquals("moodle.example", TrustedLeaf("Moodle.Example.", 8443, "a".repeat(64)).host)
    }

    private companion object {
        const val HOST = "localhost"
    }
}
