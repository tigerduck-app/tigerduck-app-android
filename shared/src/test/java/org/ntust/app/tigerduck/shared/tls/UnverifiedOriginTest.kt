package org.ntust.app.tigerduck.shared.tls

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.internal.tls.OkHostnameVerifier
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.net.ssl.X509ExtendedTrustManager

/**
 * A debug build's one exception to certificate verification ([UnverifiedOrigin]): a developer's
 * local Moodle at its very host and port takes any certificate, self-signed and naming another host
 * alike. Never another port or host, never a host a pin set covers, and never with no origin given,
 * as in a release build, whose clients keep OkHttp's own name check. A chain the platform trusts
 * goes as before.
 */
class UnverifiedOriginTest {

    private val root = HeldCertificate.Builder().certificateAuthority(0).commonName("Test Root").build()

    /** What a developer's Moodle on an IP serves: self-signed, naming no host the client asks for. */
    private val selfSigned = HeldCertificate.Builder().commonName("moodle-dev").build()

    /** Under the trusted root, but naming another host. */
    private val misnamed = HeldCertificate.Builder().addSubjectAlternativeName("elsewhere.test").signedBy(root).build()
    private val named = HeldCertificate.Builder().addSubjectAlternativeName(HOST).signedBy(root).build()

    private val systemTrust: X509ExtendedTrustManager =
        HandshakeCertificates.Builder().addTrustedCertificate(root.certificate).build().trustManager as X509ExtendedTrustManager

    private val servers = mutableListOf<LocalTlsServer>()

    @After
    fun closeServers() = servers.forEach { it.close() }

    private fun serve(leaf: HeldCertificate) = LocalTlsServer(leaf, emptyList()).also { servers += it }

    private fun noPins() = PinPolicy(builtIn = emptyList(), appVersion = 1)

    private fun covering() = PinPolicy(
        builtIn = listOf(PinSet("test", listOf(PinDomain(HOST, includeSubdomains = false)), setOf(root.certificate.spki), Instant.parse("2027-01-01T00:00:00Z"))),
        appVersion = 1,
    )

    private fun tls(origin: (() -> UnverifiedOrigin?)?, policy: PinPolicy = noPins()) = PinnedTls(
        PinnedTrustManager(
            platform = systemTrust,
            validator = AnchoringValidator(systemTrust),
            policy = { policy },
            onMismatch = {},
            now = { Instant.parse("2026-10-25T00:00:00Z") },
            unverifiedOrigin = origin,
        ),
    )

    private fun client(origin: UnverifiedOrigin?, policy: PinPolicy = noPins()): OkHttpClient =
        pinnedClientBuilder(tls({ origin }, policy))
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false).dns(LOOPBACK_DNS)
            .build()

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
    fun `the origin takes any certificate, self-signed and misnamed`() {
        val server = serve(selfSigned)

        assertEquals("ok", client(UnverifiedOrigin(HOST, server.port)).get(HOST, server))
    }

    @Test
    fun `another port or host of the same server is refused`() {
        val server = serve(selfSigned)
        val other = serve(selfSigned)
        val origin = UnverifiedOrigin(HOST, server.port)

        client(origin).refuses(HOST, other)
        client(origin).refuses("other.test", server)
    }

    @Test
    fun `with no origin, or none given at all as in a release build, a self-signed chain is refused`() {
        val server = serve(selfSigned)

        client(null).refuses(HOST, server)
        pinnedClientBuilder(tls(null)).dns(LOOPBACK_DNS).retryOnConnectionFailure(false).build().refuses(HOST, server)
    }

    @Test
    fun `a host a pin set covers is never relaxed, in its chain or its name`() {
        client(UnverifiedOrigin(HOST, serve(selfSigned).port), covering()).refuses(HOST, servers.last())
        client(UnverifiedOrigin(HOST, serve(misnamed).port), covering()).refuses(HOST, servers.last())
    }

    @Test
    fun `a chain the platform trusts goes as before`() {
        val server = serve(named)

        assertEquals("ok", client(null).get(HOST, server))
        assertEquals("ok", client(UnverifiedOrigin(HOST, server.port + 1)).get(HOST, server))
    }

    @Test
    fun `a trusted chain naming another host passes at the origin alone`() {
        val server = serve(misnamed)
        val other = serve(misnamed)
        val origin = UnverifiedOrigin(HOST, server.port)

        assertEquals("ok", client(origin).get(HOST, server))
        client(null).refuses(HOST, server)
        client(origin).refuses(HOST, other)
        client(origin).refuses("other.test", server)
    }

    @Test
    fun `with no origin source, as in a release build, a client keeps OkHttp's own name check`() {
        assertSame(OkHostnameVerifier, pinnedClientBuilder(tls(null)).build().hostnameVerifier)
    }

    @Test
    fun `with an origin source every client of one TLS shares one name check, so they share the pool`() {
        val debug = tls({ null })

        val one = pinnedClientBuilder(debug).build().hostnameVerifier
        assertTrue(one is UnverifiedOriginHostnameVerifier)
        assertSame(one, pinnedClientBuilder(debug).build().hostnameVerifier)
    }

    @Test
    fun `an origin names its host as the pin matcher does`() {
        assertEquals("moodle.example", UnverifiedOrigin("Moodle.Example.", 8443).host)
        assertTrue(UnverifiedOrigin("moodle.example", 8443).matches("MOODLE.example", 8443))
    }

    private companion object {
        const val HOST = "localhost"
    }
}
