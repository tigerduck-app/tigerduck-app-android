package org.ntust.app.tigerduck.ui.screen.informationsystem

import android.content.Context
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.ntust.app.tigerduck.browser.sites.ComputerCenterSite
import org.ntust.app.tigerduck.browser.sites.DocumentSystemSite
import org.ntust.app.tigerduck.browser.sites.SoftwareSite
import org.ntust.app.tigerduck.browser.sites.StudentInformationSite
import org.ntust.app.tigerduck.network.NtustPortalService
import org.ntust.app.tigerduck.network.model.PortalLink
import org.ntust.app.tigerduck.ui.openLink
import org.ntust.app.tigerduck.ui.screen.browser.InAppBrowser

/**
 * The portal's links open with no allowlist of their own, with the browser's school SSO sign-in: the
 * school's pages and the link itself load, and another site's page asks first ([InAppBrowser.open]).
 */
internal fun openInformationSystemLink(context: Context, url: String, browserPreference: () -> String) {
    if (!InAppBrowser.open(context, url, allowlist = null)) openLink(context, url, browserPreference())
}

/** The portal page the list is read from, in English or in Chinese, which the page's ⋮ opens. */
internal fun portalPage(english: Boolean): String =
    if (english) NtustPortalService.PORTAL_URL_EN else NtustPortalService.PORTAL_URL_ZH

/**
 * False for the graduates' leaving form (`SAGraduatesServ`), whose sign-in through ssoam's NetIQ
 * page does not finish: the list shows it as disabled and does not open it. The iPhone's
 * `PortalLink.opens` (tigerduck-app 7e75845a).
 */
internal val PortalLink.opens: Boolean
    get() {
        val address = url.toHttpUrlOrNull() ?: return true
        return address.host !in StudentInformationSite.hosts ||
            !address.pathSegments.first().equals("SAGraduatesServ", ignoreCase = true)
    }

/**
 * Where the link opens: the software download site's sign-in in place of the computer center's page
 * about campus software, in either language, which only points there. As iOS's `PortalLink.opening`.
 */
internal val PortalLink.address: String
    get() {
        val page = url.toHttpUrlOrNull() ?: return url
        val isSoftwarePage = page.host in ComputerCenterSite.hosts && page.encodedPath in SOFTWARE_PAGES
        return if (isSoftwarePage) SOFTWARE_SIGN_IN else url
    }

private val SOFTWARE_PAGES = setOf("/p/412-1050-8352.php", "/p/412-1050-8701.php")
private const val SOFTWARE_SIGN_IN = "https://software.ntust.edu.tw/websoftware/login.aspx"

/** Whether the site answers only on the school's network (TANet), which the list marks. */
internal val PortalLink.isCampusOnly: Boolean
    get() = address.toHttpUrlOrNull()?.host.let { it in SoftwareSite.hosts || it in DocumentSystemSite.hosts }
