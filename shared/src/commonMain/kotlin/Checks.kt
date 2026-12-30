package com.streamlah

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import coil3.network.httpHeaders
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive

/** A site that wants to see a person before it answers; [at] when it last asked (the clock's time). */
@Immutable data class Check(val site: String, val url: String, val at: Long = 0)

// Made once, not at each call: [siteOf] is asked often, by the player as it is composed among others.
private val HOST = Regex("^https?://(?:[^/@]*@)?([^/:?#]+)", RegexOption.IGNORE_CASE)
private val NUMBERED = Regex("[0-9.]+")

/** The part of an address its owner registers: "a.b.co.uk" is of "b.co.uk". */
fun siteOf(url: String): String? {
    val host = HOST.find(url.trim())?.groupValues?.get(1)?.lowercase()?.trim('.') ?: return null
    if (NUMBERED.matches(host)) return host
    val p = host.split('.')
    if (p.size <= 2) return host
    val two = p[p.size - 2] in setOf("co", "com", "net", "org", "gov", "edu", "ac") && p.last().length == 2
    return p.takeLast(if (two) 3 else 2).joinToString(".")
}

/** Whether a page's title is a check's: null is none, true one that only computes, false one that may want a person. */
fun checkOf(title: String): Boolean? {
    val t = title.trim()
    fun of(p: String) = Regex(p, RegexOption.IGNORE_CASE).containsMatchIn(t)
    return when {
        of("^(making sure you('|’|&#39;)re not a bot|проверяем, что вы не бот|vercel security checkpoint|verification\\.\\.\\.$)") -> true
        of("^(just a moment|un instant|einen moment|un momento|um momento|een ogenblik|chwileczkę|один момент|bir dakika|しばらくお待ちください|请稍候|請稍候|잠시만 기다리십시오|performing security verification|checking your browser|security check)|ddos-guard") -> false
        else -> null
    }
}

/**
 * The check [error] came from: one whose site it names, else one asked for while it was being found (in the last few
 * minutes). Never an older one of another source's: a manga's failure once offered an Arabic films site's check. Nor a
 * fresh one of a site that is [others]', which only happened to ask meanwhile: a novel of Kayn Scans offered kenmanga.com's
 * (GitHub issue 51).
 */
fun checkFor(checks: List<Check>, error: String?, now: Long, others: Set<String> = emptySet()): Check? =
    checks.lastOrNull { error != null && it.site in error } ?: checks.lastOrNull { it.at > 0 && now - it.at in 0..CHECK_FRESH_MS && it.site !in others }
const val CHECK_FRESH_MS = 3 * 60_000L

/** The sites that are the own ones of [installed]'s sources other than [source] (its id): none where that isn't among them. */
fun othersSites(installed: List<Installed>, source: String?): Set<String> {
    val mine = installed.firstOrNull { i -> i.sources.any { it.id == source } } ?: return emptySet()
    fun sites(i: Installed) = (i.info.sites + i.sources.flatMap { s -> listOfNotNull(s.site, s.headers?.entries?.firstOrNull { it.key.equals("Referer", true) }?.value) }).mapNotNull(::siteOf)
    return installed.filter { it !== mine }.flatMapTo(HashSet(), ::sites) - sites(mine).toSet()
}

/** The check [error] of [source] (its id) came from ([checkFor]), if any. */
@Composable
fun Store.siteCheck(error: String?, source: String?): Check? {
    val others = remember(saved.installed, source) { othersSites(saved.installed, source) }
    return checkFor(platform.checks, error, platform.now(), others)
}

/** Where something of [source] (its id, where it is one's) couldn't be reached ([error]) and a site asks for a person: shows it to them, then [again]. */
@Composable
fun CheckButton(error: String?, modifier: Modifier = Modifier, source: String? = null, again: () -> Unit) {
    val store = LocalStore.current
    val check = store.siteCheck(error, source) ?: return
    val scope = rememberCoroutineScope()
    Button(tr("Open {1}'s check", check.site), null, Look.Primary, modifier) { scope.launch { if (store.platform.openCheck(check)) again() } }
}

/** Whether a source's failure asks for its site in a web view first (Mihon's extensions say so in their words). */
fun wantsSite(error: String?) = error != null && Regex("web ?view", RegexOption.IGNORE_CASE).containsMatchIn(error)

/**
 * Whether [t]'s page on its source's site ([page], else its own) can be opened in the app's own browser ([visitSite]): a
 * Mihon or Aniyomi source's, as its extension names it, a CloudStream one's from the title, an LNReader one's as its plugin
 * gives it; not where it has none or this device no browser.
 */
fun Store.visitable(t: Title?, page: String? = null): Boolean {
    val source = t?.let { source(it.source) } ?: return false
    if (!platform.visits) return false
    return source.manga != null || (source.addon == null && source.server == null && !source.sky && (page?.takeIf { it.startsWith("http") } ?: sitePage(t)) != null)
}

/**
 * [t]'s page on its source's site ([page], else its own), in the app's own browser (as Mihon's and CloudStream's Open in WebView), until the
 * person closes it: what the site's check gave them (Cloudflare's, a site's own) then goes with the source's requests,
 * and a page that wouldn't load may load. True once they have been there.
 */
suspend fun Store.visitSite(t: Title, page: String? = null): Boolean {
    val source = source(t.source) ?: return false
    if (source.manga != null) return openSite(source, t)
    val url = page ?: sitePage(t) ?: return false
    val agent = source.headers?.entries?.firstOrNull { it.key.equals("User-Agent", true) }?.value
    return visitPage(url, agent) != null
}

/** Where a source's page failed: its site in the app's own browser ([visitSite]), then [again]. First where its extension asked for that (Mihon's say so). */
@Composable
fun SiteButton(error: String?, sourceId: String?, t: Title?, modifier: Modifier = Modifier, look: Look = Look.Primary, again: () -> Unit) {
    val store = LocalStore.current
    if (error == null) return
    val source = sourceId?.let { store.source(it) } ?: return
    // Where it has no title yet (Home), the source's own site: a manga source's named by its extension, a CloudStream one's mainUrl.
    val title = t ?: if (store.hasSite(source)) null else return
    if (title != null && !store.visitable(title)) return
    val scope = rememberCoroutineScope()
    Button(tr("Open the site in the app"), Icons.globe, if (wantsSite(error)) look else Look.Plain, modifier) { scope.launch { if (if (title != null) store.visitSite(title) else store.visitSource(source)) again() } }
}

/** The server this network keeps from a source, as its [error] says ([blockedIn]): null until that is known. Once Secure DNS is on it asks [again] by itself. */
@Composable
fun rememberBlocked(error: String?, again: () -> Unit): String? {
    val store = LocalStore.current; val dns = store.netPrefs.dns
    var blocked by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(error, dns) {
        if (blocked != null && error != null && dns != Resolver.Off) { blocked = null; again() } else { blocked = null; blocked = store.platform.blockedIn(error, dns) }
    }
    return blocked
}

/** What a page says where this network keeps [host] from it. */
fun blockedSaid(host: String) = tr("This network seems to block {1}. Secure DNS gets around most blocks.", host)

/** A title's page on its site, to the person: in the app's own browser (its check's cookies kept for the source), or the device's. */
fun Nav.openSite(store: Store, scope: kotlinx.coroutines.CoroutineScope, t: Title, web: String, again: () -> Unit) {
    if (!store.visitable(t, web)) return open(store, t.name, web)
    sheet = Sheet(tr("Open the site"), tr("In the app, a check you pass there counts for the source too"), listOf(
        tr("In the app") to { scope.launch { if (store.visitSite(t, web)) again() }; Unit },
        tr("In the browser") to { open(store, t.name, web) },
    ))
}

/**
 * A captcha's box with a plugin's [siteKey], over the site's own page (the key is the site's, and good only there):
 * Turnstile (0x4…, and Cloudflare's test keys 1x…), hCaptcha (a UUID), else reCAPTCHA. Its token is then in `window.__slCap.token`.
 */
fun captchaScript(siteKey: String): String {
    val kind = when {
        Regex("^[0-9]x[0-9A-Za-z_-]+$").matches(siteKey) -> "turnstile"
        Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$", RegexOption.IGNORE_CASE).matches(siteKey) -> "hcaptcha"
        else -> "grecaptcha"
    }
    val src = when (kind) {
        "turnstile" -> "https://challenges.cloudflare.com/turnstile/v0/api.js?onload=__slCapLoad&render=explicit"
        "hcaptcha" -> "https://js.hcaptcha.com/1/api.js?onload=__slCapLoad&render=explicit"
        else -> "https://www.google.com/recaptcha/api.js?onload=__slCapLoad&render=explicit"
    }
    return """
(function(k){ if (window.__slCap) return 1; window.__slCap = { token: null };
  var d = document.createElement('div'); d.style.cssText = 'position:fixed;left:0;top:0;right:0;bottom:0;z-index:2147483647;background:#fff;display:flex;align-items:center;justify-content:center';
  var w = document.createElement('div'); d.appendChild(w); (document.body || document.documentElement).appendChild(d);
  var done = function(t){ if (t) window.__slCap.token = String(t); };
  window.__slCapLoad = function(){ try { window.$kind.render(w, { sitekey: k, callback: done }); } catch (e) { window.__slCap.failed = String(e); } };
  if (window.$kind && window.$kind.render) { window.__slCapLoad(); return 1; }
  var s = document.createElement('script'); s.src = ${JsonPrimitive(src)}; s.async = true;
  s.onerror = function(){ window.__slCap.failed = 'not loaded'; };
  (document.head || document.documentElement).appendChild(s); return 1;
})(${JsonPrimitive(siteKey)})"""
}

/** What a page with [captchaScript] has come to: a token, "!" where the box can't be had there, else null. */
const val CAPTCHA_TOKEN = "(function(){var c=window.__slCap;return !c?null:c.token?c.token:c.failed?'!':null})()"

/**
 * What the app's browser was let through a site's check with (its cookies and the user agent it went as), for the
 * pictures of that site: covers on a site behind Cloudflare (an LNReader plugin's, as SakuraNovel's) are turned away
 * without them as its pages are, when the source's own requests had them.
 */
object SitePasses {
    @kotlin.concurrent.Volatile private var held: Map<String, Map<String, String>> = emptyMap()
    /** What the platform keeps of a site's check between runs (Android's web view's cookies), where it has one. */
    @kotlin.concurrent.Volatile var lasting: ((url: String) -> Map<String, String>?)? = null

    fun keep(site: String, cookies: Map<String, String>, agent: String?) { headersOf(cookies, agent)?.let { h -> held = held + (site to h) } }
    /** What was held of [site] gone (a website signed out of: a visit to sign in held its cookies too). */
    fun drop(site: String) { held = held - site }

    /** The headers [url] is asked for with: its site's pass where the request has no cookie of its own, else none. */
    fun of(url: String, own: (String) -> String? = { null }): Map<String, String>? {
        if (!url.startsWith("http", true) || own("Cookie") != null) return null
        val site = siteOf(url) ?: return null
        val pass = held[site] ?: runCatching { lasting?.invoke(url) }.getOrNull()
        // The person's sign-in to it ([SiteSignIns]), with the check's pass where it has one too (the pass's browser name then).
        val signIn = SiteSignIns.of(url) ?: return pass
        val cookies = signIn.cookies + pass?.get("Cookie").orEmpty().split(';').mapNotNull { p -> p.indexOf('=').takeIf { it > 0 }?.let { p.substring(0, it).trim() to p.substring(it + 1).trim() } }.toMap()
        return headersOf(cookies, pass?.get("User-Agent") ?: signIn.agent)
    }
}

/**
 * What a picture is asked for as where its request names nothing: the app by its name. Picture servers turn away what they
 * take for a robot, and each takes a different thing for one: Asura Scans' and Weeb Central's OkHttp's own name (what
 * Android and computers sent), Atsumaru's a browser's without its cookies. The app's own name passed every one of Yorin's
 * sources' that any name did (79 of 85, 2026-12-16).
 */
val PICTURE_AGENT get() = "StreamLah/$APP_VERSION"

/** Pictures drawn as SVG: a website's icon often is one (cinezo's /icon.svg), and nothing read them. Each device's picture loader has it. */
val SvgPictures: coil3.decode.Decoder.Factory get() = coil3.svg.SvgDecoder.Factory()

/** A picture is asked for by the app's name ([PICTURE_AGENT]) where its request names nothing else. */
object PictureAgent : coil3.intercept.Interceptor {
    override suspend fun intercept(chain: coil3.intercept.Interceptor.Chain): coil3.request.ImageResult {
        val r = chain.request
        if (r.httpHeaders["User-Agent"] != null) return chain.proceed()
        return chain.withRequest(r.newBuilder().httpHeaders(r.httpHeaders.newBuilder().set("User-Agent", PICTURE_AGENT).build()).build()).proceed()
    }
}

/** A picture of a site whose check the app's browser passed is asked for as that browser was let through ([SitePasses]). */
object PassedPictures : coil3.intercept.Interceptor {
    override suspend fun intercept(chain: coil3.intercept.Interceptor.Chain): coil3.request.ImageResult {
        val r = chain.request
        val url = (r.data as? String) ?: (r.data as? coil3.Uri)?.toString() ?: return chain.proceed()
        val own = r.httpHeaders
        val pass = SitePasses.of(url) { own[it] } ?: return chain.proceed()
        val headers = own.newBuilder().apply { pass.forEach { (k, v) -> set(k, v) } }.build()
        return chain.withRequest(r.newBuilder().httpHeaders(headers).build()).proceed()
    }
}
