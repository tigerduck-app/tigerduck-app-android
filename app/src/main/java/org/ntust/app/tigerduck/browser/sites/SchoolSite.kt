package org.ntust.app.tigerduck.browser.sites

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A school's site keeps its logout routes, controls, optional SSO entry and own sign-in forms together. */
interface SchoolSite {
    val hosts: Set<String>
    val logoutRules: List<SiteLogoutRule>
    val logoutSelectors: List<String>

    /** The encoded paths, lowercased, of the pages whose sign-in link goes through SSO ([signInLink]). */
    val signInLinkPages: Set<String> get() = emptySet()
    fun signInLink(page: HttpUrl): String? = null

    /** The site's own sign-in forms, by the exact encoded path of the page each is on. */
    val signInForms: Map<String, SiteSignInForm> get() = emptyMap()

    /** Whether the site opens without its own cookies each time, to sign in anew through SSO. */
    val signsInAnew: Boolean get() = false

    /** Whether the site keeps its language in its own [SchoolSiteLanguage.CULTURE] cookie. */
    val hasCultureCookie: Boolean get() = false

    /** What opens [page] in English or Chinese, for a site that keeps its language in its server session; null for [page] itself. */
    fun inLanguage(page: HttpUrl, english: Boolean): String? = null

    fun isLogout(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        return parsed.host.trimEnd('.').lowercase() in hosts && logoutRules.any { it.matches(parsed) }
    }
}

/** A route's decoded path, with a query action where the site routes its logout through one. */
data class SiteLogoutRule(val path: String, val parameter: String? = null, val value: String? = null) {
    fun matches(url: HttpUrl): Boolean {
        val actual = url.pathSegments.filter(String::isNotEmpty).map { it.substringBefore(';').lowercase() }
        val expected = path.split('/').filter(String::isNotEmpty).map(String::lowercase)
        if (actual.take(expected.size) != expected) return false
        if (parameter == null) return true
        if (actual.size != expected.size) return false
        return url.queryParameterNames.any { name ->
            name.equals(parameter, ignoreCase = true) && url.queryParameterValues(name).any { it.equals(value, ignoreCase = true) }
        }
    }

    fun selectors(hosts: Set<String>): List<String> {
        val target = if (parameter == null) path else "$path?$parameter=$value"
        return (listOf(target) + hosts.flatMap { listOf("https://$it$target", "http://$it$target") }).flatMap {
            listOf("a[href^=\"$it\" i]", "form[action^=\"$it\" i]")
        }
    }
}

/**
 * A sign-in form of a site's own: the names of its student id and password fields, which the
 * browser fills. Its CAPTCHA and its submit stay the student's.
 */
data class SiteSignInForm(
    val studentId: String,
    /** Null where the site's password is not the school's. */
    val password: String?,
)

/** An https page on its default port: what a page script compares with `location.origin` and `location.pathname`. */
data class SitePage(val host: String, val path: String) {
    val origin: String get() = "https://$host"
}
