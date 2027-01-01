package org.ntust.app.tigerduck.browser.sites

import okhttp3.HttpUrl

object ResearchEthicsSite : SchoolSite {
    override val hosts = setOf("ae.cge.ntust.edu.tw")
    override val logoutRules = emptyList<SiteLogoutRule>()
    override val logoutSelectors = logoutRules.flatMap { it.selectors(hosts) }

    /** The pages of its language menu, which go on to the front page; only that one, as Information System links it too, opens through them. */
    override fun inLanguage(page: HttpUrl, english: Boolean): String? {
        if (page.encodedPath !in FRONT_PAGES || page.queryParameterNames.any { it != "lang" }) return null
        return "https://ae.cge.ntust.edu.tw/language/" + if (english) "en" else "zh-TW"
    }

    /** The old site's front page, `/index.php?lang=…`, is still linked. */
    private val FRONT_PAGES = setOf("/", "/index.php")
}
