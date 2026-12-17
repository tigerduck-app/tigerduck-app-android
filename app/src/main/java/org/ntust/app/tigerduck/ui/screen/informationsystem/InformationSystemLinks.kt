package org.ntust.app.tigerduck.ui.screen.informationsystem

import android.content.Context
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
