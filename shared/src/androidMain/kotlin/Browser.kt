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
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * The system's own browser, for sites that check their visitors: pages load hidden, as a browser would load them, and what
 * such a check leaves goes with the extension's requests. A check that wants a person is shown to one, never answered here.
 */
@SuppressLint("SetJavaScriptEnabled")
class Browser(private val app: Context, private val activity: () -> Activity?, low: Boolean, private val reply: suspend (method: String, params: JSONObject) -> JSONObject?) {
    val waiting = androidx.compose.runtime.mutableStateListOf<Check>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val room = Semaphore(if (low) 1 else 2)
    private class Held(val cookies: Map<String, String>, val agent: String, val at: Long)
    private val held = HashMap<String, Held>()
    /** Sites whose check wanted a person: not tried hidden again for a while. */
    private val wants = HashMap<String, Long>()
    private val solving = HashMap<String, Deferred<Held?>>()
    private fun now() = SystemClock.elapsedRealtime()

    fun event(o: JSONObject) {
        val rid = o.optLong("rid")
        when (o.optString("op")) {
            "solve" -> scope.launch { answer(rid, solve(o.optString("url"), o.optJSONObject("failed"))) }
            "fetch" -> scope.launch { answer(rid, fetch(o)) }
            "resolve" -> scope.launch { try { resolve(rid, o) } finally { answer(rid, null) } }
            "page", "navigate", "closePage" -> {}
            else -> scope.launch { answer(rid, null) }
        }
    }
    private suspend fun answer(rid: Long, with: JSONObject?) { reply("webReply", (with ?: JSONObject()).put("rid", rid)) }

    private suspend fun solve(url: String, failed: JSONObject?): JSONObject? {
        val site = siteOf(url) ?: return null
        val lapsed = failed?.keys()?.asSequence()?.associateWith { failed.optString(it) }.orEmpty()
        held[site]?.let { h ->
            val young = now() - h.at < 60_000
            if (now() - h.at < 25 * 60_000 && (lapsed.isEmpty() || young || lapsed.any { (k, v) -> h.cookies[k] != v })) return grant(h, young)
        }
        if ((wants[site] ?: 0) > now()) return null
        val job = solving.getOrPut(site) { scope.async { try { room.withPermit { hidden(site, url) } } finally { solving.remove(site) } } }
        return job.await()?.let { grant(it, true) }
    }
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
            if (checked) { wants[site] = now() + 5 * 60_000; if (waiting.none { it.site == site }) waiting += Check(site, url) }
            return null
        } finally { close(page) }
    }
    private fun keep(site: String, url: String, page: WebView): Held? {
        val cookies = CookieManager.getInstance().getCookie(url).orEmpty().split(';').mapNotNull { p -> p.indexOf('=').takeIf { it > 0 }?.let { p.substring(0, it).trim() to p.substring(it + 1).trim() } }.toMap()
        waiting.removeAll { it.site == site }; wants.remove(site)
        return if (cookies.isEmpty()) null else Held(cookies, page.settings.userAgentString, now()).also { held[site] = it }
    }

    // A request from inside one of the site's own pages.
    private suspend fun fetch(o: JSONObject): JSONObject? = room.withPermit {
        val url = o.optString("url")
        val origin = runCatching { android.net.Uri.parse(url).let { "${it.scheme}://${it.authority}/" } }.getOrNull() ?: return@withPermit null
        val page = open() ?: return@withPermit null
        try {
            page.loadUrl(origin)
            val end = now() + 30_000
            while (now() < end) { delay(400); val g = glance(page) ?: continue; if (g.blocked) return@withPermit null; if (g.onSite && g.ready && !g.checking) break }
            val headers = JSONObject(); o.optJSONObject("headers")?.let { h -> h.keys().forEach { k -> if (k.lowercase() !in setOf("user-agent", "cookie", "host", "content-length", "origin", "referer", "connection", "accept-encoding")) headers.put(k, h.optString(k)) } }
            val init = JSONObject().put("method", o.optString("method", "GET")).put("headers", headers).put("credentials", "include")
            if (!o.isNull("body") && o.optString("method", "GET") !in setOf("GET", "HEAD")) init.put("body", o.optString("body"))
            val name = "__sl" + now()
            eval(page, "(function(){window.$name=null;fetch(${JSONObject.quote(url)},$init).then(function(r){return r.text().then(function(t){var h={};r.headers.forEach(function(v,k){h[k]=v});window.$name={status:r.status,url:r.url,headers:h,body:t}})}).catch(function(e){window.$name={}})})()")
            while (now() < end + 15_000) {
                delay(250)
                val t = eval(page, "window.$name")
                if (t != null && t != "null" && t != "undefined") return@withPermit runCatching { JSONObject(t) }.getOrNull()?.takeIf { it.has("status") }
            }
            null
        } finally { close(page) }
    }

    /** A page's requests, as it makes them, until the extension has the one it wants. */
    private suspend fun resolve(rid: Long, o: JSONObject) = room.withPermit {
        val done = CompletableDeferred<Unit>()
        val script = o.optString("script").takeIf { !o.isNull("script") && it.isNotBlank() }
        val page = open(seen = { url, method -> scope.launch {
            if (done.isCompleted) return@launch
            val r = reply("webCaptured", JSONObject().put("rid", rid).put("url", url).put("method", method))
            if (r?.optBoolean("result") == true) done.complete(Unit)
        } }) ?: return@withPermit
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

    private fun make(context: Context, seen: ((String, String) -> Unit)?): WebView? = runCatching {
        WebView(context).apply {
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

    /** A service's own page to sign in on; its way back is taken before it loads, as nothing is there. */
    suspend fun signIn(name: String, url: String, back: String): String? = withContext(Dispatchers.Main) {
        val a = activity() ?: return@withContext null
        val page = make(a, null) ?: return@withContext null
        val done = CompletableDeferred<String?>()
        fun theirs(u: String) = u == back || u.startsWith("$back/") || u.startsWith("$back?") || u.startsWith("$back#")
        page.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean { val u = r.url.toString(); if (theirs(u)) { done.complete(u); return true }; return r.url.scheme !in setOf("http", "https") }
            override fun onPageStarted(v: WebView, u: String, icon: android.graphics.Bitmap?) { if (theirs(u)) { v.stopLoading(); done.complete(u) } }
            override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean { done.complete(null); return true }
        }
        // So that the person chooses the account.
        val jar = CookieManager.getInstance(); jar.getCookie(url)?.split(';')?.forEach { c -> val n = c.substringBefore('=').trim(); jar.setCookie(url, "$n=; Max-Age=0; Path=/"); siteOf(url)?.let { jar.setCookie(url, "$n=; Max-Age=0; Path=/; Domain=.$it") } }
        val dialog = object : Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {
            lateinit var pointer: Pointer
            override fun dispatchKeyEvent(e: KeyEvent) = if (e.keyCode == KeyEvent.KEYCODE_BACK) super.dispatchKeyEvent(e) else pointer.key(e) || super.dispatchKeyEvent(e)
        }
        val d = a.resources.displayMetrics.density
        dialog.pointer = Pointer(a, page)
        dialog.setContentView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF17191E.toInt())
            addView(TextView(a).apply { text = tr("Sign in to {1}. Move the pointer with the arrows and press OK, on a box to type in it. Back leaves.", name); setTextColor(0xFFF5F1E8.toInt()); textSize = 14f; setPadding((24 * d).toInt(), (14 * d).toInt(), (24 * d).toInt(), (14 * d).toInt()) })
            addView(FrameLayout(a).apply { addView(page, FrameLayout.LayoutParams(-1, -1)); addView(dialog.pointer, FrameLayout.LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(-1, 0, 1f))
        })
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.setOnDismissListener { done.complete(null) }
        dialog.show()
        page.loadUrl(url)
        try { done.await() } finally { runCatching { dialog.dismiss() }; close(page) }
    }

    /** For a remote: the arrows move it and OK presses where it is. Touch goes straight to the page. */
    private class Pointer(context: Context, private val page: WebView) : View(context) {
        private val d = resources.displayMetrics.density
        private var x0 = -1f; private var y0 = -1f
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4 * d; color = 0xFF9BD000.toInt() }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC17191E.toInt() }
        private var shown = false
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
