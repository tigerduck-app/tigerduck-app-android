package org.ntust.app.tigerduck.ui.screen.debug

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.ntust.app.tigerduck.network.tls.PinManager
import org.ntust.app.tigerduck.shared.tls.PinMismatchResolver
import org.ntust.app.tigerduck.shared.tls.PinnedTls
import org.ntust.app.tigerduck.shared.tls.TrustedLeaf
import org.ntust.app.tigerduck.shared.tls.pinnedClientBuilder
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLException

/** What a local Moodle's leaf certificate says of itself: public, nothing secret. */
data class LeafInfo(val sha256: String, val subject: String, val issuer: String, val notAfter: Date) {
    companion object {
        fun of(leaf: X509Certificate) = LeafInfo(
            sha256 = TrustedLeaf.sha256Of(leaf),
            subject = leaf.subjectX500Principal.name,
            issuer = leaf.issuerX500Principal.name,
            notAfter = leaf.notAfter,
        )

        /** [sha256] as openssl, browsers and `./moodle cert` print a fingerprint: colon-grouped uppercase hex. */
        fun grouped(sha256: String): String = sha256.uppercase().chunked(2).joinToString(":")
    }
}

/** What the Moodle backend page's certificate check found at a site. */
sealed interface CertificateCheck {
    /** The device trusts the chain, and its name matches the host. */
    data class Trusted(val leaf: LeafInfo) : CertificateCheck

    /** The device refused the chain or its name: [leaf] is what the site served. */
    data class Untrusted(val leaf: LeafInfo) : CertificateCheck

    /** No certificate came back: no connection, or not TLS. */
    data class Unreachable(val reason: String) : CertificateCheck

    companion object {
        /** From the [leaf] the handshake served, if any, and how the request ended ([failure] null: it went through). */
        fun of(leaf: X509Certificate?, failure: Throwable?): CertificateCheck = when {
            leaf == null -> Unreachable(failure?.let { "${it.javaClass.simpleName}: ${it.message}" } ?: "no certificate")
            // The trust manager's refusal, or the name check's, both before a byte of the request.
            failure is SSLException -> Untrusted(LeafInfo.of(leaf))
            // Past the handshake: what the HEAD answered is no matter.
            else -> Trusted(LeafInfo.of(leaf))
        }
    }
}

/**
 * The certificate check of the Moodle backend page (debug builds only): one HEAD of a site's front
 * page over a client of its own, which records the leaf each handshake is served before any trust is
 * decided, and takes no exception to it, the pinned local leaf included. No cookie, token or other
 * credential goes with it. It is a pinned client like any (NTUST's hosts meet their pins), and goes
 * without the demo's interceptor, as a check the developer asks for by hand that holds no account
 * (`DemoStaysOnTheDeviceTest`).
 */
@Singleton
class MoodleCertificateProbe @Inject constructor(pins: PinManager) {
    /** The leaf each handshake was served, by `host:port`. */
    private val served = ConcurrentHashMap<String, X509Certificate>()

    private val client: OkHttpClient by lazy {
        val tls = PinnedTls.forPlatform(
            pins.state,
            onMismatch = {},
            resolver = PinMismatchResolver { _, _ -> false },
            served = { host, port, chain -> chain.firstOrNull()?.let { served["$host:$port"] = it } },
        )
        pinnedClientBuilder(tls)
            .cookieJar(CookieJar.NO_COOKIES)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    suspend fun check(origin: HttpUrl): CertificateCheck = withContext(Dispatchers.IO) {
        val key = "${origin.host}:${origin.port}"
        served.remove(key)
        val failure = runCatching { client.newCall(Request.Builder().url(origin).head().build()).execute().close() }.exceptionOrNull()
        CertificateCheck.of(served.remove(key), failure)
    }
}

/** What the page shows of a [CertificateCheck], and whether it offers to trust the leaf. */
data class CertificateLines(val text: String, val offersTrust: Boolean) {
    companion object {
        fun of(check: CertificateCheck, pin: String?): CertificateLines = when (check) {
            is CertificateCheck.Unreachable -> CertificateLines("Could not reach the site: ${check.reason}", offersTrust = false)
            is CertificateCheck.Trusted -> CertificateLines("Trusted by the device: ${describe(check.leaf)}. No pin is needed.", offersTrust = false)
            is CertificateCheck.Untrusted -> CertificateLines(
                "The device does not trust this certificate, or it names another host. SHA-256 ${LeafInfo.grouped(check.leaf.sha256)}; " +
                    "${describe(check.leaf)}. Compare the fingerprint with ./moodle cert on the server's machine before you trust it." +
                    if (pin == check.leaf.sha256) " Pinned." else "",
                offersTrust = pin != check.leaf.sha256,
            )
        }

        private fun describe(leaf: LeafInfo): String = "${leaf.subject}, issued by ${leaf.issuer}, until ${DAY.format(leaf.notAfter)}"

        private val DAY: SimpleDateFormat get() = SimpleDateFormat("yyyy-MM-dd HH:mm 'UTC'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    }
}
