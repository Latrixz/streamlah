package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

/**
 * A person's sign-in to one of their websites (a members' site, as MovieBoxPro's "private club"): the cookies the site gave
 * the app's browser once they signed in there, and the browser's name it gave them to. Kept as the website's secret
 * ("server-<id>"), so it syncs and goes in a locked backup as a media server's password does.
 */
@Serializable data class SiteSignIn(val cookies: Map<String, String>, val agent: String? = null) {
    fun text(): String = signInJson.encodeToString(serializer(), this)
    companion object {
        fun of(text: String?): SiteSignIn? = text?.let { runCatching { signInJson.decodeFromString(serializer(), it) }.getOrNull() }?.takeIf { it.cookies.isNotEmpty() }
    }
}
private val signInJson = Json { ignoreUnknownKeys = true }

/**
 * The sign-ins to the person's websites, by site: what a website's pages are asked for with ([SitePasses.of]), and put into
 * the app's browser before a page of the site is loaded out of sight where it hasn't them (a sign-in that came from another
 * device: [ready]).
 */
object SiteSignIns {
    @kotlin.concurrent.Volatile private var held: Map<String, SiteSignIn> = emptyMap()
    /** Sites whose sign-in this device's browser has (looked at, or put in) this run. */
    @kotlin.concurrent.Volatile private var inBrowser: Set<String> = emptySet()
    private val lock = Mutex()

    /** The sign-ins as they are kept now: [all] by each website's address. One that changed is put into the browser again. */
    fun keep(all: Map<String, SiteSignIn>) {
        val bySite = all.mapNotNull { (address, s) -> siteOf(address)?.let { it to s } }.toMap()
        inBrowser = inBrowser.filter { site -> held[site] == bySite[site] }.toSet()
        held = bySite
    }
    /** Signed in here, in the browser, just now: it has what the site gave. */
    fun signedIn(address: String, s: SiteSignIn) { siteOf(address)?.let { site -> held = held + (site to s); inBrowser = inBrowser + site } }
    /** One website's, as it is kept now ([s] null: none): put into the browser again where it changed. */
    fun keepOne(address: String, s: SiteSignIn?) {
        val site = siteOf(address) ?: return
        if (held[site] != s) inBrowser = inBrowser - site
        held = if (s == null) held - site else held + (site to s)
    }
    fun forget(address: String) { siteOf(address)?.let { site -> held = held - site; inBrowser = inBrowser - site } }
    fun of(url: String): SiteSignIn? = if (url.startsWith("http", true)) siteOf(url)?.let { held[it] } else null
    fun has(url: String) = of(url) != null

    /** Only its Cookie header: for a video of the site itself, asked for by the player with the site's sign-in. */
    fun cookie(url: String): Map<String, String> = of(url)?.let { s -> mapOf("Cookie" to s.cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }) }.orEmpty()

    /**
     * Before a page of [url]'s site is loaded out of sight: where the person signed in to it (here or on another device) and
     * the browser here hasn't its cookies, they are put into it, on a page of the site, once a run.
     */
    suspend fun ready(platform: Platform, url: String) {
        val site = siteOf(url) ?: return
        val s = held[site] ?: return
        if (site in inBrowser) return
        lock.withLock {
            if (site in inBrowser || held[site] != s) return
            try { putInto(platform, url, s) } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
            inBrowser = inBrowser + site
        }
    }

    private suspend fun putInto(platform: Platform, url: String, s: SiteSignIn) {
        val page = platform.hiddenPage("") ?: return
        try {
            val there = runCatching { page.cookies(url) }.getOrNull().orEmpty()
            if (s.cookies.all { (k, v) -> there[k] == v }) return
            val origin = Regex("^https?://[^/?#]+", RegexOption.IGNORE_CASE).find(url)?.value ?: return
            page.load("$origin/", emptyMap())
            // Its page there, at least begun: cookies are the site's from then on.
            withTimeoutOrNull(15_000) {
                while (true) {
                    val at = runCatching { page.eval("location.hostname") }.getOrNull()?.trim('"')
                    if (at != null && siteOf("https://$at") == siteOf(url)) break
                    delay(300)
                }
            } ?: return
            page.eval(cookieScript(url, s.cookies))
        } finally { runCatching { page.close() } }
    }
}

/**
 * Sets [cookies] on [url]'s site from a page of it: for the whole site (a "__Host-" cookie for its own host only, as it must
 * be), a year, secure where the site is. One the site keeps from scripts (HttpOnly) is sent all the same once set so.
 */
fun cookieScript(url: String, cookies: Map<String, String>): String {
    val site = siteOf(url).orEmpty()
    val secure = url.startsWith("https", true)
    val lines = cookies.entries.joinToString("") { (k, v) ->
        val attrs = "; path=/; max-age=31536000" + (if (secure) "; secure" else "") + (if (k.startsWith("__Host-") || site.isEmpty()) "" else "; domain=.$site")
        "try{document.cookie=${JsonPrimitive("$k=$v$attrs")};}catch(e){}"
    }
    return "(function(){$lines return 1})()"
}

/**
 * Where a website's first page is only its door for members: few titles, and its links its sign-in pages (or a password
 * asked for). The address to sign in at: its sign-in page, else the page itself. Null where it shows what it has.
 */
fun signInAt(dom: AidokuDom, html: String, base: String): String? {
    if (cardsIn(dom, html, base) >= 4) return null
    val doc = runCatching { dom.parse(html, base, false) }.getOrNull() ?: return null
    val links = dom.select(doc, "a[href]").orEmpty().mapNotNull { resolveAddress(base, dom.attr(it, "href").trim()) }
        .filter { siteOf(it) == siteOf(base) }.map { it.substringBefore('#') }.distinct()
    val doors = links.filter { signInPath.containsMatchIn(it.substringAfter("://").substringAfter('/', "").let { p -> "/$p" }) }
    val password = dom.select(doc, "input[type=password]").orEmpty().isNotEmpty()
    if (!password && doors.isEmpty()) return null
    // A site with its own pages around a sign-in link (its menu, its footer) is one that shows them to anyone.
    if (!password && links.size - doors.size > 6) return null
    return doors.firstOrNull { signInFirst.containsMatchIn(it) } ?: doors.firstOrNull() ?: base
}
private val signInPath = Regex("(?i)/(login|log-in|signin|sign-in|sign_in|logon|auth|account/login|users?/sign_in|member/login|index/login)(/|\\?|$|\\.)")
/** Of its doors, the plain one first: not a QR code's or a code's. */
private val signInFirst = Regex("(?i)/(login|signin|sign-in|log-in|sign_in)(\\?|/?$|\\.html?$)")
