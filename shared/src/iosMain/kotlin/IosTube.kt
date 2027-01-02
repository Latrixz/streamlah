@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
package com.streamlah

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.*
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import platform.CoreGraphics.CGRectMake
import platform.Foundation.*
import platform.WebKit.*
import platform.darwin.NSObject

/** YouTube's player in an iPhone's web view; its full screen is the phone's own. */
internal class IosTube(start: String, private val headers: Map<String, String>) : TubePlayer {
    override var gone by mutableStateOf(false); private set
    override var onLink: ((String?) -> Unit)? = null
    private val goes = object : NSObject(), WKNavigationDelegateProtocol, WKUIDelegateProtocol {
        override fun webView(webView: WKWebView, decidePolicyForNavigationAction: WKNavigationAction, decisionHandler: (WKNavigationActionPolicy) -> Unit) {
            val a = decidePolicyForNavigationAction
            // A link pressed in it goes to YouTube, never in the panel.
            if (a.navigationType == WKNavigationTypeLinkActivated && a.targetFrame?.mainFrame != false) { decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyCancel); onLink?.invoke(a.request.URL?.absoluteString) }
            else decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
        }
        override fun webViewWebContentProcessDidTerminate(webView: WKWebView) { gone = true }
        override fun webView(webView: WKWebView, createWebViewWithConfiguration: WKWebViewConfiguration, forNavigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures): WKWebView? { onLink?.invoke(forNavigationAction.request.URL?.absoluteString); return null }
    }
    private val page = WKWebView(CGRectMake(0.0, 0.0, 390.0, 220.0), WKWebViewConfiguration().apply {
        allowsInlineMediaPlayback = true
        mediaTypesRequiringUserActionForPlayback = WKAudiovisualMediaTypeNone
        if (PrivatePages.on) websiteDataStore = WKWebsiteDataStore.nonPersistentDataStore()
    }).apply { navigationDelegate = goes; UIDelegate = goes; opaque = false; backgroundColor = platform.UIKit.UIColor.blackColor; scrollView.scrollEnabled = false }
    init { go(start) }
    override suspend fun ask(script: String): String? = withTimeoutOrNull(4_000) { suspendCancellableCoroutine { go -> page.evaluateJavaScript(script) { r, _ -> if (go.isActive) go.resumeWith(Result.success(r?.toString())) } } }
    @Composable override fun Page(modifier: Modifier) { UIKitView({ page }, modifier) }
    override fun go(url: String) { NSURL.URLWithString(url)?.let { u -> page.loadRequest(NSMutableURLRequest.requestWithURL(u).apply { headers.forEach { (k, v) -> setValue(v, forHTTPHeaderField = k) } }) } }
    override fun close() { onLink = null; page.stopLoading(); page.loadHTMLString("", null); page.navigationDelegate = null; page.UIDelegate = null; page.removeFromSuperview() }
}
