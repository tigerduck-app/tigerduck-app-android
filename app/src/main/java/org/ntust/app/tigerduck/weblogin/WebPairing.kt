package org.ntust.app.tigerduck.weblogin

import org.json.JSONObject
import org.ntust.app.tigerduck.shared.account.SignIn
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

/**
 * What the browser asking to sign in told the backend about itself, as A1 and A2 return it
 * (`docs/web-sessions.md`, "What the app shows: `client`"). Every field may be null: the place and
 * the map point only come from Cloudflare's headers, under a setting the backend may leave off.
 */
data class WebClient(
    /** One of a short list (Chrome, Safari, Firefox, Edge, Opera, Samsung Internet). */
    val browser: String?,
    /** One of a short list (iOS, iPadOS, Android, macOS, Windows, Linux, ChromeOS). */
    val os: String?,
    val city: String?,
    val region: String?,
    /** ISO 3166-1 alpha-2, which the page turns into a localized name. */
    val country: String?,
    /** Degrees to one decimal place, about 11 km: a coarse map point and nothing finer. */
    val latitude: Double?,
    val longitude: Double?,
    /** The browser's address cut to its /24 (IPv4) or /48 (IPv6), as `203.0.113.0/24`. */
    val network: String?,
)

/** A pending pairing, as A1 (inspect) and A2 (approve) answer it. */
data class WebPairing(
    /** Four digits the browser shows beside its QR code. */
    val confirmationNumber: String,
    val client: WebClient,
    val createdAt: Instant?,
    val expiresAt: Instant?,
    /** Seconds left when the backend answered, which the countdown starts from. */
    val expiresIn: Long?,
) {
    companion object {
        /** [body], A1's or A2's answer; throws [WebPairingFormatException] when it is not one. */
        fun parse(body: String): WebPairing {
            val json = try {
                JSONObject(body)
            } catch (e: org.json.JSONException) {
                throw WebPairingFormatException()
            }
            val number = json.text("confirmation_number") ?: throw WebPairingFormatException()
            val client = json.optJSONObject("client")
            return WebPairing(
                confirmationNumber = number,
                client = WebClient(
                    browser = client?.text("browser"),
                    os = client?.text("os"),
                    city = client?.text("city"),
                    region = client?.text("region"),
                    country = client?.text("country"),
                    latitude = client?.degrees("latitude", 90.0),
                    longitude = client?.degrees("longitude", 180.0),
                    network = client?.text("network"),
                ),
                createdAt = json.time("created_at"),
                expiresAt = json.time("expires_at"),
                expiresIn = (json.opt("expires_in") as? Number)?.toLong()?.coerceAtLeast(0),
            )
        }

        private fun JSONObject.text(key: String): String? = (opt(key) as? String)?.trim()?.takeIf { it.isNotEmpty() }

        /** A finite number within ±[limit], as the backend checks it; anything else is no point. */
        private fun JSONObject.degrees(key: String, limit: Double): Double? =
            (opt(key) as? Number)?.toDouble()?.takeIf { it.isFinite() && it in -limit..limit }

        private fun JSONObject.time(key: String): Instant? = text(key)?.let {
            try {
                OffsetDateTime.parse(it).toInstant()
            } catch (_: DateTimeParseException) {
                null
            }
        }
    }
}

/** An answer that is no pairing: a proxy's page, or a body cut short. */
class WebPairingFormatException : Exception("not a web pairing")

/**
 * The session could not be refreshed just now: offline, or in the pause after a refresh that
 * failed. An [java.io.IOException], so the page says there is no connection and offers Try again.
 */
class WebPairingUnreachableException : java.io.IOException("the session could not be refreshed now")

/**
 * The app's three pairing routes, A1 to A3, each under the sign-in the page was opened for. Each
 * throws as the backend clients do: `NotSignedInException` with no session of [SignIn]'s, a
 * `BackendException` for a refusal, an `IOException` for no connection.
 */
interface WebPairings {
    /** A1: what is asking, with no side effects. */
    suspend fun inspect(code: WebLoginCode, signIn: SignIn): WebPairing

    /** A2: signs the browser in. The same device may send it again for a reply it lost. */
    suspend fun approve(code: WebLoginCode, signIn: SignIn): WebPairing

    /** A3: refuses it. The same device may send it again too. */
    suspend fun deny(code: WebLoginCode, signIn: SignIn)
}
