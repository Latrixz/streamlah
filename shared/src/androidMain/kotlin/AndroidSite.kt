package com.streamlah

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.KeyEvent
import android.view.ViewGroup
import android.webkit.*
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * A website shown to the person ([SiteBrowser]) in the system's web view: ads' servers never asked, pop-ups not opened,
 * the page not sent to another site unless the person pressed a link to it; a remote moves a pointer over it ([Browser.Pointer]).
 */
@SuppressLint("SetJavaScriptEnabled")
internal class AndroidSiteView(activity: Activity, start: String, popups: Boolean) : SiteView(start, popups) {
    private val main = Handler(Looper.getMainLooper())
    /** Inside a private space: a WebView profile of its own (WebView 110 and later), its cookies and storage apart from the person's. */
    private val privately = PrivatePages.on && androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.MULTI_PROFILE)
    // The profile is set before anything else is asked of the page, as WebView wants.
    private val page = WebView(activity).also { if (privately) runCatching { androidx.webkit.WebViewCompat.setProfile(it, PRIVATE) } }
    private val jar: CookieManager get() = if (privately) runCatching { androidx.webkit.ProfileStore.getInstance().getOrCreateProfile(PRIVATE).cookieManager }.getOrNull() ?: CookieManager.getInstance() else CookieManager.getInstance()
    private val ring = Browser.Pointer(activity, page)
    private var toBar: () -> Unit = {}
    private val tv = activity.packageManager.hasSystemFeature("android.software.leanback") || !activity.packageManager.hasSystemFeature("android.hardware.touchscreen")
    /** When a link the person pressed (or the page went somewhere on its own) led to another site, lately: its redirects are let through. */
    private var jumpedAt = 0L
    /** When the app itself was asked to go somewhere (an address typed, Open anyway): the redirects from there are let through, a slow one's too. */
    private var askedAt = 0L
    private var script: androidx.webkit.ScriptHandler? = null

    private val holder = object : FrameLayout(activity) {
        override fun dispatchKeyEvent(e: KeyEvent): Boolean {
            when (e.keyCode) {
                KeyEvent.KEYCODE_BACK -> return false
                KeyEvent.KEYCODE_MENU -> { if (e.action == KeyEvent.ACTION_UP) toBar(); return true }
                KeyEvent.KEYCODE_DPAD_UP -> if (e.action == KeyEvent.ACTION_DOWN && ring.at < 30 * resources.displayMetrics.density && !page.canScrollVertically(-1)) { toBar(); return true }
            }
            // Typing into the page's box (its search): the keys are the box's.
            if (e.keyCode !in setOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER)) return super.dispatchKeyEvent(e)
            return ring.key(e) || super.dispatchKeyEvent(e)
        }
    }

    /** What the shield's script in the page says it stopped. */
    private val said = object {
        @JavascriptInterface fun said(kind: String, u: String) { main.post { if (kind == "popup") stoppedAt(BlockKind.Popup, u) else if (kind == "ad") stopped(BlockKind.Request, hostIn(u).orEmpty()) } }
    }

    init {
        page.settings.javaScriptEnabled = true; page.settings.domStorageEnabled = true
        page.plainly()
        page.settings.mediaPlaybackRequiresUserGesture = true
        page.settings.allowFileAccess = false; page.settings.allowContentAccess = false; page.settings.setGeolocationEnabled(false)
        page.settings.setSupportMultipleWindows(!popups)
        page.settings.javaScriptCanOpenWindowsAutomatically = false
        jar.setAcceptThirdPartyCookies(page, true)
        // Let go when the space locks: what its pages kept, gone (the profile stays, empty, for the next time).
        if (privately) PrivatePages.onForget("android") { main.post { runCatching { androidx.webkit.ProfileStore.getInstance().getProfile(PRIVATE)?.let { p -> p.cookieManager.removeAllCookies(null); p.webStorage.deleteAllData() } } } }
        page.addJavascriptInterface(said, "__slShieldTell")
        put()
        page.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(v: WebView, t: String?) { t?.let { named(it) } }
            override fun onProgressChanged(v: WebView, p: Int) { loaded(p >= 100) }
            override fun onPermissionRequest(r: PermissionRequest) = r.deny()
            // Pop-ups: never a window of their own. Where the person let them through, they open here.
            override fun onCreateWindow(v: WebView, dialog: Boolean, user: Boolean, m: Message?): Boolean {
                if (!this@AndroidSiteView.popups) { stopped(BlockKind.Popup, ""); return false }
                return false
            }
            override fun onJsAlert(v: WebView?, u: String?, m: String?, r: JsResult) = true.also { r.cancel() }
            override fun onJsConfirm(v: WebView?, u: String?, m: String?, r: JsResult) = true.also { r.cancel() }
        }
        page.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val u = r.url.toString()
                if (r.url.scheme !in setOf("http", "https")) return true
                if (!r.isForMainFrame) return false
                val host = r.url.host.orEmpty()
                // A press on the site's own link counts too: a search's result goes through its own server first (Google's "/url?…",
                // Neko's report), which sends it on to the site pressed.
                if (siteOf(u) == siteOf(v.url ?: at)) { if (r.hasGesture()) jumpedAt = android.os.SystemClock.elapsedRealtime(); return false }
                // Off to another site: an ad's server never; one the page sends itself to, only where the person pressed a link to it.
                val now = android.os.SystemClock.elapsedRealtime()
                if ((!FilterLists.offOn(v.url ?: at) && (AdShield.blocks(host) || FilterLists.now?.refusesPage(host) == true)) || (StrictSites.on(v.url ?: at) && !r.hasGesture() && !(r.isRedirect && (now - jumpedAt < 4000 || askedAt > 0 && now - askedAt < 15_000)) && !this@AndroidSiteView.popups)) { stoppedAt(BlockKind.Jump, u); return true }
                jumpedAt = now
                return false
            }
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                val u = r.url.toString(); val host = r.url.host.orEmpty()
                // The lists' servers too (EasyList's, EasyPrivacy's), as an ad blocker refuses them; their $third-party ones only from another site's page.
                // None on a site the person let ads on; nor the page itself, which shouldOverrideUrlLoading answers for: an address typed came up blank.
                if (!r.isForMainFrame && !FilterLists.offOn(at) && (AdShield.blocks(host) || AdShield.shaped(u, at) || FilterLists.now?.refuses(host, at) == true)) { main.post { stopped(BlockKind.Request, host) }; return refused() }
                // As the page asks for it: a video's server may let in only the player's own site.
                val by = r.requestHeaders?.entries?.firstOrNull { it.key.equals("Referer", true) }?.value
                main.post { asked(u, by) }
                return null
            }
            override fun onPageStarted(v: WebView, u: String, icon: android.graphics.Bitmap?) { went(u); loaded(false) }
            override fun doUpdateVisitedHistory(v: WebView, u: String, reload: Boolean) { went(u) }
            override fun onPageFinished(v: WebView, u: String) { askedAt = 0; loaded(true); if (script == null) v.evaluateJavascript(AdShield.script(TELL, this@AndroidSiteView.popups), null) }
            override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean { (v.parent as? ViewGroup)?.removeView(v); return true }
        }
        // A touch on the page: what the Browser has open over it (the Downloads key's drawer) closes, as a touch outside it would.
        // A download link pressed (a file host's "Download", a link to a .mkv): WebView does nothing with it by itself. A video's is
        // offered as a video the page played is, to play in Streamlah or download (Neko's report).
        page.setDownloadListener { u, _, disposition, mime, _ ->
            val name = runCatching { android.webkit.URLUtil.guessFileName(u, disposition, mime) }.getOrNull()
            // A song's file (a site's MP3 to download) is offered as a song, into Music.
            main.post { fileAt(u, mime, name) }
        }
        page.setOnTouchListener { _, e -> if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) pressedPage(); false }
        holder.addView(page, FrameLayout.LayoutParams(-1, -1))
        holder.addView(ring, FrameLayout.LayoutParams(-1, -1))
        holder.isFocusable = true; holder.isFocusableInTouchMode = false
        // Its first page once WebView goes where the app's requests go (ByeDPI's proxy, where it runs): a few seconds at most.
        var began = false
        val begin = { main.post { if (!began) { began = true; go(start) } } }
        shared?.tell { begin() } ?: begin()
        main.postDelayed({ begin() }, 3000)
    }

    /** The shield's script, in the page and each of its frames as they begin. */
    private fun put() {
        script?.remove(); script = null
        if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT))
            script = runCatching { androidx.webkit.WebViewCompat.addDocumentStartJavaScript(page, AdShield.script(TELL, popups), setOf("*")) }.getOrNull()
    }

    /** The script has the sites the person let ads on: put in again as they change. */
    override fun shield(on: Boolean) = put()

    override val pointer get() = tv

    @Composable
    override fun Page(modifier: Modifier, toBar: () -> Unit) {
        this.toBar = toBar
        AndroidView({ (holder.parent as? ViewGroup)?.removeView(holder); holder }, modifier)
    }
    override fun focusPage() { holder.requestFocus() }
    override fun back(): Boolean = if (page.canGoBack()) { page.goBack(); true } else false
    override fun forward(): Boolean = if (page.canGoForward()) { page.goForward(); true } else false
    override fun reload() = page.reload()
    override fun evalQuietly(script: String) { page.evaluateJavascript(script, null) }
    // Turned: the page's script fits it again, and WebView's own zoom goes back out (at most a few steps).
    override fun turned() { super.turned(); main.postDelayed({ var n = 0; while (n++ < 12 && page.zoomOut()) Unit }, 120) }
    override fun go(url: String) { askedAt = android.os.SystemClock.elapsedRealtime(); page.loadUrl(url) }
    override fun pause() { page.evaluateJavascript("document.querySelectorAll('video,audio').forEach(function(v){try{v.pause()}catch(e){}})", null); page.onPause() }
    override fun resume() { page.onResume() }
    override fun close() { runCatching { (holder.parent as? ViewGroup)?.removeView(holder); page.stopLoading(); page.destroy() } }
    override fun allowPopups(on: Boolean) {
        super.allowPopups(on)
        page.settings.setSupportMultipleWindows(!on)
        put(); page.reload()
    }
    override suspend fun eval(script: String): String? = withTimeoutOrNull(8000) { suspendCancellableCoroutine { c -> main.post { runCatching { page.evaluateJavascript(script) { if (c.isActive) c.resume(it) } }.onFailure { if (c.isActive) c.resume(null) } } } }
    override suspend fun cookies(url: String) = jar.getCookie(url).orEmpty().split(';').mapNotNull { p -> p.indexOf('=').takeIf { it > 0 }?.let { p.substring(0, it).trim() to p.substring(it + 1).trim() } }.toMap()
    override suspend fun agent(): String = page.settings.userAgentString
    override fun useAgent(agent: String) { page.settings.userAgentString = agent }

    companion object { const val TELL = "if (window.__slShieldTell) __slShieldTell.said(k, u);" }
}

/**
 * An ad's request refused, as by Chrome's ad blockers: what asked is told it failed. An empty answer in its place told the page the
 * server was there, and ad blocker tests said that nothing was blocked; only an answer that breaks off as it is read fails in WebView.
 */
internal fun refused() = WebResourceResponse("text/plain", "utf-8", object : java.io.InputStream() {
    override fun read(): Int = throw NotAsked
    override fun read(b: ByteArray, off: Int, len: Int): Int = throw NotAsked
    override fun available(): Int = throw NotAsked
})
/** One, without a trace: WebView writes each to the device's log, where a page's dozens would push out what a report needs. */
private object NotAsked : java.io.IOException("An ad's server, not asked") {
    override fun fillInStackTrace(): Throwable = this
    private fun readResolve(): Any = NotAsked
}

/** The WebView profile of a private space's websites. */
private const val PRIVATE = "streamlah-private"
