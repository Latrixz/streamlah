@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
package com.streamlah

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.*
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import platform.CoreGraphics.CGRectMake
import platform.Foundation.*
import platform.WebKit.*
import platform.darwin.NSObject
import kotlin.coroutines.resume

/**
 * A website shown to the person ([SiteBrowser]) in an iPhone's web view: ads' servers never asked (WebKit's content rules),
 * pop-ups not opened, the page not sent to another site unless the person pressed a link to it.
 */
internal class IosSiteView(start: String, popups: Boolean) : SiteView(start, popups) {
    private val told = object : NSObject(), WKScriptMessageHandlerProtocol {
        override fun userContentController(userContentController: WKUserContentController, didReceiveScriptMessage: WKScriptMessage) {
            val a = didReceiveScriptMessage.body as? List<*> ?: return
            val u = a.getOrNull(0)?.toString() ?: return
            if (u.startsWith(SHIELD)) u.removePrefix(SHIELD).let { k -> if (k.startsWith("popup:")) stoppedAt(BlockKind.Popup, k.removePrefix("popup:")) else if (k.startsWith("ad:")) stopped(BlockKind.Request, hostIn(k.removePrefix("ad:")).orEmpty()) }
            else asked(u)
        }
    }
    /** The link being gone to says it is a download. */
    private var keeping = false
    /** When the app itself was asked to go somewhere (an address typed, Open anyway), until that page comes: the redirects from there are let through. */
    private var asked: kotlin.time.TimeMark? = null
    private fun askedNow() = asked?.let { it.elapsedNow().inWholeSeconds < 15 } == true
    private val goes = object : NSObject(), WKNavigationDelegateProtocol, WKUIDelegateProtocol {
        override fun webView(webView: WKWebView, decidePolicyForNavigationAction: WKNavigationAction, decisionHandler: (WKNavigationActionPolicy) -> Unit) {
            val a = decidePolicyForNavigationAction
            val u = a.request.URL?.absoluteString.orEmpty()
            val scheme = a.request.URL?.scheme?.lowercase()
            if (scheme != "http" && scheme != "https" && scheme != "about" && scheme != "blob" && scheme != "data") return decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
            val main = a.targetFrame?.mainFrame ?: true
            val host = a.request.URL?.host.orEmpty()
            if (main && siteOf(u) != siteOf(webView.URL?.absoluteString ?: at)) {
                val pressed = a.navigationType == WKNavigationTypeLinkActivated || a.navigationType == WKNavigationTypeBackForward || a.navigationType == WKNavigationTypeReload
                if ((!FilterLists.offOn(webView.URL?.absoluteString ?: at) && (AdShield.blocks(host) || FilterLists.now?.refusesPage(host) == true)) || (StrictSites.on(webView.URL?.absoluteString ?: at) && !pressed && !askedNow() && !this@IosSiteView.popups)) { stoppedAt(BlockKind.Jump, u); return decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyCancel) }
            }
            // A link that says it is a download (its `download` attribute): what it leads to is a file to keep, not a page to go to.
            if (main || a.shouldPerformDownload) keeping = a.shouldPerformDownload
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
        }
        // A file a link leads to (a site's own Download, a link to a .mkv): the web view does nothing with it by itself, or plays it in the
        // page's place. A video's or a song's is offered in the card, as on Android, the page staying as it was.
        override fun webView(webView: WKWebView, decidePolicyForNavigationResponse: WKNavigationResponse, decisionHandler: (WKNavigationResponsePolicy) -> Unit) {
            val r = decidePolicyForNavigationResponse; val f = r.response
            val shown = r.canShowMIMEType
            val kept = keeping || (f as? NSHTTPURLResponse)?.valueForHTTPHeaderField("Content-Disposition")?.trim()?.startsWith("attachment", true) == true
            keeping = false
            val offered = (kept || !shown || r.forMainFrame) && fileAt(f.URL?.absoluteString.orEmpty(), f.MIMEType, f.suggestedFilename)
            if (offered && (kept || !shown) || !shown) { loaded(true); return decisionHandler(WKNavigationResponsePolicy.WKNavigationResponsePolicyCancel) }
            decisionHandler(WKNavigationResponsePolicy.WKNavigationResponsePolicyAllow)
        }
        @ObjCSignatureOverride override fun webView(webView: WKWebView, didStartProvisionalNavigation: WKNavigation?) { loaded(false) }
        @ObjCSignatureOverride override fun webView(webView: WKWebView, didCommitNavigation: WKNavigation?) { asked = null }
        @ObjCSignatureOverride override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) { loaded(true); webView.URL?.absoluteString?.let { went(it) }; webView.title?.let { named(it) } }
        override fun webViewWebContentProcessDidTerminate(webView: WKWebView) { webView.reload() }
        // Pop-ups: never a window of their own. Where the person let them through, they open here.
        override fun webView(webView: WKWebView, createWebViewWithConfiguration: WKWebViewConfiguration, forNavigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures): WKWebView? {
            val u = forNavigationAction.request.URL
            if (this@IosSiteView.popups && u != null && !AdShield.blocks(u.host.orEmpty())) webView.loadRequest(forNavigationAction.request)
            else stoppedAt(BlockKind.Popup, u?.absoluteString.orEmpty())
            return null
        }
    }
    private val page: WKWebView

    init {
        val c = WKWebViewConfiguration().apply {
            allowsInlineMediaPlayback = true
            // Inside a private space: a store kept only in memory, apart from the person's, let go when the space locks.
            if (PrivatePages.on) websiteDataStore = privateStore()
            userContentController.addScriptMessageHandler(told, "sl")
            userContentController.addUserScript(WKUserScript(watchScript("webkit.messageHandlers.sl.postMessage([u, m]);"), WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart, false))
            userContentController.addUserScript(WKUserScript(AdShield.script(TELL, popups), WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart, false))
            if (!FilterLists.offOn(start)) { adRules(userContentController); filterRules(userContentController) }
        }
        page = WKWebView(CGRectMake(0.0, 0.0, 390.0, 760.0), c).apply { navigationDelegate = goes; UIDelegate = goes; allowsBackForwardNavigationGestures = true }
        // Looked inside from a Mac's Safari, where the person let pages be (iOS 16.4 and on).
        if (PagesInspected.on && page.respondsToSelector(platform.objc.sel_registerName("setInspectable:"))) page.setInspectable(true)
        go(start)
    }

    @Composable
    override fun Page(modifier: Modifier, toBar: () -> Unit) { UIKitView({ page }, modifier) }
    override fun focusPage() {}
    override fun back(): Boolean = if (page.canGoBack) { page.goBack(); true } else false
    override fun forward(): Boolean = if (page.canGoForward) { page.goForward(); true } else false
    override fun reload() { page.reload() }
    override fun evalQuietly(script: String) { page.evaluateJavaScript(script, null) }
    // Turned: the page's script fits it again, and the page's own zoom goes back to its least.
    override fun turned() { super.turned(); page.scrollView.setZoomScale(page.scrollView.minimumZoomScale, false) }
    override fun go(url: String) { NSURL.URLWithString(url)?.let { asked = kotlin.time.TimeSource.Monotonic.markNow(); page.loadRequest(NSURLRequest.requestWithURL(it)) } }
    override fun pause() { page.evaluateJavaScript("document.querySelectorAll('video,audio').forEach(function(v){try{v.pause()}catch(e){}})", null) }
    override fun resume() {}
    override fun close() {
        page.stopLoading(); page.configuration.userContentController.removeScriptMessageHandlerForName("sl")
        page.navigationDelegate = null; page.UIDelegate = null; page.removeFromSuperview()
    }
    /** Its servers' rules: taken away on a site the person let ads on, given again on another. */
    private var shielded = !FilterLists.offOn(start)
    override fun shield(on: Boolean) {
        if (on == shielded) return
        shielded = on
        val c = page.configuration.userContentController
        if (on) { adRules(c); filterRules(c) } else c.removeAllContentRuleLists()
        scripts(c, popups)
    }
    /** The scripts of its pages, put in again as what they say changes (pop-ups, the sites the person let ads on). */
    private fun scripts(c: WKUserContentController, popups: Boolean) {
        c.removeAllUserScripts()
        c.addUserScript(WKUserScript(watchScript("webkit.messageHandlers.sl.postMessage([u, m]);"), WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart, false))
        c.addUserScript(WKUserScript(AdShield.script(TELL, popups), WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart, false))
    }
    override fun allowPopups(on: Boolean) {
        super.allowPopups(on)
        val c = page.configuration.userContentController
        scripts(c, on)
        page.reload()
    }
    override suspend fun eval(script: String): String? = withTimeoutOrNull(8000) { suspendCancellableCoroutine { go -> page.evaluateJavaScript(script) { r, _ -> if (go.isActive) go.resume(when (r) {
        null -> "null"
        else -> runCatching { NSJSONSerialization.dataWithJSONObject(r, NSJSONWritingFragmentsAllowed, null)?.toBytes()?.decodeToString() }.getOrNull()
    }) } } }
    override suspend fun cookies(url: String): Map<String, String> {
        val host = NSURL.URLWithString(url)?.host?.lowercase().orEmpty()
        return suspendCancellableCoroutine { go -> page.configuration.websiteDataStore.httpCookieStore.getAllCookies { all -> go.resume(all.orEmpty().mapNotNull { it as? NSHTTPCookie }.filter { c -> val d = c.domain.lowercase().removePrefix("."); host == d || host.endsWith(".$d") }.associate { it.name to it.value }) } }
    }
    override fun useAgent(agent: String) { page.customUserAgent = agent }
    override suspend fun agent() = eval("navigator.userAgent")?.trim('"')?.replace("\\/", "/") ?: AGENT

    companion object {
        private const val SHIELD = "slshield:"
        const val TELL = "webkit.messageHandlers.sl.postMessage(['slshield:' + k + ':' + u, 'GET']);"
    }
}

/** A private space's websites' store: in memory only, one for all its pages while it is open. */
private var privateData: platform.WebKit.WKWebsiteDataStore? = null
private fun privateStore(): platform.WebKit.WKWebsiteDataStore = privateData ?: platform.WebKit.WKWebsiteDataStore.nonPersistentDataStore().also { privateData = it; PrivatePages.onForget("ios") { privateData = null } }
