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
            if (u.startsWith(SHIELD)) u.removePrefix(SHIELD).let { k -> if (k.startsWith("popup:")) stopped(BlockKind.Popup, hostIn(k.removePrefix("popup:")).orEmpty()) else if (k.startsWith("ad:")) stopped(BlockKind.Request, hostIn(k.removePrefix("ad:")).orEmpty()) }
            else asked(u)
        }
    }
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
                if (AdShield.blocks(host) || FilterLists.now?.refuses(host, webView.URL?.absoluteString) == true || (!pressed && !this@IosSiteView.popups)) { stopped(BlockKind.Jump, host); return decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyCancel) }
            }
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
        }
        @ObjCSignatureOverride override fun webView(webView: WKWebView, didStartProvisionalNavigation: WKNavigation?) { loaded(false) }
        @ObjCSignatureOverride override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) { loaded(true); webView.URL?.absoluteString?.let { went(it) }; webView.title?.let { named(it) } }
        override fun webViewWebContentProcessDidTerminate(webView: WKWebView) { webView.reload() }
        // Pop-ups: never a window of their own. Where the person let them through, they open here.
        override fun webView(webView: WKWebView, createWebViewWithConfiguration: WKWebViewConfiguration, forNavigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures): WKWebView? {
            val u = forNavigationAction.request.URL
            if (this@IosSiteView.popups && u != null && !AdShield.blocks(u.host.orEmpty())) webView.loadRequest(forNavigationAction.request)
            else stopped(BlockKind.Popup, u?.host.orEmpty())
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
            adRules(userContentController)
            filterRules(userContentController)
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
    override fun go(url: String) { NSURL.URLWithString(url)?.let { page.loadRequest(NSURLRequest.requestWithURL(it)) } }
    override fun pause() { page.evaluateJavaScript("document.querySelectorAll('video,audio').forEach(function(v){try{v.pause()}catch(e){}})", null) }
    override fun resume() {}
    override fun close() {
        page.stopLoading(); page.configuration.userContentController.removeScriptMessageHandlerForName("sl")
        page.navigationDelegate = null; page.UIDelegate = null; page.removeFromSuperview()
    }
    override fun allowPopups(on: Boolean) {
        super.allowPopups(on)
        val c = page.configuration.userContentController
        c.removeAllUserScripts()
        c.addUserScript(WKUserScript(watchScript("webkit.messageHandlers.sl.postMessage([u, m]);"), WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart, false))
        c.addUserScript(WKUserScript(AdShield.script(TELL, on), WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart, false))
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
    override suspend fun agent() = eval("navigator.userAgent")?.trim('"')?.replace("\\/", "/") ?: AGENT

    companion object {
        private const val SHIELD = "slshield:"
        const val TELL = "webkit.messageHandlers.sl.postMessage(['slshield:' + k + ':' + u, 'GET']);"
    }
}

/** A private space's websites' store: in memory only, one for all its pages while it is open. */
private var privateData: platform.WebKit.WKWebsiteDataStore? = null
private fun privateStore(): platform.WebKit.WKWebsiteDataStore = privateData ?: platform.WebKit.WKWebsiteDataStore.nonPersistentDataStore().also { privateData = it; PrivatePages.onForget("ios") { privateData = null } }
