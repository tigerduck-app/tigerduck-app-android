package org.ntust.app.tigerduck.demo

import android.content.Context
import android.text.TextUtils
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.ntust.app.tigerduck.browser.BrowserRouting
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.network.model.PortalLink
import org.ntust.app.tigerduck.network.moodle.MoodleSite
import org.ntust.app.tigerduck.shared.tls.pinHostName
import org.ntust.app.tigerduck.ui.screen.informationsystem.displayNameRes

/**
 * Whether the app is in the demo, for what opens links and pages, which has a [Context] and no
 * session: read live, as [org.ntust.app.tigerduck.debug.DemoModeInterceptor] reads it before each
 * request. Everything else asks [org.ntust.app.tigerduck.auth.session.AccountSession.isDemo].
 */
fun inDemo(context: Context): Boolean = DebugFixtureStore(context.applicationContext).demoMode

/**
 * The school's sites in the demo: none is ever asked for anything, in the app's browser or the
 * phone's. A link to one ([holds]) opens in the TigerDuck browser whatever the settings say
 * ([org.ntust.app.tigerduck.ui.openLink]), which shows the [page] made here for it, as the iPhone's
 * `DemoPortal` does (tigerduck-app#1385), and says any other does not answer.
 */
object DemoSchoolPages {
    /** Whether the app is in the demo and [url] is on a site of the school's, on any scheme or port, Moodle's included. */
    fun holds(context: Context, url: String): Boolean {
        val host = url.toHttpUrlOrNull()?.host?.let(::pinHostName) ?: return false
        return (BrowserRouting.isSchoolHost(host) || MoodleSite.isHost(host)) && inDemo(context)
    }

    /**
     * The page the demo shows at [url]: one named for Moodle at each of its addresses, and at one of
     * the Information System services in the demo's file its name and category, in the language of
     * [context]. Null for any other address. It asks for nothing, and links nowhere.
     */
    fun page(context: Context, url: String): String? {
        val address = url.toHttpUrlOrNull() ?: return null
        if (MoodleSite.isHost(pinHostName(address.host))) return html("Moodle")
        val service = services(context).firstOrNull { it.url.toHttpUrlOrNull() == address } ?: return null
        return html(service.name, category = context.getString(service.category.displayNameRes))
    }

    private fun services(context: Context): List<PortalLink> {
        val lang = if (context.resources.configuration.locales[0]?.language == "zh") DemoFixture.LANG_ZH else DemoFixture.LANG_EN
        return runCatching { DemoFixture.parse(DemoDates.read(context), lang).informationSystem?.get(lang) }.getOrNull().orEmpty()
    }

    private fun html(name: String, category: String = ""): String {
        val title = TextUtils.htmlEncode(name)
        return """
            <!doctype html>
            <html><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <meta name="color-scheme" content="light dark">
            <title>$title</title>
            <style>body { font-family: sans-serif; margin: 24px; } p { color: GrayText; }</style>
            </head><body>
            <p>${TextUtils.htmlEncode(category)}</p>
            <h1>$title</h1>
            </body></html>
        """.trimIndent()
    }
}
