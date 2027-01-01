package org.ntust.app.tigerduck.browser.sites

import okhttp3.HttpUrl

object WebCounselingSite : SchoolSite {
    override val hosts = setOf("sa02.ntust.edu.tw")
    override val logoutRules = listOf(SiteLogoutRule("/WebCounseling/OAuth2/Logout"), SiteLogoutRule("/Dorm/OAuth2/Logout"), SiteLogoutRule("/classroom_user/sign-out"))
    override val logoutSelectors = logoutRules.flatMap { it.selectors(hosts) }

    override val hasCultureCookie = true

    override val signInLinkPages get() = signInLinks.keys

    override fun signInLink(page: HttpUrl): String? = signInLinks[page.encodedPath.lowercase()]

    /** The dormitory system's other address is on this host too. */
    private val signInLinks = mapOf(
        "/webcounseling/" to "https://sa02.ntust.edu.tw/WebCounseling/OAuth2/Login",
        "/dorm/" to "https://sa02.ntust.edu.tw/Dorm/OAuth2/Login",
    )
}
