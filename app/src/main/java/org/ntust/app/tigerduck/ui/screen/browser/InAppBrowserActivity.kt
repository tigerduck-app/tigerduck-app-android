package org.ntust.app.tigerduck.ui.screen.browser

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.print.PrintManager
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeProvider
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.MimeTypeMap
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.browser.BrowserAllowlist
import org.ntust.app.tigerduck.browser.sites.SchoolSiteCookies
import org.ntust.app.tigerduck.browser.BrowserAppearance
import org.ntust.app.tigerduck.browser.BrowserCleanup
import org.ntust.app.tigerduck.browser.BrowserColors
import org.ntust.app.tigerduck.browser.BrowserDownload
import org.ntust.app.tigerduck.browser.BrowserDownloadPlans
import org.ntust.app.tigerduck.browser.BrowserDownloads
import org.ntust.app.tigerduck.browser.BrowserPageScripts
import org.ntust.app.tigerduck.browser.BrowserRiskAcceptance
import org.ntust.app.tigerduck.browser.BrowserRouting
import org.ntust.app.tigerduck.browser.BrowserSession
import org.ntust.app.tigerduck.browser.BrowserSettings
import org.ntust.app.tigerduck.browser.BrowserSignIn
import org.ntust.app.tigerduck.browser.BrowserSignIns
import org.ntust.app.tigerduck.browser.BrowserSiteSignIn
import org.ntust.app.tigerduck.browser.BrowserUpload
import org.ntust.app.tigerduck.ui.screen.update.closesForRequiredUpdate
import org.ntust.app.tigerduck.util.PageZoom
import org.ntust.app.tigerduck.browser.FindMode
import org.ntust.app.tigerduck.browser.CertificateInfo
import org.ntust.app.tigerduck.browser.CertificateRefusal
import org.ntust.app.tigerduck.browser.DownloadPlan
import org.ntust.app.tigerduck.browser.NavigationDecision
import org.ntust.app.tigerduck.browser.PageSchemeFollow
import org.ntust.app.tigerduck.browser.UploadSource
import org.ntust.app.tigerduck.demo.DemoSchoolPages
import org.ntust.app.tigerduck.demo.inDemo
import org.ntust.app.tigerduck.files.FileViewer
import org.ntust.app.tigerduck.network.tls.PinManager
import org.ntust.app.tigerduck.ui.AppProcessing
import org.ntust.app.tigerduck.ui.AppScale
import org.ntust.app.tigerduck.ui.AppState
import org.ntust.app.tigerduck.ui.BrowserPreference
import org.ntust.app.tigerduck.ui.component.AppProcessingHost
import org.ntust.app.tigerduck.ui.openLink
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.ntust.app.tigerduck.util.fileProviderAuthority
import java.io.File
import javax.inject.Inject
import org.ntust.app.tigerduck.debug.PretendMissingApps

/**
 * The TigerDuck browser. It owns the WebView, so a recomposition never
 * remakes it, and keeps it across a rotation; the screen
 * ([InAppBrowserScreen]) draws around it.
 *
 * The page loads only what the allowlist lets in, checked at every
 * main-frame navigation and redirect, and again as a page starts (a form's
 * POST asks no one). SSO's and Moodle's sign-in pages give way to the browser's
 * sign-in screen ([BrowserSignIn]). Everything the WebView keeps is the
 * browser's to clear at sign-out ([org.ntust.app.tigerduck.browser.BrowserDataCleaner]), which closes
 * this screen. Screenshots are allowed: there is no telling which field
 * holds a password.
 */
@AndroidEntryPoint
class InAppBrowserActivity : AppCompatActivity() {

    @Inject lateinit var appState: AppState

    /** Opened by the developer page's "Open a page" ([InAppBrowser.openAnyPage]): every page loads, in a debug build. */
    private var anyPage = false

    /** The allowlist every navigation here is checked against. */
    private val allowlist: BrowserAllowlist
        get() = InAppBrowser.allowlistFor(intent)
    @Inject lateinit var settings: BrowserSettings
    @Inject lateinit var downloads: BrowserDownloads
    @Inject lateinit var appSignIns: BrowserSignIns
    /** The profile it loads in and what of the app's it may use: for a link the app was handed, nothing; see [BrowserOpening]. */
    private val opening by lazy { BrowserOpening.of(intent, inDemo(this)) }
    private val signIns: BrowserSignIns get() = opening.signIns(appSignIns)
    @Inject lateinit var siteSignIn: BrowserSiteSignIn
    @Inject lateinit var pinManager: PinManager

    private val state = BrowserPageState()

    /** What the student accepted, in a browser opened at risk ([InAppBrowser.openAtRisk]); null in any other. */
    private var risk: BrowserRiskAcceptance? = null
    private var riskProfile: String? = null

    /** The spinner over the browser while the app signs it in itself; the app's own does not reach this screen. */
    private val processing = AppProcessing()
    private var appearance by mutableStateOf(BrowserAppearance.DEFAULT)

    private var appScale = AppScale.DEFAULT
    private var attachedConfiguration: Configuration? = null

    private lateinit var pageTheme: ContextThemeWrapper
    private lateinit var webView: WebView

    /** The WebView once made, which is after the window's first frame; see [onCreate]. */
    private val web: WebView? get() = if (::webView.isInitialized) webView else null

    /** Whether [web] is made, for the screen to show it. */
    private var webReady by mutableStateOf(false)
    private lateinit var mobileUserAgent: String

    /** The session the page was loaded in, once the clearing gate let it load. */
    private var loadedSession: Int? = null

    /** The page to put back after recreation, until [startPage] has started; see [SavedPage]. */
    private var pendingPage: SavedPage? = null

    /** The scheme the page was last told; see [tellPage]. */
    private var toldDark: Boolean? = null

    /** Whether the WebView darkens a page told dark that has no dark style of its own; see [BrowserColors.allowDarkening]. */
    private var darkensPages = false
    private var schemePokePending = false

    private lateinit var loads: BrowserLoads
    private lateinit var signInFlow: BrowserSignInFlow
    private val findFlow by lazy { BrowserFindFlow(state, lifecycleScope, run = { runInPage(web, it) }) }

    /** Whether the page's scroll has put the bars away; see [BrowserChromeCollapse]. */
    private lateinit var chrome: BrowserChromeCollapse

    /** Whether the keyboard was up at the last layout. */
    private var keyboardShown = false
    private var appliedHost: String? = null

    private var pendingUpload: UploadRequest? = null
    private var cameraFile: Uri? = null

    /** The page's alert, confirm and prompt dialogs, one at a time; see [BrowserDialogs]. */
    private val dialogs = BrowserDialogs(show = ::showDialog)

    /** The part of a page shown over the whole screen, a video as a rule. */
    private val fullScreen by lazy { BrowserFullScreen(window) }

    init {
        lifecycle.addObserver(PausedWhileAway { web })
    }

    private val pickImage = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        deliverPicks(listOfNotNull(uri))
    }
    private val pickImages = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        deliverPicks(uris)
    }
    private val takePicture = registerForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val uri = cameraFile.also { cameraFile = null }
        deliverPicks(if (taken && uri != null) listOf(uri) else emptyList(), cameraShot = uri)
    }
    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera() else {
            Toast.makeText(this, R.string.browser_upload_camera_denied, Toast.LENGTH_SHORT).show()
            deliverUpload(null)
        }
    }
    private val openDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        deliverPicks(listOfNotNull(uri))
    }
    private val openDocuments = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        deliverPicks(uris)
    }

    override fun attachBaseContext(newBase: Context) {
        appScale = AppScale.stored(newBase)
        attachedConfiguration = Configuration(newBase.resources.configuration)
        super.attachBaseContext(appScale.wrap(newBase))
    }

    /** In debug builds, as a phone without the apps the developer settings mark missing would: see [PretendMissingApps]. */
    override fun startActivity(intent: Intent, options: Bundle?) {
        super.startActivity(PretendMissingApps.filter(intent, packageName, packageManager), options)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        anyPage = BuildConfig.DEBUG && intent.getBooleanExtra(InAppBrowser.EXTRA_ANY_PAGE, false)
        val target = InAppBrowser.startPage(intent.getStringExtra(InAppBrowser.EXTRA_URL), anyPage)
        if (target == null || closesForRequiredUpdate() || !takeOpening()) {
            finish()
            return
        }
        appearance = settings.appearance
        // Before Compose draws, the window and the system bars are all there is: as light or dark as
        // the bars will be, not as the phone's night mode, so a dark phone doesn't flash dark first.
        paintBrowserWindow(BrowserColors.barsDark(appearance, pageDark = null))
        pageTheme = ContextThemeWrapper(this, R.style.Theme_TigerDuck)
        tellPage(BrowserColors.pageToldDark(appearance, appIsDark(systemDark = isNight(resources.configuration))))
        loads = BrowserLoads(state, signIns)
        val density = resources.displayMetrics.density
        chrome = BrowserChromeCollapse(
            jitterPx = (BrowserChromeCollapse.JITTER_DP * density).toInt(),
            topZonePx = (BrowserChromeCollapse.TOP_ZONE_DP * density).toInt(),
            growthPx = (BrowserChromeCollapse.GROWTH_DP * density).toInt(),
        )
        signInFlow = BrowserSignInFlow(
            state, loads, signIns, lifecycleScope,
            load = ::load,
            stopLoading = { web?.stopLoading() },
            processing = processing,
        )

        pendingPage = SavedPage.readFrom(savedInstanceState)
        loads.signInTarget = pendingPage?.signInTarget
        // The first WebView in a process loads the WebView provider, and making one holds the main
        // thread for a while even then. Made here, it held the window's first frame and its opening
        // animation back. Made after it, the bars are on screen from the start, over a light page area.
        afterFirstFrame(window.decorView) {
            if (isFinishing || isDestroyed) return@afterFirstFrame
            webView = createWebView() ?: return@afterFirstFrame finish()
            webReady = true
            startPage(target)
        }

        onBackPressedDispatcher.addCallback(this) { handleBack() }
        // The keyboard's coming or going moves the page without a scroll; see BrowserChromeCollapse.
        window.decorView.viewTreeObserver.addOnGlobalLayoutListener {
            val keyboard = ViewCompat.getRootWindowInsets(window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
            if (keyboard != keyboardShown) {
                keyboardShown = keyboard
                chrome.keyboardMoved()
            }
        }

        setContent {
            val appDark = appIsDark(systemDark = isSystemInDarkTheme())
            LaunchedEffect(appDark, appearance) { tellPage(BrowserColors.pageToldDark(appearance, appDark)) }
            val barsDark = BrowserColors.barsDark(appearance, state.pageDark)
            LaunchedEffect(barsDark) {
                paintBrowserWindow(barsDark)
                web?.setBackgroundColor(BrowserColors.webBackground(appearance, state.pageDark))
            }
            TigerDuckAppTheme(
                darkTheme = barsDark,
                accentColor = appState.accentColor(barsDark),
                onAccentColor = appState.accentOnColor(barsDark),
                accentGradient = appState.accentGradient(barsDark),
                useDynamicColor = appState.usesWallpaperColors,
                visualPreset = appState.visualPreset,
            ) {
                val items by downloads.items.collectAsState()
                InAppBrowserScreen(
                    state = state,
                    appearance = appearance,
                    downloads = items,
                    actions = actions,
                ) { modifier ->
                    if (webReady) {
                        AndroidView(
                            factory = { webView.also { (it.parent as? ViewGroup)?.removeView(it) } },
                            modifier = modifier,
                        )
                    } else {
                        // The page area, light or dark as the WebView will start, until it's made.
                        Box(modifier.background(androidx.compose.ui.graphics.Color(BrowserColors.webBackground(appearance, state.pageDark))))
                    }
                }
                // The app's own sign-in to the site, when no link could be had.
                AppProcessingHost(processing)
            }
        }
    }

    /** Loads [target], or the page put back from [pendingPage], once no sign-out's clearing is owed. */
    private fun startPage(target: String) {
        lifecycleScope.launch {
            // Nothing loads, nor is put back, while a sign-out clears the departing student's session.
            BrowserSession.clearing.first { !it }
            if (!BrowserSession.usable || BrowserCleanup.of(this@InAppBrowserActivity).isPending()) {
                finish()
                return@launch
            }
            // A sign-out from here on clears the browser; the pages shown are the departing student's.
            val session = BrowserSession.generation.value
            launch { BrowserSession.generation.collect { if (it != session) finish() } }
            val page = opening.readied(target, appState.appLanguage).takeIf { BrowserSession.generation.value == session } ?: return@launch
            loadedSession = session
            // Saved state from before a sign-out is the departing student's: started afresh instead.
            val saved = pendingPage
            pendingPage = null
            val restored = saved != null && saved.session == session && webView.restoreState(saved.webState) != null
            if (!restored) open(page)
        }
    }

    /**
     * A browser opened at risk takes what was accepted and the profile its opener made in this process:
     * one from an earlier process opens nothing. Any other lets a pin prompt closed unanswered ask again.
     */
    private fun takeOpening(): Boolean {
        val accepted = InAppBrowser.riskAcceptance(intent) ?: return true.also { pinManager.prompts.offerDismissedAgain() }
        val profile = InAppBrowser.riskProfile(intent)
        risk = accepted
        riskProfile = profile
        state.atRisk = true
        return profile != null && InAppBrowser.riskProfiles.isMadeHere(profile)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // The screen's size in dp laid over this one is the old screen's; the page comes back from its saved state.
        fullScreen.whenOver { if (!isDestroyed && attachedConfiguration?.let { appScale.isStale(it, newConfig) } == true) recreate() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val session = loadedSession
        val page = if (::webView.isInitialized && session != null) {
            SavedPage(Bundle().also { webView.saveState(it) }, session, loads.signInTarget)
        } else {
            // Not started yet: the page being put back is saved again, or a later recreation would
            // open the first address instead.
            pendingPage
        }
        page?.writeTo(outState)
    }

    override fun onDestroy() {
        if (::signInFlow.isInitialized) signInFlow.cancel()
        pendingUpload.also { pendingUpload = null }?.deliver?.invoke(null)
        if (isFinishing) downloads.closeFinishedCards()
        dialogs.cancelAll()
        fullScreen.hide()
        if (::webView.isInitialized) {
            (webView.parent as? ViewGroup)?.removeView(webView)
            if (risk != null && isFinishing) webView.clearSslPreferences()
            webView.destroy()
        }
        riskProfile?.takeIf { isFinishing }?.let { InAppBrowser.riskProfiles.clear(it) } // a later process deletes it
        super.onDestroy()
    }

    // ── The page ──────────────────────────────────────────────────────────

    /** The app's resolved theme: its Theme setting, or the phone's when that follows the system. */
    private fun appIsDark(systemDark: Boolean): Boolean = when (appState.themeMode) {
        "dark" -> true
        "light" -> false
        else -> systemDark
    }

    private fun isNight(configuration: Configuration) =
        configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    /**
     * Tells the page [dark] through `prefers-color-scheme`: the WebView reads
     * it from its theme's isLightTheme, laid over here, when its settings
     * change, so a nudge to one passes it to the loaded page at once (spike
     * on API 37: the page's `matchMedia` flips and fires its change event,
     * no reload).
     */
    private fun tellPage(dark: Boolean) {
        if (toldDark == dark) return
        toldDark = dark
        pageTheme.theme.applyStyle(
            if (dark) R.style.ThemeOverlay_TigerDuck_BrowserPage_Dark else R.style.ThemeOverlay_TigerDuck_BrowserPage_Light,
            true,
        )
        if (!::webView.isInitialized) return
        when (SCHEME_FOLLOW) {
            PageSchemeFollow.LIVE -> webView.settings.poke()
            PageSchemeFollow.NEXT_LOAD -> schemePokePending = true
        }
        // The page's own colors may follow; read them again once it has.
        webView.postDelayed({ probeTone() }, 300)
    }

    /** Opened at risk or for a link, [web] goes in its own profile first, or is destroyed: never the app's. Those left at risk go first. */
    private fun inOwnProfile(web: WebView): Boolean {
        InAppBrowser.riskProfiles.sweep(BrowserCleanup.of(this))
        val profile = opening.profile ?: return true
        if (runCatching { WebViewCompat.setProfile(web, profile) }.isSuccess) return true
        web.destroy()
        return false
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView? = BrowserWebView(pageTheme).takeIf(::inOwnProfile)?.apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(BrowserColors.webBackground(appearance, pageDark = null))
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            safeBrowsingEnabled = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setGeolocationEnabled(false)
            mediaPlaybackRequiresUserGesture = true
            builtInZoomControls = true
            displayZoomControls = false
        }
        darkensPages = runCatching { BrowserColors.allowDarkening(settings) }.getOrDefault(false)
        mobileUserAgent = settings.userAgentString
        keepAutofillOutAtRisk(this, atRisk = riskProfile != null)
        val web = this
        opening.cookieManager(web).apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(web, false)
        }
        webViewClient = Client()
        webChromeClient = Chrome()
        setDownloadListener { url, _, contentDisposition, mimeType, length -> onDownload(url, contentDisposition, mimeType, length) }
        setOnLongClickListener { onLongPress() }
        setOnScrollChangeListener { _, _, scrollY, _, _ ->
            chrome.scrolled(scrollY, leftBelow = scrollLeftBelow, contentWidth = contentWidth)
            state.barsCollapsed = chrome.collapsed
        }
        // Before the page's own scripts, in each of its frames. Every WebView the browser opens in has
        // this: deleting all browsing data (InAppBrowser.canClearEverything) came long after it.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            BrowserPageScripts.documentStart(hidesLogouts = allowlist.refusesLogouts).forEach { (script, origins) ->
                val _ = runCatching { WebViewCompat.addDocumentStartJavaScript(this, script, origins) }
            }
        }
    }

    /** Opens [target]: signed in first where its site signs the browser in and no session is kept; in another profile, as it is. */
    private fun open(target: String) = if (!opening.signsIn) load(target) else SchoolSiteCookies.prepare(target, sessionCleared = {
        signIns.forUrl(target)?.sessionCleared(target)
    }) {
        if (isFinishing || isDestroyed || !BrowserSession.usable ||
            loadedSession != BrowserSession.generation.value || BrowserCleanup.of(this).isPending()) return@prepare
        openPrepared(target)
    }

    private fun openPrepared(target: String) {
        val provider = signIns.forUrl(target)
        if (provider == null || !provider.signsInAhead(target) || provider.hasSession(target, CookieManager.getInstance().getCookie(target))) {
            load(target)
            return
        }
        signInFlow.signIn(provider, target)
    }

    /** Loads [url], one the app chose, on the same terms as a page's own navigation. */
    private fun load(url: String) {
        when (val decision = BrowserRouting.navigation(url, allowlist)) {
            NavigationDecision.Load -> {
                val web = web ?: return
                state.error = null
                loads.navigating(url, redirect = false)
                loads.requested(url)
                web.loadUrl(url)
            }
            is NavigationDecision.OpenOutside -> state.outsideUrl = decision.url
            is NavigationDecision.HandOff -> openLink(this, decision.url, BrowserPreference.SYSTEM)
            NavigationDecision.Refuse -> Unit
        }
    }

    /**
     * What a main-frame navigation to [url] does, one the student [tapped] or a script's, or a server's
     * [redirect] of the one under way; true when the browser takes it over and the page does not go.
     */
    private fun handleNavigation(url: String, tapped: Boolean, redirect: Boolean = false): Boolean {
        loads.navigating(url, redirect)
        val provider = signIns.forUrl(url)?.takeIf { risk == null }
        if (provider != null && provider.isSignInPage(url)) {
            signInFlow.signInPageReached(provider, url, from = state.url)
            return true
        }
        return when (val decision = BrowserRouting.navigation(url, allowlist, tapped)) {
            NavigationDecision.Load -> {
                loads.requested(url)
                // A redirect goes on unasked (shouldInterceptRequest): one to the school, in the demo, is loaded anew for its answer.
                (redirect && DemoSchoolPages.holds(this, url)).also { if (it) web?.loadUrl(url) }
            }
            is NavigationDecision.OpenOutside -> {
                state.outsideUrl = decision.url
                true
            }
            is NavigationDecision.HandOff -> {
                openLink(this, decision.url, BrowserPreference.SYSTEM)
                true
            }
            NavigationDecision.Refuse -> true
        }
    }

    private fun onPageStart(url: String) {
        // A navigation shouldOverrideUrlLoading was not asked about (a form's POST): checked here, and stopped.
        val provider = signIns.forUrl(url)?.takeIf { risk == null }
        if (provider != null && provider.isSignInPage(url)) {
            signInFlow.signInPageReached(provider, url, from = state.url)
            return
        }
        val decision = BrowserRouting.navigation(url, allowlist)
        if (decision != NavigationDecision.Load) {
            webView.stopLoading()
            if (decision is NavigationDecision.OpenOutside) state.outsideUrl = decision.url
            if (webView.canGoBack()) webView.goBack()
            return
        }
        if (schemePokePending) {
            schemePokePending = false
            webView.settings.poke()
        }
        loads.started(url)
        dialogs.pageChanged()
        findFlow.pageStarted()
        // A new page starts at its top, with the bars shown.
        chrome.reset()
        state.barsCollapsed = false
        state.url = loads.address(url)
        state.loading = true
        state.certificate = null
        state.signIn = null
        applySiteSettings(url)
        updateHistory()
    }

    private fun onPageDone(url: String) {
        loads.finished(url)
        state.loading = false
        state.url = loads.address(url)
        state.title = webView.title
        state.certificate = webView.certificate?.let(CertificateInfo::of)
        state.signedIn = risk == null && signIns.forUrl(url)?.hasSession(url, CookieManager.getInstance().getCookie(url)) == true
        // At risk or for a link, nothing is filled: the student signs in by hand.
        if (opening.signsIn) siteSignIn.pageFinished(webView, url, loadedSession, lifecycleScope)
        updateHistory()
        probeTone()
        findFlow.pageLoaded()
    }

    private fun updateHistory() {
        state.canGoBack = webView.canGoBack()
        state.canGoForward = webView.canGoForward()
    }

    /** Reads how dark the page is, for the bars in Auto. */
    private fun probeTone() {
        val told = toldDark ?: false
        webView.evaluateJavascript(BrowserColors.TONE_PROBE) { result ->
            state.readTone(result, told, darkens = darkensPages)
        }
    }

    /** The zoom and desktop-site choice kept for [url]'s host, applied as the browser arrives there. */
    private fun applySiteSettings(url: String) {
        val host = url.toHttpUrlOrNull()?.host ?: return
        if (host == appliedHost) return
        appliedHost = host
        val zoom = if (risk == null) settings.zoom(host) else PageZoom.DEFAULT
        val desktop = risk == null && settings.desktopSite(host)
        state.zoom = zoom
        webView.settings.textZoom = zoom
        if (desktop != state.desktopSite) {
            state.desktopSite = desktop
            webView.settings.showAs(desktop, mobileUserAgent)
        }
    }

    private fun onLongPress(): Boolean {
        val hit = webView.hitTestResult
        when (hit.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE -> hit.extra?.let { state.linkMenuUrl = it }
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                // The hit names the image; the link around it comes back in a message.
                val handler = Handler(Looper.getMainLooper()) { message: Message ->
                    message.data.getString("url")?.takeIf { it.isNotBlank() }?.let { state.linkMenuUrl = it }
                    true
                }
                webView.requestFocusNodeHref(handler.obtainMessage())
            }
            else -> return false
        }
        return true
    }

    private fun onDownload(url: String, contentDisposition: String?, mimeType: String?, length: Long) {
        loads.downloaded(url)
        val plan = BrowserDownloadPlans.plan(
            url = url,
            contentDisposition = contentDisposition,
            mimeType = mimeType,
            contentLength = length,
            allowlist = allowlist,
            guessFileName = URLUtil::guessFileName,
            mimeOfExtension = { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) },
        )
        when (plan) {
            // The page's own session: a page from before a clearing, not yet gone, starts nothing. Off the app's own profile, it waits for Save.
            is DownloadPlan.Save -> loadedSession?.let { session -> dialogs.offerDownload(plan.copy(withCookies = risk == null, cookies = opening.downloadCookies(webView)), asks = opening.asksBeforeDownloads) { downloads.start(it, session) } }
            DownloadPlan.Refused -> Toast.makeText(this, R.string.browser_download_refused, Toast.LENGTH_SHORT).show()
            DownloadPlan.Empty -> Unit
        }
    }

    /** Puts [dialog] up, or the last one down; a screen on its way out shows none, and answers it as cancelled. */
    private fun showDialog(dialog: PageDialog?) {
        if (dialog != null && (isFinishing || isDestroyed)) dialogs.answer(dialog, confirmed = false, value = null) else state.dialog = dialog
    }

    // ── Uploads ───────────────────────────────────────────────────────────

    private fun showUpload(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams) {
        pendingUpload?.deliver?.invoke(null)
        val accept = params.acceptTypes?.toList().orEmpty()
        var answered = false
        val request = UploadRequest(
            host = state.host,
            sources = BrowserUpload.sources(accept),
            imagesOnly = BrowserUpload.wantsImagesOnly(accept),
            acceptTypes = BrowserUpload.acceptedTypes(accept),
            multiple = params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE,
            deliver = { uris ->
                // The page waits on exactly one answer.
                if (!answered) {
                    answered = true
                    callback.onReceiveValue(uris)
                }
            },
        )
        pendingUpload = request
        state.upload = request
    }

    /** What a picker gave back, as far as the page may have it; see [BrowserUpload.safePicks]. */
    private fun deliverPicks(picks: List<Uri>, cameraShot: Uri? = null) =
        deliverUpload(BrowserUpload.safePicks(picks, cameraShot, ::isForeignProvider))

    /** Whether another app serves [authority]: not one of this app's, by name or by who serves it, and not nothing. */
    private fun isForeignProvider(authority: String): Boolean {
        if (authority == packageName || authority.startsWith("$packageName.")) return false
        val owner = runCatching { packageManager.resolveContentProvider(authority, 0)?.packageName }.getOrNull()
        return owner != null && owner != packageName
    }

    private fun deliverUpload(uris: Array<Uri>?) {
        pendingUpload?.deliver?.invoke(uris)
        pendingUpload = null
        state.upload = null
    }

    private fun pickUpload(source: UploadSource) {
        val request = pendingUpload ?: return
        state.upload = null
        when (source) {
            UploadSource.PHOTOS -> {
                val media = if (request.imagesOnly) ActivityResultContracts.PickVisualMedia.ImageOnly else ActivityResultContracts.PickVisualMedia.ImageAndVideo
                if (request.multiple) pickImages.launch(PickVisualMediaRequest(media)) else pickImage.launch(PickVisualMediaRequest(media))
            }
            UploadSource.CAMERA ->
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                    launchCamera()
                } else {
                    cameraPermission.launch(Manifest.permission.CAMERA)
                }
            UploadSource.FILES -> {
                val types = BrowserUpload.documentTypes(request.acceptTypes) { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
                if (request.multiple) openDocuments.launch(types) else openDocument.launch(types)
            }
        }
    }

    private fun launchCamera() {
        val file = runCatching {
            File(cacheDir, UPLOADS_DIR).apply { mkdirs() }.let { File.createTempFile("photo_", ".jpg", it) }
        }.getOrNull()
        val uri = file?.let { runCatching { FileProvider.getUriForFile(this, fileProviderAuthority(this), it) }.getOrNull() }
        if (uri == null) {
            deliverUpload(null)
            return
        }
        cameraFile = uri
        runCatching { takePicture.launch(uri) }.onFailure { deliverUpload(null) }
    }

    // ── Back ──────────────────────────────────────────────────────────────

    private fun handleBack() {
        when {
            fullScreen.isShown -> fullScreen.leave()
            state.find != null -> actions.endFind()
            web?.canGoBack() == true -> {
                // Leaving a sign-in under way stops it: its result would load its page over this one.
                if (state.signIn != null) signInFlow.leave()
                state.error = null
                webView.goBack()
            }
            else -> finish()
        }
    }

    private fun toastBelowAndroid13(text: Int) {
        // Android 13 and later confirm a copy themselves.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private fun copyText(label: String, text: String, toast: Int) {
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        toastBelowAndroid13(toast)
    }

    /** The phone's own browser, as the app's "Open links with: System" opens a link. */
    private fun openOutside(url: String) { openLink(this, url, BrowserPreference.SYSTEM) }

    private val actions = object : BrowserActions() {
        override fun close() = finish()
        override fun back() = handleBack()
        override fun forward() {
            val web = web?.takeIf { it.canGoForward() } ?: return
            if (state.signIn != null) signInFlow.leave()
            web.goForward()
        }
        override fun reload() {
            if (state.error != null) retry() else web?.reload()
        }
        override fun stop() {
            web?.stopLoading()
            state.loading = false
        }
        override fun startFind() = findFlow.start()
        override fun find(query: String) = findFlow.type(query)
        override fun setFindMode(mode: FindMode) = findFlow.setMode(mode)
        override fun findNext(forward: Boolean) = findFlow.next(forward)
        override fun endFind() = findFlow.end()
        override fun share(url: String) {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, org.ntust.app.tigerduck.network.moodle.MoodleFileUrls.shareable(url))
            state.title?.let { send.putExtra(Intent.EXTRA_SUBJECT, it) }
            val _ = runCatching { startActivity(Intent.createChooser(send, null)) }
        }
        override fun copy(url: String) = org.ntust.app.tigerduck.network.moodle.MoodleFileUrls.shareable(url).let { copyText(it, it, R.string.browser_copied) }
        override fun openExternal(url: String) = openOutside(org.ntust.app.tigerduck.network.moodle.MoodleFileUrls.shareable(url))
        override fun opensExternally(url: String?) = url != null && !DemoSchoolPages.holds(this@InAppBrowserActivity, url)
        override fun openCurrentExternal() {
            (loads.loadingUrl ?: state.url)?.let { openOutside(org.ntust.app.tigerduck.network.moodle.MoodleFileUrls.shareable(it)) }
        }
        override fun open(url: String) {
            if (!handleNavigation(url, tapped = true)) load(url)
        }
        override fun zoomIn() = setZoom(PageZoom.zoomIn(state.zoom))
        override fun zoomOut() = setZoom(PageZoom.zoomOut(state.zoom))
        override fun zoomReset() = setZoom(PageZoom.DEFAULT)
        private fun setZoom(percent: Int) {
            if (risk != null) return
            state.zoom = percent
            web?.settings?.textZoom = percent
            state.host?.let { settings.setZoom(it, percent) }
        }
        override fun setDesktopSite(desktop: Boolean) {
            if (risk != null) return
            state.desktopSite = desktop
            state.host?.let { settings.setDesktopSite(it, desktop) }
            if (web == null) return
            webView.settings.showAs(desktop, mobileUserAgent)
            webView.reload()
        }
        override fun setAppearance(appearance: BrowserAppearance) {
            this@InAppBrowserActivity.appearance = appearance
            settings.appearance = appearance
        }
        override fun print() {
            val name = state.title?.takeIf { it.isNotBlank() } ?: state.host ?: getString(R.string.app_name)
            val printer = getSystemService(PrintManager::class.java) ?: return
            val web = web ?: return
            val _ = runCatching { printer.print(name, web.createPrintDocumentAdapter(name), null) }
        }
        override fun copyCertificate(text: String) = copyText(getString(R.string.browser_certificate_title), text, R.string.browser_copied)
        override fun cancelDownload(id: Long) = downloads.cancel(id)
        override fun deleteDownload(download: BrowserDownload) = downloads.delete(download.id)
        override fun closeDownloadCard(id: Long) = downloads.closeCard(id)
        override fun openDownload(download: BrowserDownload) {
            val uri = download.uri ?: return
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, download.mimeType).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // The app's own viewer when it can show the file, another app otherwise.
            val opened = FileViewer.open(this@InAppBrowserActivity, uri, download.mimeType, download.fileName) {
                runCatching { startActivity(view) }.isSuccess
            }
            if (opened) downloads.closeCard(download.id) else Toast.makeText(this@InAppBrowserActivity, R.string.browser_download_no_app, Toast.LENGTH_SHORT).show()
        }
        override fun retry() {
            val url = loads.loadingUrl ?: state.url ?: return
            state.error = null
            load(url)
        }
        override fun leaveFor(url: String) {
            state.outsideUrl = null
            // As the student's setting opens a link: in app, that is the links browser, signed in to nothing.
            openLink(this@InAppBrowserActivity, org.ntust.app.tigerduck.network.moodle.MoodleFileUrls.shareable(url), appState.browserPreference)
        }
        override fun stayHere() { state.outsideUrl = null }
        override fun closeLinkMenu() { state.linkMenuUrl = null }
        override fun expandBars() {
            chrome.expand()
            state.barsCollapsed = false
        }
        override fun answerDialog(dialog: PageDialog, confirmed: Boolean, value: String?) = dialogs.answer(dialog, confirmed, value)
        override fun pickUpload(source: UploadSource) = this@InAppBrowserActivity.pickUpload(source)
        override fun cancelUpload() = deliverUpload(null)
        override fun retrySignIn() = signInFlow.retry()
        override fun acceptRisk() {
            val refusal = state.riskRefusal ?: return
            if (InAppBrowser.openAtRisk(this@InAppBrowserActivity, intent, refusal, risk)) finish()
        }
    }

    // ── WebView callbacks ─────────────────────────────────────────────────

    private inner class Client : WebViewClient() {
        // A frame's navigation, its redirects included where the WebView asks about them, goes
        // unless it is a logout, which would end the SSO session the browser holds, or the school's in the
        // demo. The main frame's gesture tells a mail link the student tapped from a script's, which opens nothing.
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = if (request.isForMainFrame) {
            handleNavigation(request.url.toString(), tapped = request.hasGesture(), redirect = request.isRedirect)
        } else {
            BrowserRouting.isRefusedLogout(request.url.toString(), allowlist) || DemoSchoolPages.holds(this@InAppBrowserActivity, request.url.toString())
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            // Off the main thread. A form's POST off the allowlist is stopped here, before it is
            // sent: shouldOverrideUrlLoading is never asked about one. What no WebView callback
            // sees is a redirect (307, 308) an allowlisted site answers a POST with: the site's own
            // choice, as any script on it can send anywhere too. The allowlist decides which pages
            // this browser shows, and onPageStart stops such a page as it starts.
            val url = request.url.toString()
            if (!BrowserRouting.blocksRequest(url, request.isForMainFrame, allowlist)) {
                // So a certificate refused for it is known for the page's, before the page starts.
                if (request.isForMainFrame) loads.mainFrameRequested(url)
                return DemoBrowserPages.answer(this@InAppBrowserActivity, url, request.isForMainFrame) { view.post { loads.failed(url, BrowserError.Unreachable(request.url.host)) } }
            }
            view.post {
                when (val decision = BrowserRouting.navigation(url, allowlist)) {
                    is NavigationDecision.OpenOutside -> state.outsideUrl = decision.url
                    else -> Unit
                }
            }
            return noContent()
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) { url?.let(::onPageStart) }

        override fun onPageFinished(view: WebView, url: String?) { url?.let(::onPageDone) }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            // A page that changes its address itself (history.pushState) lands here only.
            if (url != null && BrowserRouting.navigation(url, allowlist) == NavigationDecision.Load) state.url = loads.address(url)
            updateHistory()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            state.loading = false
            loads.failed(request.url.toString(), BrowserError.Unreachable(request.url.host))
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            // Never past a bad certificate, but at risk, for the host and the leaf accepted, or at a debug build's
            // local Moodle origin, whose certificate goes unverified (MoodleSite.mayProceedPast). This is asked about
            // an image or a script too, and does not say which; the page's own is told by its address
            // (BrowserLoads.certificateFailed). The one it cannot tell is a POST's 307/308 redirect, which no callback
            // names before it starts (see shouldInterceptRequest): refused all the same, it is cancelled without the page.
            val url = error.url
            val leaf = runCatching { error.certificate?.x509Certificate?.encoded }.getOrNull()?.let(CertificateRefusal::leafOf)
            if (risk?.allows(url, leaf) == true || org.ntust.app.tigerduck.network.moodle.MoodleSite.run { mayProceedPast(url, unverifiedOrigin()) { pinManager.state.policy.setFor(it, java.time.Instant.now()) != null } }) return handler.proceed()
            handler.cancel()
            val refused = runCatching { error.certificate?.let(CertificateInfo::of) }.getOrNull()
            val refusal = if (url != null && leaf != null && InAppBrowser.riskProfiles.supported()) CertificateRefusal(url, leaf) else null
            if (loads.certificateFailed(url, url?.toHttpUrlOrNull()?.host ?: state.host, refused, refusal)) state.loading = false
        }

        override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
            // The WebView is dead with its renderer; this screen goes with it rather than take the app down.
            finish()
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            state.progress = newProgress
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            state.title = title
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) = fullScreen.show(view, callback)

        override fun onHideCustomView() = fullScreen.hide()

        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            showUpload(callback, params)
            return true
        }

        override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult): Boolean =
            pageDialog(view, PageDialog.Kind.ALERT, url, message, null) { confirmed, _ -> if (confirmed) result.confirm() else result.cancel() }

        override fun onJsConfirm(view: WebView, url: String?, message: String?, result: JsResult): Boolean =
            pageDialog(view, PageDialog.Kind.CONFIRM, url, message, null) { confirmed, _ -> if (confirmed) result.confirm() else result.cancel() }

        override fun onJsPrompt(view: WebView, url: String?, message: String?, defaultValue: String?, result: JsPromptResult): Boolean =
            pageDialog(view, PageDialog.Kind.PROMPT, url, message, defaultValue) { confirmed, value -> if (confirmed) result.confirm(value.orEmpty()) else result.cancel() }

        /** [url] is the asking frame's; the title falls back on the page's host for a frame with none. */
        private fun pageDialog(view: WebView, kind: PageDialog.Kind, url: String?, message: String?, defaultValue: String?, answer: (Boolean, String?) -> Unit): Boolean {
            dialogs.ask(PageDialog(kind, BrowserDialogs.host(frame = url, page = view.url), message.orEmpty(), defaultValue, answer))
            return true
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            // No page gets the camera, microphone or anything else through the browser.
            request.deny()
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) {
            callback?.invoke(origin, false, false)
        }
    }

    /**
     * The browser's WebView, which tells how far the page can still scroll down and how wide it is
     * laid out, and tells the bars' collapse when it changes size (as the keyboard comes or goes,
     * the page's offset moves without a scroll) and which way the student's finger moves the page.
     */
    private inner class BrowserWebView(context: Context) : WebView(context) {
        val scrollLeftBelow: Int get() = computeVerticalScrollRange() - computeVerticalScrollExtent() - computeVerticalScrollOffset()
        val contentWidth: Int get() = computeHorizontalScrollRange()

        private val touches = BrowserTouches(
            drags = BrowserDragTracker(
                touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat(),
                minFlingVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity.toFloat(),
                dragged = { down -> chrome.dragged(down) },
            ),
            cancelled = { chrome.dragCancelled() },
        )

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            super.onSizeChanged(w, h, ow, oh)
            chrome.resized()
        }

        // Only watches the touch: the WebView handles it, its click included.
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            touches.onTouch(event)
            return super.onTouchEvent(event)
        }

        // Keys, a mouse wheel and accessibility scrolls move the page with no touch: each tells the
        // bars its way first, so their scroll is the student's, not the page's own.
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.action == KeyEvent.ACTION_DOWN) keyScrollsDown(event.keyCode, event.isShiftPressed)?.let(chrome::dragged)
            return super.dispatchKeyEvent(event)
        }

        override fun onGenericMotionEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_SCROLL) {
                wheelScrollsDown(event.getAxisValue(MotionEvent.AXIS_VSCROLL))?.let(chrome::dragged)
            }
            return super.onGenericMotionEvent(event)
        }

        override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
            accessibilityScrollsDown(action)?.let(chrome::dragged)
            return super.performAccessibilityAction(action, arguments)
        }

        /** The WebView's provider, wrapped once: its virtual nodes are where TalkBack's scrolls go. */
        private var scrollTelling: ScrollTellingProvider? = null

        override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider? {
            val provider = super.getAccessibilityNodeProvider() ?: return null
            scrollTelling?.takeIf { it.delegate === provider }?.let { return it }
            return ScrollTellingProvider(provider, dragged = chrome::dragged, refused = chrome::dragCancelled)
                .also { scrollTelling = it }
        }
    }

    companion object {
        /** How a page follows a new color scheme; spike 1 found the loaded page switches live. */
        val SCHEME_FOLLOW = PageSchemeFollow.LIVE

        /** Camera shots for uploads, under the cache; cleared with the browser's data. */
        const val UPLOADS_DIR = "browser_uploads"
    }
}
