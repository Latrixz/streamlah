package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/**
 * What an ad blocker's filter lists (EasyList's syntax) say, as far as a browser here can do it: the servers never asked
 * ([any]; [third] only from another site's page), and the parts of pages hidden (on every site, and on a site of its own).
 * What only an extension of Chrome's could do (rules on an address's path, scripts put into a page) is left out.
 */
class Filters(
    /** Servers never asked, and any server under one of them: each a part of a site ("ads.example.com"). */
    val any: Set<String>,
    /** Servers never asked from another site's page: whole sites, whose own pages work where the person is on them, and $third-party rules'. */
    val third: Set<String>,
    private val generic: List<String>,
    private val site: Map<String, List<String>>,
    /** Selectors not hidden on a site (its #@# exceptions, a rule's ~site). */
    private val off: Map<String, Set<String>>,
    /** Which lists, and when: the platforms' compiled rules are kept by it. */
    val id: String,
    /** Ad servers whose pages aren't opened either: the ad list's rules for all a server has, and those that say `document`. */
    val pages: Set<String> = emptySet(),
) {
    /**
     * A page at [host] isn't gone to: an ad's own. Never for a rule about what other sites load from a server (`$third-party`,
     * a kind of request) or a tracker's: with those, links to SoundCloud, Xing or Ahrefs were stopped, Google's results too.
     */
    fun refusesPage(host: String): Boolean = host.lowercase().trim('.').let { it.isNotEmpty() && under(it, pages) }

    /** A request to [host] from a page at [page] (an address or a server) is never sent. */
    fun refuses(host: String, page: String?): Boolean {
        val h = host.lowercase().trim('.')
        if (h.isEmpty()) return false
        if (under(h, any)) return true
        if (third.isEmpty() || !under(h, third)) return false
        val from = page?.let { hostIn(it) ?: it }?.lowercase().orEmpty()
        return from.isEmpty() || siteOf("https://$h/") != siteOf("https://$from/")
    }

    /** The selectors hidden on [host]'s pages. */
    fun hiddenOn(host: String): List<String> {
        val chain = chain(host)
        val no = chain.flatMap { off[it].orEmpty() }.toSet()
        val own = chain.flatMap { site[it].orEmpty() }
        return (generic + own).let { all -> if (no.isEmpty()) all else all.filter { it !in no } }.distinct()
    }

    @kotlin.concurrent.Volatile private var last: Pair<String, String>? = null
    /** Run in a page of [host]: what the lists hide there is hidden, once (again only where another site's page came). */
    fun hideScript(host: String): String {
        val h = host.lowercase()
        last?.let { (k, v) -> if (k == h) return v }
        val list = JsonArray(hiddenOn(h).map { JsonPrimitive(it) }).toString()
        val s = HIDE.replace("__LIST__", list).replace("__KEY__", JsonPrimitive("$id|$h").toString())
        last = h to s
        return s
    }

    private val ruled by lazy { any.map { it to false } + third.map { it to true } }
    /** How many pieces of WebKit's content rules [contentRules] gives: compiled one at a time, a piece needs less memory (an iPhone's). */
    val ruleParts get() = (ruled.size + RULES_A_PART - 1) / RULES_A_PART
    /** WebKit's content rules for these servers, piece [part] of [ruleParts]: one rule each, as WebKit has no "or". */
    fun contentRules(part: Int): String {
        val b = StringBuilder(RULES_A_PART * 120).append('[')
        for ((h, third) in ruled.subList((part * RULES_A_PART).coerceAtMost(ruled.size), ((part + 1) * RULES_A_PART).coerceAtMost(ruled.size))) {
            if (b.length > 1) b.append(',')
            b.append("{\"trigger\":{\"url-filter\":\"^https?://([^/]*\\\\.)?").append(h.replace(".", "\\\\.")).append("[:/]\"")
            if (third) b.append(",\"load-type\":[\"third-party\"]")
            b.append("},\"action\":{\"type\":\"block\"}}")
        }
        return b.append(']').toString()
    }

    companion object {
        const val RULES_A_PART = 25_000
        private fun under(host: String, set: Set<String>): Boolean {
            var h = host
            while (true) {
                if (h in set) return true
                val dot = h.indexOf('.')
                if (dot < 0 || h.indexOf('.', dot + 1) < 0) return false
                h = h.substring(dot + 1)
            }
        }
        /** [host] and the servers it is under, down to its last two names ("a.b.example.com", …, "example.com"). */
        private fun chain(host: String): List<String> {
            val out = ArrayList<String>(); var h = host.lowercase().trim('.')
            while (h.isNotEmpty()) { out += h; val dot = h.indexOf('.'); if (dot < 0) break; h = h.substring(dot + 1); if ('.' !in h) break }
            return out
        }

        private val DOMAIN = Regex("[a-z0-9_-]+(\\.[a-z0-9_-]+)+")
        /** Selectors of extended syntax (uBlock's, AdGuard's, Adblock Plus's): a browser's CSS can't read them. */
        private val EXTENDED = Regex(":(-abp-[a-z-]+|has-text|contains|xpath|matches-[a-z-]+|upward|remove|style|min-text-length|watch-attr|others|if|if-not|nth-ancestor)\\(")
        /** Options that make a rule something other than "never ask this server": skipped. */
        private val ODD = setOf("popup", "badfilter", "csp", "redirect", "redirect-rule", "removeparam", "rewrite", "replace", "1p", "first-party", "header", "permissions", "urltransform", "empty", "mp4", "generichide", "elemhide", "genericblock", "denyallow", "to", "method")
        /** Kinds of request a rule may be for. One for none of [MOST] ("ping", "image", a frame) isn't about the server as a whole: skipped, as which kind a request is isn't known here. */
        private val KINDS = setOf("script", "xmlhttprequest", "xhr", "document", "doc", "all", "image", "stylesheet", "css", "object", "subdocument", "frame", "ping", "beacon", "websocket", "webrtc", "font", "media", "other")
        private val MOST = setOf("script", "xmlhttprequest", "xhr", "document", "doc", "all")

        /** Read from the lists' texts. [id] says which lists, and when they came. */
        fun parse(texts: List<String>, id: String): Filters {
            val any = HashSet<String>(); val third = HashSet<String>(); val allowed = HashSet<String>()
            val generic = LinkedHashSet<String>(); val site = HashMap<String, MutableList<String>>(); val off = HashMap<String, MutableSet<String>>()
            val nowhere = HashSet<String>(); val pages = HashSet<String>()
            for (text in texts) { val trackers = "Title: EasyPrivacy" in text.take(2000); for (raw in text.lineSequence()) {
                val l = raw.trim()
                if (l.isEmpty() || l[0] == '!' || l[0] == '[') continue
                val hide = l.indexOf("##"); val unhide = l.indexOf("#@#")
                if (unhide >= 0) {
                    val sel = l.substring(unhide + 3).trim(); if (sel.isEmpty() || EXTENDED.containsMatchIn(sel)) continue
                    val doms = l.substring(0, unhide)
                    if (doms.isEmpty()) nowhere += sel
                    else doms.split(',').map { it.trim().lowercase() }.filter { !it.startsWith("~") && DOMAIN.matches(it) }.forEach { off.getOrPut(it) { HashSet() } += sel }
                    continue
                }
                if (hide >= 0) {
                    val sel = l.substring(hide + 2).trim()
                    if (sel.isEmpty() || sel.startsWith("+js") || EXTENDED.containsMatchIn(sel)) continue
                    val doms = l.substring(0, hide).split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                    // "example.*" and the like name sites by a pattern: left out.
                    if (doms.any { '*' in it || '/' in it }) continue
                    val yes = doms.filter { !it.startsWith("~") }; val no = doms.filter { it.startsWith("~") }.map { it.drop(1) }
                    if (yes.isEmpty()) generic += sel else yes.filter { DOMAIN.matches(it) }.forEach { site.getOrPut(it) { ArrayList() } += sel }
                    no.filter { DOMAIN.matches(it) }.forEach { off.getOrPut(it) { HashSet() } += sel }
                    continue
                }
                if (l.contains("#?#") || l.contains("#$#") || l.contains("#%#") || l.contains("$$")) continue
                val exception = l.startsWith("@@")
                val r = if (exception) l.substring(2) else l
                if (!r.startsWith("||")) continue
                val caret = r.indexOf('^'); if (caret < 0) continue
                val host = r.substring(2, caret).lowercase()
                if (!DOMAIN.matches(host)) continue
                val rest = r.substring(caret + 1)
                if (rest.isNotEmpty() && rest[0] != '$') continue
                val opts = if (rest.isEmpty()) emptyList() else rest.substring(1).split(',').map { it.trim().lowercase() }
                if (exception) { if (opts.none { it.startsWith("domain=") }) allowed += host; continue }
                if (opts.any { it.startsWith("~") || it.startsWith("domain=") || it.substringBefore('=') in ODD }) continue
                val kinds = opts.filter { it in KINDS }
                if (kinds.isNotEmpty() && kinds.none { it in MOST }) continue
                val others = opts.any { it == "third-party" || it == "3p" }
                if (!others && (kinds.isEmpty() && !trackers || kinds.any { it == "document" || it == "doc" || it == "all" })) pages += host
                if (others || siteOf("https://$host/") == host) third += host else any += host
            } }
            any -= allowed; third -= allowed; pages -= allowed; third.removeAll { under(it, any) }
            val g = generic.filter { it !in nowhere }
            val s = site.mapValues { (_, v) -> v.filter { it !in nowhere }.distinct() }
            return Filters(any, third, g, s, off, id, pages)
        }

        /** Puts what the lists hide into the page's own style: a hundred selectors a rule, one by one where a rule's one it can't read spoils it. */
        private const val HIDE = """(function(S, K) { try {
  var d = document; if (!d.documentElement) return;
  var st = d.getElementById('__slHide'); if (st && st.__k === K && st.isConnected) return;
  if (st) st.remove();
  st = d.createElement('style'); st.id = '__slHide'; (d.head || d.documentElement).appendChild(st); st.__k = K;
  var sh = st.sheet; if (!sh) return;
  var put = function(a) { try { sh.insertRule(a.join(',') + '{display:none!important}', sh.cssRules.length); return true; } catch (e) { return false; } };
  for (var i = 0; i < S.length; i += 100) { var c = S.slice(i, i + 100); if (!put(c)) for (var j = 0; j < c.length; j++) put([c[j]]); }
  window.__slS = S;
  if (window.__slBait) return; window.__slBait = 1;
  // A page asking whether an ad blocker is there puts in a bait: an empty box named as an ad, that no one could see (faint,
  // a pixel, or off the page), and looks whether it was hidden. One of those the lists hide is shown again, as it shows nothing.
  var ours = function(el) {
    var L = window.__slS || [];
    for (var i = 0; i < L.length; i += 100) {
      var c = L.slice(i, i + 100);
      try { if (el.matches(c.join(','))) return true; } catch (e) { for (var j = 0; j < c.length; j++) try { if (el.matches(c[j])) return true; } catch (e2) {} }
    }
    return false;
  };
  var px = function(v) { var n = parseFloat(v); return isNaN(n) ? null : n; };
  var bait = function(el) {
    if (!el || el.nodeType !== 1 || el.__slSeen || el.id === '__slHide') return false;
    var t = el.tagName; if (t === 'IMG' || t === 'IFRAME' || t === 'VIDEO' || t === 'SCRIPT' || t === 'STYLE' || t === 'LINK') return false;
    if (el.children.length || (el.textContent || '').trim()) return false;
    var s = el.style, c = getComputedStyle(el);
    var faint = (px(s.opacity) !== null && px(s.opacity) < 0.1) || px(c.opacity) < 0.1;
    var w = px(s.width), h = px(s.height), l = px(s.left), tp = px(s.top);
    var tiny = (w !== null && w <= 2) || (h !== null && h <= 2);
    var lifted = c.position === 'absolute' || c.position === 'fixed';
    var away = lifted && ((l !== null && l + (w || 1) <= 0) || (tp !== null && tp + (h || 1) <= 0) || (l !== null && l > 5000) || (tp !== null && tp > 5000));
    var loose = lifted && c.pointerEvents === 'none' && (el.parentNode === d.body || el.parentNode === d.documentElement);
    if (!(faint || tiny || away || loose)) return false;
    return c.display === 'none' && s.display !== 'none' && ours(el);
  };
  var keep = function(el) { var b = bait(el); el.__slSeen = 1; if (b) el.style.setProperty('display', getComputedStyle(el).display === 'none' && el.tagName === 'SPAN' ? 'inline' : 'block', 'important'); };
  var look = function(n) {
    if (!n || n.nodeType !== 1) return;
    keep(n);
    if (n.children.length && n.children.length < 30) { var a = n.querySelectorAll('*'); if (a.length < 60) for (var k = 0; k < a.length; k++) keep(a[k]); }
  };
  new MutationObserver(function(ms) { for (var i = 0; i < ms.length; i++) { var a = ms[i].addedNodes; for (var j = 0; j < a.length; j++) look(a[j]); } })
    .observe(d.documentElement, { childList: true, subtree: true });
  if (d.body) { var b = d.body.children; for (var q = 0; q < b.length; q++) keep(b[q]); }
} catch (e) {} })(__LIST__, __KEY__)"""
    }
}

/**
 * The filter lists of Chrome's ad blockers, EasyList (ads) and EasyPrivacy (trackers), used by the websites the person
 * browses ([SiteBrowser]): fetched the first time one is opened, kept on the device, fetched again each week. The pages
 * out of sight that find a website's videos go by them too ([forVideos]), but where a list has the player's own server.
 */
object FilterLists {
    private val LISTS = listOf(
        "easylist" to listOf("https://easylist.to/easylist/easylist.txt", "https://easylist-downloads.adblockplus.org/easylist.txt"),
        "easyprivacy" to listOf("https://easylist.to/easylist/easyprivacy.txt", "https://easylist-downloads.adblockplus.org/easyprivacy.txt"),
    )
    private const val WEEK = 7 * 24 * 3600_000L

    /** The lists as read now: read by the platforms' pages from any thread. */
    @kotlin.concurrent.Volatile var now: Filters? = null
        private set
    /** When the lists kept came (0: none yet), for the shield's sheet. */
    var updated by mutableLongStateOf(0L)
        private set
    /** Fetching them now. */
    var fetching by mutableStateOf(false)
        private set
    /** How far the fetch is, for the first open's card: lists come, then they are read (0 to 1, a step at a time). */
    var progress by mutableFloatStateOf(0f)
        private set
    /** The sites the person let ads on ([BrowserPrefs.adsAllowed]): their pages ask what they like and nothing is hidden, read by the platforms' pages from any thread. */
    @kotlin.concurrent.Volatile var allowed: Set<String> = emptySet()
    /** Sites opened anyway though the lists have them ([SiteView.openAnyway]), until the app closes. */
    @kotlin.concurrent.Volatile var passed: Set<String> = emptySet()
    /** Ads are let through on the page at [page] (an address or a server). */
    fun offOn(page: String?): Boolean = (allowed.isNotEmpty() || passed.isNotEmpty()) && page != null && (siteOf(page) ?: siteOf("https://$page/")).let { it in allowed || it in passed }
    /** Run in a page whose site was let ads: what [Filters.hideScript] hid is shown. */
    const val UNHIDE = "(function(){ var s = document.getElementById('__slHide'); if (s) s.remove(); })()"
    /** Servers the lists keep out, for the first open's card. */
    val servers get() = now?.let { it.any.size + it.third.size } ?: 0
    private val lock = Mutex()
    private var looked = false

    /** The lists kept here, read once; fetched again in the background where there are none or they are a week old. */
    suspend fun ready(platform: Platform, scope: CoroutineScope): Filters? {
        lock.withLock {
            if (now == null) load(platform)
            if (!looked) { looked = true; if (now == null || platform.now() - updated > WEEK) { fetching = true; scope.launch { fetch(platform) } } }
        }
        return now
    }

    /** As [ready], waiting up to [most] ms for the lists where none are kept yet and they are being fetched (the first time). */
    suspend fun awaited(platform: Platform, scope: CoroutineScope, most: Long): Filters? = kotlinx.coroutines.withTimeoutOrNull(most) {
        ready(platform, scope)
        while (now == null && fetching) kotlinx.coroutines.delay(150)
        now
    } ?: now

    /**
     * The lists for a page out of sight at [url] (a player in [referer]'s page) whose video is looked for: without them an ad's
     * own video was caught and played as the title's (a Windows user whose computer blocks ads by its DNS, AdGuard's, which Secure
     * DNS in the app or a VPN goes past). Null, [AdShield]'s own list alone, where the person let the site's ads on, where the
     * lists have the player's or the site's own server, or none came; short of memory, only those read already.
     */
    suspend fun forVideos(platform: Platform, scope: CoroutineScope, url: String, referer: String?): Filters? {
        val f = (if (platform.lowMemory) now else awaited(platform, scope, 6_000)) ?: return null
        return f.takeIf { videosBy(it, url, referer) }
    }
    internal fun videosBy(f: Filters, url: String, referer: String?) = listOfNotNull(url, referer).none { offOn(it) || f.refuses(hostIn(it).orEmpty(), null) }

    private suspend fun load(platform: Platform) {
        val texts = LISTS.mapNotNull { (name, _) -> runCatching { platform.read("filters-$name.txt") }.getOrNull()?.takeIf { it.isNotBlank() } }
        if (texts.isEmpty()) return
        val at = runCatching { platform.read("filters-updated.txt") }.getOrNull()?.trim()?.toLongOrNull() ?: 0L
        now = withContext(Dispatchers.Default) { Filters.parse(texts, "${texts.size}-$at") }
        updated = at
    }

    private suspend fun fetch(platform: Platform) {
        try {
            var got = 0
            progress = 0f
            for ((i, pair) in LISTS.withIndex()) {
                val (name, urls) = pair
                val text = urls.firstNotNullOfOrNull { u -> runCatching { platform.fetch(u) }.getOrNull()?.takeIf { it.length > 1000 && ("[Adblock" in it.take(200) || "! Title" in it.take(2000)) } } ?: continue
                platform.write("filters-$name.txt", text); got++
                // EasyList is the larger: about two thirds of what comes.
                progress = if (i == 0) .62f else .9f
            }
            if (got == 0) return
            val at = platform.now()
            platform.write("filters-updated.txt", at.toString())
            lock.withLock { now = null; load(platform) }
            progress = 1f
        } finally { fetching = false }
    }
}
