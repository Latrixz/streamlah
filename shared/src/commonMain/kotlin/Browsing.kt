package com.streamlah

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*

/** A page of the system's own browser, out of sight until [show]n. Used from the window's own thread. */
interface WebPage {
    /** An address it doesn't go to, nor what is under it: [onGo] is told instead. */
    var stopAt: String?
    /** Each address the page is about to go to. */
    var onGo: ((String) -> Unit)?
    /** What the page itself asks for, as far as it can be seen. */
    var onAsk: ((url: String, method: String) -> Unit)?
    /** The person closed it, or it ended. */
    var onShut: (() -> Unit)?
    fun load(url: String, headers: Map<String, String>)
    /** What [script] comes to, as JSON; null where it can't be had. */
    suspend fun eval(script: String): String?
    suspend fun cookies(url: String): Map<String, String>
    suspend fun agent(): String
    fun agent(name: String)
    /** To the person: in a window of its own, or [inside] StreamLah's own where it can be drawn there (a Mac). */
    fun show(title: String, inside: Boolean = false)
    /** To the person, the whole screen its own where the device has one to give (an extension's full-screen window: a game). */
    fun showWhole(title: String) = show(title)
    fun close()
    /** A press at [x], [y] (the page's points from its top left), as a person's: what a player in a frame of another site hears too. Nothing where it can't be pressed. */
    fun tap(x: Float, y: Float) {}
}
interface WebPages {
    suspend fun open(): WebPage?
    /** A page with [script] put into it and each of its frames as they begin, where it can be; its videos play without a press; the servers of [lists] never asked. */
    suspend fun openWith(script: String, lists: Filters? = null): WebPage? = open()
    /** So that the person chooses the account. */
    suspend fun forget(site: String)
    /**
     * [folder], an extension's own page's (a game it unpacked), served under an address of its own named [name], each
     * HTML page with [bridge] run first; what it posts to `__sl` below that address goes to [call]. Null where pages
     * can't be served: the page's file is loaded as it is.
     */
    fun serve(name: String, folder: String, bridge: String, call: suspend (String) -> String): String? = null
}

/**
 * An extension page's JavaScript interfaces, as Android's web view gives them: `window.<name>.<method>(…)`. One-way
 * methods ([interfaces]) give undefined; those of [answering] wait for the extension's answer. Each posts
 * `{k: "message" | "call", name, method, args}` to the address [withBridge] gives it.
 */
fun pageBridge(interfaces: Map<String, List<String>>, answering: Map<String, List<String>>): String {
    val all = buildJsonObject {
        for (name in interfaces.keys + answering.keys) putJsonArray(name) {
            interfaces[name].orEmpty().forEach { addJsonArray { add(it); add(false) } }
            answering[name].orEmpty().forEach { addJsonArray { add(it); add(true) } }
        }
    }
    if (all.isEmpty()) return ""
    return "(function(){var at=window.__slAt||'__sl';" +
        "function c(k,n,m,a){var x=new XMLHttpRequest();x.open('POST',at,false);x.setRequestHeader('Content-Type','text/plain');" +
        "x.send(JSON.stringify({k:k,name:n,method:m,args:a}));var r;try{r=JSON.parse(x.responseText)}catch(e){return undefined}" +
        "if(r&&r.error!==undefined)throw new Error(r.error);return r&&('value' in r)?r.value:undefined}" +
        "var all=$all;Object.keys(all).forEach(function(n){var o={};all[n].forEach(function(p){" +
        "o[p[0]]=function(){var v=c(p[1]?'call':'message',n,p[0],Array.prototype.slice.call(arguments));return p[1]?v:undefined}});" +
        "window[n]=o})})();"
}

/**
 * For sites that check their visitors: pages load hidden, as a browser would load them, and what such a check leaves goes with
 * the extension's requests. A check that wants a person is shown to one, never answered here.
 */
class Browsing(
    private val pages: WebPages, private val scope: CoroutineScope, private val now: () -> Long,
    /** The longest an extension's hidden page stays: its call's own time stands still meanwhile. */
    private val hiddenMs: Long = 90_000L,
    /** How long a page of the extension's waits on a check by itself before the person is asked. */
    private val personAfterMs: Long = 15_000L,
    /** How long its pages were waited for ([PageRoom]): each one, and for the app's log the long ones. */
    private val timed: (String) -> Unit = {}, private val note: (String) -> Unit = {},
    private val reply: suspend (method: String, params: JsonObject) -> JsonObject?,
) {
    val waiting = androidx.compose.runtime.mutableStateListOf<Check>()
    private val room = PageRoom(2, now, timed, note)
    private class Held(val cookies: Map<String, String>, val agent: String, val at: Long)
    private val held = HashMap<String, Held>()
    /** Sites whose check wanted a person: not tried hidden again for a while. */
    private val wants = HashMap<String, Long>()
    private val solving = HashMap<String, Solving>()
    /** What the engine asked and waits for, by its number, to stop when it no longer does. */
    private val asked = HashMap<Long, Job>()
    /** How many places the person waits on now for what the sources find (a video opening): a check of a page asked for in the background is shown only meanwhile. */
    private val waitsNow = androidx.compose.runtime.mutableIntStateOf(0)
    private val waits get() = waitsNow.intValue
    /** Sites whose check the person closed, until when: their pages stay out of sight meanwhile, as the person said no. */
    private val declined = HashMap<String, Long>()
    fun personWaits(on: Boolean) { waitsNow.intValue = (waits + if (on) 1 else -1).coerceAtLeast(0) }
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.strings(k: String) = (this[k] as? JsonObject)?.mapNotNull { (a, b) -> (b as? JsonPrimitive)?.contentOrNull?.let { a to it } }?.toMap().orEmpty()

    /** From the engine: what it asks of a browser. */
    fun event(o: JsonObject) {
        val rid = o.str("rid")?.toLongOrNull() ?: return
        // The extension stopped waiting (its search was left, its time ran out).
        if (o.str("op") == "cancel") { scope.launch { asked.remove(rid)?.cancel() }; return }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            when (o.str("op")) {
                "solve" -> answer(rid, safely { solve(o.str("url").orEmpty(), o.strings("failed")) })
                "fetch" -> answer(rid, safely { fetch(o) })
                "resolve" -> try { safely { resolve(rid, o); null } } finally { answer(rid, null) }
                // A page in an extension's own screen (its web view): shown to the person in a window of its own; or,
                // "hidden", one no screen holds, the extension's own browser, loaded out of sight.
                "page" -> open(rid, o)
                "navigate" -> navigations[rid]?.invoke(o.str("url").orEmpty(), sendable(o.strings("headers")), o["serve"] as? JsonObject)
                    ?: shown[rid]?.load(o.str("url").orEmpty(), sendable(o.strings("headers")))
                "closePage" -> shown.remove(rid)?.close()
                "eval" -> answer(rid, buildJsonObject { put("result", o.str("page")?.toLongOrNull()?.let { shown[it] }?.eval(o.str("script").orEmpty()) ?: "null") })
                else -> answer(rid, null)
            }
        }
        if (o.str("op") !in setOf("solve", "fetch", "resolve")) { job.start(); return }
        scope.launch { asked[rid] = job; job.start(); try { job.join() } finally { asked.remove(rid) } }
    }
    /** Pages of extensions' own screens, by the engine's number for each. */
    private val shown = HashMap<Long, WebPage>()
    private fun sendable(h: Map<String, String>) = h.filterKeys { it.lowercase() !in setOf("user-agent", "cookie", "host", "content-length") }

    /**
     * An extension's web view, as a page the person sees in its own window: the extension hears it start and finish
     * loading, with the site's cookies (what a check left, a sign-in), and what it asks for, as its web view would tell it.
     * A hidden one (no screen holds its web view) is never shown, and goes after [hiddenMs], as a resolve's page does.
     */
    private suspend fun open(rid: Long, o: JsonObject) {
        val url = o.str("url").orEmpty()
        val hidden = (o["hidden"] as? JsonPrimitive)?.booleanOrNull == true
        val page = pages.open() ?: return tell(rid, "closed", url)
        shown[rid] = page
        var at = url
        // A page of the extension's own files, served here: what its script calls goes to the extension, and its
        // addresses are told as the files' own, as Android's web view tells them.
        val bridge = pageBridge(o.objects("interfaces"), o.objects("answering"))
        fun served(s: JsonObject?): Pair<String, String>? {
            val serve = s ?: return null
            val base = pages.serve(serve.str("name") ?: return null, serve.str("folder") ?: return null, bridge) { body -> called(rid, url, body) } ?: return null
            return base to (serve.str("file") ?: return null)
        }
        var serving = served(o["serve"] as? JsonObject)
        fun own(u: String) = serving?.let { (base, file) -> if (u.startsWith(base)) file + u.removePrefix(base) else null } ?: u
        fun address(u: String, s: JsonObject?) = serving?.let { (base, _) -> base + s?.str("path").orEmpty() } ?: u
        page.onGo = { u -> at = own(u); scope.launch { tell(rid, "started", own(u)) } }
        page.onShut = { if (shown.remove(rid) != null) scope.launch { tell(rid, "closed", at) } }
        page.onAsk = { u, m -> if (u.startsWith("http")) scope.launch { reply("webPage", buildJsonObject { put("rid", rid); put("type", "request"); put("url", u); put("method", m) }) } }
        o.str("userAgent")?.takeIf { it.isNotBlank() }?.let { page.agent(it) }
        navigations[rid] = { u, h, s -> served(s)?.let { serving = it }; page.load(if (s != null && serving != null) address(u, s) else u, h) }
        page.load(address(url, o["serve"] as? JsonObject), sendable(o.strings("headers")))
        if (hidden) scope.launch { delay(hiddenMs); if (shown.remove(rid) === page) { page.close(); tell(rid, "closed", at) } }
        // An extension's own page (a game) is its whole screen, as is one it says is: such a game loads its page before
        // putting it in its full-screen window, so the engine can't always tell.
        else if (serving != null || (o["fullScreen"] as? JsonPrimitive)?.booleanOrNull == true) page.showWhole(if (serving != null) titleOf(url) else siteOf(url) ?: url)
        else page.show(if (serving != null) titleOf(url) else siteOf(url) ?: url)
        scope.launch {
            var was = ""; var kept = emptyMap<String, String>()
            while (shown[rid] === page) {
                delay(700)
                val a = runCatching { Json.parseToJsonElement(page.eval("[location.href,document.readyState,document.title]") ?: "null").jsonArray.map { it.jsonPrimitive.content } }.getOrNull()?.toMutableList() ?: continue
                if (!a[0].startsWith("http") && serving?.first?.let { a[0].startsWith(it) } != true) continue
                a[0] = own(a[0])
                val cookies = page.cookies(a[0])
                // Loaded: once each time it comes to be; the cookies whenever they change (a check passed, a sign-in).
                if (a[1] == "complete" && was != "complete") { kept = cookies; tell(rid, "finished", a[0], a[2], cookies) }
                else if (cookies != kept) { kept = cookies; tell(rid, "cookies", a[0], null, cookies) }
                was = a[1]
            }
            navigations.remove(rid)
        }
    }
    /** How each shown page loads again (`navigate`): its address, headers and what is served for it. */
    private val navigations = HashMap<Long, (String, Map<String, String>, JsonObject?) -> Unit>()
    private fun JsonObject.objects(k: String) = (this[k] as? JsonObject)?.mapValues { (_, v) -> (v as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty() }.orEmpty()
    /** A served page's window: named for its folder ("game2048"), not the computer's own address. */
    private fun titleOf(url: String) = url.substringBefore('?').substringBefore('#').trimEnd('/').split('/').dropLast(1).lastOrNull()?.ifBlank { null } ?: "Streamlah"

    /** What page [rid]'s script asked of the extension's interface ([pageBridge]'s post): its answer, as JSON. */
    private suspend fun called(rid: Long, url: String, body: String): String {
        val o = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return "{}"
        val message = buildJsonObject { put("cs3-js", 1); o["name"]?.let { put("name", it) }; o["method"]?.let { put("method", it) }; put("args", o["args"] as? JsonArray ?: JsonArray(emptyList())) }.toString()
        val call = o.str("k") == "call"
        val answer = reply("webPage", buildJsonObject { put("rid", rid); put("type", if (call) "call" else "message"); put("url", url); put("message", message); putJsonArray("cookies") {} })
        if (!call) return "{}"
        return ((answer?.get("result") as? JsonObject) ?: answer?.takeUnless { "id" in it } ?: JsonObject(emptyMap())).toString()
    }
    private suspend fun tell(rid: Long, type: String, url: String, title: String? = null, cookies: Map<String, String> = emptyMap()) {
        val host = siteOf(url).orEmpty()
        reply("webPage", buildJsonObject {
            put("rid", rid); put("type", type); put("url", url); title?.let { put("title", it) }
            putJsonArray("cookies") { cookies.forEach { (k, v) -> addJsonObject { put("domain", host); put("name", k); put("value", v) } } }
        })
    }

    private suspend fun safely(f: suspend () -> JsonObject?) = try { f() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    private suspend fun answer(rid: Long, with: JsonObject?) { reply("webReply", JsonObject((with ?: JsonObject(emptyMap())) + ("rid" to JsonPrimitive(rid)))) }

    /**
     * For a script (a Nuvio scraper, a SkyStream plugin) a site turned away with its check: the headers that pass it,
     * as CloudStream's extensions get them. What was held for the site is taken to have failed, unless just earned.
     */
    suspend fun clear(url: String): Map<String, String>? {
        val site = siteOf(url) ?: return null
        // Where the engine's own are solved, so what is held for each site is kept in one place.
        val g = scope.async { safely { solve(url, held[site]?.cookies.orEmpty()) } }.await() ?: return null
        return headersOf(g.strings("cookies"), g.str("userAgent"))
    }

    /**
     * A SkyStream plugin's captcha ([siteKey] on [url]'s page): its token. The box is put on the site's page out of
     * sight, where many pass by themselves; one still unanswered after [personAfterMs] is shown to the person, only while
     * they wait on what the sources find and not for a site whose check they closed a while ago.
     */
    suspend fun captcha(siteKey: String, url: String): String? = scope.async { safely { room.page("captcha") { solveCaptcha(siteKey, url) } }?.str("token") }.await()
    private suspend fun solveCaptcha(siteKey: String, url: String): JsonObject? {
        val site = siteOf(url) ?: return null
        val page = pages.open() ?: return null
        val shut = CompletableDeferred<Unit>()
        var shown = false
        page.onShut = { if (shown) declined[site] = now() + DECLINED_MS; shut.complete(Unit) }
        try {
            page.load(url, emptyMap())
            // The site's own page first (past its check, where it has one).
            var end = now() + 45_000
            while (true) {
                if (now() > end || shut.isCompleted) return null
                delay(500)
                val g = glance(page) ?: continue
                if (g.blocked) return null
                if (g.onSite && g.ready && !g.checking) break
            }
            page.eval(captchaScript(siteKey))
            val start = now(); end = start + 60_000
            while (now() < end && !shut.isCompleted) {
                delay(500)
                when (val t = runCatching { (Json.parseToJsonElement(page.eval(CAPTCHA_TOKEN) ?: "null") as? JsonPrimitive)?.contentOrNull }.getOrNull()) {
                    null -> {}
                    "!" -> return null
                    else -> return buildJsonObject { put("token", t) }
                }
                if (shown && waits == 0) return null
                // No one to answer it: what passed by itself was all there was.
                if (!shown && now() - start > personAfterMs && (waits == 0 || (declined[site] ?: 0) > now())) return null
                if (!shown && waits > 0 && (declined[site] ?: 0) <= now() && now() - start > personAfterMs) {
                    shown = true
                    page.show(tr("{1} asks whether you are a person", site), inside = true)
                    end = now() + SHOWN_MS
                }
            }
            return null
        } finally { page.onShut = null; page.close() }
    }

    private suspend fun solve(url: String, failed: Map<String, String>): JsonObject? {
        val site = siteOf(url) ?: return null
        held[site]?.let { h ->
            val young = now() - h.at < 60_000
            if (now() - h.at < 25 * 60_000 && (failed.isEmpty() || young || failed.any { (k, v) -> h.cookies[k] != v })) return grant(h, young)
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
    private fun grant(h: Held, earned: Boolean) = buildJsonObject { putJsonObject("cookies") { h.cookies.forEach { (k, v) -> put(k, v) } }; put("userAgent", h.agent); put("earned", earned) }

    private suspend fun hidden(site: String, url: String): Held? {
        val page = pages.open() ?: return null
        try {
            page.load(url, emptyMap())
            var checked = false
            val start = now(); val end = start + 60_000
            while (now() < end) {
                delay(500)
                val g = glance(page) ?: continue
                if (!g.onSite) continue
                if (g.blocked) return null
                if (g.checking) { checked = true; if (now() - start > (if (g.computes) 55_000 else 15_000)) break; continue }
                if (g.ready && (checked || now() - start > 2500)) return keep(site, url, page)
            }
            if (checked) { wants[site] = now() + 5 * 60_000; waiting.removeAll { it.site == site }; waiting += Check(site, url, now()) }
            return null
        } finally { page.close() }
    }
    private suspend fun keep(site: String, url: String, page: WebPage): Held? {
        val cookies = page.cookies(url)
        waiting.removeAll { it.site == site }; wants.remove(site)
        return if (cookies.isEmpty()) null else Held(cookies, page.agent(), now()).also { held[site] = it; SitePasses.keep(site, cookies, it.agent) }
    }

    /** A request from inside one of the site's own pages. */
    private suspend fun fetch(o: JsonObject): JsonObject? = room.page("fetch") {
        val url = o.str("url").orEmpty()
        val origin = Regex("^https?://[^/]+").find(url)?.value ?: return@page null
        val page = pages.open() ?: return@page null
        try {
            page.load("$origin/", emptyMap())
            val end = now() + 30_000
            while (now() < end) { delay(400); val g = glance(page) ?: continue; if (g.blocked) return@page null; if (g.onSite && g.ready && !g.checking) break }
            val method = o.str("method") ?: "GET"
            val init = buildJsonObject {
                put("method", method); put("credentials", "include")
                putJsonObject("headers") { o.strings("headers").forEach { (k, v) -> if (k.lowercase() !in setOf("user-agent", "cookie", "host", "content-length", "origin", "referer", "connection", "accept-encoding")) put(k, v) } }
                if (method !in setOf("GET", "HEAD")) o.str("body")?.let { put("body", it) }
            }
            val name = "__sl" + now()
            page.eval("(function(){window.$name=null;fetch(${JsonPrimitive(url)},$init).then(function(r){return r.text().then(function(t){var h={};r.headers.forEach(function(v,k){h[k]=v});window.$name={status:r.status,url:r.url,headers:h,body:t}})}).catch(function(e){window.$name={failed:String(e)}});return 1})()")
            while (now() < end + 15_000) {
                delay(250)
                val t = page.eval("window.$name")
                if (t != null && t != "null" && t != "undefined") return@page (runCatching { Json.parseToJsonElement(t) }.getOrNull() as? JsonObject)?.takeIf { "status" in it }
            }
            null
        } finally { page.close() }
    }

    /** A page's requests, as it makes them, until the extension has the one it wants. */
    private suspend fun resolve(rid: Long, o: JsonObject) = room.page("video") {
        // Its time begins now, not as it was asked for.
        scope.launch { reply("webStarted", buildJsonObject { put("rid", rid) }) }
        val done = CompletableDeferred<Unit>()
        val script = o.str("script")?.takeIf { it.isNotBlank() }
        val page = pages.open() ?: return@page
        // When the page first asked for a Cloudflare check of its own (a Turnstile box). Its box may be out of the
        // page's reach (a frame within a closed part), so the asking shows that one is coming; but a page may ask
        // long before it puts the box in sight (IDLIX: when Play is pressed, the box after its advert).
        var checkAt = 0L
        fun seen(url: String, method: String) { if (CHECK.containsMatchIn(url) && checkAt == 0L) checkAt = now(); if (url.startsWith("http")) scope.launch {
            if (done.isCompleted) return@launch
            val r = reply("webCaptured", buildJsonObject { put("rid", rid); put("url", url); put("method", method) })
            if ((r?.get("result") as? JsonPrimitive)?.booleanOrNull == true) done.complete(Unit)
        } }
        page.onAsk = ::seen
        page.onGo = { seen(it, "GET") }
        val runs = if (script == null) null else scope.launch { while (isActive) { delay(700); page.eval(script)?.let { r -> reply("webScript", buildJsonObject { put("rid", rid); put("result", r) }) } } }
        try {
            val all = o.strings("headers")
            // The name the extension loads its page by: what the page hands out is often tied to it.
            all.entries.firstOrNull { it.key.equals("User-Agent", true) }?.let { page.agent(it.value) }
            val url = o.str("url").orEmpty()
            page.load(url, all.filterKeys { it.lowercase() !in setOf("user-agent", "cookie", "host", "content-length") })
            // Closed by the person (once shown): over.
            val site = siteOf(url) ?: url
            var shown = false
            page.onShut = { if (shown) declined[site] = now() + DECLINED_MS; done.complete(Unit) }
            val start = now()
            var until = start + (o.str("timeoutMs")?.toLongOrNull() ?: 30_000).coerceIn(1000, 90_000)
            while (!done.isCompleted && now() < until) {
                // Shown, and the person no longer waits (they left the video, or it plays): it goes.
                if (shown && waits == 0) break
                // A check within the page (a Turnstile box) in sight and still no answer a while on: the person sees
                // the page and answers it; only while they wait on what it finds, and not for a site whose check they
                // closed a while ago. Its box once it is in sight, not while an advert plays first, which would show
                // them a page with nothing to answer; one asked for that never comes into sight, after a while.
                if (!shown && waits > 0 && (declined[site] ?: 0) <= now() && now() - start > personAfterMs &&
                    ((checkAt > 0 && now() - checkAt > UNSEEN_BOX_MS) || wantsPerson(page))) {
                    shown = true
                    page.show(tr("{1} asks whether you are a person", site), inside = true)
                    until = maxOf(until, now() + SHOWN_MS)
                }
                withTimeoutOrNull(1000) { done.await() }
            }
        } finally { runs?.cancel(); page.onAsk = null; page.onShut = null; page.close() }
    }

    /**
     * A check box in the page that is in sight: Cloudflare's frame, or what holds a Turnstile box (where its frame is out of
     * the page's reach, within a closed part); at least the size of one, shown, and not under anything (an advert).
     * Below the fold counts: the person scrolls to it. One that passes by itself goes, or stays hidden.
     */
    private suspend fun wantsPerson(page: WebPage): Boolean = page.eval(BOX_IN_SIGHT)?.trim() == "true"

    private companion object {
        /** How long a site whose check the person closed isn't shown to them again. */
        const val DECLINED_MS = 10 * 60_000L
        const val SHOWN_MS = 120_000L
        val CHECK = Regex("""challenges\.cloudflare\.com/(turnstile|cdn-cgi/challenge-platform)""")
        /** How long after a page asked for a check whose box isn't found in sight it is shown to the person all the same. */
        const val UNSEEN_BOX_MS = 45_000L
        const val BOX_IN_SIGHT = "(function(){function seen(e){var r=e.getBoundingClientRect();if(r.width<100||r.height<40)return false;" +
            "for(var a=e;a&&a.nodeType===1;a=a.parentElement){var s=getComputedStyle(a);if(s.display==='none'||s.visibility==='hidden'||parseFloat(s.opacity)<0.1)return false}" +
            "var x=r.left+r.width/2,y=r.top+r.height/2;if(x<0||y<0||x>innerWidth||y>innerHeight)return true;" +
            "var t=document.elementFromPoint(x,y);return !!t&&(t===e||e.contains(t)||t.contains(e))}" +
            "return Array.prototype.some.call(document.querySelectorAll('iframe'),function(f){return /challenges\\.cloudflare\\.com/.test(f.src)&&seen(f)})||" +
            "Array.prototype.some.call(document.querySelectorAll('.cf-turnstile,[class*=\"turnstile\"],[id*=\"turnstile\"],[data-sitekey]'),seen)})()"
    }

    private class Glance(val onSite: Boolean, val ready: Boolean, val checking: Boolean, val computes: Boolean, val blocked: Boolean)
    private suspend fun glance(page: WebPage): Glance? = runCatching {
        val a = Json.parseToJsonElement(page.eval("[document.title,location.href,document.readyState,typeof window._cf_chl_opt!=='undefined',typeof window.gokuProps!=='undefined']") ?: return null).jsonArray.map { it.jsonPrimitive }
        val title = a[0].content; val kind = checkOf(title); val goku = a[4].booleanOrNull == true || a[4].content == "1"; val cf = a[3].booleanOrNull == true || a[3].content == "1"
        Glance(a[1].content.startsWith("http"), a[2].content == "complete" || a[2].content == "interactive", cf || goku || kind != null, goku || kind == true, title.startsWith("attention required", true) || title.startsWith("access denied", true))
    }.getOrNull()

    /** The check, to the person. True once it has let them through. */
    suspend fun show(check: Check): Boolean {
        val page = pages.open() ?: return false
        val shut = CompletableDeferred<Unit>()
        page.onShut = { shut.complete(Unit) }
        page.load(check.url, emptyMap()); page.show(tr("{1} asks whether you are a person", check.site), inside = true)
        return try { coroutineScope {
            val passed = async {
                var clear = 0
                while (true) {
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
            through
        } } finally { page.onShut = null; page.close() }
    }

    /**
     * [url]'s page to the person, loaded as an extension's own web view would load it ([agent]), until they close it: the
     * cookies it left then (what a site's own check, as BatCave's, gave them), for the extension's requests; held too, as a
     * check's are, for the CloudStream engine's clearance of the site.
     */
    suspend fun visit(url: String, agent: String?): Map<String, String>? {
        val page = pages.open() ?: return null
        val shut = CompletableDeferred<Unit>()
        page.onShut = { shut.complete(Unit) }
        agent?.takeIf { it.isNotBlank() }?.let { page.agent(it) }
        page.load(url, emptyMap()); page.show(siteOf(url) ?: url, inside = true)
        return try {
            shut.await()
            val cookies = page.cookies(url)
            if (cookies.isNotEmpty()) passed(url, cookies, page.agent())
            cookies
        } finally { page.onShut = null; page.close() }
    }
    /** What the site let the person through with, for a CloudStream extension's next check there (its clearance); none: forgotten. */
    fun passed(url: String, cookies: Map<String, String>, agent: String) {
        val site = siteOf(url) ?: return
        if (cookies.isEmpty()) { held.remove(site); SitePasses.drop(site); return }
        held[site] = Held(cookies, agent, now()).also { SitePasses.keep(site, cookies, it.agent) }; waiting.removeAll { it.site == site }; wants.remove(site)
    }

    private val runs = Semaphore(2)
    /** A Yorin extension's page ([runPage]): hidden, unless it asks to be seen (a captcha for the person). */
    suspend fun run(o: JsonObject): JsonObject? = runs.withPermit {
        val page = pages.open() ?: return null
        runPage(page, o, now) { p -> p.show(siteOf((o["url"] as? JsonPrimitive)?.contentOrNull.orEmpty()) ?: "", inside = true) }
    }

    /** A service's own page to sign in on; its way back is taken before it loads, as nothing is there. */
    suspend fun signIn(name: String, url: String, back: String): String? {
        siteOf(url)?.let { pages.forget(it) }
        val page = pages.open() ?: return null
        val done = CompletableDeferred<String?>()
        page.stopAt = back; page.onGo = { u -> if (under(u, back)) done.complete(u) }
        page.onShut = { done.complete(null) }
        page.load(url, emptyMap()); page.show(tr("Sign in to {1}", name))
        return try { done.await() } finally { page.onShut = null; page.close() }
    }
}

/** What passes a site's check, as a request's headers. */
fun headersOf(cookies: Map<String, String>, agent: String?): Map<String, String>? = buildMap {
    if (cookies.isNotEmpty()) put("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
    agent?.takeIf { it.isNotBlank() }?.let { put("User-Agent", it) }
}.takeIf { "Cookie" in it }

fun under(u: String, at: String) = u == at || u.startsWith("$at/") || u.startsWith("$at?") || u.startsWith("$at#")

/** Sent into pages where the system doesn't tell what they ask for: `SEEN(url, method)` is put in its place. */
fun watchScript(tell: String) = """
(function(){ if (window.__slSeen) return; window.__slSeen = 1;
  var T = function(u, m) { try { u = new URL(String(u), location.href).href; $tell } catch (e) {} };
  var f = window.fetch; if (f) window.fetch = function(i, o) { T(i && i.url || i, (o && o.method) || (i && i.method) || 'GET'); return f.apply(this, arguments); };
  var x = XMLHttpRequest.prototype.open; XMLHttpRequest.prototype.open = function(m, u) { T(u, m); return x.apply(this, arguments); };
  try { new PerformanceObserver(function(l) { l.getEntries().forEach(function(e) { T(e.name, 'GET'); }); }).observe({ type: 'resource', buffered: true }); } catch (e) {}
  var p = HTMLMediaElement.prototype, d = Object.getOwnPropertyDescriptor(p, 'src'); if (d && d.set) Object.defineProperty(p, 'src', { get: d.get, set: function(v) { T(v, 'GET'); d.set.call(this, v); } });
  new MutationObserver(function(l) { l.forEach(function(m) { m.addedNodes.forEach(function(n) { if (n.tagName === 'IFRAME' || n.tagName === 'VIDEO' || n.tagName === 'SOURCE') { if (n.src) T(n.src, 'GET'); } }); }); }).observe(document, { childList: true, subtree: true });
})();
"""

/** [html] with [bridge] run before any script of its own: at the top of its head, or its very start. Its calls go to [at] (`/…/__sl`). */
fun withBridge(html: String, bridge: String, at: String): String {
    if (bridge.isEmpty()) return html
    val tag = "<script>window.__slAt=${JsonPrimitive(at)};$bridge</script>"
    val head = Regex("<head(\\s[^>]*)?>", RegexOption.IGNORE_CASE).find(html) ?: return tag + html
    return html.substring(0, head.range.last + 1) + tag + html.substring(head.range.last + 1)
}

/** What a served page's file is, by its name. */
fun pageType(name: String) = when (name.substringAfterLast('.', "").lowercase()) {
    "html", "htm" -> "text/html; charset=utf-8"
    "js", "mjs" -> "text/javascript; charset=utf-8"
    "css" -> "text/css; charset=utf-8"
    "json", "map" -> "application/json; charset=utf-8"
    "txt" -> "text/plain; charset=utf-8"
    "svg" -> "image/svg+xml"
    "png" -> "image/png"; "jpg", "jpeg" -> "image/jpeg"; "gif" -> "image/gif"; "webp" -> "image/webp"; "ico" -> "image/x-icon"
    "mp3" -> "audio/mpeg"; "ogg" -> "audio/ogg"; "wav" -> "audio/wav"; "m4a" -> "audio/mp4"
    "mp4" -> "video/mp4"; "webm" -> "video/webm"
    "woff" -> "font/woff"; "woff2" -> "font/woff2"; "ttf" -> "font/ttf"; "otf" -> "font/otf"
    "wasm" -> "application/wasm"; "xml" -> "application/xml"
    else -> "application/octet-stream"
}
