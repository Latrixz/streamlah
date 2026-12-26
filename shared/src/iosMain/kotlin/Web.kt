@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
package com.streamlah

import kotlinx.cinterop.*
import kotlinx.coroutines.*
import platform.CoreGraphics.CGRectMake
import platform.Foundation.*
import platform.UIKit.*
import platform.WebKit.*
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import kotlin.coroutines.resume

internal fun topController(): UIViewController? {
    val scene = UIApplication.sharedApplication.connectedScenes.firstOrNull { it is UIWindowScene } as? UIWindowScene
    var c = scene?.windows?.firstNotNullOfOrNull { (it as? UIWindow)?.takeIf { w -> w.keyWindow }?.rootViewController } ?: return null
    while (true) c = c.presentedViewController ?: return c
}

internal class IosPage(extra: String? = null, plays: Boolean = false, filtered: Boolean = false) : WebPage {
    override var stopAt: String? = null
    override var onGo: ((String) -> Unit)? = null
    override var onAsk: ((String, String) -> Unit)? = null
    override var onShut: (() -> Unit)? = null
    private val told = object : NSObject(), WKScriptMessageHandlerProtocol {
        override fun userContentController(userContentController: WKUserContentController, didReceiveScriptMessage: WKScriptMessage) { val a = didReceiveScriptMessage.body as? List<*> ?: return; onAsk?.invoke(a.getOrNull(0).toString(), a.getOrNull(1)?.toString() ?: "GET") }
    }
    private val goes = object : NSObject(), WKNavigationDelegateProtocol {
        override fun webView(webView: WKWebView, decidePolicyForNavigationAction: WKNavigationAction, decisionHandler: (WKNavigationActionPolicy) -> Unit) {
            val u = decidePolicyForNavigationAction.request.URL?.absoluteString.orEmpty()
            onGo?.invoke(u)
            val stop = stopAt?.let { under(u, it) } == true || !(u.startsWith("http") || u.startsWith("about:") || u.startsWith("blob:") || u.startsWith("data:") || u.startsWith(PAGE_SCHEME + ":"))
            decisionHandler(if (stop) WKNavigationActionPolicy.WKNavigationActionPolicyCancel else WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
        }
        override fun webViewWebContentProcessDidTerminate(webView: WKWebView) { onShut?.invoke() }
    }
    private val view: WKWebView
    private var shown: UIViewController? = null
    init {
        val c = WKWebViewConfiguration().apply {
            allowsInlineMediaPlayback = true; mediaTypesRequiringUserActionForPlayback = if (plays) WKAudiovisualMediaTypeNone else WKAudiovisualMediaTypeAll
            userContentController.addScriptMessageHandler(told, "sl")
            setURLSchemeHandler(pageScheme, PAGE_SCHEME)
            userContentController.addUserScript(WKUserScript(watchScript("webkit.messageHandlers.sl.postMessage([u, m]);"), WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart, false))
            if (extra != null) { userContentController.addUserScript(WKUserScript(extra, WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart, false)); adRules(userContentController) }
            if (filtered) filterRules(userContentController)
        }
        view = WKWebView(CGRectMake(0.0, 0.0, 390.0, 760.0), c).apply { navigationDelegate = goes; alpha = .01 }
        // Beneath the app: it draws and runs as a page in view does.
        (UIApplication.sharedApplication.connectedScenes.firstOrNull { it is UIWindowScene } as? UIWindowScene)?.windows?.firstNotNullOfOrNull { it as? UIWindow }?.insertSubview(view, 0)
    }
    override fun load(url: String, headers: Map<String, String>) { val u = NSURL.URLWithString(url) ?: return; view.loadRequest(NSMutableURLRequest.requestWithURL(u).apply { headers.forEach { (k, v) -> setValue(v, forHTTPHeaderField = k) } }) }
    override suspend fun eval(script: String): String? = withTimeoutOrNull(8000) { suspendCancellableCoroutine { go -> view.evaluateJavaScript(script) { r, _ -> if (go.isActive) go.resume(when (r) {
        null -> "null"
        else -> runCatching { NSJSONSerialization.dataWithJSONObject(r, NSJSONWritingFragmentsAllowed, null)?.toBytes()?.decodeToString() }.getOrNull()
    }) } } }
    override suspend fun cookies(url: String): Map<String, String> {
        val host = NSURL.URLWithString(url)?.host?.lowercase().orEmpty()
        return suspendCancellableCoroutine { go -> view.configuration.websiteDataStore.httpCookieStore.getAllCookies { all -> go.resume(all.orEmpty().mapNotNull { it as? NSHTTPCookie }.filter { c -> val d = c.domain.lowercase().removePrefix("."); host == d || host.endsWith(".$d") }.associate { it.name to it.value }) } }
    }
    override suspend fun agent() = eval("navigator.userAgent")?.trim('"')?.replace("\\/", "/") ?: AGENT
    override fun agent(name: String) { view.customUserAgent = name }
    private val shutter = object : NSObject(), UIAdaptivePresentationControllerDelegateProtocol { override fun presentationControllerDidDismiss(presentationController: UIPresentationController) { onShut?.invoke() } }
    // Closed by the person: it goes from the screen at once, whatever waits on it is told.
    private val doneAction = Action { shown?.dismissViewControllerAnimated(true, null); shown = null; onShut?.invoke() }
    override fun show(title: String, inside: Boolean) = present(title, false)
    override fun showWhole(title: String) = present(title, true)
    private fun present(title: String, whole: Boolean) {
        view.removeFromSuperview(); view.alpha = 1.0
        val c = UIViewController().apply { setTitle(title); setView(this@IosPage.view); navigationItem.rightBarButtonItem = UIBarButtonItem(UIBarButtonSystemItem.UIBarButtonSystemItemClose, doneAction, NSSelectorFromString("go")) }
        val n = UINavigationController(c)
        // A game's: the whole screen, not a sheet a swipe down would close mid-game. Before its presentation controller is
        // asked for, which settles how it is shown.
        if (whole) n.modalPresentationStyle = UIModalPresentationFullScreen
        // Its bar solid, the page below it: a game's own buttons at its top stay clear of the close button.
        if (whole) n.navigationBar.translucent = false
        n.presentationController?.delegate = shutter
        shown = n; topController()?.presentViewController(n, true, null)
    }
    override fun close() {
        view.stopLoading(); view.configuration.userContentController.removeScriptMessageHandlerForName("sl"); view.navigationDelegate = null
        shown?.dismissViewControllerAnimated(true, null); shown = null; view.removeFromSuperview()
    }
}
internal class Action(private val f: () -> Unit) : NSObject() { @ObjCAction fun go() = f() }

/**
 * Extensions' own pages (a game they unpacked into their files), served to their web views as `streamlah-page://<name>/…`,
 * as WebKit loads no file's page here: the folder's files, each HTML page with its bridge first, and the bridge's calls
 * (posted to `__sl`) answered by what the extension says.
 */
internal class PageScheme : NSObject(), WKURLSchemeHandlerProtocol {
    class Served(val folder: String, val bridge: String, val call: suspend (String) -> String)
    val served = HashMap<String, Served>()
    /** Tasks WebKit has let go of: never answered after (WebKit would throw). */
    private val stopped = HashSet<WKURLSchemeTaskProtocol>()
    private val scope = MainScope()

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, startURLSchemeTask: WKURLSchemeTaskProtocol) {
        val task = startURLSchemeTask
        val url = task.request.URL ?: return answer(task, null, 400, "", ByteArray(0))
        val s = served[url.host.orEmpty()] ?: return answer(task, url, 404, "", ByteArray(0))
        val rest = url.path.orEmpty().removePrefix("/").ifEmpty { "index.html" }
        if (rest == "__sl") {
            val body = (task.request.HTTPBody?.toBytes() ?: task.request.HTTPBodyStream?.let(::readAll) ?: ByteArray(0)).decodeToString()
            scope.launch {
                val said = try { withContext(Dispatchers.Default) { s.call(body) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { "{}" }
                answer(task, url, 200, "application/json; charset=utf-8", said.encodeToByteArray())
            }
            return
        }
        val folder = (NSURL.fileURLWithPath(s.folder).URLByStandardizingPath?.path ?: s.folder).trimEnd('/')
        val path = NSURL.fileURLWithPath("$folder/$rest").URLByStandardizingPath?.path.orEmpty()
        val data = if (path.startsWith("$folder/")) NSData.dataWithContentsOfFile(path) else null
        if (data == null) return answer(task, url, 404, "", ByteArray(0))
        val type = pageType(path)
        val bytes = data.toBytes().let { if (type.startsWith("text/html")) withBridge(it.decodeToString(), s.bridge, "/__sl").encodeToByteArray() else it }
        answer(task, url, 200, type, bytes)
    }
    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, stopURLSchemeTask: WKURLSchemeTaskProtocol) { stopped += stopURLSchemeTask }

    private fun answer(task: WKURLSchemeTaskProtocol, url: NSURL?, code: Int, type: String, bytes: ByteArray) {
        if (task in stopped) { stopped -= task; return }
        runCatching {
            val heads = buildMap<Any?, Any?> { put("Cache-Control", "no-store"); if (type.isNotEmpty()) put("Content-Type", type); put("Content-Length", bytes.size.toString()) }
            val r = NSHTTPURLResponse(url ?: task.request.URL ?: NSURL(string = "about:blank"), code.toLong(), "HTTP/1.1", heads)
            task.didReceiveResponse(r)
            if (bytes.isNotEmpty()) task.didReceiveData(bytes.data())
            task.didFinish()
        }
    }
    private fun readAll(stream: NSInputStream): ByteArray {
        val out = ArrayList<Byte>(); val chunk = ByteArray(16384)
        stream.open()
        try { while (true) { val n = chunk.usePinned { stream.read(it.addressOf(0).reinterpret(), chunk.size.convert()) }.toInt(); if (n <= 0) break; for (i in 0 until n) out += chunk[i] } } finally { stream.close() }
        return out.toByteArray()
    }
}
internal val pageScheme = PageScheme()
internal const val PAGE_SCHEME = "streamlah-page"

internal object IosPages : WebPages {
    override suspend fun open(): WebPage? = IosPage()
    override suspend fun openWith(script: String, lists: Filters?): WebPage? = IosPage(script, plays = true, filtered = lists != null)
    override fun serve(name: String, folder: String, bridge: String, call: suspend (String) -> String): String? {
        val key = name.filter { it.isLetterOrDigit() }.lowercase().ifEmpty { return null }
        pageScheme.served[key] = PageScheme.Served(folder, bridge, call)
        return "${PAGE_SCHEME}://$key/"
    }
    override suspend fun forget(site: String) = suspendCancellableCoroutine<Unit> { go ->
        val jar = WKWebsiteDataStore.defaultDataStore().httpCookieStore
        jar.getAllCookies { all -> all.orEmpty().mapNotNull { it as? NSHTTPCookie }.filter { it.domain.removePrefix(".").let { d -> d == site || d.endsWith(".$site") } }.forEach { jar.deleteCookie(it, null) }; go.resume(Unit) }
    }
}

/** Ads' servers, never asked by a page that has these rules: compiled once, then given to each page as it opens. */
private var adList: WKContentRuleList? = null
private val adWaiting = ArrayList<WKUserContentController>()
internal fun adRules(c: WKUserContentController) {
    adList?.let { c.addContentRuleList(it); return }
    adWaiting += c
    if (adWaiting.size > 1) return
    val rules = AdShield.hosts.joinToString(",", "[", "]") { h -> "{\"trigger\":{\"url-filter\":\"^https?://([^/]*\\\\.)?" + h.replace(".", "\\\\.") + "[:/]\"},\"action\":{\"type\":\"block\"}}" }
    WKContentRuleListStore.defaultStore()?.compileContentRuleListForIdentifier("streamlah-ads-" + AdShield.hosts.size, rules) { list, _ ->
        dispatch_async(dispatch_get_main_queue()) { adList = list; if (list != null) adWaiting.forEach { it.addContentRuleList(list) }; adWaiting.clear() }
    } ?: adWaiting.clear()
}

/** The filter lists' servers (EasyList's, EasyPrivacy's) for a website the person browses and a page a video is looked for on: compiled in pieces once a list comes (one at a time, for memory), kept by WebKit by its [Filters.id]. */
private var filterLists: Pair<String, List<WKContentRuleList>>? = null
private val filterWaiting = ArrayList<WKUserContentController>()
internal fun filterRules(c: WKUserContentController) {
    val f = FilterLists.now ?: return
    val name = "streamlah-filters-" + f.id
    filterLists?.takeIf { it.first == name }?.let { (_, l) -> l.forEach { c.addContentRuleList(it) }; return }
    filterWaiting += c
    if (filterWaiting.size > 1) return
    val store = WKContentRuleListStore.defaultStore() ?: run { filterWaiting.clear(); return }
    val got = ArrayList<WKContentRuleList>()
    fun done() = dispatch_async(dispatch_get_main_queue()) {
        filterLists = name to got.toList(); filterWaiting.forEach { w -> got.forEach { w.addContentRuleList(it) } }; filterWaiting.clear()
    }
    fun piece(i: Int) {
        if (i >= f.ruleParts) return done()
        val id = "$name-$i"
        store.lookUpContentRuleListForIdentifier(id) { found, _ ->
            if (found != null) { got += found; piece(i + 1) }
            else store.compileContentRuleListForIdentifier(id, f.contentRules(i)) { list, _ -> list?.let { got += it }; piece(i + 1) }
        }
    }
    // Those of lists before these are let go.
    store.getAvailableContentRuleListIdentifiers { ids -> ids.orEmpty().mapNotNull { it as? String }.filter { it.startsWith("streamlah-filters-") && !it.startsWith("$name-") }.forEach { store.removeContentRuleListForIdentifier(it) { _ -> } } }
    piece(0)
}
