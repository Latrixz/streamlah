package com.streamlah

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.*
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.contentOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * The system's own browser, for sites that check their visitors: pages load hidden, as a browser would load them, and what
 * such a check leaves goes with the extension's requests. A check that wants a person is shown to one, never answered here.
 */
@SuppressLint("SetJavaScriptEnabled")
/** The one there is: a website's page asks it where pages go before its first loads. */
@Volatile internal var shared: Browser? = null

/**
 * This page goes by [dev.akash.cs3engine.android.browserAgent], as the extensions' requests do (a site's pass holds only with the
 * agent it was given to), and its hints (Sec-CH-UA) say the same: Chrome, where they would say "Android WebView".
 */
internal fun WebView.plainly() {
    settings.userAgentString = dev.akash.cs3engine.android.browserAgent(context) ?: return
    if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.USER_AGENT_METADATA)) return
    runCatching {
        val own = androidx.webkit.WebSettingsCompat.getUserAgentMetadata(settings)
        val brands = own.brandVersionList.map { b -> if (b.brand != "Android WebView") b else androidx.webkit.UserAgentMetadata.BrandVersion.Builder(b).setBrand("Google Chrome").build() }
        androidx.webkit.WebSettingsCompat.setUserAgentMetadata(settings, androidx.webkit.UserAgentMetadata.Builder(own).setBrandVersionList(brands).build())
    }
}

class Browser(private val app: Context, private val activity: () -> Activity?, low: Boolean, private val reply: suspend (method: String, params: JSONObject) -> JSONObject?) {
    val waiting = androidx.compose.runtime.mutableStateListOf<Check>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val room = PageRoom(if (low) 1 else 2, SystemClock::elapsedRealtime, { android.util.Log.i("StreamLah", it) }, AndroidCrashes::note)
    private class Held(val cookies: Map<String, String>, val agent: String, val at: Long)
    private val held = HashMap<String, Held>()
    private val agent by lazy { dev.akash.cs3engine.android.browserAgent(app) }
    init {
        shared = this
        // Cloudflare's pass from an earlier run is still in the web view's cookies: that site's pictures go with it (and its agent).
        SitePasses.lasting = { url ->
            CookieManager.getInstance().getCookie(url)?.takeIf { "cf_clearance=" in it }?.let { c ->
                headersOf(c.split(';').mapNotNull { p -> p.indexOf('=').takeIf { it > 0 }?.let { p.substring(0, it).trim() to p.substring(it + 1).trim() } }.toMap(), agent)
            }
        }
    }
    /** Sites whose check wanted a person: not tried hidden again for a while. */
    private val wants = HashMap<String, Long>()
    private val solving = HashMap<String, Solving>()
    /** What the engine asked and waits for, by its number, to stop when it no longer does. */
    private val asked = HashMap<Long, Job>()
    private fun now() = SystemClock.elapsedRealtime()
    /** How many places the person waits on now for what the sources find (a video opening): a captcha is shown only meanwhile. */
    @Volatile private var waits = 0
    fun personWaits(on: Boolean) { waits = (waits + if (on) 1 else -1).coerceAtLeast(0) }
    /** Sites whose captcha the person closed, until when. */
    private val declined = HashMap<String, Long>()

    fun event(o: JSONObject) {
        val rid = o.optLong("rid")
        when (o.optString("op")) {
            // The extension stopped waiting (its search was left, its time ran out).
            "cancel" -> scope.launch { asked.remove(rid)?.cancel() }
            "solve" -> asked(rid) { answer(rid, solve(o.optString("url"), o.optJSONObject("failed"))) }
            "fetch" -> asked(rid) { answer(rid, fetch(o)) }
            "resolve" -> asked(rid) { try { resolve(rid, o) } finally { answer(rid, null) } }
            "page", "navigate", "closePage" -> {}
            else -> scope.launch { answer(rid, null) }
        }
    }
    private fun asked(rid: Long, work: suspend () -> Unit) { scope.launch { val job = launch { work() }; asked[rid] = job; try { job.join() } finally { asked.remove(rid) } } }
    private suspend fun answer(rid: Long, with: JSONObject?) { reply("webReply", (with ?: JSONObject()).put("rid", rid)) }

    /** For a script a site turned away with its check: the headers that pass it ([Browsing.clear]). */
    suspend fun clear(url: String): Map<String, String>? {
        val site = siteOf(url) ?: return null
        val g = try { withContext(Dispatchers.Main) { solve(url, held[site]?.cookies?.let { JSONObject(it as Map<*, *>) }) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } ?: return null
        val c = g.optJSONObject("cookies") ?: return null
        return headersOf(c.keys().asSequence().associateWith { c.optString(it) }, g.optString("userAgent"))
    }

    private suspend fun solve(url: String, failed: JSONObject?): JSONObject? {
        val site = siteOf(url) ?: return null
        val lapsed = failed?.keys()?.asSequence()?.associateWith { failed.optString(it) }.orEmpty()
        held[site]?.let { h ->
            val young = now() - h.at < 60_000
            if (now() - h.at < 25 * 60_000 && (lapsed.isEmpty() || young || lapsed.any { (k, v) -> h.cookies[k] != v })) return grant(h, young)
        }
        if ((wants[site] ?: 0) > now()) return null
        val s = solving[site]?.also { room.first(it.turn) } ?: Solving().also { s ->
            solving[site] = s
            s.job = scope.async(start = CoroutineStart.LAZY) { try { room.page("check", s.turn) { hidden(site, url) } } finally { if (solving[site] === s) solving.remove(site) } }
        }
        s.askers++
        try { return s.job.await()?.let { grant(it, true) } } finally {
            // Nobody waits for it any more: out of the line. One whose page is open goes on, as what it earns serves the site's next request.
            if (--s.askers == 0 && s.turn.inLine) { if (solving[site] === s) solving.remove(site); s.job.cancel() }
        }
    }
    private class Solving { val turn = PageRoom.Turn(); lateinit var job: Deferred<Held?>; var askers = 0 }
    private fun grant(h: Held, earned: Boolean) = JSONObject().put("cookies", JSONObject(h.cookies as Map<*, *>)).put("userAgent", h.agent).put("earned", earned)

    private suspend fun hidden(site: String, url: String): Held? {
        val page = open() ?: return null
        try {
            page.loadUrl(url)
            var checked = false
            val end = now() + 60_000
            val start = now()
            while (now() < end) {
                delay(500)
                val g = glance(page) ?: continue
                if (!g.onSite) continue
                if (g.blocked) return null
                if (g.checking) { checked = true; if (now() - start > (if (g.computes) 55_000 else 15_000)) break; continue }
                if (g.ready && (checked || now() - start > 2500)) return keep(site, url, page)
            }
            if (checked) { wants[site] = now() + 5 * 60_000; waiting.removeAll { it.site == site }; waiting += Check(site, url, System.currentTimeMillis()) }
            return null
        } finally { close(page) }
    }
    private fun keep(site: String, url: String, page: WebView): Held? {
        val cookies = CookieManager.getInstance().getCookie(url).orEmpty().split(';').mapNotNull { p -> p.indexOf('=').takeIf { it > 0 }?.let { p.substring(0, it).trim() to p.substring(it + 1).trim() } }.toMap()
        waiting.removeAll { it.site == site }; wants.remove(site)
        return if (cookies.isEmpty()) null else Held(cookies, page.settings.userAgentString, now()).also { held[site] = it; SitePasses.keep(site, cookies, it.agent) }
    }

    // A request from inside one of the site's own pages.
    private suspend fun fetch(o: JSONObject): JSONObject? = room.page("fetch") {
        val url = o.optString("url")
        val origin = runCatching { android.net.Uri.parse(url).let { "${it.scheme}://${it.authority}/" } }.getOrNull() ?: return@page null
        val page = open() ?: return@page null
        try {
            page.loadUrl(origin)
            val end = now() + 30_000
            while (now() < end) { delay(400); val g = glance(page) ?: continue; if (g.blocked) return@page null; if (g.onSite && g.ready && !g.checking) break }
            val headers = JSONObject(); o.optJSONObject("headers")?.let { h -> h.keys().forEach { k -> if (k.lowercase() !in setOf("user-agent", "cookie", "host", "content-length", "origin", "referer", "connection", "accept-encoding")) headers.put(k, h.optString(k)) } }
            val init = JSONObject().put("method", o.optString("method", "GET")).put("headers", headers).put("credentials", "include")
            if (!o.isNull("body") && o.optString("method", "GET") !in setOf("GET", "HEAD")) init.put("body", o.optString("body"))
            val name = "__sl" + now()
            eval(page, "(function(){window.$name=null;fetch(${JSONObject.quote(url)},$init).then(function(r){return r.text().then(function(t){var h={};r.headers.forEach(function(v,k){h[k]=v});window.$name={status:r.status,url:r.url,headers:h,body:t}})}).catch(function(e){window.$name={}})})()")
            while (now() < end + 15_000) {
                delay(250)
                val t = eval(page, "window.$name")
                if (t != null && t != "null" && t != "undefined") return@page runCatching { JSONObject(t) }.getOrNull()?.takeIf { it.has("status") }
            }
            null
        } finally { close(page) }
    }

    /** A page's requests, as it makes them, until the extension has the one it wants. */
    private suspend fun resolve(rid: Long, o: JSONObject) = room.page("video") {
        // Its time begins now, not as it was asked for.
        scope.launch { reply("webStarted", JSONObject().put("rid", rid)) }
        val done = CompletableDeferred<Unit>()
        val script = o.optString("script").takeIf { !o.isNull("script") && it.isNotBlank() }
        val page = open(seen = { url, method -> scope.launch {
            if (done.isCompleted) return@launch
            val r = reply("webCaptured", JSONObject().put("rid", rid).put("url", url).put("method", method))
            if (r?.optBoolean("result") == true) done.complete(Unit)
        } }) ?: return@page
        val runs = if (script == null) null else scope.launch { while (isActive) { delay(700); eval(page, script)?.let { reply("webScript", JSONObject().put("rid", rid).put("result", it)) } } }
        try {
            val headers = HashMap<String, String>()
            o.optJSONObject("headers")?.let { h -> h.keys().forEach { k -> if (k.lowercase() !in setOf("user-agent", "cookie", "host", "content-length")) headers[k] = h.optString(k) } }
            // The name the extension loads its page by: what the page hands out is often tied to it.
            o.optJSONObject("headers")?.let { h -> h.keys().asSequence().firstOrNull { it.equals("User-Agent", true) }?.let { page.settings.userAgentString = h.optString(it) } }
            page.loadUrl(o.optString("url"), headers)
            withTimeoutOrNull(o.optLong("timeoutMs", 30_000).coerceIn(1000, 90_000)) { done.await() }
        } finally { runs?.cancel(); close(page) }
    }

    private class Glance(val title: String, val onSite: Boolean, val ready: Boolean, val checking: Boolean, val computes: Boolean, val blocked: Boolean)
    private suspend fun glance(page: WebView): Glance? = try {
        // A page that doesn't answer in time gives nothing: looked at again, rather than JSONArray(null) ending the app.
        val said = eval(page, "[document.title,location.href,document.readyState,typeof window._cf_chl_opt!=='undefined',typeof window.gokuProps!=='undefined']") ?: return null
        val a = JSONArray(said)
        val title = a.optString(0)
        val kind = checkOf(title)
        Glance(title, a.optString(1).startsWith("http"), a.optString(2) == "complete" || a.optString(2) == "interactive", a.optBoolean(3) || a.optBoolean(4) || kind != null, a.optBoolean(4) || kind == true, title.startsWith("attention required", true))
    } catch (_: org.json.JSONException) { null }

    private suspend fun eval(page: WebView, script: String): String? = withTimeoutOrNull(8000) { suspendCancellableCoroutine { c -> runCatching { page.evaluateJavascript(script) { if (c.isActive) c.resume(it) } }.onFailure { if (c.isActive) c.resume(null) } } }

    /** Where web pages go: the proxy set, else secure DNS's relay ([DnsRelay]), else straight. */
    @Volatile var way: ProxyAt? = null
    private var told: String? = null
    private var toldOnce = false
    /**
     * Tells WebView where its pages go, where that changed; [done] once they go so. Nothing is told while there is nothing to tell.
     * The proxy set (or the relay); else, where an extension sends the app's requests (ByeDPI's, against blocking), there too
     * (a Discord user: sites the network blocks opened nowhere in the browser): pages and what the app fetches go one way.
     */
    @Synchronized fun tell(done: () -> Unit = {}) {
        val to = Proxying.now?.let { Proxying.outside?.url } ?: Proxies.extensionRule() ?: way?.url
        if (to == told && (toldOnce || to == null)) return done()
        toldOnce = true; told = to
        runCatching {
            if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.PROXY_OVERRIDE)) return done()
            val c = androidx.webkit.ProxyController.getInstance()
            if (to == null) c.clearProxyOverride({ it.run() }, done)
            else c.setProxyOverride(androidx.webkit.ProxyConfig.Builder().addProxyRule(to).apply { NEARBY_RULES.forEach(::addBypassRule) }.build(), { it.run() }, done)
        }.onFailure { android.util.Log.w("StreamLah", "The browser keeps its way to the network", it); done() }
    }
    /** [tell], waited for: a page shown to the person loads by the way set from its first request. */
    private suspend fun wayTold() { withTimeoutOrNull(3_000) { suspendCancellableCoroutine<Unit> { k -> tell { if (k.isActive) k.resume(Unit) } } } }

    private fun make(context: Context, seen: ((String, String) -> Unit)?): WebView? = runCatching {
        tell()
        WebView(context).apply {
            plainly()
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true; settings.mediaPlaybackRequiresUserGesture = true
            // Pages of the web, and nothing of this device.
            settings.allowFileAccess = false; settings.allowContentAccess = false; settings.setGeolocationEnabled(false); settings.setSupportMultipleWindows(false)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webChromeClient = object : WebChromeClient() {
                override fun onJsAlert(v: WebView?, u: String?, m: String?, r: JsResult) = true.also { r.cancel() }
                override fun onJsConfirm(v: WebView?, u: String?, m: String?, r: JsResult) = true.also { r.cancel() }
                override fun onJsPrompt(v: WebView?, u: String?, m: String?, d: String?, r: JsPromptResult) = true.also { r.cancel() }
                override fun onPermissionRequest(r: PermissionRequest) = r.deny()
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.url.scheme !in setOf("http", "https")
                override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? { seen?.invoke(r.url.toString(), r.method ?: "GET"); return null }
                // The page goes, and the app stays.
                override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean { close(v); return true }
            }
        }
    }.getOrNull()
    /** Laid out beside the screen, so it draws and runs as a page in view does. */
    private fun open(seen: ((String, String) -> Unit)? = null): WebView? {
        val a = activity()
        val page = make(a ?: app, seen) ?: return null
        val d = (a ?: app).resources.displayMetrics.density
        val w = (412 * d).toInt(); val h = (732 * d).toInt()
        val root = a?.window?.decorView as? ViewGroup
        page.isFocusable = false; page.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if (root != null) { page.translationX = -4f * w; root.addView(page, 0, FrameLayout.LayoutParams(w, h)) }
        else { page.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); page.layout(0, 0, w, h) }
        return page
    }
    private fun close(page: WebView) { runCatching { (page.parent as? ViewGroup)?.removeView(page); page.stopLoading(); page.destroy() } }

    /**
     * A page out of sight for a website's video ([Platform.hiddenPage]): [script] in it and each of its frames as they begin
     * (where this device's web view can), its videos played without a press, ad servers (and those of [lists]) never asked, what it asks for told.
     */
    suspend fun hiddenPage(script: String, lists: Filters?): WebPage? = withContext(Dispatchers.Main) {
        // The page it was sent to, read off WebView's own thread.
        var at: String? = null
        fun ad(host: String) = AdShield.blocks(host) || lists?.refuses(host, at) == true
        var told: ((String, String) -> Unit)? = null
        val v = open(seen = { u, m -> told?.invoke(u, m) }) ?: return@withContext null
        v.settings.mediaPlaybackRequiresUserGesture = false
        v.settings.loadsImagesAutomatically = false
        val keep = v.webViewClient
        v.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(w: WebView, r: WebResourceRequest) = keep.shouldOverrideUrlLoading(w, r) || (r.isForMainFrame && !r.hasGesture() && siteOf(r.url.toString()) != siteOf(w.url ?: r.url.toString()) && ad(r.url.host.orEmpty()))
            override fun shouldInterceptRequest(w: WebView, r: WebResourceRequest): WebResourceResponse? {
                if (ad(r.url.host.orEmpty()) || !r.isForMainFrame && AdShield.shaped(r.url.toString(), at)) return refused()
                return keep.shouldInterceptRequest(w, r)
            }
            override fun onRenderProcessGone(w: WebView, d: RenderProcessGoneDetail): Boolean { close(w); return true }
        }
        if (script.isNotBlank() && androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT))
            runCatching { androidx.webkit.WebViewCompat.addDocumentStartJavaScript(v, script, setOf("*")) }
        val d = v.resources.displayMetrics.density
        object : WebPage {
            override var stopAt: String? = null
            override var onGo: ((String) -> Unit)? = null
            override var onAsk: ((String, String) -> Unit)? = null
                set(f) { field = f; told = f?.let { g -> { u: String, m: String -> scope.launch { g(u, m) } } } }
            override var onShut: (() -> Unit)? = null
            override fun load(url: String, headers: Map<String, String>) { at = url; v.loadUrl(url, headers) }
            override suspend fun eval(script: String) = withContext(Dispatchers.Main) { eval(v, script) }
            override suspend fun cookies(url: String) = CookieManager.getInstance().getCookie(url).orEmpty().split(';').mapNotNull { p -> p.indexOf('=').takeIf { it > 0 }?.let { p.substring(0, it).trim() to p.substring(it + 1).trim() } }.toMap()
            override suspend fun agent(): String = withContext(Dispatchers.Main) { v.settings.userAgentString }
            override fun agent(name: String) { v.settings.userAgentString = name }
            override fun show(title: String, inside: Boolean) {}
            override fun close() { scope.launch { close(v) } }
            override fun tap(x: Float, y: Float) { scope.launch {
                val t = SystemClock.uptimeMillis()
                for ((a, at) in listOf(MotionEvent.ACTION_DOWN to t, MotionEvent.ACTION_UP to t + 60)) { val m = MotionEvent.obtain(t, at, a, x * d, y * d, 0); v.dispatchTouchEvent(m); m.recycle() }
            } }
        }
    }

    private val runs = Semaphore(if (low) 1 else 2)
    /** A Yorin extension's page ([runPage]), out of sight; pictures only where it wants them. */
    suspend fun run(o: kotlinx.serialization.json.JsonObject): kotlinx.serialization.json.JsonObject? = withContext(Dispatchers.Main) {
        runs.withPermit {
            val v = open() ?: return@withPermit null
            if ((o["loadImages"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull == "false") v.settings.loadsImagesAutomatically = false
            runPage(object : WebPage {
                override var stopAt: String? = null
                override var onGo: ((String) -> Unit)? = null
                override var onAsk: ((String, String) -> Unit)? = null
                override var onShut: (() -> Unit)? = null
                override fun load(url: String, headers: Map<String, String>) { v.loadUrl(url, headers) }
                override suspend fun eval(script: String) = withContext(Dispatchers.Main) { eval(v, script) }
                override suspend fun cookies(url: String) = emptyMap<String, String>()
                override suspend fun agent(): String = withContext(Dispatchers.Main) { v.settings.userAgentString }
                override fun agent(name: String) { v.settings.userAgentString = name }
                override fun show(title: String, inside: Boolean) {}
                override fun close() { close(v) }
            }, o, ::now)
        }
    }

    /**
     * A SkyStream plugin's captcha ([siteKey] on [url]'s page): its token ([Browsing.captcha]). Out of sight first; one
     * still unanswered after 15 s is shown to the person while they wait on what the sources find.
     */
    suspend fun captcha(siteKey: String, url: String): String? = try { withContext(Dispatchers.Main) { room.page("captcha") { solveCaptcha(siteKey, url) } } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    private suspend fun solveCaptcha(siteKey: String, url: String): String? {
        val site = siteOf(url) ?: return null
        val page = open() ?: return null
        var dialog: Dialog? = null
        val shut = CompletableDeferred<Unit>()
        try {
            page.loadUrl(url)
            var end = now() + 45_000
            while (true) {
                if (now() > end) return null
                delay(500)
                val g = glance(page) ?: continue
                if (g.blocked) return null
                if (g.onSite && g.ready && !g.checking) break
            }
            eval(page, captchaScript(siteKey))
            val start = now(); end = start + 60_000
            while (now() < end && !shut.isCompleted) {
                delay(500)
                when (val t = eval(page, CAPTCHA_TOKEN)?.let { runCatching { JSONArray("[$it]").opt(0) as? String }.getOrNull() }) {
                    null -> {}
                    "!" -> return null
                    else -> return t
                }
                val shown = dialog != null
                if (shown && waits == 0) return null
                if (!shown && now() - start > 15_000 && (waits == 0 || (declined[site] ?: 0) > now())) return null
                if (!shown) {
                    val a = activity() ?: return null
                    // The page as it is, captcha and all, moved where the person sees it.
                    (page.parent as? ViewGroup)?.removeView(page); page.translationX = 0f; page.isFocusable = true
                    val box = object : Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {
                        lateinit var pointer: Pointer
                        override fun dispatchKeyEvent(e: KeyEvent) = if (e.keyCode == KeyEvent.KEYCODE_BACK) super.dispatchKeyEvent(e) else pointer.key(e) || super.dispatchKeyEvent(e)
                    }
                    val d = a.resources.displayMetrics.density
                    box.pointer = Pointer(a, page)
                    box.setContentView(LinearLayout(a).apply {
                        orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF17191E.toInt())
                        addView(TextView(a).apply { text = tr("{1} asks whether you are a person. Move the pointer with the arrows and press OK. Back leaves.", site); setTextColor(0xFFF5F1E8.toInt()); textSize = 14f; setPadding((24 * d).toInt(), (12 * d).toInt(), (24 * d).toInt(), (12 * d).toInt()) })
                        addView(FrameLayout(a).apply { addView(page, FrameLayout.LayoutParams(-1, -1)); addView(box.pointer, FrameLayout.LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(-1, 0, 1f))
                    })
                    box.setOnDismissListener { if (!shut.isCompleted) { declined[site] = now() + 10 * 60_000; shut.complete(Unit) } }
                    box.show()
                    dialog = box
                    end = now() + 120_000
                }
            }
            return null
        } finally { shut.complete(Unit); dialog?.let { runCatching { it.dismiss() } }; close(page) }
    }

    /** The check, to the person. True once it has let them through. */
    suspend fun show(check: Check): Boolean = withContext(Dispatchers.Main) {
        val a = activity() ?: return@withContext false
        val page = make(a, null) ?: return@withContext false
        val shut = CompletableDeferred<Unit>()
        val dialog = object : Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {
            lateinit var pointer: Pointer
            override fun dispatchKeyEvent(e: KeyEvent) = if (e.keyCode == KeyEvent.KEYCODE_BACK) super.dispatchKeyEvent(e) else pointer.key(e) || super.dispatchKeyEvent(e)
        }
        val d = a.resources.displayMetrics.density
        dialog.pointer = Pointer(a, page)
        dialog.setContentView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF17191E.toInt())
            addView(TextView(a).apply { text = tr("{1} asks whether you are a person. Move the pointer with the arrows and press OK. Back leaves.", check.site); setTextColor(0xFFF5F1E8.toInt()); textSize = 14f; setPadding((24 * d).toInt(), (12 * d).toInt(), (24 * d).toInt(), (12 * d).toInt()) })
            addView(FrameLayout(a).apply { addView(page, FrameLayout.LayoutParams(-1, -1)); addView(dialog.pointer, FrameLayout.LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(-1, 0, 1f))
        })
        dialog.setOnDismissListener { shut.complete(Unit) }
        dialog.show()
        page.loadUrl(check.url)
        val passed = async {
            var clear = 0
            while (isActive) {
                delay(600)
                val g = glance(page) ?: continue
                // Twice: between the check and the site's page there is a moment of neither.
                clear = if (g.onSite && g.ready && !g.checking && !g.blocked) clear + 1 else 0
                if (clear >= 2) { keep(check.site, check.url, page); break }
            }
        }
        val through = kotlinx.coroutines.selects.select<Boolean> { passed.onAwait { true }; shut.onAwait { false } }
        passed.cancel()
        // The site let them through, whether or not it left anything to keep.
        if (through) { waiting.removeAll { it.site == check.site }; wants.remove(check.site) }
        runCatching { dialog.dismiss() }
        close(page)
        through
    }

    /**
     * [url]'s page to the person ([Browsing.visit]), as the extension's own web view would load it ([agent]), until they
     * leave it: its cookies then. They are already the manga host's, as both are this app's web view, and are held for the
     * CloudStream engine's clearance of the site as a check's are.
     */
    suspend fun visit(url: String, agent: String?): Map<String, String>? = withContext(Dispatchers.Main) {
        val a = activity() ?: return@withContext null
        wayTold()
        val page = make(a, null) ?: return@withContext null
        agent?.takeIf { it.isNotBlank() }?.let { page.settings.userAgentString = it }
        val shut = CompletableDeferred<Unit>()
        val dialog = object : Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {
            lateinit var pointer: Pointer
            override fun dispatchKeyEvent(e: KeyEvent) = if (e.keyCode == KeyEvent.KEYCODE_BACK) super.dispatchKeyEvent(e) else pointer.key(e) || super.dispatchKeyEvent(e)
        }
        val d = a.resources.displayMetrics.density
        dialog.pointer = Pointer(a, page)
        dialog.setContentView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF17191E.toInt())
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; setPadding((24 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
                addView(TextView(a).apply { text = tr("Once {1}'s page shows, press Done", siteOf(url) ?: url); setTextColor(0xFFF5F1E8.toInt()); textSize = 14f }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(android.widget.Button(a).apply { text = tr("Done"); setOnClickListener { dialog.dismiss() } })
            })
            addView(FrameLayout(a).apply { addView(page, FrameLayout.LayoutParams(-1, -1)); addView(dialog.pointer, FrameLayout.LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(-1, 0, 1f))
        })
        dialog.setOnDismissListener { shut.complete(Unit) }
        dialog.show()
        page.loadUrl(url)
        shut.await()
        val cookies = CookieManager.getInstance().getCookie(url).orEmpty().split(';').mapNotNull { p -> p.indexOf('=').takeIf { it > 0 }?.let { p.substring(0, it).trim() to p.substring(it + 1).trim() } }.toMap()
        CookieManager.getInstance().flush()
        if (cookies.isNotEmpty()) passed(url, cookies, page.settings.userAgentString)
        close(page)
        cookies
    }
    /** What the site let the person through with, for a CloudStream extension's next check there (its clearance); none: forgotten. */
    fun passed(url: String, cookies: Map<String, String>, agent: String?) {
        val site = siteOf(url) ?: return
        if (cookies.isEmpty()) { held.remove(site); SitePasses.drop(site); return }
        val a = agent ?: this.agent.orEmpty()
        held[site] = Held(cookies, a, now()); SitePasses.keep(site, cookies, a); waiting.removeAll { it.site == site }; wants.remove(site)
    }

    /** A service's own page to sign in on; its way back is taken before it loads, as nothing is there. */
    suspend fun signIn(name: String, url: String, back: String): String? = withContext(Dispatchers.Main) {
        val a = activity() ?: return@withContext null
        wayTold()
        val page = make(a, null) ?: return@withContext null
        val done = CompletableDeferred<String?>()
        val d = a.resources.displayMetrics.density
        val said = TextView(a).apply { text = tr("Sign in to {1}. Move the pointer with the arrows and press OK, on a box to type in it. Back leaves.", name); setTextColor(0xFFF5F1E8.toInt()); textSize = 14f; setPadding((24 * d).toInt(), (14 * d).toInt(), (24 * d).toInt(), (14 * d).toInt()) }
        // A page that doesn't come is said so, not left black: a network may block the service's page by its name.
        var shown = false
        fun stuck() {
            if (shown || done.isCompleted) return
            // Secure DNS or a proxy already on: what is left is another way to the internet.
            said.text = if (way == null) tr("{1}'s page isn't loading. This network may block it: Secure DNS in Settings, under Network, gets around that. Back leaves.", name)
                else tr("{1}'s page isn't loading. This network may block it: another network or a VPN gets around that. Back leaves.", name)
        }
        fun theirs(u: String) = u == back || u.startsWith("$back/") || u.startsWith("$back?") || u.startsWith("$back#")
        page.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean { val u = r.url.toString(); if (theirs(u)) { done.complete(u); return true }; return r.url.scheme !in setOf("http", "https") }
            override fun onPageStarted(v: WebView, u: String, icon: android.graphics.Bitmap?) { if (theirs(u)) { v.stopLoading(); done.complete(u) } }
            override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean { done.complete(null); return true }
            override fun onPageCommitVisible(v: WebView, u: String) { shown = true }
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) { if (r.isForMainFrame && !theirs(r.url.toString())) { shown = false; stuck() } }
        }
        // So that the person chooses the account.
        val jar = CookieManager.getInstance(); jar.getCookie(url)?.split(';')?.forEach { c -> val n = c.substringBefore('=').trim(); jar.setCookie(url, "$n=; Max-Age=0; Path=/"); siteOf(url)?.let { jar.setCookie(url, "$n=; Max-Age=0; Path=/; Domain=.$it") } }
        val dialog = object : Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {
            lateinit var pointer: Pointer
            override fun dispatchKeyEvent(e: KeyEvent) = if (e.keyCode == KeyEvent.KEYCODE_BACK) super.dispatchKeyEvent(e) else pointer.key(e) || super.dispatchKeyEvent(e)
        }
        dialog.pointer = Pointer(a, page)
        dialog.setContentView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF17191E.toInt())
            addView(said)
            addView(FrameLayout(a).apply { addView(page, FrameLayout.LayoutParams(-1, -1)); addView(dialog.pointer, FrameLayout.LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(-1, 0, 1f))
        })
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.setOnDismissListener { done.complete(null) }
        dialog.show()
        page.loadUrl(url)
        val waited = launch { delay(20_000); stuck() }
        try { done.await() } finally { waited.cancel(); runCatching { dialog.dismiss() }; close(page) }
    }

    /** For a remote: the arrows move it and OK presses where it is. Touch goes straight to the page. */
    internal class Pointer(context: Context, private val page: WebView) : View(context) {
        private val d = resources.displayMetrics.density
        private var x0 = -1f; private var y0 = -1f
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4 * d; color = 0xFF9BD000.toInt() }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC17191E.toInt() }
        private var shown = false
        /** How far down the page it is, in pixels. */
        val at get() = y0
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { if (x0 < 0) { x0 = w / 2f; y0 = h / 2f } }
        override fun onTouchEvent(e: MotionEvent) = false
        override fun onDraw(c: Canvas) { if (shown) { c.drawCircle(x0, y0, 5 * d, dot); c.drawCircle(x0, y0, 13 * d, ring) } }
        fun key(e: KeyEvent): Boolean {
            val by = (if (e.repeatCount > 3) 26 else 12) * d
            when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (e.action == KeyEvent.ACTION_DOWN) x0 -= by
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (e.action == KeyEvent.ACTION_DOWN) x0 += by
                KeyEvent.KEYCODE_DPAD_UP -> if (e.action == KeyEvent.ACTION_DOWN) { if (y0 < 30 * d) page.scrollBy(0, -(60 * d).toInt()); y0 -= by }
                KeyEvent.KEYCODE_DPAD_DOWN -> if (e.action == KeyEvent.ACTION_DOWN) { if (y0 > height - 30 * d) page.scrollBy(0, (60 * d).toInt()); y0 += by }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (e.repeatCount == 0) {
                    val t = SystemClock.uptimeMillis()
                    val m = MotionEvent.obtain(if (e.action == KeyEvent.ACTION_DOWN) t else e.downTime, t, if (e.action == KeyEvent.ACTION_DOWN) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_UP, x0, y0, 0)
                    page.dispatchTouchEvent(m); m.recycle()
                }
                else -> return false
            }
            x0 = x0.coerceIn(0f, width.toFloat()); y0 = y0.coerceIn(0f, height.toFloat()); shown = true; invalidate()
            return true
        }
    }
}
