package org.ntust.app.tigerduck.browser.sites

object CourseSelectionSite : SchoolSite {
    override val hosts = setOf("courseselection.ntust.edu.tw")
    override val logoutRules = listOf(SiteLogoutRule("/Account/LogOff"))
    override val logoutSelectors = logoutRules.flatMap { it.selectors(hosts) }

    override val hasCultureCookie = true

    /**
     * Its sign-in cookies last an hour, and past the app's end; its server session, made only as it
     * signs in, has a cookie that does not. With the first alone every page goes to its logout,
     * which the browser refuses, and nothing is shown (#1038).
     */
    override val signsInAnew = true
}
