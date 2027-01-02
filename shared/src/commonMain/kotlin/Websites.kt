package com.streamlah

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/*
 * Websites by their address (Extensions › Websites): what a site's pages were found to have, read from them as they
 * are, with no extension written for the site. A website is kept as one of the person's own servers is
 * ([ServerKind.Website]): synced, backed up, a source of its own where its titles were found ([SiteMap.works]).
 */

/** One of a site's rows: its name as the site wrote it, and the page its titles are on (the site's home with a "#" and its place, where it has none of its own). */
@Serializable @Immutable data class SiteRow(
    val name: String,
    val url: String,
    /** A kind of list chosen among ([url] their place): its genres, each a list of its own. Not a row of Home. */
    val choices: List<SiteRow> = emptyList(),
)

/** What was found of a website when it was looked at ([SiteLook]). */
@Serializable @Immutable data class SiteMap(
    /** Its search's address, "{q}" where the words go; null where none was found. */
    val search: String? = null,
    val rows: List<SiteRow> = emptyList(),
    /** Its pages are read after they load in a browser out of sight (their titles are put in by their scripts, or a check stands before them). */
    val rendered: Boolean = false,
    /** Its other pages are read as they come, but what its search finds is put in by its scripts: those pages are read after they load. */
    val searchRendered: Boolean = false,
    /** Its titles were found (by a search, or rows): a source. Else it is only opened as a website. */
    val works: Boolean = false,
    /** It answered with a check for robots and no page ([SiteWalls]): opened as a website only. */
    val walled: Boolean = false,
    /** A title's page of it had episodes. */
    val episodes: Boolean = false,
    /** The person let it open pop-ups (blocked otherwise). */
    val popups: Boolean = false,
    /** Its logo: the picture its pages name for themselves (an app's icon, else its favicon). */
    val icon: String? = null,
    /** What it has, where it is one kind: "Anime", "TvSeries", "Movie", "Shorts" (short dramas) or "Manga" (comics, read: as the site says of itself, or the person chose; "AsianDrama" from before is a series site too); null for all kinds. */
    val kind: String? = null,
    /** Its first page was only a door for members ([signInAt]): where to sign in. Null where it showed its titles. */
    val signIn: String? = null,
    /** Read through its own API, not its pages: "trpc", a Manus site's ([TrpcSite], [TrpcShelf]); "atsu", Atsumaru's ([AtsuSite], [AtsuShelf]); "animezone", AnimeZone's ([AnimeZoneSite], [AnimeZoneShelf]); "tvbox", a TVBox link's services, all as one ([TvBox], [TvBoxShelf]). Null for its pages. */
    val api: String? = null,
    /** A TVBox link's services ([api] "tvbox"), the first asked first. */
    val boxes: List<BoxService> = emptyList(),
) {
    /** The kinds of title its source has, as Home and Search sort sources. */
    val types get() = if (tvBox) listOf("Movie", "TvSeries", "AsianDrama", "Anime") else when (kind) { MangaParts.KIND -> listOf(MangaParts.KIND); "Anime" -> listOf("Anime", "AnimeMovie", "OVA"); "TvSeries" -> listOf("TvSeries", "AsianDrama", "Movie"); "AsianDrama" -> listOf("AsianDrama", "Movie"); "Movie" -> listOf("Movie"); SHORTS_KIND -> listOf("TvSeries", "Movie", SHORTS_KIND); else -> listOf("Movie", "TvSeries", "Anime") }
    /** A TVBox link has every kind, each title saying its own: [kind] counts for nothing there. */
    val tvBox get() = api == TvBox.API
    /** A title of it: a show (with episodes) or a film, of its kind. */
    fun typeOf(show: Boolean): String? = if (tvBox) null else when (kind) { MangaParts.KIND -> MangaParts.KIND; "Anime" -> if (show) "Anime" else "AnimeMovie"; "TvSeries" -> if (show) "TvSeries" else "Movie"; "AsianDrama" -> if (show) "AsianDrama" else "Movie"; "Movie" -> "Movie"; SHORTS_KIND -> if (show) "TvSeries" else "Movie"; else -> null }
}

/** A deliberately small, shareable record of how a website inspection went. It contains no response bodies or request headers. */
@Serializable data class SiteDiagnostic(
    val format: Int = 1,
    val site: String,
    val madeAt: String,
    val appVersion: String,
    val stages: Map<String, String>,
    val result: Map<String, String>,
    val fingerprint: SiteFingerprint? = null,
)

/** Structural evidence useful when reproducing a failed scraper, without cookies, query values, HTML or media URLs. */
@Serializable data class SiteFingerprint(
    val systems: List<String> = emptyList(),
    val forms: List<String> = emptyList(),
    val paths: List<String> = emptyList(),
    val requestPaths: List<String> = emptyList(),
)

/** A website's name by its address: the site's own word, without "www." or its ending (".com", ".co.uk"): "luciferdonghua". */
fun siteName(address: String): String {
    val host = hostIn(address)?.removePrefix("www.") ?: return address
    val parts = host.split('.').filter { it.isNotEmpty() }
    if (parts.size < 2 || parts.all { p -> p.all { it.isDigit() } }) return host
    // ".co.uk", ".com.au": two endings.
    val ends = if (parts.size >= 3 && parts.last().length == 2 && parts[parts.size - 2].length <= 3) 2 else 1
    return parts.dropLast(ends).lastOrNull()?.takeIf { it.isNotEmpty() } ?: host
}

/** A website's address as people type it: https where no scheme is, no fragment, a slash where it has no path. */
fun websiteAddress(input: String): String? {
    val t = input.trim().substringBefore('#')
    if (t.isEmpty() || ' ' in t) return null
    val u = if ("://" in t) t else "https://$t"
    if (!u.startsWith("http://", true) && !u.startsWith("https://", true)) return null
    val host = hostIn(u) ?: return null
    if ('.' !in host && host != "localhost") return null
    return if (u.substringAfter("://").contains('/')) u else "$u/"
}

/** An address's host, lower case. */
fun hostIn(url: String): String? = Regex("^https?://(?:[^/@]*@)?([^/:?#]+)", RegexOption.IGNORE_CASE).find(url.trim())?.groupValues?.get(1)?.lowercase()?.trim('.')?.takeIf { it.isNotEmpty() }

/** A URL safe to put in a report: its route and parameter names, never credentials, fragments or parameter values. */
fun safeDiagnosticUrl(url: String): String {
    val clean = url.substringBefore('#')
    val head = clean.substringBefore('?').replace(Regex("//[^/@]+@"), "//")
    val query = clean.substringAfter('?', "").split('&').mapNotNull { it.substringBefore('=').trim().takeIf(String::isNotEmpty) }
        .filterNot { Regex("(?i)token|key|auth|session|cookie|signature|sign|password|pass|secret").containsMatchIn(it) }.distinct()
    return head + if (query.isEmpty()) "" else "?" + query.joinToString("&") { "$it={redacted}" }
}

/** [href] as an address of its own, read from the page at [base]. Null for what isn't a page's (javascript:, mailto:, #). */
fun resolveAddress(base: String, href: String): String? {
    val h = entities(href.trim())
    if (h.isEmpty() || h.startsWith("#") || h.startsWith("javascript:", true) || h.startsWith("mailto:", true) || h.startsWith("tel:", true) || h.startsWith("data:", true)) return null
    if (h.startsWith("http://", true) || h.startsWith("https://", true)) return h
    val scheme = base.substringBefore("://", "https")
    if (h.startsWith("//")) return "$scheme:$h"
    val origin = Regex("^https?://[^/?#]+", RegexOption.IGNORE_CASE).find(base)?.value ?: return null
    if (h.startsWith("/")) return origin + h
    if (h.startsWith("?")) return base.substringBefore('?').substringBefore('#') + h
    val dir = base.substringBefore('?').substringBefore('#').let { b -> if (b.length > origin.length) b.substringBeforeLast('/') else origin }
    val parts = ArrayList<String>()
    for (p in (dir.removePrefix(origin).trimStart('/') + "/" + h).split('/')) when (p) { "." -> {}; ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1); else -> parts += p }
    return origin + "/" + parts.joinToString("/").trimStart('/')
}

/** How a site's page is read: its elements, as the platform takes HTML apart ([Platform.dom]). */
object SiteReader {
    data class Card(val name: String, val url: String, val poster: String?)
    /** Titles shown together on a page, under [heading] where the page names them; [more] the page with the rest. */
    data class Group(val heading: String?, val more: String?, val cards: List<Card>)
    data class EpisodeLink(val number: Int, val name: String?, val url: String, val season: Int? = null)
    /** What a title's page says of it. */
    data class Facts(val name: String?, val poster: String?, val plot: String?, val year: Int?, val episodes: List<EpisodeLink>, val watch: String?, val tags: List<String>,
        /** It has a Play or Watch button that isn't a link (a script takes it to its player's page): see [watchGuesses]. */
        val plays: Boolean = false,
        /** Who is in it, as its page shows them: their pictures, names and parts. */
        val cast: List<Person> = emptyList(),
        /** Its row of others like it ("More like this", "You may also like"). */
        val related: List<Card> = emptyList(),
        /** Its seasons and how many episodes each has, where its page carries TMDB's data of them. */
        val seasons: List<Pair<Int, Int>> = emptyList(),
        /** Its IMDb and TMDB numbers where its page says them ("imdb" to "tt0137523", "tmdb" to "550"). */
        val ids: Map<String, String> = emptyMap())

    /** TMDB's seasons in a page's data (sites made from TMDB's carry them): each season after its specials, with its number of episodes. */
    fun tmdbSeasons(html: String): List<Pair<Int, Int>> {
        val t = html.replace("\\\"", "\"")
        return Regex("\\{[^{}]*?\"episode_count\":(\\d+)[^{}]*?\"season_number\":(\\d+)[^{}]*?\\}").findAll(t)
            .mapNotNull { m -> val n = m.groupValues[1].toInt(); val season = m.groupValues[2].toInt(); if (season > 0 && n in 1..2000) season to n else null }
            .distinctBy { it.first }.sortedBy { it.first }.toList()
    }

    /** An episode's address as a way to any other's ("…?season=1&episode=3", "…/season/1/episode/3"): null where it says neither. */
    fun seasonWay(url: String): ((Int, Int) -> String)? {
        Regex("([?&](?:amp;)?)season=(\\d+)").find(url)?.let { sm ->
            val em = Regex("([?&](?:amp;)?)episode=(\\d+)").find(url) ?: return null
            return { s, e -> url.replaceRange(em.range, "${em.groupValues[1]}episode=$e").let { u -> Regex("([?&](?:amp;)?)season=(\\d+)").replaceFirst(u, "${sm.groupValues[1]}season=$s") } }
        }
        Regex("(?i)/season[/-](\\d+)/episode[/-](\\d+)").find(url)?.let { m -> return { s, e -> url.replaceRange(m.range, "/season/$s/episode/$e") } }
        return null
    }

    /** A title's own IMDb and TMDB numbers: its links to them, or its address where the site is made from TMDB's ("/movie/550" with TMDB's pictures). */
    fun idsOf(html: String, base: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        (Regex("imdb\\.com/title/(tt\\d{5,10})").find(html) ?: Regex("\\\\?\"imdb_id\\\\?\":\\\\?\"(tt\\d{5,10})").find(html))?.let { out["imdb"] = it.groupValues[1] }
        val path = base.substringAfter("://").substringAfter('/', "").substringBefore('?')
        val own = Regex("^(?:[a-z]{2}/)?(movie|tv)/(\\d+)(?:[/-]|$)").find(path)
        when {
            own != null && "image.tmdb.org" in html -> out["tmdb"] = own.groupValues[2]
            else -> Regex("themoviedb\\.org/(movie|tv)/(\\d+)").find(html)?.let { out["tmdb"] = it.groupValues[2] }
        }
        return out
    }

    /**
     * A title's name: as its card said it (Home's, a search's), not its page's longer heading around it ("Watch Fight Club
     * (1999) Online Free"); the page's where it is the shorter one in the card's (a show's name for its newest episode's card).
     */
    fun nameOf(card: String, page: String?): String {
        val p = page?.trim().orEmpty(); val c = card.trim()
        return when {
            p.isEmpty() -> c
            c.isEmpty() -> p
            p.length > c.length && p.contains(c, true) -> c
            c.length > p.length && c.contains(p, true) -> p
            else -> c
        }
    }

    /** Where a title's player's page usually is, where its Play button isn't a link: "/watch/movie/550" for "/movie/550". */
    fun watchGuesses(url: String): List<String> {
        val origin = Regex("^https?://[^/?#]+").find(url)?.value ?: return emptyList()
        val path = url.removePrefix(origin).substringBefore('#').trimEnd('/').ifEmpty { return emptyList() }
        return listOf("$origin/watch$path", "$origin$path/watch", "$origin/play$path")
    }

    /** Paths of a site that aren't a title's. */
    private val notTitles = Regex("/(genres?|category|categories|tags?|page|login|register|signup|sign-in|user|profile|contact|about|dmca|privacy|terms|faq|request|az-list|a-z|country|year|release|studio|network|cast|director|actor|search|filter|schedule|blog|news|vip|vip-center|space)(/|\\?|$)", RegexOption.IGNORE_CASE)
    private val buttonEpisode = Regex("(?i)^\\s*(?:(?:ep\\.?|episode|odc\\.?|odcinek|第)\\s*#?0*(\\d{1,4})(?![0-9])\\s*[集话話回]?|0*(\\d{1,4})\\s*(?:화|話|集|话))")
    private val episodeWord = Regex("(?i)(?:^|[^a-z])(?:episode|ep|eps|epi|episodio|épisode|folge|odcinek|odc|tập|ตอนที่|bölüm|серия|الحلقة|حلقة|第|chapter|chap|ch|capitulo|capítulo|chapitre|kapitel|chương|глава|الفصل)[\\s._#:-]*(\\d{1,4})(?!\\d)")
    private val episodeInPath = Regex("(?i)[/_-](?:episode|ep|eps|chapter|chap|ch)[/_-]?(\\d{1,4})(?![0-9])")
    private val heads = "h1,h2,h3,h4,h5,h6"

    private fun AidokuDom.text1(n: Any) = plainLabel(text(n)).take(200)

    /** A page's reusable shape for a diagnostic report. Values and response content are intentionally omitted. */
    fun fingerprint(dom: AidokuDom, html: String, base: String): SiteFingerprint {
        val doc = dom.parse(html, base, false)
        val systems = buildList {
            if (html.contains("player_aaaa") || html.contains("/vodshow/") || html.contains("/vodplay/")) add("MacCMS")
            if (html.contains("wp-content/") || html.contains("wp-json")) add("WordPress")
            if (html.contains("__NEXT_DATA__")) add("Next.js")
            if (html.contains("__NUXT__") || html.contains("/_nuxt/")) add("Nuxt")
            if (Regex("(?i)fetch\\s*\\(|axios\\.").containsMatchIn(html)) add("XHR in scripts")
        }.distinct()
        val forms = dom.select(doc, "form").orEmpty().mapNotNull { form ->
            val action = resolveAddress(base, dom.attr(form, "action").ifBlank { base })?.let(::safeDiagnosticUrl) ?: return@mapNotNull null
            val method = dom.attr(form, "method").ifBlank { "GET" }.uppercase()
            val names = dom.select(form, "input[name], select[name], textarea[name]").orEmpty().map { dom.attr(it, "name") }.filter { it.isNotBlank() }.distinct().take(12)
            "$method $action fields=${names.joinToString(",")}".take(300)
        }.distinct().take(12)
        val paths = dom.select(doc, "a[href]").orEmpty().mapNotNull { a -> resolveAddress(base, dom.attr(a, "href")) }
            .filter { siteOf(it) == siteOf(base) }.map(::safeDiagnosticUrl).map(::diagnosticPathShape).distinct().take(40)
        val requests = Regex("(?i)(?:fetch\\s*\\(\\s*|axios\\.(?:get|post)\\s*\\(\\s*)[\"']([^\"']+)").findAll(html.take(500_000))
            .mapNotNull { resolveAddress(base, it.groupValues[1]) }.map(::safeDiagnosticUrl).map(::diagnosticPathShape).distinct().take(20).toList()
        return SiteFingerprint(systems, forms, paths, requests)
    }

    private fun diagnosticPathShape(url: String): String = url.replace(Regex("(?<![A-Za-z])\\d{2,}(?![A-Za-z])"), "{n}").take(300)
    private fun AidokuDom.meta(doc: Any, vararg keys: String): String? {
        for (k in keys) {
            val m = selectFirst(doc, "meta[property=$k], meta[name=$k]") ?: continue
            attr(m, "content").trim().takeIf { it.isNotEmpty() }?.let { return entities(it) }
        }
        return null
    }

    /** A picture's address, as lazy pages keep it: in data-src and the like before src, which is often an empty placeholder. */
    fun picture(dom: AidokuDom, img: Any, base: String): String? {
        val keys = listOf("data-src", "data-lazy-src", "data-original", "data-lazy", "data-url", "data-srcset", "srcset", "src")
        for (k in keys) {
            val v = dom.attr(img, k).trim().takeIf { it.isNotEmpty() } ?: continue
            val first = if (k.endsWith("srcset")) v.substringBefore(',').trim().substringBefore(' ') else v
            if (first.startsWith("data:") || Regex("(?i)(placeholder|blank|loading|lazy)[^/]*\\.(gif|png|svg)").containsMatchIn(first)) continue
            return resolveAddress(base, first)
        }
        // An empty stand-in whose real picture its <picture> names (viki.com's `<picture><source srcset="…">… <img src="data:…">`).
        val around = dom.parent(img)?.takeIf { dom.tagName(it).equals("picture", true) } ?: return null
        return dom.select(around, "source").orEmpty().firstNotNullOfOrNull { o ->
            listOf("srcset", "data-srcset").firstNotNullOfOrNull { k -> dom.attr(o, k).trim().substringBefore(' ').trimEnd(',').takeIf { it.isNotEmpty() && !it.startsWith("data:") } }
        }?.let { resolveAddress(base, it) }
    }
    private fun background(dom: AidokuDom, n: Any, base: String): String? =
        Regex("url\\(['\"]?([^'\")]+)['\"]?\\)").find(dom.attr(n, "style"))?.groupValues?.get(1)?.let { resolveAddress(base, it) }
            ?: dom.attr(n, "data-bg").takeIf { it.isNotBlank() }?.let { resolveAddress(base, it) }
            ?: dom.attr(n, "data-background").takeIf { it.isNotBlank() }?.let { resolveAddress(base, it) }

    /** Whether [url] is one of [base]'s site's and may be a title's page. */
    private fun titleLike(url: String, base: String): Boolean {
        if (siteOf(url) != siteOf(base)) return false
        val path = url.substringAfter("://").substringAfter('/', "")
        if (path.isEmpty() || path == "/" || path.startsWith("#")) return false
        return !notTitles.containsMatchIn("/" + path)
    }

    private val runningTime = Regex("^\\d{1,3}(:\\d{2}){1,2}$")

    /** What a picture is called where it doesn't say what it shows. */
    private val generic = Regex("(?i)(video|image|img|poster|cover|thumb|thumbnail|picture|photo|banner|play|icon|logo|preview|loading)?")

    /** A link to a title, as cards are: a picture in it, a name in it or beside it. Null where it isn't one. */
    private fun card(dom: AidokuDom, a: Any, base: String): Card? {
        val url = resolveAddress(base, dom.attr(a, "href")) ?: return null
        if (!titleLike(url, base)) return null
        val img = dom.selectFirst(a, "img") ?: besideImage(dom, a, url, base)
        val pic = img?.let { picture(dom, it, base) } ?: background(dom, a, base) ?: dom.selectFirst(a, "[style*=url], [data-bg], [data-background]")?.let { background(dom, it, base) } ?: return null
        // Its name: the link's own title, the picture's words, a heading in it, its words; or the heading beside it in the card.
        val item = dom.parent(a)
        val name = listOfNotNull(
            // (Not the link itself where its own class says "title": webtoons.com's "_popular_title_a", all its words.)
            dom.attr(a, "title"), dom.selectFirst(a, heads)?.let { dom.text1(it) }, dom.select(a, "[class*=title], [class*=name]").orEmpty().firstOrNull { it !== a }?.let { dom.text1(it) },
            img?.let { dom.attr(it, "alt") }?.takeUnless { generic.matches(it.trim()) },
            // A card that holds its name, its cast and its story: the first short words in it, not all of them.
            dom.select(a, "span, p, strong, b, div, em").orEmpty().firstNotNullOfOrNull { e -> plainLabel(dom.ownText(e)).trim().takeIf { it.length in 2..100 && !Regex("^[\\d\\s:./-]+$").matches(it) } },
            dom.text1(a).takeIf { it.length <= 80 },
            item?.let { p -> dom.selectFirst(p, "$heads, [class*=title], [class*=name]")?.let { dom.text1(it) } },
            item?.let { p -> dom.parent(p)?.let { g -> dom.selectFirst(g, "$heads, [class*=title], [class*=name]")?.let { dom.text1(it) } } },
        // Not a running time on the picture ("00:07:20", kubb.tv's videos).
        ).map { plainLabel(entities(it)).trim() }.firstOrNull { it.length in 1..150 && !it.equals("poster", true) && !it.equals("image", true) && !runningTime.matches(it) } ?: return null
        return Card(name, url, pic)
    }

    /**
     * A title's picture beside its link, not in it (otakudesu's results: `<li><img …><h2><a>name</a></h2> genres…</li>`): the
     * one picture of the nearest box around the link (two levels up at most) whose other title links, if any, are to it.
     */
    private fun besideImage(dom: AidokuDom, a: Any, url: String, base: String): Any? {
        var box = dom.parent(a)
        repeat(3) {
            val b = box ?: return null
            val imgs = dom.select(b, "img").orEmpty()
            if (imgs.size > 1) return null
            if (dom.select(b, "a[href]").orEmpty().any { o -> resolveAddress(base, dom.attr(o, "href"))?.let { it != url && titleLike(it, base) } == true }) return null
            if (imgs.size == 1) return imgs[0]
            box = dom.parent(b)
        }
        return null
    }

    /**
     * The titles on a page, as it groups them: links with a picture, each under the nearest part of the page that holds
     * three or more of them, named by the heading before that part where there is one. The largest first where none is named.
     */
    fun groups(dom: AidokuDom, html: String, base: String, main: Boolean = false, few: Boolean = false): List<Group> {
        val doc = dom.parse(html, base, false)
        val found = ArrayList<Pair<Any, Card>>()
        for (a in dom.select(doc, "a[href]").orEmpty()) {
            if (dom.selectFirst(a, "a[href]")?.let { it != a } == true) continue
            // Not the page's header, menu or footer: its logo, the person's picture, its app. On a list's page ([main]),
            // not its sidebar either (its "popular" beside the list, the same on every page).
            if (generateSequence(dom.parent(a)) { dom.parent(it) }.any { p -> dom.tagName(p).lowercase().let { it == "header" || it == "nav" || it == "footer" || (main && it == "aside") } || (main && sideWords.containsMatchIn(dom.id(p) + " " + dom.className(p))) }) continue
            card(dom, a, base)?.let { found += a to it }
        }
        // A name several titles share ("Slide 0", "Watch now") is the page's label, not theirs.
        val shared = found.groupBy { it.second.name }.filterValues { l -> l.map { it.second.url }.distinct().size >= 3 }.keys
        found.removeAll { it.second.name in shared }
        if (found.isEmpty()) return emptyList()
        // How many cards each part of the page holds.
        val holds = HashMap<Any, Int>()
        val ups = found.map { (a, _) -> generateSequence(dom.parent(a)) { dom.parent(it) }.take(10).toList().also { l -> l.forEach { holds[it] = (holds[it] ?: 0) + 1 } } }
        val byPart = LinkedHashMap<Any, MutableList<Card>>()
        found.forEachIndexed { i, (_, c) -> val part = ups[i].firstOrNull { (holds[it] ?: 0) >= 3 } ?: return@forEachIndexed; byPart.getOrPut(part) { ArrayList() } += c }
        val out = ArrayList<Group>()
        for ((part, cards) in byPart) {
            val unique = cards.distinctBy { it.url }
            if (unique.size < 3) continue
            val (heading, more) = headingOf(dom, part, base, unique.map { it.url }.toSet())
            out += Group(heading, more, unique)
        }
        // A search that found one or two ([few]): those, where the page has no list of three or more.
        if (few && out.isEmpty()) found.map { it.second }.distinctBy { it.url }.takeIf { it.size in 1..2 }?.let { out += Group(null, null, it) }
        return out
    }

    /** The heading a part of a page is under, and its link to the rest where it has one: before it, or first in it. */
    private fun headingOf(dom: AidokuDom, part: Any, base: String, cards: Set<String>): Pair<String?, String?> {
        fun named(e: Any): Pair<String, String?>? {
            val tag = dom.tagName(e).lowercase()
            if (dom.text(e).length > 160) return null
            // Not titles before it (another carousel's panel): those are a row, not its heading.
            if (dom.select(e, "a[href] img").orEmpty().isNotEmpty()) return null
            // A heading itself before a part named so (kubb.tv's "header-news" bar holds its <h3> and its kinds' links).
            val h = if (tag.length == 2 && tag[0] == 'h' && tag[1].isDigit()) e else dom.selectFirst(e, heads) ?: dom.selectFirst(e, "[class*=title], [class*=heading], [class*=header]")
            val name = if (h != null) dom.text1(h).trim().takeIf { it.length in 2..60 } ?: return null else {
                // Words beside a link to the rest ("Popular films  More ›"): those words are its heading.
                val more = dom.select(e, "a[href]").orEmpty().firstOrNull { a -> saysMore(dom.text1(a), null) } ?: return null
                dom.text1(e).replace(dom.text1(more), "").trim().takeIf { it.length in 2..60 } ?: return null
            }
            val more = dom.select(e, "a[href]").orEmpty().filter { a -> saysMore(dom.text1(a), name) }.mapNotNull { resolveAddress(base, dom.attr(it, "href")) }.firstOrNull { it !in cards && siteOf(it) == siteOf(base) }
            return name to more
        }
        var n: Any = part
        repeat(7) { i ->
            // Higher up, only a section of the page's own ("<section>": webtoons.com's carousels sit deep in theirs).
            if (i >= 3 && dom.tagName(n).lowercase() !in setOf("section", "article")) { n = dom.parent(n) ?: return null to null; return@repeat }
            // First in it, before its cards.
            dom.children(n).firstOrNull()?.let { f -> if (dom.select(f, "a[href] img").orEmpty().isEmpty()) named(f)?.let { return it } }
            // A "View all" beside the heading, between it and the cards: the rest's link.
            var p = dom.previous(n, false); var k = 0; var beside: String? = null
            while (p != null && k < 3) {
                named(p)?.let { (name, more) -> return name to (more ?: beside) }
                if (dom.select(p, "a[href] img").orEmpty().isNotEmpty()) break
                if (beside == null) beside = (if (dom.tagName(p).equals("a", true)) listOf(p) else dom.select(p, "a[href]").orEmpty()).filter { a -> saysMore(dom.text1(a), null) }.mapNotNull { resolveAddress(base, dom.attr(it, "href")) }.firstOrNull { it !in cards && siteOf(it) == siteOf(base) }
                p = dom.previous(p, false); k++
            }
            n = dom.parent(n) ?: return null to null
        }
        return null to null
    }

    /** A link that leads to the rest of a row: its words say so ("View all", "More ›", words for the blind before "View all"), or it is the row's heading itself. An icon's or a menu's link isn't. */
    private val moreWords = Regex("(?i)^(see|view|show|browse|load|explore)?\\s*(all|more|everything)\\b.*|.*\\b(view|see|show)\\s+(all|more)\\s*[›»→>]*$|^(more|all)\\s*[›»→>]*$|^[›»→>]+$|^(ver|voir|alle|mehr|todos|tout|semua|lihat|lainnya)\\b.*|^(查看)?(更多|全部)\\s*[›»>→]*$|^(더\\s?보기|전체\\s?보기|もっと見る|すべて見る|一覧|ดูทั้งหมด|ทั้งหมด|xem thêm|xem tất cả|ещё|все)\\s*[›»>→]*$")
    private fun saysMore(words: String, heading: String?) = words.trim().let { w -> (heading != null && w.equals(heading.trim(), true)) || moreWords.matches(w) }

    /** Headings of rows of shows: series, episodes, seasons, anime, dramas. */
    private val showsHeading = Regex("(?i)series|\\bshows?\\b|\\btv\\b|episode|season|anime|drama|k-?drama|cartoon|剧|番|集|드라마|ドラマ|アニメ|ซีรีส์|phim bộ|serien|séries|novelas?|dizi|сериал|مسلسل")
    /** Addresses of shows' pages. */
    private val showsPath = Regex("(?i)/(tv|tvseries|tv-series|tv-shows?|series|serie|shows?|s|t|anime|animes|drama|dramas|kdrama|season|seasons|episodes?|bangumi|cartoons?|dizi)(/|-|_|$)")

    /** A row (its name, its address) or a title's address that is of shows. */
    fun showsLike(name: String?, url: String) = name?.let { showsHeading.containsMatchIn(it) } == true || showsPath.containsMatchIn("/" + url.substringAfter("://").substringAfter('/', ""))

    /** A page's titles, those most likely to be shows first (in a row of them, or at an address of one), then the rest from the largest rows. */
    fun likelyShows(groups: List<Group>): List<Card> {
        val all = groups.sortedByDescending { it.cards.size }.flatMap { it.cards }
        val underHeading = groups.filter { g -> g.heading?.let { showsHeading.containsMatchIn(it) } == true }.flatMap { it.cards.take(2) }
        val byAddress = all.filter { showsPath.containsMatchIn("/" + it.url.substringAfter("://").substringAfter('/', "")) }.take(3)
        return (underHeading + byAddress + all).distinctBy { it.url }
    }

    /** A menu's place on a page: its header, its navigation, a list of its kinds. */
    private val menuPlace = Regex("(?i)nav|menu|header|categor|genre|channel|kind|types?\\b")
    /** A listing's address, wherever its link is: a kind, a genre, a list of films or shows. */
    private val listingPath = Regex("(?i)/(type|types|category|categories|genres?|filter|list|lists|tags?|country|movies?|films?|series|tv-?shows?|tv|shows?|anime|animes|dramas?|kdrama|cartoons?|variety|documentar(y|ies)|trending|popular|latest|new-releases?|top-rated|ongoing|completed)(/|\\?|$|\\.html)")
    /** A menu's links that aren't to titles: an account, the app, the site's own pages. */
    private val notListing = Regex("(?i)\\b(log ?in|log ?out|sign ?(in|up|out)|register|account|profile|vip|premium|app|apps|download|contact|about|privacy|terms|dmca|faq|help|home|request|blog|news|discord|telegram|donate|report|settings|bookmarks?|watchlist|favou?rites?|random|surprise me|lucky)\\b|首页|登录|注册|下载|会员|客户端|历史|收藏|홈|로그인|ホーム|ログイン")

    private val notListingPath = Regex("(?i)/(login|logout|signin|signup|sign-in|sign-up|register|account|profile|user|users|member|my|mylist|myprofile|my-[a-z]+|app|apps|download|vip|contact|about|privacy|terms|dmca|faq|help|donate|feed|rss|random)(/|\\?|$|\\.html)")

    /**
     * The site's listings its menus lead to (its kinds, genres, its lists of films and shows), as (name, address): a
     * link with words and no picture in its header, navigation or a menu, or anywhere where its address says it is a
     * listing. The site's own words name them. Not its home, its search, nor its pages that aren't listings.
     */
    /**
     * An address's shape, to tell a title's page from a list's: its first part and how many parts ("watch", 2). One that is
     * only a query on the site's front page by the query's first key ("?tag", 1), as "/?p=12" (a WordPress post) isn't a list
     * like "/?cat=latest".
     */
    fun shape(u: String): Pair<String, Int> {
        val parts = u.substringBefore('#').substringBefore('?').substringAfter("://").substringAfter('/', "").trim('/').split('/')
        if (parts.size == 1 && parts[0].isEmpty() && '?' in u) return "?" + u.substringBefore('#').substringAfter('?').substringBefore('=').substringBefore('&') to 1
        return parts.first() to parts.size
    }

    /** A menu's page named for one of a kind it has ("genre-action", "release-year-2025", "country-korea"): that kind. */
    val flatKind = Regex("(?i)^(genres?|categor(?:y|ies)|countr(?:y|ies)|release-year|years?|languages?)-[^/]+$")

    fun menuPages(dom: AidokuDom, html: String, base: String): List<Pair<String, String>> {
        val doc = dom.parse(html, base, false)
        val home = base.substringBefore('#').substringBefore('?').trimEnd('/')
        val out = LinkedHashMap<String, String>()
        for (a in dom.select(doc, "a[href]").orEmpty()) {
            if (dom.selectFirst(a, "img") != null) continue
            val url = resolveAddress(base, dom.attr(a, "href"))?.substringBefore('#') ?: continue
            if (siteOf(url) != siteOf(base) || url.trimEnd('/') == home || url.contains("search", true) || url in out) continue
            // Its name without the count a menu puts after it ("Netflix 278").
            val name = dom.text1(a).trim().let { n -> n.replace(Regex("\\s*\\(?\\d[\\d,.]*\\)?$"), "").takeIf { it.length >= 2 } ?: n }
                .takeIf { it.length in 2..24 && !it.all { c -> c.isDigit() } && !saysMore(it, null) } ?: continue
            if (notListing.containsMatchIn(name) || notListingPath.containsMatchIn("/" + url.substringAfter("://").substringAfter('/', ""))) continue
            val inMenu = generateSequence(dom.parent(a)) { dom.parent(it) }.take(8).any { p ->
                dom.tagName(p).lowercase().let { it == "nav" || it == "header" } || menuPlace.containsMatchIn(dom.className(p) + " " + dom.id(p))
            }
            if (!inMenu && !listingPath.containsMatchIn("/" + url.substringAfter("://").substringAfter('/', ""))) continue
            // Not a sidebar's links (its newest titles' genres): only a menu's.
            if (!inMenu && generateSequence(dom.parent(a)) { dom.parent(it) }.any { p -> dom.tagName(p).equals("aside", true) || sideWords.containsMatchIn(dom.id(p) + " " + dom.className(p)) }) continue
            out[url] = name
            // Enough for a long menu of genres (thirty of them, before its films and shows) and the rest of it.
            if (out.size >= 80) break
        }
        return out.map { (url, name) -> name to url }
    }

    /**
     * A site's logo as its page names it: the largest of its app icons and icons (a PNG or SVG before an .ico of the same size),
     * else its /favicon.ico.
     */
    fun iconOf(dom: AidokuDom, html: String, base: String): String {
        val doc = dom.parse(html, base, false)
        val found = dom.select(doc, "link[rel][href]").orEmpty().mapNotNull { l ->
            val rel = dom.attr(l, "rel").lowercase().split(' ')
            if ("icon" !in rel && "apple-touch-icon" !in rel && "apple-touch-icon-precomposed" !in rel) return@mapNotNull null
            val url = resolveAddress(base, dom.attr(l, "href").trim()) ?: return@mapNotNull null
            if (url.startsWith("data:")) return@mapNotNull null
            val size = Regex("(\\d+)x\\d+").find(dom.attr(l, "sizes"))?.groupValues?.get(1)?.toIntOrNull()
                ?: if ("apple-touch-icon" in rel || "apple-touch-icon-precomposed" in rel) 180 else if (url.endsWith(".svg", true)) 256 else 32
            Triple(url, size, url.substringBefore('?').endsWith(".ico", true))
        }
        return found.sortedWith(compareByDescending<Triple<String, Int, Boolean>> { it.second }.thenBy { it.third }).firstOrNull()?.first
            ?: (Regex("^https?://[^/?#]+").find(base)?.value.orEmpty() + "/favicon.ico")
    }

    /**
     * The players a title's page puts in it, by their addresses: its frames (those it loads later too: data-src), and the
     * servers it offers to choose between, whose values are often a frame's HTML in base64 (WordPress's "Select video server").
     * The site's own pages and its ads aside. The first is the one the page shows.
     */
    /** A button whose script posts for what it shows: its kind ([cls]), its own value, its words, and the post (its address, its fields). */
    data class Posted(val cls: String, val value: String, val words: String, val to: String, val fields: Map<String, String>) {
        /** An episode's (m4uhdfree's `.btn-episode`), not a server's. */
        val episode get() = Regex("(?i)episode|\\bep\\b").containsMatchIn(cls)
    }

    /**
     * The page's buttons whose players come by a post (m4uhdfree's): its script, on a click of `.server-item`, takes the
     * button's `data` and posts it with what else it says (`{m4u: link, _token: '…'}`) to an address whose answer holds the
     * player; or on a click of `.btn-episode` its `idepisode`, the answer holding that episode's server buttons. Each button
     * in its order. None where its script says no such thing.
     */
    fun serverPosts(dom: AidokuDom, html: String, base: String): List<Posted> {
        val clicked = Regex("""\$\(\s*['"]\.([\w-]+)['"]\s*\)\s*\.(?:click\s*\(|on\(\s*['"]click['"])""")
        val out = ArrayList<Posted>()
        val doc by lazy { dom.parse(html, base, false) }
        for (m in clicked.findAll(html)) {
            val cls = m.groupValues[1]
            if (out.any { it.cls == cls }) continue
            val then = html.substring(m.range.last, minOf(html.length, m.range.last + 800))
            val read = Regex("""(?:var|let|const)\s+(\w+)\s*=\s*\$\(\s*this\s*\)\s*\.attr\(\s*['"]([\w-]+)['"]\s*\)""").find(then) ?: continue
            val (name, attr) = read.destructured
            val call = Regex("""\$\.ajax\(\s*\{(.*?)\}\s*\)""", RegexOption.DOT_MATCHES_ALL).find(then)?.groupValues?.get(1) ?: continue
            if (!Regex("""(?i)type\s*:\s*['"]post['"]""").containsMatchIn(call)) continue
            val to = Regex("""url\s*:\s*['"]([^'"]+)['"]""").find(call)?.groupValues?.get(1) ?: continue
            val fields = Regex("""data\s*:\s*\{([^}]*)\}""").find(call)?.groupValues?.get(1) ?: continue
            // Each field: the button's own (its variable) or as written; any other a script works out, and the post can't be made.
            val pairs = Regex("""(\w+)\s*:\s*(?:'([^']*)'|"([^"]*)"|(\w+))""").findAll(fields).map { f -> f.groupValues[1] to (f.groupValues[4].takeIf { it.isNotEmpty() } ?: ("=" + f.groupValues[2] + f.groupValues[3])) }.toList()
            if (pairs.isEmpty() || pairs.any { (_, v) -> !v.startsWith("=") && v != name } || pairs.none { it.second == name }) continue
            val address = resolveAddress(base, to) ?: continue
            for (b in dom.select(doc, ".$cls").orEmpty()) {
                val value = dom.attr(b, attr).trim().takeIf { it.isNotEmpty() } ?: continue
                val words = plainLabel(dom.attr(b, "title").trim().ifEmpty { dom.text(b).trim() })
                out += Posted(cls, value, words, address, pairs.associate { (k, v) -> k to (if (v == name) value else v.removePrefix("=")) })
            }
        }
        return out.distinctBy { it.cls to it.value }
    }

    /** The episode a posting button is ([Posted.episode]), "#sl-post=" its value after its page: see [WebsiteKeeper.postedPlayers]. */
    const val POSTED = "#sl-post="

    /** A page's episodes that are posting buttons (m4uhdfree's "S02-E08"), each its season and number where its words say them. */
    fun postedEpisodes(dom: AidokuDom, html: String, base: String): List<EpisodeLink> {
        val page = base.substringBefore('#')
        val buttons = serverPosts(dom, html, base).filter { it.episode }
        return buttons.mapIndexedNotNull { i, b ->
            val se = Regex("(?i)\\bS(\\d{1,3})\\s*[-.:]?\\s*E(\\d{1,4})\\b").find(b.words)
            val n = se?.groupValues?.get(2)?.toIntOrNull() ?: buttonEpisode.find(b.words)?.let { m -> (m.groupValues[1].ifEmpty { m.groupValues[2] }).toIntOrNull() } ?: (buttons.size - i)
            EpisodeLink(n, null, page + POSTED + encodePart(b.value), se?.groupValues?.get(1)?.toIntOrNull())
        }.sortedWith(compareBy({ it.season ?: 0 }, { it.number })).takeIf { it.size >= 2 }.orEmpty()
    }

    /** A player button's quality and sound, as a page's quality menu names them; 0 and null where it doesn't say. */
    data class PlayerChoice(val quality: Int, val audio: String?)

    /**
     * The quality and sound of each player a button names ([embedsOf]), by its address: animepahe's quality menu
     * (`#resolutionMenu button[data-src=kwik…][data-resolution=1080][data-audio=eng]`), or "1080p" in a button's words.
     * Only those that say either. The sound is named as [languagesOf] names it ("English", "Japanese").
     */
    fun playerChoices(dom: AidokuDom, html: String, base: String): Map<String, PlayerChoice> {
        val doc = dom.parse(html, base, false)
        val out = LinkedHashMap<String, PlayerChoice>()
        for (e in dom.select(doc, "[data-src], [data-embed], [data-video], [data-url], option[value]").orEmpty()) {
            if (dom.tagName(e).equals("iframe", true) || dom.tagName(e).equals("img", true)) continue
            val raw = listOf("data-src", "data-embed", "data-video", "data-url", "value").firstNotNullOfOrNull { k -> dom.attr(e, k).trim().takeIf { it.startsWith("http") || it.startsWith("//") } } ?: continue
            val u = resolveAddress(base, if (raw.startsWith("//")) "https:$raw" else raw) ?: continue
            val quality = listOf("data-resolution", "data-quality", "data-res", "data-height").firstNotNullOfOrNull { k -> Regex("\\d{3,4}").find(dom.attr(e, k))?.value?.toIntOrNull() }
                ?: qualityWord.find(plainLabel(dom.text(e)))?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val audio = listOf("data-audio", "data-lang", "data-language").firstNotNullOfOrNull { k -> dom.attr(e, k).trim().lowercase().takeIf { it.isNotEmpty() } }
                ?.let { a -> languagesOf.entries.firstOrNull { (_, codes) -> a in codes }?.key }
            if ((quality > 0 || audio != null) && u !in out) out[u] = PlayerChoice(quality, audio)
        }
        return out
    }
    private val qualityWord = Regex("(?i)(?:^|[^0-9])(2160|1440|1080|720|576|480|360|240)p(?:[^0-9a-z]|$)")

    /**
     * [players] in the order to play them, where their buttons say ([playerChoices]): in the sound the person wants first
     * ([wanted], their sound languages in order), then the best first; else as the page has them.
     */
    fun byChoice(players: List<String>, choices: Map<String, PlayerChoice>, wanted: List<String>): List<String> {
        if (choices.isEmpty()) return players
        val want = wanted.mapNotNull(::languageOf)
        return players.withIndex().sortedWith(compareBy<IndexedValue<String>>(
            { v -> choices[v.value]?.audio?.let { a -> want.indexOf(a).takeIf { it >= 0 } } ?: want.size },
            { v -> -(choices[v.value]?.quality ?: 0) }, { it.index })).map { it.value }
    }

    fun embedsOf(dom: AidokuDom, html: String, base: String, all: Boolean = false): List<String> {
        val doc = dom.parse(html, base, false)
        val out = LinkedHashSet<String>()
        fun take(raw: String) {
            val u = resolveAddress(base, raw.trim().let { if (it.startsWith("//")) "https:$it" else it })?.takeIf { it.startsWith("http") } ?: return
            // Not YouTube's: a title's trailer.
            if (siteOf(u) == siteOf(base) || AdShield.blocks(hostIn(u) ?: return) || youTube(hostIn(u) ?: return) || adFrame(u)) return
            out += u
        }
        fun frameIn(text: String) = Regex("(?i)<iframe[^>]+src\\s*=\\s*[\"']([^\"']+)").find(text)?.groupValues?.get(1)
        for (f in dom.select(doc, "iframe").orEmpty()) for (k in listOf("src", "data-src", "data-lazy-src")) dom.attr(f, k).takeIf { it.isNotBlank() && !it.startsWith("about:") }?.let(::take)
        for (e in dom.select(doc, "option[value], [data-em], [data-embed], [data-video], [data-src], [data-token]").orEmpty()) {
            if (dom.tagName(e).equals("iframe", true) || dom.tagName(e).equals("img", true)) continue
            for (k in listOf("value", "data-em", "data-embed", "data-video", "data-src", "data-token")) {
                val v = dom.attr(e, k).trim().takeIf { it.length >= 12 } ?: continue
                when {
                    v.startsWith("http") || v.startsWith("//") -> take(v)
                    v.contains("<iframe", true) -> frameIn(v)?.let(::take)
                    // In base64, as it is or written backwards (anime-odcinki.pl's data-token).
                    Regex("^[A-Za-z0-9+/=_-]{16,}$").matches(v) -> listOf(v, v.reversed()).firstNotNullOfOrNull { w -> runCatching { kotlin.io.encoding.Base64.Default.decode(w.trimEnd('=').replace('-', '+').replace('_', '/').let { it + "=".repeat((4 - it.length % 4) % 4) }).decodeToString() }.getOrNull()
                        ?.let { d -> frameIn(d) ?: d.trim().takeIf { it.startsWith("http") || it.startsWith("//") } } }?.let(::take)
                }
            }
        }
        // Server buttons that name their player for the page's script to put in its frame (cdrama.cc's `<li class="server"
        // data-url=…>`): a button's said to be one, or its address a player's.
        for (e in dom.select(doc, "[data-url]").orEmpty()) {
            val v = dom.attr(e, "data-url").trim().takeIf { it.startsWith("http") || it.startsWith("//") } ?: continue
            if (Regex("(?i)server|player|embed|mirror|source").containsMatchIn(dom.className(e)) || Regex("(?i)/(e|embed|embed-[\\w-]+|videoembed|player|v)(/|\\?|\\.html|$)|/embed-").containsMatchIn(v)) take(v)
        }
        return if (all) out.toList() else out.toList().take(8)
    }

    /**
     * A title's own download pages: links on its site (or one of its sub-sites) whose address says download, as microtv.cv's
     * link.microtv.cv/download.php?code=…, where a press asks for the file. Two at most; not a video file itself.
     */
    fun downloadPages(dom: AidokuDom, html: String, base: String): List<String> {
        if (!html.contains("download", true)) return emptyList()
        val doc = dom.parse(html, base, false)
        return dom.select(doc, "a[href]").orEmpty().mapNotNull { a ->
            val u = resolveAddress(base, dom.attr(a, "href").trim())?.substringBefore('#')?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
            u.takeIf { siteOf(it) == siteOf(base) && downloadPath.containsMatchIn(it.substringAfter("://").substringAfter('/', "")) && !isVideoAddress(it) }
        }.distinct().take(2)
    }
    private val downloadPath = Regex("(?i)(^|[/_-])download(s|er)?([/_.-]|\\.php|\\?|$)")

    /** A download page's button: a form posted as it is ([body], its hidden fields), to [action], named by its button's words. */
    data class DownloadForm(val action: String, val body: String, val name: String)

    /**
     * A download page's mirrors: its forms sent by POST with nothing to fill in (only hidden fields and a button), each a
     * press that leads to the file (microtv.cv's FSL, Direct, Pixeldrain…). Not a search's or a sign-in's; twelve at most.
     */
    fun downloadForms(dom: AidokuDom, html: String, base: String): List<DownloadForm> {
        val doc = dom.parse(html, base, false)
        return dom.select(doc, "form").orEmpty().mapNotNull { f ->
            if (!dom.attr(f, "method").equals("post", true)) return@mapNotNull null
            val fields = dom.select(f, "input, select, textarea").orEmpty()
            val filled = fields.filter { e -> dom.tagName(e).equals("input", true) && dom.attr(e, "type").lowercase().let { it == "hidden" || it == "submit" } }
            if (filled.size != fields.size || filled.none { dom.attr(it, "type").equals("hidden", true) }) return@mapNotNull null
            val body = filled.filter { dom.attr(it, "type").equals("hidden", true) && dom.attr(it, "name").isNotBlank() }
                .joinToString("&") { encodePart(dom.attr(it, "name")) + "=" + encodePart(dom.attr(it, "value")) }
            val name = plainLabel(dom.selectFirst(f, "button")?.let { dom.text(it) } ?: filled.firstOrNull { dom.attr(it, "type").equals("submit", true) }?.let { dom.attr(it, "value") } ?: "").take(60)
            val action = dom.attr(f, "action").trim().let { if (it.isEmpty()) base else resolveAddress(base, it) } ?: return@mapNotNull null
            DownloadForm(action, body, name).takeIf { action.startsWith("http") }
        }.distinctBy { it.action to it.body }.take(12)
    }

    /**
     * The videos a player's page names in its text (OK.ru's hlsManifestUrl, a script's file: "….m3u8"): HLS lists first, then
     * video files. Its escapes read (&quot;, \u0026, \/); not an ad's.
     */
    fun videosInText(text: String): List<String> {
        val t = (text + unpackScripts(text)).replace("&quot;", "\"").replace("&amp;", "&").replace("\\u0026", "&").replace("\\u002F", "/").replace("\\/", "/")
        // Its end, not the start of a word: "https://www.mp4upload.com/…" names no video called www.mp4.
        val found = Regex("https?://[^\"'\\s<>\\\\]+?\\.(m3u8|mp4|mpd)(?![A-Za-z0-9_-])(\\?[^\"'\\s<>\\\\]*)?").findAll(t).map { it.value }
            .filter { u -> hostIn(u)?.let { !AdShield.blocks(it) } == true }.distinct().toList()
        return found.sortedBy { if (it.substringBefore('?').endsWith(".m3u8", true)) 0 else 1 }.take(4)
    }

    /**
     * The scripts packed as Dean Edwards' packer packs them (`eval(function(p,a,c,k,e,d){…}('…',62,120,'a|b|…'.split('|'),0,{}))`),
     * their words put back: what Kwik's player (animepahe's) plays is said only in one (`const source='….m3u8'`). Empty where none.
     */
    fun unpackScripts(text: String): String {
        if (!text.contains("p,a,c,k,e,")) return ""
        return packed.findAll(text).take(8).mapNotNull { m ->
            runCatching {
                val radix = m.groupValues[2].toInt().takeIf { it in 2..62 } ?: return@mapNotNull null
                val words = m.groupValues[4].split('|')
                val p = m.groupValues[1].replace("\\'", "'").replace("\\\\", "\\")
                Regex("\\b\\w+\\b").replace(p) { w -> baseN(w.value, radix)?.let { words.getOrNull(it) }?.takeIf { it.isNotEmpty() } ?: w.value }
            }.getOrNull()
        }.joinToString("\n")
    }
    private val packed = Regex("\\}\\s*\\(\\s*'((?:\\\\.|[^'\\\\])*)'\\s*,\\s*(\\d+)\\s*,\\s*(\\d+)\\s*,\\s*'((?:\\\\.|[^'\\\\])*)'\\s*\\.split\\(\\s*'\\|'\\s*\\)")
    private const val DIGITS = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private fun baseN(s: String, radix: Int): Int? {
        var n = 0L
        for (c in s) { val d = DIGITS.indexOf(c); if (d < 0 || d >= radix) return null; n = n * radix + d; if (n > 1_000_000) return null }
        return n.toInt()
    }

    /** A pager's box, by its class or id ("pagination", "pager", "page-numbers", "wp-pagenavi"). */
    private val pagerWords = Regex("(?i)pagination|pager|page-?numbers|pagenav|paging|(^|[\\s_-])pages?($|[\\s_-])")
    /** [url] is the page [here] (an address without its end "/") goes on at: "/page/2", "?page=2", "?p=2", "?from=2"; "/2/" where [here] is a list's ([listPath]). */
    fun pageOfList(url: String, here: String): Boolean {
        val u = url.substringBefore('#').trimEnd('/')
        val bare = here.substringBefore('?').trimEnd('/')
        // A bare "/2/" only on a person's or a list's page: a show's episode is at ".../its-name/2" on some sites.
        return Regex("^" + Regex.escape(bare) + "/page/\\d{1,4}$").matches(u) ||
            (listPath.containsMatchIn("$bare/") && Regex("^" + Regex.escape(bare) + "/\\d{1,4}$").matches(u)) ||
            (u.substringBefore('?').trimEnd('/') == bare && Regex("(?i)[?&](page|p|pg|from|start|offset)=\\d+").containsMatchIn(u))
    }

    /** An address of a person's, a channel's, a category's or a list's page: what it shows are titles, not a video of its own. */
    private val listPath = Regex("(?i)/(models?|pornstars?|stars?|actors?|actress(es)?|performers?|cast|people|person|celebs?|celebrities|channels?|studios?|networks?|platforms?|providers?|services?|brands?|tags?|categor(y|ies)|genres?|collections?|playlists?|lists?)/[^/?#]+/?(\\?.*)?$")

    /** [url] is at an address of a person's, a service's or a list's page. */
    fun listAddress(url: String) = listPath.containsMatchIn(url.substringBefore('#'))

    /**
     * The titles a page lists in place of a video of its own: at an address of a person's, a channel's or a list's page
     * ([listPath]) with no player on it (no video it names, no player of another site, nothing <video>). Its biggest group of
     * titles, two at least; none otherwise, so a film's page whose player its scripts make keeps its own video.
     */
    fun listedTitles(dom: AidokuDom, html: String, base: String): List<Card> {
        if (!listPath.containsMatchIn(base.substringBefore('#'))) return emptyList()
        if (Regex("(?i)<video[\\s>]").containsMatchIn(html) || ownVideos(dom, html, base).isNotEmpty() || embedsOf(dom, html, base).isNotEmpty() || macCmsVideo(html) != null) return emptyList()
        val own = base.substringBefore('#').trimEnd('/')
        return groups(dom, html, base).maxByOrNull { it.cards.size }?.cards.orEmpty().filter { it.url.trimEnd('/') != own }.takeIf { it.size >= 2 }.orEmpty()
    }

    /**
     * A chapter's pictures, top to bottom, where [base] is a chapter's page of a site of comics (webtoons.com's viewer, a
     * WordPress theme's reader): the list its scripts are given (MangaThemesia's `ts_reader.run({… "images": […]})`, a
     * `chapter_images = […]`), else the one part of the page that holds the most pictures one after another, five at least,
     * none of them in a link to another page (the covers of other titles), nor in its header, menu or footer. Empty where none.
     */
    fun chapterPictures(dom: AidokuDom, html: String, base: String): List<String> {
        val pictureEnd = Regex("(?i)\\.(jpe?g|png|webp|avif|gif)(\\?|$)")
        // Given to its scripts: the longest list of pictures in one.
        val listed = Regex("\"images\"\\s*:\\s*\\[([^\\]]*)]|(?:chapter_?images|chapter_preloaded_images|pages|images)\\s*=\\s*\\[([^\\]]*)]", RegexOption.IGNORE_CASE).findAll(html).map { m ->
            Regex("\"((?:\\\\.|[^\"\\\\])+)\"|'([^']+)'").findAll(m.groupValues[1] + m.groupValues[2]).map { s -> (s.groupValues[1].ifEmpty { s.groupValues[2] }).replace("\\/", "/") }
                .filter { pictureEnd.containsMatchIn(it) || it.startsWith("http") }.mapNotNull { resolveAddress(base, it) }.toList()
        }.maxByOrNull { it.size }.orEmpty()
        if (listed.size >= 3) return listed.distinct()
        val doc = dom.parse(html, base, false)
        val here = base.substringBefore('#').trimEnd('/')
        val boxes = LinkedHashMap<Any, MutableList<String>>()
        for (img in dom.select(doc, "img").orEmpty()) {
            val ups = generateSequence(dom.parent(img)) { dom.parent(it) }.toList()
            if (ups.any { p -> dom.tagName(p).lowercase().let { it == "header" || it == "nav" || it == "footer" || it == "aside" } || sideWords.containsMatchIn(dom.id(p) + " " + dom.className(p)) }) continue
            // Inside a link to another page: a title's cover, a chapter's picture in a list of them, a banner.
            val link = ups.take(3).firstOrNull { dom.tagName(it).equals("a", true) }
            if (link != null && resolveAddress(base, dom.attr(link, "href"))?.substringBefore('#')?.trimEnd('/').let { it != null && it != here }) continue
            val url = picture(dom, img, base) ?: continue
            if (url.startsWith("data:") || Regex("(?i)(logo|avatar|icon|emoji|banner|/ads?/|sprite)").containsMatchIn(url.substringAfterLast('/'))) continue
            // The part of the page it is in: its own box (Madara's "page-break"), or the box of those.
            val box = ups.firstOrNull { p -> dom.select(p, "img").orEmpty().size >= 2 } ?: continue
            boxes.getOrPut(box) { ArrayList() } += url
        }
        val best = boxes.values.maxByOrNull { it.distinct().size }?.distinct().orEmpty()
        return if (best.size >= 5) best else emptyList()
    }

    /**
     * The videos the page's own player names in its HTML (`<video src>`, its `<source>`s, "2160p", "720p", "480p"), best first:
     * the title's video itself, read before anything plays, so the player's ad before it (a VAST pre-roll, asked for by its
     * scripts) is never what is caught. Not a card's (a video inside a link: another title's), nor a trailer, an ad or a preview.
     */
    fun ownVideos(dom: AidokuDom, html: String, base: String): List<Pair<String, Int>> {
        if (!html.contains("<video", true)) return emptyList()
        val doc = dom.parse(html, base, false)
        val out = LinkedHashMap<String, Int>()
        for (v in dom.select(doc, "video").orEmpty()) {
            var up: Any? = dom.parent(v); var inCard = false
            while (up != null && !inCard) { if (dom.tagName(up).equals("a", true) && dom.attr(up, "href").isNotBlank()) inCard = true; up = dom.parent(up) }
            if (inCard) continue
            val named = listOf(v) + dom.select(v, "source").orEmpty()
            for (e in named) {
                val raw = listOf("src", "data-src").map { dom.attr(e, it).trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("blob:") } ?: continue
                val u = resolveAddress(base, if (raw.startsWith("//")) "https:$raw" else raw)?.takeIf { it.startsWith("http") } ?: continue
                if (!isVideoAddress(u) || Regex("(?i)/previews?/|[_.-]preview[_.-]").containsMatchIn(u)) continue
                val said = listOf("label", "res", "size", "data-res", "data-quality", "title").firstNotNullOfOrNull { k -> Regex("(\\d{3,4})").find(dom.attr(e, k))?.groupValues?.get(1)?.toIntOrNull() }
                if (u !in out) out[u] = said ?: qualityOfAddress(u)
            }
        }
        return out.entries.sortedByDescending { it.value }.map { it.key to it.value }
    }

    /**
     * A direct stream named by MacCMS's `player_aaaa` object. MacCMS uses encrypt 0 (plain), 1
     * (`escape`) or 2 (base64 of the escaped address). Parser/server codes that are not media URLs are left for the
     * normal embed/browser path; this never tries to bypass a protected player.
     */
    fun macCmsVideo(text: String): String? {
        val at = text.indexOf("player_aaaa")
        if (at < 0) return null
        val start = text.indexOf('{', at).takeIf { it >= 0 } ?: return null
        var quote = '\u0000'; var escaped = false; var depth = 0; var end = -1
        for (i in start until minOf(text.length, start + 200_000)) {
            val c = text[i]
            if (quote != '\u0000') {
                if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == quote) quote = '\u0000'
                continue
            }
            if (c == '\'' || c == '"') quote = c
            else if (c == '{') depth++
            else if (c == '}' && --depth == 0) { end = i + 1; break }
        }
        if (end < 0) return null
        val raw = text.substring(start, end)
        fun value(key: String) = Regex("[\"']$key[\"']\\s*:\\s*[\"']((?:\\\\.|[^\"'])*)[\"']").find(raw)?.groupValues?.get(1)
            ?.replace("\\/", "/")?.replace("\\u0026", "&")
        val encrypted = Regex("[\"']encrypt[\"']\\s*:\\s*[\"']?(\\d)").find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        var url = value("url") ?: return null
        if (encrypted == 2) url = runCatching {
            kotlin.io.encoding.Base64.Default.withPadding(kotlin.io.encoding.Base64.PaddingOption.PRESENT_OPTIONAL).decode(url).decodeToString()
        }.getOrNull() ?: return null
        if (encrypted == 1 || encrypted == 2) url = jsUnescape(url)
        return url.takeIf(::isVideoAddress)
    }

    private fun jsUnescape(text: String): String {
        val unicode = Regex("%u([0-9a-fA-F]{4})").replace(text) { m -> m.groupValues[1].toInt(16).toChar().toString() }
        return Regex("%([0-9a-fA-F]{2})").replace(unicode) { m -> m.groupValues[1].toInt(16).toChar().toString() }
    }

    /** What a site says of itself: its host, its title, its name and what it says it is. */
    private fun saidOf(dom: AidokuDom, html: String, address: String): String {
        val doc = dom.parse(html, address, false)
        return listOfNotNull(hostIn(address), dom.selectFirst(doc, "title")?.let { dom.text1(it) }, dom.meta(doc, "og:site_name", "og:title"), dom.meta(doc, "description", "og:description")).joinToString(" ")
    }
    private val comicWords = Regex("(?i)manga|manhwa|manhua|webtoons?|\\bcomics?\\b|webcomics?|\\bkomik|truyện tranh|漫画|漫畫|만화|웹툰|マンガ|まんが|комикс|манга|مانجا|مانها")
    /** It says it has comics, among whatever else. */
    fun namesComics(dom: AidokuDom, html: String, address: String) = comicWords.containsMatchIn(saidOf(dom, html, address))

    /**
     * What a site has, as it says of itself (its name, its title, what it says it is): comics to read (manga, manhwa, webtoons), short dramas (ReelShort's kind, 短剧),
     * anime only (donghua too), Asian dramas only or films only; null where it says it has more than one kind, or none.
     */
    fun kindOf(dom: AidokuDom, html: String, address: String): String? {
        val said = saidOf(dom, html, address)
        val anime = Regex("(?i)anime|donghua|\\bcartoons?\\b|动漫|动画|番剧|アニメ|애니").containsMatchIn(said)
        val drama = Regex("(?i)k-?dramas?|c-?dramas?|\\bdramas?\\b|dorama|电视剧|剧集|韩剧|日剧|ドラマ|드라마|series asia").containsMatchIn(said)
        val film = Regex("(?i)\\bmovies?\\b|\\bfilms?\\b|电影|映画|영화").containsMatchIn(said)
        val shows = Regex("(?i)tv[ -]?shows?|tv[ -]?series|综艺|短剧").containsMatchIn(said)
        val comics = comicWords.containsMatchIn(said)
        val shorts = Regex("(?i)short ?dramas?|\\bshorts\\b|\\breels?\\b|reelshort|dramabox|micro ?dramas?|mini ?dramas?|vertical dramas?|duanju|短剧|短劇|微短剧|숏드라마|ショートドラマ").containsMatchIn(said)
        return when {
            // Comics to read, said by a site with nothing to watch ("Read Comics, Manga & Manhwa": webtoons.com).
            comics && !film && !shows && !shorts && !Regex("(?i)\\bwatch|\\bstream|\\bvideos?\\b|\\banime\\b").containsMatchIn(said) -> MangaParts.KIND
            shorts && !anime -> SHORTS_KIND
            anime && !drama && !film && !shows -> "Anime"
            (drama || shows) && !anime && !film -> "TvSeries"
            film && !anime && !drama && !shows -> "Movie"
            else -> null
        }
    }

    /**
     * The kind of a site looked at again: the one it was kept with ([had]), the person's or found before, else the one found
     * now ([found]). But a site of short dramas kept as a series site was kept so before there were Shorts (dramagoo.com,
     * "Short Dramas" read as dramas): found to be Shorts' now, it is.
     */
    fun keptKind(found: String?, had: String?): String? =
        if (found == SHORTS_KIND && (had == "TvSeries" || had == "AsianDrama")) found else had ?: found

    /** A list's filters as its page offers them: the address of all of it ([base]) and its groups of choices. */
    data class Filters(val base: String, val filters: List<CategoryFilter>)

    private fun pathOf(url: String) = "/" + url.substringBefore('#').substringAfter("://").substringAfter('/', "").substringBefore('?')
    private fun paramsOf(url: String) = url.substringBefore('#').substringAfter('?', "").split('&').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
    private fun pieces(path: String) = Regex("[^/\\-_.]+|[/\\-_.]").findAll(path).map { it.value }.toList()

    /**
     * The filters on a list's page ([list]): links under its own address ("/filter/tv/4-0-0-0", "?genre=romance") in
     * groups, each group where the page holds it (its genres, its regions, its years, its orders). The address every group
     * has is all of the list; its words in a group name that group ("All genres"). Not a row of page numbers. Null where none.
     */
    fun filtersOf(dom: AidokuDom, html: String, list: String, name: String? = null): Filters? {
        val doc = dom.parse(html, list, false)
        val home = pathOf(list).trimEnd('/')
        val found = ArrayList<Triple<Any, String, String>>()
        for (a in dom.select(doc, "a[href]").orEmpty()) {
            if (dom.selectFirst(a, "img") != null) continue
            val url = resolveAddress(list, dom.attr(a, "href"))?.substringBefore('#') ?: continue
            if (siteOf(url) != siteOf(list)) continue
            val path = pathOf(url).trimEnd('/')
            if (!(path.startsWith("$home/") || (path == home && paramsOf(url).isNotEmpty()))) continue
            if (generateSequence(dom.parent(a)) { dom.parent(it) }.any { p -> dom.tagName(p).lowercase().let { it == "header" || it == "nav" || it == "footer" } }) continue
            val label = dom.text1(a).trim().takeIf { it.length in 1..24 } ?: continue
            found += Triple(a, url, label)
        }
        if (found.size < 2) return null
        // Each link under the nearest part of the page holding three or more; a part holding others' parts isn't a group.
        val holds = HashMap<Any, Int>()
        val ups = found.map { (a, _, _) -> generateSequence(dom.parent(a)) { dom.parent(it) }.take(12).toList().also { l -> l.forEach { holds[it] = (holds[it] ?: 0) + 1 } } }
        val byPart = LinkedHashMap<Any, MutableList<Pair<String, String>>>()
        found.forEachIndexed { i, (_, url, label) -> val part = ups[i].firstOrNull { (holds[it] ?: 0) >= 3 } ?: return@forEachIndexed; byPart.getOrPut(part) { ArrayList() } += url to label }
        val parts = byPart.keys.toList()
        val chains = parts.associateWith { p -> generateSequence(dom.parent(p)) { dom.parent(it) }.toSet() }
        val groups = byPart.filter { (part, links) ->
            parts.none { other -> other != part && part in chains[other].orEmpty() } &&
                links.distinctBy { it.first }.size >= 2 &&
                links.count { Regex("^\\d{1,3}$").matches(it.second) || nextWords.matches(it.second) } * 2 < links.size
        }.values.map { it.distinctBy { l -> l.first } }
            // Not ways of showing it ("Text mode", "Grid view").
            .filter { g -> g.none { Regex("(?i)\\b(mode|view)\\b").containsMatchIn(it.second) } }
            // The same group twice (its letters above the list and below it): once.
            .distinctBy { g -> g.map { it.first }.toSet() }
        if (groups.isEmpty()) return null
        // All of the list: the address the groups share, else the list's own.
        val shared = groups.flatMap { g -> g.map { it.first } }.groupingBy { it }.eachCount().filterValues { it >= 2 }.maxByOrNull { it.value }?.key
        val base = shared ?: list.substringBefore('#')
        // Where the groups share one, a group of filters has it: one without it is a menu's links (its kinds).
        // A choice is the list's own kind of address (its path shaped as the list's, or the list's with values after "?"):
        // not a way of showing it ("Text mode"), its next page, nor a title.
        val shape = pieces(pathOf(base)).size
        fun choice(u: String) = pieces(pathOf(u)).size == shape || (pathOf(u).trimEnd('/') == pathOf(base).trimEnd('/') && paramsOf(u).isNotEmpty())
        val kept = groups.filter { g -> shared == null || g.any { it.first == shared } }
            .map { g -> g.filter { (u, label) -> choice(u) && !nextWords.matches(label) } }
            .filter { g -> g.distinctBy { it.first }.size >= 2 }
        val filters = kept.mapIndexedNotNull { i, g ->
            val all = g.firstOrNull { it.first == base || it.first.trimEnd('/') == list.substringBefore('#').trimEnd('/') }
            val options = g.filter { it != all }.map { Choice(it.first, it.second) }.takeIf { it.size >= 2 } ?: return@mapIndexedNotNull null
            CategoryFilter("f$i", all?.second ?: name?.takeIf { kept.size == 1 } ?: options.first().label, options)
        }
        return Filters(base, filters).takeIf { filters.isNotEmpty() }
    }

    /**
     * A list's filters as a form on its page offers them (WordPress's "Genre ▾ Status ▾ Type ▾ Order by ▾", sent to the
     * list's own address): each field (its boxes, its buttons or its menu) a filter, its choices an address of the list
     * ([list], with what it already says) with that value. Null where there is none.
     */
    fun formFilters(dom: AidokuDom, html: String, list: String): Filters? {
        val doc = dom.parse(html, list, false)
        val path = pathOf(list).trimEnd('/')
        for (form in dom.select(doc, "form").orEmpty()) {
            if (dom.attr(form, "method").let { it.isNotEmpty() && !it.equals("get", true) }) continue
            val action = resolveAddress(list, dom.attr(form, "action").ifBlank { list }) ?: continue
            if (siteOf(action) != siteOf(list) || pathOf(action).trimEnd('/') != path) continue
            val fields = LinkedHashMap<String, LinkedHashMap<String, String>>()
            val first = HashMap<String, Any>()
            for (field in dom.select(form, "select[name], input[name][type=checkbox], input[name][type=radio]").orEmpty()) {
                val name = dom.attr(field, "name")
                if (dom.tagName(field).equals("select", true)) {
                    for (o in dom.select(field, "option").orEmpty()) {
                        val v = if (dom.hasAttr(o, "value")) dom.attr(o, "value") else dom.text1(o).trim()
                        if (v.isNotEmpty()) { first.getOrPut(name) { field }; fields.getOrPut(name) { LinkedHashMap() }.let { values -> if (v !in values) values[v] = dom.text1(o).trim().ifEmpty { v } } }
                    }
                    continue
                }
                val v = dom.attr(field, "value")
                if (v.isEmpty()) continue
                first.getOrPut(name) { field }
                val id = dom.id(field)
                val label = id.takeIf { it.isNotEmpty() }?.let { dom.selectFirst(form, "label[for=\"" + id.replace("\"", "\\\"") + "\"]") }?.let { dom.text1(it).trim() }
                    ?: dom.parent(field)?.takeIf { dom.tagName(it).equals("label", true) }?.let { dom.text1(it).trim() }
                fields.getOrPut(name) { LinkedHashMap() }.let { values -> if (v !in values) values[v] = label?.takeIf { it.isNotEmpty() } ?: v }
            }
            val filters = fields.filterValues { it.size >= 2 }.entries.mapIndexed { i, (name, options) ->
                val key = encodePart(name)
                CategoryFilter("f$i", fieldName(dom, first.getValue(name), name), options.map { (v, label) ->
                    Choice(list.substringBefore('#').substringBefore('?') + "?" + key + "=" + encodePart(v), label)
                })
            }
            if (filters.isNotEmpty()) return Filters(list.substringBefore('#'), filters)
        }
        return null
    }

    /** A form's field's name: the words of its heading (its menu's button, its legend), else its own name. */
    private fun fieldName(dom: AidokuDom, field: Any, name: String): String {
        // A menu in its label ("Order by <select>").
        dom.parent(field)?.takeIf { dom.tagName(it).equals("label", true) && dom.tagName(field).equals("select", true) }?.let { l -> dom.ownText(l).trim().takeIf { it.length in 1..24 }?.let { return it } }
        for (p in generateSequence(dom.parent(field)) { dom.parent(it) }.take(6)) {
            if (dom.tagName(p).equals("form", true)) break
            val head = dom.selectFirst(p, "button, legend, h3, h4, h5, .dropdown-toggle, label:not([for])")?.takeIf { dom.selectFirst(it, "input, select") == null }
            val words = head?.let { dom.ownText(it).trim().ifEmpty { dom.text1(it).trim() } }
            if (!words.isNullOrEmpty() && words.length <= 24) return words
        }
        return name.removeSuffix("[]").replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    /**
     * The address of [base] as the [chosen] options' addresses change it: each changes it only where it differs from it
     * (its place in the path, "4-0-0-0" and "0-6-0-0" making "4-6-0-0", or its values after "?"). One whose path is
     * shaped otherwise is its own address.
     */
    fun combine(base: String, chosen: List<String>): String {
        val origin = Regex("^https?://[^/?#]+").find(base)?.value ?: return chosen.lastOrNull() ?: base
        val b = pieces(pathOf(base)); val bq = paramsOf(base)
        val path = b.toMutableList(); val query = LinkedHashMap(bq)
        for (c in chosen) {
            val p = pieces(pathOf(c))
            if (p.size != b.size) return c
            p.forEachIndexed { i, x -> if (x != b[i]) path[i] = x }
            paramsOf(c).forEach { (k, v) -> if (bq[k] != v) query[k] = v }
        }
        return origin + path.joinToString("") + (if (query.isEmpty()) "" else "?" + query.entries.joinToString("&") { "${it.key}=${it.value}" })
    }

    /** The words of a link to a list's next page. */
    private val nextWords = Regex("(?i)^(next( page)?|older( posts| entries)?|›|»|>|>>|→|下一页|下页|后页|siguiente|suivant|weiter|nächste|berikutnya|selanjutnya|próxima|tiếp|ถัดไป|다음|次へ|далее|التالي)\\s*[›»>→]*$")

    /**
     * The address of the [n]th page of a list, as the page before it ([html], at [base]) leads to it: its "next" (rel=next,
     * or a link that says so), or the link numbered [n] in its row of page numbers. Null where it has neither.
     */
    fun nextPage(dom: AidokuDom, html: String, base: String, n: Int): String? {
        val doc = dom.parse(html, base, false)
        fun ok(href: String) = resolveAddress(base, href)?.substringBefore('#')?.takeIf { siteOf(it) == siteOf(base) && it != base.substringBefore('#') && !it.startsWith("javascript", true) }
        val links = dom.select(doc, "a[href]").orEmpty()
        val found = listOfNotNull(
            dom.select(doc, "a[rel=next][href]").orEmpty().firstNotNullOfOrNull { ok(dom.attr(it, "href")) },
            links.firstOrNull { a -> dom.text1(a).trim() == "$n" && generateSequence(dom.parent(a)) { dom.parent(it) }.take(4).any { p -> Regex("(?i)pag|pager|page-numbers|nav").containsMatchIn(dom.className(p) + " " + dom.id(p) + " " + dom.tagName(p)) } }
                ?.let { ok(dom.attr(it, "href")) },
            links.filter { a -> nextWords.matches(dom.text1(a).trim()) || Regex("(?i)\\bnext\\b").containsMatchIn(dom.className(a) + " " + dom.attr(a, "aria-label")) }
                .firstNotNullOfOrNull { ok(dom.attr(it, "href")) },
            // The page's own note of its next (in its head): last, as it can say the list's next without its filters.
            dom.select(doc, "link[rel=next][href]").orEmpty().firstNotNullOfOrNull { ok(dom.attr(it, "href")) },
        )
        // One that keeps what the list was asked for (its order, its filters), else the first.
        val asked = paramsOf(base).filterValues { it.isNotEmpty() }
        return found.firstOrNull { u -> paramsOf(u).let { p -> asked.all { (k, v) -> p[k] == v } } } ?: found.firstOrNull()
    }

    /**
     * The titles of a page, or of the JSON a page's scripts ask for as it scrolls ("?page=2" giving `{list: [{url, title, image}]}`):
     * the longest list of things with an address and a name in it.
     */
    /** A page's titles; [few]: a search's, which may have found only one or two. */
    fun titlesIn(dom: AidokuDom, text: String, base: String, few: Boolean = false): List<Card> {
        val t = text.trimStart()
        if (!t.startsWith("{") && !t.startsWith("[")) return titles(dom, text, base, main = true, few = few)
        val root = runCatching { Json.parseToJsonElement(t) }.getOrNull() ?: return emptyList()
        var best = emptyList<Card>()
        fun field(o: JsonObject, vararg keys: String) = keys.firstNotNullOfOrNull { k -> (o[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } }
        fun walk(e: kotlinx.serialization.json.JsonElement, depth: Int) {
            if (depth > 6) return
            when (e) {
                is JsonArray -> {
                    val cards = e.mapNotNull { x -> (x as? JsonObject)?.let { o ->
                        val url = field(o, "url", "link", "href", "path", "permalink")?.let { resolveAddress(base, it) }?.takeIf { siteOf(it) == siteOf(base) } ?: return@let null
                        // WordPress's API says {"title": {"rendered": …}}, its picture as its SEO plugin's or Jetpack's.
                        val name = (field(o, "title", "name", "vod_name", "title_name") ?: (o["title"] as? JsonObject)?.let { field(it, "rendered") })?.let { plainLabel(entities(it)) } ?: return@let null
                        val wpImage = ((((o["yoast_head_json"] as? JsonObject)?.get("og_image") as? JsonArray)?.firstOrNull() as? JsonObject)?.let { field(it, "url") })
                        Card(name, url, (field(o, "image", "poster", "cover", "pic", "img", "thumbnail", "thumb", "vod_pic", "poster_path", "jetpack_featured_media_url") ?: wpImage)?.let { resolveAddress(base, it) })
                    } }
                    if (cards.size > best.size) best = cards
                    e.forEach { walk(it, depth + 1) }
                }
                is JsonObject -> e.values.forEach { walk(it, depth + 1) }
                else -> {}
            }
        }
        walk(root, 0)
        return best.distinctBy { it.url }
    }

    /** The titles of a search's or a row's page: every group's, once each, the largest group's first. */
    /** A page's part beside its main one. */
    private val sideWords = Regex("(?i)(^|[\\s_-])(sidebar|side-bar|secondary|widget|widgets)([\\s_-]|$)")

    fun titles(dom: AidokuDom, html: String, base: String, main: Boolean = false, few: Boolean = false): List<Card> = groups(dom, html, base, main, few).sortedByDescending { it.cards.size }.flatMap { it.cards }.distinctBy { it.url }

    /** The site's own search, from its form: its address, "{q}" for the words. */
    fun searchForm(dom: AidokuDom, html: String, base: String): String? {
        val doc = dom.parse(html, base, false)
        for (f in dom.select(doc, "form").orEmpty()) {
            if (dom.attr(f, "method").equals("post", true)) continue
            val input = dom.selectFirst(f, "input[type=search][name], input[name=s], input[name=q], input[name=keyword], input[name=query], input[name=search], input[name=k], input[name=term], input[name=key], input[name=title], input[name=kw]")
                // A plain text box in a form that says it searches (its address, name or class).
                ?: dom.selectFirst(f, "input[type=text][name], input:not([type])[name]")?.takeIf { (dom.attr(f, "action") + " " + dom.id(f) + " " + dom.className(f) + " " + dom.attr(f, "name")).contains("search", true) } ?: continue
            val name = dom.attr(input, "name").trim().takeIf { it.isNotEmpty() } ?: continue
            val action = resolveAddress(base, dom.attr(f, "action").ifBlank { base }) ?: continue
            if (siteOf(action) != siteOf(base)) continue
            val hidden = dom.select(f, "input[type=hidden][name]").orEmpty().mapNotNull { h -> dom.attr(h, "name").takeIf { it.isNotBlank() && it != name }?.let { "${encodePart(it)}=${encodePart(dom.attr(h, "value"))}" } }
            return action.substringBefore('#') + (if ('?' in action) "&" else "?") + (hidden + "${encodePart(name)}={q}").joinToString("&")
        }
        return null
    }
    /**
     * The search a page tells search engines of (schema.org's SearchAction: "https://…/search/{keyword}.html"), "{q}" for the
     * words: said by many sites whose search box is only their scripts' (m4uhd's, viki.com's). Only one on the site itself.
     */
    fun searchSaid(html: String, base: String): String? = Regex("SearchAction").findAll(html).firstNotNullOfOrNull { m ->
        val near = html.substring((m.range.first - 500).coerceAtLeast(0), (m.range.last + 700).coerceAtMost(html.length)).replace("\\/", "/").replace("\\\"", "\"").replace("\\u0026", "&").replace("&amp;", "&")
        Regex("\"(https?://[^\"\\s]*?)\\{[\\w -]+\\}([^\"\\s{}]*)\"").findAll(near).map { it.groupValues[1] + "{q}" + it.groupValues[2] }.firstOrNull { siteOf(it.replace("{q}", "x")) == siteOf(base) }
    }

    /**
     * WordPress's own API's search of its posts, by address: where its "/?s=" is turned off (cdrama.cc answers it "asdasd", its
     * own search box a plugin's POST). Only what a list of titles needs: each one's address, name and picture.
     */
    const val WP_SEARCH = "/wp-json/wp/v2/posts?search={q}&per_page=50&_fields=link,title,jetpack_featured_media_url,yoast_head_json.og_image"
    /** Where sites' searches usually are, tried in turn where the page has no form for one. */
    val searchGuesses = listOf("/?s={q}", "/search?keyword={q}", "/search?q={q}", "/search/{q}", "/search?s={q}", "/filter?keyword={q}", "/search.html?keyword={q}", "/browse?keyword={q}", WP_SEARCH)
    /**
     * [searchGuesses] at a site added at [address]: under its own path first where it was added at one of a language
     * ("https://www.webtoons.com/en/": its search is /en/search?keyword=), then at the site's root.
     */
    fun searchPlaces(address: String): List<String> {
        val origin = Regex("^https?://[^/?#]+").find(address)?.value ?: address.trimEnd('/')
        val path = address.substringBefore('?').substringBefore('#').removePrefix(origin).trim('/').takeIf { Regex("(?i)[a-z]{2}([-_][a-z]{2,4})?").matches(it) }
        return (if (path != null) searchGuesses.filter { it != WP_SEARCH }.map { "$origin/$path$it" } else emptyList()) + searchGuesses.map { origin + it }
    }

    /** What a title's page says: its name, picture and story, its episodes (links that say which), its link to watch where it is a film. */
    fun facts(dom: AidokuDom, html: String, base: String): Facts {
        val doc = dom.parse(html, base, false)
        val name = (dom.meta(doc, "og:title", "twitter:title") ?: dom.selectFirst(doc, "h1")?.let { dom.text1(it) } ?: dom.selectFirst(doc, "title")?.let { dom.text1(it) })
            ?.let { cleanName(it, base) }
        val poster = dom.meta(doc, "og:image", "twitter:image")?.let { resolveAddress(base, it) }
            ?: dom.selectFirst(doc, "[class*=poster] img, [class*=thumb] img, [class*=cover] img")?.let { picture(dom, it, base) }
        val plot = dom.meta(doc, "og:description", "description", "twitter:description")
            ?: dom.selectFirst(doc, "[class*=description], [class*=synopsis], [class*=summary], [class*=plot], [itemprop=description]")?.let { dom.text1(it) }
        // The year its name says ("Ghosts (2021 )"), or its own line of facts ("Year: 2021–", "Released: 07 Oct 2021"), before
        // the first element that looks like a year: on m4uhdfree's pages that is another title's, in its row of others.
        val year = name?.let { yearInName(it).second }
            ?: Regex("(?i)>\\s*(?:year|released|release date|first air date|aired)\\s*:?\\s*(?:<[^>]*>\\s*)+(?:\\d{1,2}\\s+\\w{3,9}\\s+)?((?:19|20)\\d\\d)\\b").find(html)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("\\b(19[3-9]\\d|20[0-4]\\d)\\b").find(dom.selectFirst(doc, "[class*=year], [class*=date], [itemprop=dateCreated], time")?.let { dom.text(it) } ?: "")?.value?.toIntOrNull()
            // Or as its data says it (TMDB's, a page's own description of it).
            ?: Regex("\\\\?\"(?:release_date|first_air_date|datePublished|dateCreated)\\\\?\":\\s*\\\\?\"((?:19|20)\\d\\d)-").find(html)?.groupValues?.get(1)?.toIntOrNull()
        val eps = LinkedHashMap<String, EpisodeLink>()
        val here = base.substringBefore('#').trimEnd('/')
        // A list of episodes that has this page among them is this title's own, even beside the page (an episode's page
        // in a WordPress theme lists its show's episodes in its sidebar, luciferdonghua's among them).
        val ownLists = HashMap<Any, Boolean>()
        fun ownList(a: Any) = generateSequence(dom.parent(a)) { dom.parent(it) }.take(5).any { p ->
            Regex("(?i)episode|eplist|chapter").containsMatchIn(dom.className(p) + " " + dom.id(p)) && ownLists.getOrPut(p) {
                dom.select(p, "a[href]").orEmpty().any { resolveAddress(base, dom.attr(it, "href"))?.substringBefore('#')?.trimEnd('/') == here }
            }
        }
        for (a in dom.select(doc, "a[href]").orEmpty()) {
            val url = resolveAddress(base, dom.attr(a, "href")) ?: continue
            if (siteOf(url) != siteOf(base)) continue
            // Not the same list in another order (webtoons.com's "From Ep.1": its list from the first, "?sort=oldest").
            if (Regex("(?i)[?&](sort|order|orderby|sort_by)=").containsMatchIn(url)) continue
            // Not the page's own next pages ("2", "3": wowxxx.to's /models/<name>/2/), which a list's numbers look like.
            if (pageOfList(url, here) || generateSequence(dom.parent(a)) { dom.parent(it) }.take(4).any { p -> pagerWords.containsMatchIn(dom.className(p) + " " + dom.id(p)) }) continue
            // Not another title's newest episode in the page's sidebar, menu or footer.
            if (generateSequence(dom.parent(a)) { dom.parent(it) }.any { p -> dom.tagName(p).lowercase().let { it == "header" || it == "nav" || it == "footer" || it == "aside" } || sideWords.containsMatchIn(dom.id(p) + " " + dom.className(p)) } && !ownList(a)) continue
            val words = (dom.attr(a, "title") + " " + spacedText(dom, a)).trim()
            val n = episodeWord.find(words)?.groupValues?.get(1)?.toIntOrNull()
                ?: episodeInPath.find(url.substringBefore('?'))?.groupValues?.get(1)?.toIntOrNull()
                // A bare number in a list of episodes (in its words, or its title where it says it again: kubb.tv's "01").
                ?: (dom.text(a).trim().toIntOrNull() ?: dom.attr(a, "title").trim().toIntOrNull())?.takeIf { it in 0..3000 && generateSequence(dom.parent(a)) { dom.parent(it) }.take(4).any { p -> Regex("(?i)ep|episode|chapter|list").containsMatchIn(dom.className(p) + " " + dom.id(p)) } }
                ?: continue
            if (url !in eps) eps[url] = EpisodeLink(n, episodeName(plainLabel(dom.selectFirst(a, "[class*=title], [class*=subj]")?.let { spacedText(dom, it) } ?: spacedText(dom, a)), name), url)
        }
        // The same episode by several links (a list and a "next" button): the first of each number. A name many of them
        // share (the title's, as the site writes it there) is none of theirs.
        var episodes = eps.values.groupBy { it.number }.map { it.value.first() }.sortedBy { it.number }
        val shared = episodes.mapNotNull { it.name }.groupingBy { it }.eachCount().filterValues { it >= 2 }.keys
        if (shared.isNotEmpty()) episodes = episodes.map { if (it.name in shared) it.copy(name = null) else it }
        // An app's page: its episodes are buttons that say which (data-ep, "EP 5"), or in the data its scripts start with. Each
        // is the page with the episode to press on it after "#sl-ep=", which the page out of sight presses ([playScript]).
        // Or buttons whose scripts post for each (m4uhdfree's "S02-E08"), before buttons pressed on its page.
        if (episodes.size < 2) episodes = postedEpisodes(dom, html, base).ifEmpty { pressedEpisodes(dom, doc, base) }.ifEmpty { episodes }
        // Every season's, where its data says how many each has and its episodes' addresses say season and episode (cinezo.st
        // shows one season's at a time).
        val seasons = tmdbSeasons(html)
        if (seasons.isNotEmpty()) episodes.firstNotNullOfOrNull { e -> seasonWay(e.url) }?.let { way ->
            val named = episodes.associateBy { it.url }
            episodes = seasons.flatMap { (sn, n) -> (1..n).map { e -> way(sn, e).let { u -> EpisodeLink(e, named[u]?.name, u, sn) } } }
        }
        val watch = dom.select(doc, "a[href]").orEmpty().firstOrNull { a -> saysWatch(dom.text(a)) }?.let { resolveAddress(base, dom.attr(it, "href")) }?.takeIf { siteOf(it) == siteOf(base) } ?: playPage(dom, html, base)
        // Its own, not the site's menu of every genre (m4uhdfree's: Action, Adventure, Animation… on every page).
        val tags = dom.select(doc, "a[href*=genre], a[href*=/category/], a[rel=tag]").orEmpty().filterNot { a -> generateSequence(dom.parent(a)) { dom.parent(it) }.any { p ->
            dom.tagName(p).lowercase().let { it == "nav" || it == "header" || it == "footer" } || menuWords.containsMatchIn(dom.className(p) + " " + dom.id(p))
        } }.map { dom.text1(it) }.filter { it.length in 2..30 }.distinct().take(8)
        val plays = watch == null && dom.select(doc, "button, [role=button], a:not([href])").orEmpty().any { b -> saysWatch(dom.text(b).trim()) }
        val related = groups(dom, html, base).filter { g -> g.heading?.let { relatedHeading.containsMatchIn(it) } == true }.flatMap { it.cards }
            .filter { it.url.substringBefore('#').trimEnd('/') != here }.distinctBy { it.url }.take(30)
        return Facts(name?.let { yearInName(it).first }, poster, plot?.let { siteUnsaid(plainPlot(it), base) }, year, if (episodes.size >= 2 || episodes.singleOrNull()?.url != base) episodes else emptyList(), watch, tags, plays, castOf(dom, doc, base), related, seasons, idsOf(html, base))
    }

    /** A menu's parts (Bootstrap's navbar and dropdowns, a theme's menu): the site's, not a title's. */
    private val menuWords = Regex("(?i)(^|[\\s_-])(navbar|nav-menu|menu|dropdown|dropdown-menu|mega-menu|main-nav)([\\s_-]|$)")

    /** A name without the year a site writes after it, loosely ("Ghosts (2021 )", "(2021–)"), and that year; as it was where none. */
    fun yearInName(name: String): Pair<String, Int?> {
        val m = Regex("\\s*[(\\[（]\\s*((?:19|20)\\d\\d)\\s*[–-]?\\s*[)\\]）]\\s*$").find(name) ?: return name to null
        val rest = name.removeRange(m.range).trim()
        return if (rest.isEmpty()) name to null else rest to m.groupValues[1].toInt()
    }

    /** A story without the site's name before it ("M4uHD| Samantha and Jay…") or a stray full stop after it ("plans. ."). */
    fun siteUnsaid(plot: String, base: String): String {
        val site = siteOf(base)?.substringBefore('.')?.lowercase()?.filter { it.isLetterOrDigit() }.orEmpty()
        val lead = Regex("^\\s*([\\p{L}\\p{N} ._-]{2,24}?)\\s*[|:]\\s*").find(plot)
        val own = lead?.groupValues?.get(1)?.lowercase()?.filter { it.isLetterOrDigit() }?.takeIf { it.length >= 3 && site.isNotEmpty() && (it in site || site in it) }
        return (if (own != null) plot.substring(lead.range.last + 1) else plot).replace(Regex("([.!?])\\s+\\.\\s*$"), "$1").trim().ifEmpty { plot }
    }

    /** Headings of a title's row of others like it. */
    private val relatedHeading = Regex("(?i)more like|similar|recommend|related|you (may|might) (also )?like|also like|also watch|people also|猜你喜欢|相关|相關|推荐|推薦|为你推荐|비슷한|추천|関連|おすすめ|serupa|terkait|rekomendasi|tương tự|đề xuất|คล้าย|แนะนำ|similares|recomendad|similaires|recommandé|ähnlich|empfohlen|похож|рекоменд|مشابه|مقترح")
    /** Addresses of a person's page: an actor, a member of the cast. */
    private val personPath = Regex("(?i)/(person|people|actor|actors|actress|cast|star|stars|celebrity|celebrities|artist|artists|dien-vien|aktor|pemain)(/|\\?|-)")

    /** Who is in a title, from its page: links to people's pages with their pictures, each named by its picture or its first words, its part by the words after. */
    fun castOf(dom: AidokuDom, doc: Any, base: String): List<Person> = dom.select(doc, "a[href]").orEmpty().mapNotNull { a ->
        val url = resolveAddress(base, dom.attr(a, "href")) ?: return@mapNotNull null
        if (siteOf(url) != siteOf(base) || !personPath.containsMatchIn(url.substringAfter("://").substringAfter('/', "").let { "/$it" })) return@mapNotNull null
        val img = dom.selectFirst(a, "img") ?: return@mapNotNull null
        val words = dom.select(a, "p, span, div, h3, h4, h5, strong, small").orEmpty().map { plainLabel(dom.ownText(it)).trim() }.filter { it.length in 1..80 }.distinct()
        val name = dom.attr(img, "alt").trim().takeIf { it.length in 2..80 && !generic.matches(it) } ?: words.firstOrNull() ?: return@mapNotNull null
        Person(name, picture(dom, img, base), words.firstOrNull { it != name })
    }.distinctBy { it.name }.take(40)

    private val watchWords = Regex("(?i)^\\s*(watch( now| online| movie| film)?|play( now)?|stream( now)?|(شاهد|مشاهدة)( و\\s?(حمل|تحميل))?( الآن| الان)?( اونلاين| أونلاين| اون لاين)?)\\s*$")
    /** Arabic's marks over its letters ("وحمّل"), which a button's word may have or not. */
    private val arabicMarks = Regex("[\\u064B-\\u0652]")
    private fun saysWatch(words: String) = watchWords.matches(words.replace(arabicMarks, ""))

    /** A page whose address says it plays: "/play.php", "/player/550", "/watch-online/…". */
    private val playPath = Regex("(?i)^(play|player|playing|watch-?online|stream)(\\.\\w{2,5})?$")
    /**
     * The page a title's player is on, where its own page only leads to it: the same title at an address that says play
     * (animezid.org's /watch.php?vid=9ad and /play.php?vid=9ad). Null where there is none, or where [base] is that page.
     */
    fun playPage(dom: AidokuDom, html: String, base: String): String? {
        fun pieces(u: String) = pathOf(u).split('/').filter { it.isNotEmpty() }
        val mine = pieces(base); val asked = paramsOf(base)
        if (mine.isEmpty() || mine.any { playPath.matches(it) }) return null
        return dom.select(dom.parse(html, base, false), "a[href]").orEmpty().firstNotNullOfOrNull { a ->
            val url = resolveAddress(base, dom.attr(a, "href"))?.substringBefore('#') ?: return@firstNotNullOfOrNull null
            if (siteOf(url) != siteOf(base)) return@firstNotNullOfOrNull null
            val there = pieces(url)
            if (there.none { playPath.matches(it) }) return@firstNotNullOfOrNull null
            // The same title: by the same query, or its own name in the path where neither has one.
            val same = if (asked.isNotEmpty()) paramsOf(url).let { q -> asked.all { (k, v) -> q[k] == v } } else there.any { it == mine.last() }
            url.takeIf { same }
        }
    }

    /** Whether a page says it is a film's, a show's or an episode's to watch, in what it tells search engines: no chapter, whatever pictures it has. */
    fun saysVideo(html: String) = Regex("\"@type\"\\s*:\\s*\"(TVEpisode|TVSeries|Movie|VideoObject)\"|property=[\"']og:type[\"']\\s+content=[\"']video\\b", RegexOption.IGNORE_CASE).containsMatchIn(html)

    /** The show an episode's page says it is part of (schema.org's `partOfSeries`), with its name; null where it says none on this site. */
    fun showOf(html: String, base: String): Pair<String, String>? = Regex("(?is)<script[^>]*application/ld\\+json[^>]*>(.*?)</script>").findAll(html).firstNotNullOfOrNull { m ->
        fun find(e: JsonElement): JsonObject? = when (e) {
            is JsonObject -> (e["partOfSeries"] as? JsonObject) ?: e.values.firstNotNullOfOrNull(::find)
            is JsonArray -> e.firstNotNullOfOrNull(::find)
            else -> null
        }
        val show = runCatching { find(Json.parseToJsonElement(m.groupValues[1].trim())) }.getOrNull() ?: return@firstNotNullOfOrNull null
        fun said(k: String) = (show[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val url = (said("url") ?: said("@id"))?.let { resolveAddress(base, it) }?.substringBefore('#') ?: return@firstNotNullOfOrNull null
        (url to said("name").orEmpty()).takeIf { siteOf(url) == siteOf(base) && url.trimEnd('/') != base.substringBefore('#').trimEnd('/') }
    }

    /** A show's seasons, each a page of its own under the show's ("/series/spy-x-family/season/2/" on "/series/spy-x-family/"), first to last. */
    fun seasonPages(dom: AidokuDom, html: String, base: String): List<Pair<Int, String>> {
        val own = pathOf(base).trimEnd('/').ifEmpty { return emptyList() }
        return dom.select(dom.parse(html, base, false), "a[href]").orEmpty().mapNotNull { a ->
            val url = resolveAddress(base, dom.attr(a, "href"))?.substringBefore('#') ?: return@mapNotNull null
            if (siteOf(url) != siteOf(base) || !pathOf(url).startsWith("$own/")) return@mapNotNull null
            Regex("(?i)^/seasons?[/-](\\d{1,3})/?$").find(pathOf(url).removePrefix(own))?.let { it.groupValues[1].toInt() to url }
        }.distinctBy { it.first }.sortedBy { it.first }.take(40)
    }

    /** The page [url] is a numbered one under ("…/anime/demons-crest" of "…/anime/demons-crest/9/"); null where that names no title ("/movie/550", "/en/tv/12", a list's second page). */
    fun numberedOf(url: String): String? {
        val m = Regex("^(https?://[^/?#]+(?:/[^/?#]+)*/([^/?#]+))/\\d{1,4}/?$").find(url.substringBefore('#').substringBefore('?')) ?: return null
        val (show, name) = m.destructured
        return show.takeIf { pathOf(show).trim('/').contains('/') && name.count { it.isLetter() } >= 2 && !kindPath.matches(name) && !listAddress(show) && !notTitles.containsMatchIn(pathOf(show) + "/") }
    }
    private val kindPath = Regex("(?i)movies?|films?|filmy|tv|tv-?shows?|shows?|series?|seriale?|anime|drama|donghua|cartoons?|manga|manhwa|manhua|comics?|novels?|watch|play|player|embed|video|videos|v|e|title|titles|details?|info|view|id|p|post|season|seasons?|sezon|episodes?|chapters?")

    /**
     * A show's main page linked from an episode page. Some sites put only Previous/Next on the page that plays an
     * episode; the complete list lives on the series page in its breadcrumb, heading or "all episodes" link.
     */
    fun seriesPages(dom: AidokuDom, html: String, base: String, title: String?): List<String> {
        val doc = dom.parse(html, base, false)
        val episodePath = Regex("(?i)(?:^|[/_-])(?:episodes?|eps?)[/_-]?\\d")
        val numbered = numberedOf(base)
        if (numbered == null && !episodePath.containsMatchIn(base.substringAfter("://").substringAfter('/'))) return emptyList()
        val titleWords = title.orEmpty().lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 && it !in setOf("episode", "english", "subtitle", "subbed", "watch") }.toSet()
        return dom.select(doc, "a[href]").orEmpty().mapNotNull { a ->
            val url = resolveAddress(base, dom.attr(a, "href"))?.substringBefore('#') ?: return@mapNotNull null
            if (siteOf(url) != siteOf(base) || url == base.substringBefore('#') || episodePath.containsMatchIn(url.substringAfter("://").substringAfter('/'))) return@mapNotNull null
            // An episode's page that is only a number under its show's (/anime/demons-crest/9/, anime-odcinki.pl's): that show's, and no other's.
            if (numbered != null) return@mapNotNull url.takeIf { it.substringBefore('?').trimEnd('/') == numbered }
            val words = plainLabel(dom.text1(a)).lowercase()
            val place = generateSequence(dom.parent(a)) { dom.parent(it) }.take(4).joinToString(" ") { dom.className(it) + " " + dom.id(it) }
            val path = url.substringAfter("://").substringAfter('/')
            val looksLikeSeries = Regex("(?i)(^|/)(anime|series|show|tv|drama|donghua)(/|$)").containsMatchIn(path)
            val saysAll = Regex("(?i)all\\s+(episodes?|chapters?)|episode\\s+list|series\\s+page").containsMatchIn(words)
            val breadcrumb = Regex("(?i)breadcrumb|series|anime|show|detail").containsMatchIn(place)
            val sharesTitle = titleWords.isNotEmpty() && titleWords.count { it in words || it in path.lowercase() } >= minOf(2, titleWords.size)
            // Another show's page (a related one, a genre) never stands for this one: it shares this one's name.
            url.takeIf { saysAll || (looksLikeSeries && (sharesTitle || breadcrumb && titleWords.isEmpty())) }
        }.distinct().take(4)
    }

    /**
     * An episode's own name, where its link has one: not the title's name again, its number, "English subtitle", "Sub" or
     * the day it came out ("A Will Eternal Episode 1 English Subtitle Sub July 22, 2026" says nothing of its own).
     */
    /**
     * [n]'s words with a space where one of its parts ends and the next begins: anime-pahe.pw's episode card
     * (`<span>SUB</span><span>Episode 1<b>1</b></span>`) is "SUB Episode 1 1", not "SUBEpisode 11", its badge stuck to its name and its number twice.
     */
    internal fun spacedText(dom: AidokuDom, n: Any): String =
        runCatching { dom.unescape(dom.html(n).replace(Regex("(?is)<(script|style)\\b.*?</\\1>"), " ").replace(Regex("<[^>]*>"), " ")).replace(Regex("\\s+"), " ").trim() }.getOrNull() ?: dom.text(n)

    fun episodeName(words: String, title: String?): String? {
        var w = words
        title?.trim()?.takeIf { it.length >= 3 }?.let { w = w.replace(it, " ", ignoreCase = true) }
        w = w.replace(Regex("(?i)\\b(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\\.?\\s+\\d{1,2},?\\s+\\d{4}\\b"), " ")
            .replace(Regex("\\b\\d{4}[-/.]\\d{1,2}[-/.]\\d{1,2}\\b|\\b\\d{1,2}[-/.]\\d{1,2}[-/.]\\d{4}\\b"), " ")
            .replace(Regex("(?i)\\b(english|eng|indo(nesian)?|multi)?\\s*(sub(title)?s?|subbed|dub(bed)?|raw|hardsub|softsub)\\b"), " ")
            .replace(Regex("(?i)\\b(episode|eps?|ep|odcinek|odc)\\.?\\s*\\d+(\\s*[-–]\\s*\\d+)?\\b"), " ")
            .replace(Regex("^\\s*\\d+\\b"), " ")
            .replace(Regex("\\s+"), " ").trim().trim('-', '–', ':', '|', '·', '.', ',', ' ')
        // Arabic's own ("انمي … الموسم الثالث الحلقة 13 والأخيرة مدبلجة"): its number, its season, dubbed or subtitled, how long it is.
        if (arabicEpisode.containsMatchIn(w)) w = arabicEpisode.replace(w, " ").replace(Regex("(?<!\\d)\\d{1,3}(:\\d{2}){1,2}(?!\\d)"), " ").replace(Regex("\\s+"), " ").trim().trim('-', '–', ':', '|', '·', '.', ',', ' ')
        // A badge's word ("New", "Latest episode") isn't a name.
        if (Regex("(?i)^((new|latest|hot|upcoming|final)\\s*)*(episode|ep)?$").matches(w)) return null
        // Nor a button's that goes to it ("Prev", "Next episode").
        if (Regex("(?i)^(prev(ious)?|next)(\\s+(episode|ep))?$").matches(w)) return null
        return w.takeIf { it.length in 2..80 && it.any { c -> c.isLetter() } }
    }

    private fun pressedEpisodes(dom: AidokuDom, doc: Any, base: String): List<EpisodeLink> {
        val page = base.substringBefore("#")
        val found = LinkedHashMap<Int, EpisodeLink>()
        for (el in dom.select(doc, "[data-ep], [data-episode], [data-number], button, [role=button], [class*=episode], [class*=Episode]").orEmpty()) {
            val words = plainLabel(dom.text(el))
            if (words.length > 120) continue
            val n = listOf("data-ep", "data-episode", "data-number").firstNotNullOfOrNull { dom.attr(el, it).trim().toIntOrNull() }
                ?: buttonEpisode.find(words)?.let { m -> (m.groupValues[1].ifEmpty { m.groupValues[2] }).toIntOrNull() } ?: continue
            if (n !in 1..3000 || dom.select(el, "[data-ep], [data-episode], [data-number]").orEmpty().size > 1) continue
            val link = dom.selectFirst(el, "a[href]")?.let { resolveAddress(base, dom.attr(it, "href")) }?.takeIf { siteOf(it) == siteOf(base) }
            if (n !in found) found[n] = EpisodeLink(n, words.replace(buttonEpisode, "").trim().trimStart('-', ':', '·', '.').trim().takeIf { it.length in 2..80 }, link ?: "$page#sl-ep=$n")
        }
        if (found.size >= 2) return found.values.sortedBy { it.number }
        found.clear()
        val value = "(?:\"((?:[^\"\\\\]|\\\\.){1,100})\"|'([^']{1,100})')"
        val numberFirst = Regex("[\"'](?:number|ep|episode|episodeNum|episode_number)[\"']\\s*:\\s*(\\d{1,4})[^}]{0,220}?[\"'](?:title|name)[\"']\\s*:\\s*$value")
        fun first(key: String) = Regex("[\"']$key[\"']\\s*:\\s*$value[^}]{0,220}?[\"'](?:number|ep|episode|episodeNum|episode_number)[\"']\\s*:\\s*(\\d{1,4})")
        // Its "title" before its "name" (a list's "name" may be its server's).
        val ways = listOf(numberFirst, first("title"), first("name"))
        for (sc in dom.select(doc, "script").orEmpty()) {
            val text = dom.data(sc).take(250_000)
            if (text.length < 40 || !text.contains("episode", true) && !text.contains("\"number\"")) continue
            for (way in ways.indices) {
                val got = ArrayList<Pair<Int, String>>()
                for (m in ways[way].findAll(text)) {
                    val g = m.groupValues
                    val (n, name) = if (way == 0) g[1].toIntOrNull() to g[2].ifEmpty { g[3] } else g[3].toIntOrNull() to g[1].ifEmpty { g[2] }
                    if (n != null && n in 0..3000) got += n to name.replace("\\\"", "\"").trim()
                }
                // Counted from 0 (as a list is): the first is episode 1.
                val shift = if (got.any { it.first == 0 }) 1 else 0
                for ((n, name) in got) if (n + shift !in found) found[n + shift] = EpisodeLink(n + shift, name.takeIf { it.isNotEmpty() }, "$page#sl-ep=${n + shift}")
                if (found.size >= 2) return found.values.sortedBy { it.number }
                found.clear()
            }
        }
        return emptyList()
    }

    private val arabicEpisode = Regex("(?:^|(?<=\\s))(?:(?:ال)?حلقة\\s*\\d+|ابد[أا]|الموسم(?:\\s+(?!الحلقة)\\S+)?|و?ال[أا]خيرة|مدبلجة?|مترجمة?|[أا]نمي|مسلسل|كرتون|مشاهدة)(?=\\s|$)")

    /** A page's name without the site's added to it ("Frieren | AniKai", "Watch Frieren Online Free - AniKai"). */
    fun cleanName(name: String, base: String): String {
        var n = plainLabel(name)
        val site = siteOf(base)?.substringBefore('.').orEmpty()
        for (cut in listOf(" | ", " – ", " — ", " - ")) {
            val i = n.lastIndexOf(cut)
            if (i > 0 && (cut == " | " || site.isNotEmpty() && n.substring(i).replace(" ", "").contains(site, true))) n = n.substring(0, i)
        }
        n = n.replace(Regex("(?i)^watch\\s+"), "").replace(Regex("(?i)\\s+(online|free|online free|in hd|full movie|english sub(bed|titles?)?|eng sub)(\\s+(online|free|in hd))*\\s*$"), "")
            // What it is after its year ("Ghosts (2021 ) TV series", m4uhdfree's).
            .replace(Regex("(?i)(\\))\\s+(tv series|tv show|series|movie|film)\\s*$"), "$1")
        // Arabic's: what it is before its name, dubbed or subtitled after it ("فيلم Ebenezer 2026 مترجم").
        n = n.trim().replace(Regex("^(?:(?:مشاهدة|تحميل|و?تحميل|فيلم|مسلسل|[أا]نمي|كرتون)\\s+)+(?=\\S{2})"), "").replace(Regex("(?:\\s+(?:مترجمة?|مدبلجة?|كاملة?|[أا]ونلاين|[أا]ون لاين))+$"), "")
        return n.trim().ifEmpty { name.trim() }
    }
}

/** A video's address among what a page asks for: a playlist (HLS, DASH) or a file, never a piece of one. */
/** YouTube's hosts: its player and its videos. */
fun youTube(host: String) = Regex("(?i)(^|\\.)(youtube\\.com|youtube-nocookie\\.com|youtu\\.be|googlevideo\\.com|ytimg\\.com)$").containsMatchIn(host)

fun isVideoAddress(url: String): Boolean {
    if (!url.startsWith("http", true)) return false
    val host = hostIn(url) ?: return false
    if (AdShield.blocks(host)) return false
    // A trailer playing on a title's page (often muted, by itself) is never the film.
    if (Regex("(?i)trailer|teaser").containsMatchIn(url.substringBefore('#'))) return false
    // Nor YouTube's: what a film's or a show's page plays from it is its trailer (cinezo.st's, behind its page).
    if (youTube(host)) return false
    // A tube site's file is often at ".../x.mp4/?v-acctoken=…" (KVS's get_file): the same file.
    val path = url.substringBefore('#').substringBefore('?').lowercase().trimEnd('/')
    if (path.endsWith(".m3u8") || path.endsWith(".mpd") || path.endsWith(".mp4") || path.endsWith(".mkv") || path.endsWith(".webm") || path.endsWith(".m4v")) return !Regex("(?i)(preroll|/ads?/|vast|promo|intro_ad|banner|/previews?/)").containsMatchIn(url)
    // Playlists named otherwise: "…/playlist.m3u8?…" in the query, "/hls/…/master" and the like.
    if (hlsShaped(url)) return true
    return Regex("(?i)\\.m3u8(\\?|$|&)|/m3u8/|master\\.txt$|/hls/.+/(master|index|playlist)(\\.[a-z0-9]+)?$").containsMatchIn(url.substringBefore('#'))
}

/**
 * An ad's frame, by its address: an ad slot it names (`?placement=`, `zoneid=`, `spot=`), an ad server's path (`/ads/`,
 * `/banner`, `/adserve`, `/popunder`). Never a title's player (wowxxx.to's svc.velvetloom.net/api/iframe?placement=…).
 */
fun adFrame(url: String): Boolean = Regex("(?i)[?&](placement|placement_?id|zone_?id|zoneid|adzone|ad_?zone|spot_?id|spot|ad_?unit|adslot|banner_?id)=|/(ads?|adserve[rs]?|adserving|banners?|popunders?|popads|vast)(/|\\.|\\?|$)").containsMatchIn(url)

/** How good a caught video is, by its address ("…/1080/…", "720p"); 0 where it doesn't say. */
fun qualityOfAddress(url: String): Int = Regex("(?i)(?:^|[^0-9])(2160|1440|1080|720|576|480|360|240)p?(?:[^0-9]|$)").findAll(url.substringBefore('?')).mapNotNull { it.groupValues[1].toIntOrNull() }.maxOrNull() ?: 0

/**
 * Ad and tracker servers: what a website's pages ask of them is never fetched, nor a pop-up of them opened. Of the
 * networks that pay sites that stream (pop-unders, redirects, video ads) and the usual ones; a server under one of
 * these names is blocked too.
 */
object AdShield {
    val hosts: Set<String> = """
        doubleclick.net googlesyndication.com googleadservices.com google-analytics.com googletagmanager.com googletagservices.com adservice.google.com
        adnxs.com adsrvr.org amazon-adsystem.com criteo.com criteo.net outbrain.com taboola.com pubmatic.com rubiconproject.com openx.net casalemedia.com
        scorecardresearch.com quantserve.com moatads.com advertising.com yieldmo.com smartadserver.com 33across.com sharethrough.com media.net
        popads.net popcash.net propellerads.com propellerclick.com adsterra.com adsterratech.com exoclick.com exosrv.com exdynsrv.com juicyads.com
        hilltopads.net hilltopads.com monetag.com a-ads.com adcash.com adcashnet.com clickadu.com clickaine.com trafficjunky.net trafficstars.com
        tsyndicate.com adspyglass.com ad-maven.com admaven.com richpush.co pushground.com pushhouse.io onclickads.net onclickperformance.com
        onclkds.com clkrev.com clicksgear.com galaksion.com zeropark.com evadav.com rollerads.com dolohen.com bidvertiser.com revcontent.com mgid.com
        adskeeper.com adskeeper.co.uk ero-advertising.com plugrush.com traffichunt.com realsrv.com go.mobisla.com mobisla.com aclktrk.com
        pemsrv.com velvetloom.net pornhub-ads.com tapjoy.com unityads.unity3d.com applovin.com inmobi.com vungle.com chartboost.com startappservice.com
        mopub.com adcolony.com ironsrc.com supersonicads.com yandex.ru/ads an.yandex.ru mc.yandex.ru adfox.ru adriver.ru
        histats.com statcounter.com hotjar.com clarity.ms mixpanel.com segment.io amplitude.com newrelic.com nr-data.net
        disqusads.com tradedoubler.com awin1.com shareasale.com cj.com dpbolvw.net anrdoezrs.net tkqlhce.com jdoqocy.com kqzyfj.com
        adform.net serving-sys.com sizmek.com flashtalking.com teads.tv spotxchange.com spotx.tv springserve.com lkqd.net vidoomy.com
        aniview.com connatix.com primis.tech vidazoo.com undertone.com sovrn.com lijit.com gumgum.com triplelift.com indexww.com
        bannersnack.com adtelligent.com adhese.com adition.com adkernel.com adplugg.com adpushup.com adsafeprotected.com adzerk.net
        bebi.com bongacams.com chaturbate.com stripchat.com livejasmin.com 1xbet.com melbet.com mostbet.com stake.com 1win.com parimatch.com
        betwinner.com 22bet.com bet365.com linkvertise.com shrinkme.io ouo.io adf.ly bc.vc shorte.st sh.st exe.io
        notifpush.com pushnest.com pushwhy.com pushame.com push-sdk.com webpushr.com onesignal.com pushcrew.com sendpulse.com
        whos.amung.us cloudfront-labs.com acint.net mediavine.com ezoic.net ezojs.com adthrive.com cdn.adthrive.com ampproject.net/ads
        displayvertising.com cpmstar.com venatusmedia.com playwire.com intergient.com
        highperformanceformat.com highcpmgate.com profitablegatecpm.com profitabledisplaynetwork.com effectivegatecpm.com
        cpmrevenuegate.com displaycontentnetwork.com topcreativeformat.com highrevenuegate.com toprevenuegate.com
        wpadmngr.com mnaspm.com jads.co bngpt.com bngprm.com prodmp.ru acscdn.com syndication.realsrv.com
        a.realsrv.com mc.yandex.com fireworkadservices.com adsco.re adscore.com clickpapa.com bidgear.com adbull.me
    """.split(Regex("\\s+")).filter { it.isNotBlank() && '/' !in it }.toSet()

    /** [host] or a server under it is one of [hosts]. */
    fun blocks(host: String): Boolean {
        var h = host.lowercase().trim('.')
        while (true) {
            if (h in hosts) return true
            val dot = h.indexOf('.')
            if (dot < 0 || h.indexOf('.', dot + 1) < 0) return false
            h = h.substring(dot + 1)
        }
    }

    /**
     * Ad networks that ask from a server whose name is made up anew every few hours (sweetfox.st's, from the time: never the same
     * one twice), so that no list of servers can have it. What doesn't change is the shape of the address, as each network's own:
     * a random word then the site's number there, on a cheap ending; Monetag's tag; Adsterra's. Read by [script] too: kept to what
     * a page's JavaScript reads as Kotlin does, and to shapes no player's address has.
     */
    internal val SHAPES = listOf(
        "^https://([0-9a-z]+\\.){1,2}(cfd|rest|cyou|sbs|qpon)/[a-z](?=[a-z]*[0-9A-Z])[0-9A-Za-z]{10,27}/(?=[0-9a-z]*[A-Z])[0-9A-Za-z]{5}$",
        "^https?://[a-z0-9]{4,15}\\.(com|net)/([0-9]{1,3}/)?(tag|vignette)\\.min\\.js([?#]|$)",
        "^https?://[^/]+/[0-9a-f]{32}/invoke\\.js([?#]|$)",
    )
    private val shapes by lazy { SHAPES.map { Regex(it) } }
    /** [url], asked for by a page at [page], is an ad's by its shape ([SHAPES]): never the page's own site's. */
    fun shaped(url: String, page: String?): Boolean = shapes.any { it.containsMatchIn(url) } && (page == null || siteOf(url) != siteOf(page))

    /**
     * Put into each page and frame of a website as it begins: an ad's script known by its address ([SHAPES]) is never asked for
     * (but on a site of [let], where the person let ads on), pop-ups are never opened (counted for the shield), clicks
     * that would open another site in a new window open nothing, and what covers a page's player (a link over the whole
     * page that opens an ad) is hidden. On a site that isn't one of [strict] a link pressed that wants a new window opens in
     * the page's own place instead. [tell] is run with `k` ("popup") and `u`, the address it would have opened.
     */
    fun script(tell: String, popups: Boolean, strict: Set<String> = StrictSites.now, let: Set<String> = FilterLists.allowed + FilterLists.passed) = """
(function(){ if (window.__slShield) return; window.__slShield = 1;
  var T = function(k, u) { try { u = String(u || ''); $tell } catch (e) {} };
  var site = location.hostname.split('.').slice(-2).join('.');
  var other = function(u) { try { var h = new URL(String(u), location.href).hostname; return h.split('.').slice(-2).join('.') !== site; } catch (e) { return false; } };
  (function(){ try {
    var top = location.hostname; try { var up = location.ancestorOrigins; if (up && up.length) top = new URL(up[up.length - 1]).hostname; } catch (e) {}
    if ([${let.joinToString(",") { "'" + it.filter { c -> c.isLetterOrDigit() || c in ".-:" } + "'" }}].some(function(s) { return top === s || top.slice(-s.length - 1) === '.' + s; })) return;
    var shapes = [${SHAPES.joinToString(",") { "/" + it.replace("/", "\\/") + "/" }}];
    var ad = function(u) { try { var a = new URL(String(u), document.baseURI).href; return other(a) && shapes.some(function(r) { return r.test(a); }); } catch (e) { return false; } };
    // Refused as by a network: the page hears that it failed, and what waited for it to load never begins.
    var refuse = function(el, u) { T('ad', u); setTimeout(function() { try { el.dispatchEvent(new Event('error')); } catch (e) {} }, 0); };
    var P = HTMLScriptElement.prototype, src = Object.getOwnPropertyDescriptor(P, 'src'), put = P.setAttribute;
    Object.defineProperty(P, 'src', { configurable: true, enumerable: src.enumerable, get: src.get, set: function(u) { if (ad(u)) refuse(this, u); else src.set.call(this, u); } });
    P.setAttribute = function(k, u) { if (String(k).toLowerCase() === 'src' && ad(u)) refuse(this, u); else put.apply(this, arguments); };
  } catch (e) {} })();
  ${if (popups) "" else """
  try { var o = window.open; window.open = function(u) { T('popup', u); return null; }; } catch (e) {}
  var strict = [${strict.joinToString(",") { "'" + it.filter { c -> c.isLetterOrDigit() || c in ".-:" } + "'" }}].some(function(s) { var h = location.hostname.toLowerCase(); return h === s || h.slice(-s.length - 1) === '.' + s; });
  document.addEventListener('click', function(e) {
    var a = e.target && e.target.closest ? e.target.closest('a[href]') : null;
    if (!strict) {
      var to = a && a.getAttribute('target');
      if (to && !/^_(self|top|parent)${'$'}/i.test(to) && e.isTrusted && !e.metaKey && !e.ctrlKey && /^https?:/i.test(a.href)) a.setAttribute('target', window.top === window ? '_self' : '_top');
      return;
    }
    if (a && a.target === '_blank' && other(a.href)) { e.preventDefault(); e.stopImmediatePropagation(); T('popup', a.href); }
  }, true);"""}
  var hide = function() {
    try {
      var all = document.querySelectorAll('body > a[href], body > div[style*="z-index"], iframe[src*="ads"], [id*="ad-"][style*="fixed"], [class*="popunder"], [class*="overlay-ad"], [id*="overlay"][style*="fixed"]');
      for (var i = 0; i < all.length; i++) { var n = all[i], r = n.getBoundingClientRect(); var s = getComputedStyle(n);
        if ((s.position === 'fixed' || s.position === 'absolute') && r.width * r.height > innerWidth * innerHeight * 0.5 && !n.querySelector('video,iframe[src*="embed"],iframe[src*="player"]') && n.tagName !== 'VIDEO') { n.style.setProperty('display', 'none', 'important'); T('cover', ''); } }
    } catch (e) {}
  };
  setInterval(hide, 1500);
  $YOUTUBE
})();
"""

    /**
     * YouTube's ads come from YouTube itself, never an ad server's name, so [blocks] can't stop them. On its pages and
     * players (an embed's too): the ads its player is given are taken out of what it is given (as uBlock Origin's
     * json-prune does), an ad that plays still is skipped (muted, to its end, its Skip pressed), and the ads among its
     * videos, its banners and the box asking that ad blockers be turned off are hidden. Each ad stopped is told as "ad".
     */
    private const val YOUTUBE = """
  if (/(^|\.)(youtube\.com|youtube-nocookie\.com)$/i.test(location.hostname)) (function(){
    var KEYS = ['adPlacements', 'playerAds', 'adSlots', 'adBreakHeartbeatParams'];
    var prune = function(o) { try { if (o && typeof o === 'object') { var cut = 0;
      [o, o.playerResponse].forEach(function(p) { if (p && typeof p === 'object') KEYS.forEach(function(k) { if (k in p) { if (p[k]) cut = 1; delete p[k]; } }); });
      if (cut) T('ad', location.href); } } catch (e) {} return o; };
    try { var jp = JSON.parse; JSON.parse = function() { return prune(jp.apply(this, arguments)); }; } catch (e) {}
    try { var rj = Response.prototype.json; Response.prototype.json = function() { return rj.apply(this, arguments).then(prune); }; } catch (e) {}
    try { var ipr; Object.defineProperty(window, 'ytInitialPlayerResponse', { configurable: true, get: function() { return ipr; }, set: function(v) { ipr = prune(v); } }); } catch (e) {}
    var css = 'ytd-ad-slot-renderer,ytd-in-feed-ad-layout-renderer,ytd-banner-promo-renderer,ytd-statement-banner-renderer,ytd-display-ad-renderer,'
      + 'ytd-promoted-sparkles-web-renderer,ytd-promoted-video-renderer,ytd-compact-promoted-video-renderer,ytd-action-companion-ad-renderer,'
      + 'ytd-player-legacy-desktop-watch-ads-renderer,ytd-merch-shelf-renderer,#player-ads,#masthead-ad,'
      + 'ytd-engagement-panel-section-list-renderer[target-id="engagement-panel-ads"],ytd-rich-item-renderer:has(ytd-ad-slot-renderer),'
      + 'ytd-rich-section-renderer:has(ytd-statement-banner-renderer),ad-slot-renderer,ytm-promoted-sparkles-web-renderer,ytm-promoted-video-renderer,'
      + 'ytm-companion-ad-renderer,ytm-companion-slot,ytm-rich-item-renderer:has(ad-slot-renderer),ytm-item-section-renderer:has(ad-slot-renderer),'
      + '.ytp-ad-overlay-container,.ytp-ad-image-overlay,.ytp-featured-product,.ytp-suggested-action,'
      + 'ytd-enforcement-message-view-model,tp-yt-paper-dialog:has(ytd-enforcement-message-view-model){display:none!important}';
    var styled = function() { try { if (document.getElementById('__slYtShield')) return; var s = document.createElement('style'); s.id = '__slYtShield'; s.textContent = css;
      (document.head || document.documentElement).appendChild(s); } catch (e) {} };
    styled(); document.addEventListener('DOMContentLoaded', styled);
    var skip = function() { try {
      styled();
      var bs = document.querySelectorAll('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, .ytp-ad-skip-button-slot button, .ytp-ad-overlay-close-button');
      for (var i = 0; i < bs.length; i++) { try { bs[i].click(); } catch (e) {} }
      var pl = document.querySelector('.html5-video-player.ad-showing, .html5-video-player.ad-interrupting');
      if (pl) { var v = pl.querySelector('video');
        if (v) { if (!v.__slAd) { v.__slAd = 1; v.__slMuted = v.muted; v.__slRate = v.playbackRate || 1; T('ad', location.href); }
          v.muted = true; try { v.playbackRate = 16; } catch (e) {} if (isFinite(v.duration) && v.duration > 0 && v.currentTime < v.duration - 0.1) v.currentTime = v.duration - 0.05; } }
      else { var w = document.querySelectorAll('video');
        for (var j = 0; j < w.length; j++) if (w[j].__slAd) { w[j].__slAd = 0; w[j].muted = w[j].__slMuted; try { w[j].playbackRate = w[j].__slRate; } catch (e) {} } }
      if (document.querySelector('ytd-enforcement-message-view-model')) {
        var bd = document.querySelectorAll('tp-yt-iron-overlay-backdrop'); for (var b = 0; b < bd.length; b++) bd[b].remove();
        var m = document.querySelector('#movie_player video'); if (m && m.paused && !m.ended) { try { var p = m.play(); if (p && p.catch) p.catch(function(){}); } catch (e) {} }
        var d = document.querySelector('ytd-enforcement-message-view-model'); var dlg = d.closest('tp-yt-paper-dialog'); (dlg || d).remove();
      }
    } catch (e) {} };
    setInterval(skip, 250);
  })();"""
}

/**
 * Put into each page and frame where a video is looked for: the page's player is started as a person would start it
 * (its big play button pressed, its video played, muted), and what a video plays from is told by [tell] (`u`). Each
 * frame does this for itself, a player from another site in a frame too, where the platform puts it in every frame.
 * What it presses (buttons by their words, servers in turn, the episode asked for) is as Hikari's headless capture
 * presses it (github.com/codegeasse1/hikari, GPL-3.0, as StreamLah is).
 */
fun playScript(tell: String) = """
(function(){ if (window.__slPlay) return; window.__slPlay = 1;
  var T = function(u) { try { u = new URL(String(u), location.href).href; $tell } catch (e) {} };
  // The subtitles a player is given in what it asks for (a JSON of .vtt files with their names, cinezo.st's): told to
  // the app in one ask of an address that goes nowhere (SUBS_SAID), each file once, with its name where it has one.
  var subSeen = {}, subN = 0;
  var subTell = function(list) { if (!list.length) return; for (var i = 0; i < list.length; i += 25) {
    try { fetch('${SUBS_SAID}' + encodeURIComponent(JSON.stringify(list.slice(i, i + 25))), { mode: 'no-cors', credentials: 'omit' }).catch(function(){}); } catch (e) {} } };
  var subOk = function(u) { return typeof u === 'string' && /^https?:/i.test(u) && /\.(vtt|srt|ass|ssa)(\?|#|$)/i.test(u) && !/thumb|sprite|storyboard|preview|seek/i.test(u); };
  var subScan = function(t) { try {
    if (!t || typeof t !== 'string' || t.length > 4000000 || !/\.(vtt|srt|ass|ssa)/i.test(t)) return;
    var got = [];
    var add = function(u, n) { u = String(u).replace(/\\\//g, '/'); if (!subOk(u) || subSeen[u] || subN >= 200) return; subSeen[u] = 1; subN++; got.push([n ? String(n).slice(0, 60) : '', u]); };
    var walk = function(o, d) { if (!o || d > 8) return; if (Array.isArray(o)) { for (var i = 0; i < o.length; i++) walk(o[i], d + 1); return; }
      if (typeof o !== 'object') return; var f = o.file || o.url || o.src || o.path || o.link;
      if (typeof f === 'string' && subOk(f)) add(f, o.label || o.lang || o.language || o.name || o.srclang || o.display);
      for (var k in o) if (o[k] && typeof o[k] === 'object') walk(o[k], d + 1); };
    try { walk(JSON.parse(t), 0); } catch (e) {}
    var re = /https?:(?:\\?\/){2}[^"'\s<>]+?\.(?:vtt|srt|ass|ssa)(?:\?[^"'\s<>]*)?/gi, m;
    while ((m = re.exec(t))) add(m[0], '');
    subTell(got);
  } catch (e) {} };
  try { var f0 = window.fetch; if (f0) window.fetch = function() { var p = f0.apply(this, arguments);
    try { p.then(function(r) { try { if (/json|javascript|text\/plain/i.test(r.headers.get('content-type') || '')) r.clone().text().then(subScan).catch(function(){}); } catch (e) {} }).catch(function(){}); } catch (e) {}
    return p; }; } catch (e) {}
  try { var s0 = XMLHttpRequest.prototype.send; XMLHttpRequest.prototype.send = function() { var x = this;
    try { x.addEventListener('load', function() { try { if (!x.responseType || x.responseType === 'text') subScan(x.responseText); } catch (e) {} }); } catch (e) {}
    return s0.apply(this, arguments); }; } catch (e) {}
  var tries = 0;
  var go = function() {
    tries++;
    try {
      var vs = document.querySelectorAll('video');
      for (var i = 0; i < vs.length; i++) { var v = vs[i];
        if (v.currentSrc && v.currentSrc.indexOf('blob:') !== 0) T(v.currentSrc);
        var ss = v.querySelectorAll('source[src]'); for (var j = 0; j < ss.length; j++) T(ss[j].src);
        var ts = v.querySelectorAll('track[src]'), tl = []; for (var q = 0; q < ts.length; q++) if (subOk(ts[q].src) && !subSeen[ts[q].src]) { subSeen[ts[q].src] = 1; tl.push([ts[q].label || ts[q].srclang || '', ts[q].src]); } subTell(tl);
        if (v.paused) { v.muted = true; try { var p = v.play(); if (p && p.catch) p.catch(function(){}); } catch (e) {} }
      }
      if (tries % 4 === 1) {
        var b = document.querySelector('.jw-icon-display, .jw-display-icon-container, .vjs-big-play-button, .plyr__control--overlaid, .fp-ui, .play-button, .btn-play, [class*="play-btn"], [class*="playbtn"], [class*="big-play"], [aria-label="Play"], #play, .play, .art-state, .dplayer-play-icon, .watch-btn, .age-gate-submit, [data-age-verify]');
        if (b) b.click();
        // The episode asked for, where the page's episodes are buttons ("#sl-ep=5"): pressed once.
        var ep = (location.hash.match(/sl-ep=(\d+)/) || [])[1];
        if (ep && !window.__slEp) {
          var re = new RegExp('^(?:ep\\.?|episode|第)?\\s*0*' + ep + '(?:\\b|\\s|$|集|话|話|回|화)', 'i'), best = null;
          var all = document.querySelectorAll('[data-ep],[data-episode],[data-number],a,button,[role="button"],[class*="episode" i],[class*="ep" i]');
          for (var k = 0; k < all.length; k++) { var el = all[k], da = el.getAttribute('data-ep') || el.getAttribute('data-episode') || el.getAttribute('data-number'), tx = (el.textContent || '').replace(/\s+/g, ' ').trim();
            if (da === ep) { best = el; break; }
            if (tx.length && tx.length < 120 && re.test(tx) && (!best || tx.length < (best.textContent || '').length)) best = el; }
          if (best) { window.__slEp = 1; try { (best.closest('a,button,[role="button"]') || best).click(); } catch (e) {} }
        }
        // Nothing playing yet: a button that says to play or to go on (an icon's name before its words: "play_arrow Play").
        if (!document.querySelector('video[src], video source[src]') || tries > 8) {
          var bs = document.querySelectorAll('button, a[role="button"], a.btn, [role="button"]');
          for (var m = 0; m < bs.length; m++) { var w = (bs[m].textContent || '').replace(/\s+/g, ' ').trim().toLowerCase().replace(/^(play_arrow|play_circle|smart_display|movie)\s+/, '');
            if (/^(play|play now|watch|watch now|stream now|enter|continue|agree|i am 18\+|i'm 18 or older)$/.test(w) && !bs[m].closest('header, nav, footer, [class*="trailer" i]')) { try { bs[m].click(); } catch (e) {} break; } }
        }
        // A player's servers, one after another while none plays.
        if (tries > 4 && tries % 8 === 1) {
          window.__slSrv = window.__slSrv || [];
          var sv = document.querySelectorAll('[data-server], .server-item, .server-btn, .servers button, .servers a, .server-list button, .server-list a, [class*="server" i] button, [class*="mirror" i] button');
          for (var n = 0; n < sv.length && n < 12; n++) { if (window.__slSrv.indexOf(sv[n]) >= 0 || sv[n].closest('header, nav, footer')) continue; if (/download|login|share|report/i.test(sv[n].textContent || '')) continue; window.__slSrv.push(sv[n]); try { sv[n].click(); } catch (e) {} break; }
        }
      }
      if (window.jwplayer) { try { var j = jwplayer(); var it = j.getPlaylistItem && j.getPlaylistItem(); if (it) { if (it.file) T(it.file); (it.sources || []).forEach(function(s) { if (s.file) T(s.file); }); } if (j.getState && j.getState() !== 'playing') { j.setMute && j.setMute(true); j.play && j.play(); } } catch (e) {} }
    } catch (e) {}
    if (tries < 60) setTimeout(go, 700);
  };
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', function() { setTimeout(go, 400); }); else setTimeout(go, 400);
})();
"""

/** A video caught on a page: where it plays from, and what it must be asked for with (the page's site, its cookies). */
data class Caught(val url: String, val headers: Map<String, String>, val quality: Int, val page: String,
    /** The subtitles its player was given (each its name, where it has one, and its file's address), as it asked for them or was told them ([playScript]). */
    val subtitles: List<Pair<String, String>> = emptyList())

/** Where a page's [playScript] tells the subtitles its player was given: an address that goes nowhere, seen as it is asked for. */
const val SUBS_SAID = "https://streamlah.invalid/subs?d="

/** The subtitles a page told ([SUBS_SAID]): each its name ("" where none) and its file. */
fun subtitlesSaid(url: String): List<Pair<String, String>> = runCatching {
    (Json.parseToJsonElement(decodePart(url.removePrefix(SUBS_SAID))) as JsonArray).mapNotNull { e ->
        val a = e as? JsonArray ?: return@mapNotNull null
        val u = (a.getOrNull(1) as? JsonPrimitive)?.contentOrNull?.takeIf { isSubtitleAddress(it) } ?: return@mapNotNull null
        ((a.getOrNull(0) as? JsonPrimitive)?.contentOrNull.orEmpty().trim()) to u
    }
}.getOrDefault(emptyList())

/** A subtitle file's address (a player's .vtt, .srt): not a player's row of little pictures (thumbnails.vtt). */
fun isSubtitleAddress(url: String): Boolean {
    if (!url.startsWith("http", true)) return false
    val path = url.substringBefore('#').substringBefore('?').lowercase()
    return Regex("\\.(vtt|srt|ass|ssa)$").containsMatchIn(path) && !Regex("thumb|sprite|storyboard|preview|seek").containsMatchIn(path)
}

/** "%20"-written words read back. */
internal fun decodePart(x: String): String {
    val out = ArrayList<Byte>(); var i = 0
    while (i < x.length) { val c = x[i]
        if (c == '%' && i + 2 < x.length && x.substring(i + 1, i + 3).toIntOrNull(16) != null) { out += x.substring(i + 1, i + 3).toInt(16).toByte(); i += 3 }
        else { out += (if (c == '+') " " else c.toString()).encodeToByteArray().toList(); i++ } }
    return out.toByteArray().decodeToString()
}

/** A subtitle's name from its file's ("Czech2.vtt" → "Czech 2", "en.srt" → "en"). */
fun subtitleName(url: String): String {
    val file = url.substringBefore('#').substringBefore('?').substringAfterLast('/').substringBeforeLast('.')
    val plain = runCatching { decodePart(file) }.getOrDefault(file).replace('_', ' ').replace('-', ' ').trim()
    return Regex("^(\\D+?)\\s*(\\d+)$").find(plain)?.let { "${it.groupValues[1].trim()} ${it.groupValues[2]}" } ?: plain.ifEmpty { "Subtitle" }
}

/** The script asked of the page each time it is looked at: what its videos play from, and where its biggest player is (as a share of the page). */
private const val LOOK = """(function(){ var out = { v: [], f: [], r: null, w: innerWidth, h: innerHeight };
  try {
    var vs = document.querySelectorAll('video'); for (var i = 0; i < vs.length; i++) { if (vs[i].currentSrc) out.v.push(vs[i].currentSrc); }
    var fs = document.querySelectorAll('iframe[src]'); for (var j = 0; j < fs.length; j++) out.f.push(fs[j].src);
    var best = null, area = 0, all = document.querySelectorAll('video, iframe');
    for (var k = 0; k < all.length; k++) { var r = all[k].getBoundingClientRect(); if (r.width * r.height > area && r.width > 120 && r.height > 80) { area = r.width * r.height; best = r; } }
    if (best) out.r = [best.left + best.width / 2, best.top + best.height / 2];
  } catch (e) {}
  return JSON.stringify(out); })()"""

/**
 * The video [url]'s page plays, caught as it asks for it: the page loaded out of sight in [page], its player started
 * (by [playScript] where the platform puts it in every frame, and by a press in the middle of its biggest player), every
 * address it asks for looked at. The best of what it asked for within [limitMs], soon after the first; empty where none.
 */
suspend fun catchVideos(page: WebPage, url: String, now: () -> Long, limitMs: Long = 30_000, referer: String? = null, lists: Filters? = null): List<Caught> {
    // An ad's video, from a server the page isn't let ask: its address is told all the same where the page's script tells it.
    fun video(u: String) = isVideoAddress(u) && lists?.refuses(hostIn(u).orEmpty(), url) != true
    val seen = LinkedHashSet<String>()
    val frames = ArrayList<String>()
    val subs = LinkedHashMap<String, String>()
    var first = 0L
    page.onAsk = { u, _ ->
        when {
            u.startsWith(SUBS_SAID) -> subtitlesSaid(u).forEach { (n, f) -> if (subs.size < 200 && (subs[f].isNullOrEmpty())) subs[f] = n }
            video(u) -> if (seen.add(u) && first == 0L) first = now()
            isSubtitleAddress(u) -> if (subs.size < 200 && u !in subs) subs[u] = ""
            isFrameAddress(u, url) -> frames += u
        }
    }
    try {
        page.load(url, referer?.let { mapOf("Referer" to it) }.orEmpty())
        val start = now()
        var pressed = 0
        while (now() - start < limitMs) {
            delay(500)
            if (first > 0 && now() - first > 2500) break
            val look = runCatching { page.eval(LOOK) }.getOrNull()?.let { unwrap(it) }
            if (look != null) {
                look["v"]?.let { it as? JsonArray }?.forEach { v -> (v as? JsonPrimitive)?.contentOrNull?.let { u -> if (video(u) && seen.add(u) && first == 0L) first = now() } }
                look["f"]?.let { it as? JsonArray }?.forEach { f -> (f as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("http") && hostIn(it) != hostIn(url) }?.let { if (it !in frames) frames += it } }
                // Pressed in the middle of the player a few times as the page comes, where nothing has played yet.
                val at = (look["r"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }
                val waited = now() - start
                if (first == 0L && at != null && at.size == 2 && pressed < 3 && waited > 2500L + pressed * 4000L) { pressed++; page.tap(at[0].toFloat(), at[1].toFloat()) }
            }
        }
        if (seen.isEmpty()) return emptyList()
        val agent = runCatching { page.agent() }.getOrNull()
        return seen.map { v -> caughtFrom(v, frames, url, agent, runCatching { page.cookies(v) }.getOrNull().orEmpty()).copy(subtitles = subs.map { (f, n) -> n to f })
        }.sortedWith(compareByDescending<Caught> { it.url.contains(".m3u8", true) && Regex("(?i)master|playlist|index").containsMatchIn(it.url) }.thenByDescending { it.quality })
    } catch (e: CancellationException) { throw e } finally { page.onAsk = null }
}

private fun unwrap(text: String): JsonObject? = runCatching {
    when (val e = Json.parseToJsonElement(text)) { is JsonObject -> e; is JsonPrimitive -> e.contentOrNull?.let { Json.parseToJsonElement(it).jsonObject }; else -> null }
}.getOrNull()

/** What was caught as streams of the player's: named for the site they were caught on. */
fun caughtStreams(caught: List<Caught>): Streams = Streams(caught.mapIndexed { i, c ->
    val site = siteOf(c.page) ?: hostIn(c.page) ?: ""
    Stream(if (caught.size > 1) tr("Caught on {1}, {2}", site, i + 1) else tr("Caught on {1}", site), c.url, c.quality, streamKindOf(c.url), c.headers, false, from = PAGE_FROM)
}, caught.flatMap { c -> c.subtitles.map { it to c } }.distinctBy { it.first.second }.map { (s, c) ->
    // Named as its player names it, else by its file; asked for as the video was, from its player's page.
    Subtitle(s.first.ifBlank { subtitleName(s.second) }, s.second, c.headers.filterKeys { it.equals("Referer", true) || it.equals("Origin", true) || it.equals("User-Agent", true) })
})

/** What a caught stream's [Stream.from] says: found on the page itself (its badge, Page). */
const val PAGE_FROM = "page"

/**
 * The videos a title's page ([html], at [url]) gives by its download page ([SiteReader.downloadPages]): each of its mirrors
 * ([SiteReader.downloadForms]) pressed as a browser would, where it leads read without following it (the file isn't
 * fetched), and kept where that is a video file (a HEAD's answer says video, or bytes, not a page): microtv.cv's FSL and
 * Direct, whose player (framestream) lets nothing out but whose download page leads straight to the file. In the page's order.
 */
suspend fun downloadVideos(platform: Platform, dom: AidokuDom, html: String, url: String): List<Stream> = coroutineScope {
    val pages = runCatching { SiteReader.downloadPages(dom, html, url) }.getOrNull().orEmpty()
    if (pages.isEmpty()) return@coroutineScope emptyList()
    val agent = mapOf("User-Agent" to SCRIPT_AGENT)
    pages.map { p ->
        async {
            val text = runCatching { kotlinx.coroutines.withTimeout(15_000) { platform.send(p, agent + ("Referer" to url), null, "GET") } }.getOrNull()?.takeIf { it.ok }?.text ?: return@async emptyList()
            val forms = runCatching { SiteReader.downloadForms(dom, text, p) }.getOrNull().orEmpty()
            forms.map { f ->
                async {
                    val asked = agent + mapOf("Referer" to p, "Content-Type" to "application/x-www-form-urlencoded", "Origin" to (Regex("^https?://[^/?#]+").find(p)?.value ?: p))
                    val led = runCatching { kotlinx.coroutines.withTimeout(15_000) { platform.leadsTo(f.action, asked, f.body, "POST") } }.getOrNull()
                        ?.takeIf { it.startsWith("http") && siteOf(it) != siteOf(p) } ?: return@async null
                    val head = runCatching { kotlinx.coroutines.withTimeout(15_000) { platform.send(led, agent, null, "HEAD") } }.getOrNull()?.takeIf { it.ok } ?: return@async null
                    val type = head.type?.substringBefore(';')?.trim()?.lowercase().orEmpty()
                    if (!(type.startsWith("video/") || type == "application/octet-stream" || type == "binary/octet-stream" || (type.isEmpty() && isVideoAddress(led)))) return@async null
                    val at = head.at?.takeIf { it.startsWith("http") } ?: led
                    Stream(f.name.ifBlank { tr("Caught on {1}", hostIn(at) ?: at) }, at, qualityOfAddress(f.name).takeIf { it > 0 } ?: qualityOfAddress(at), streamKindOf(at), agent, false, from = PAGE_FROM)
                }
            }.awaitAll().filterNotNull()
        }
    }.awaitAll().flatten().distinctBy { it.url }
}

/** A website's titles, rows, search and pages, as one of the person's servers gives them ([ServerShelf]). */
class WebsiteShelf(private val platform: Platform, private val server: MediaServer, private val dom: AidokuDom, private val catch: suspend (String) -> Streams) : ServerShelf {
    private val map get() = server.site ?: SiteMap()
    private val base get() = server.address
    private val source get() = server.sourceId
    /** Pages read lately, with when: kept a few minutes, so moving about doesn't ask again, but Home shows the site as it is now. */
    private val pages = HashMap<String, Pair<Long, String>>()

    /** A page's HTML: asked for as a browser asks, or read after it loads in one out of sight where the site's are ([SiteMap.rendered]). */
    suspend fun html(url: String, rendered: Boolean = map.rendered): String {
        // Being read already (Home's rows and its filters ask for the same pages at once): that reading's.
        val (reading, mine) = lock.withLock {
            pages[url]?.takeIf { platform.now() - it.first < 5 * 60_000L }?.second?.let { return it }
            inFlight[url]?.let { it to false } ?: CompletableDeferred<String?>().also { inFlight[url] = it }.let { it to true }
        }
        val t = if (!mine) reading.await() else try {
            loads.withPermit { readPage(platform, url, rendered) }.also { t ->
                lock.withLock { inFlight.remove(url); if (t != null) { if (pages.size > 60) pages.clear(); pages[url] = platform.now() to t } }
                reading.complete(t)
            }
        } catch (e: Throwable) { lock.withLock { inFlight.remove(url) }; reading.complete(null); throw e }
        return t ?: throw ServerError(if (SiteWalls.has(url)) SiteWalls.says else tr("{1} didn't answer", hostIn(base) ?: base))
    }
    private val inFlight = HashMap<String, CompletableDeferred<String?>>()
    private val lock = Mutex()
    /** Pages read at once: a few, as rows load together (and a site read in a browser out of sight loads each in one). */
    private val loads = Semaphore(4)
    /** Where each list's pages were found to be ("list|n"), as its next page is found from the one before. */
    private val paged = HashMap<String, String>()
    /** How each list's pages are numbered, found from its second ("…?page={n}"). */
    private val ways = HashMap<String, String>()
    /** Each search's page of results that had what was looked for, its next pages found from it ([searchPage]). */
    private val searched = HashMap<String, String>()
    /** An A-Z list read letter by letter: for each of its pages, the letter, that letter's page, and whether it went on. */
    private val walks = HashMap<String, MutableList<Triple<Int, Int, Boolean>>>()
    /** The titles an A-Z list has brought so far: a letter's page of none new is its end (a site giving its first again). */
    private val walked = HashMap<String, MutableSet<String>>()

    private fun title(c: SiteReader.Card) = Title(c.name, c.url, source, c.poster, siteHeaders(c.url), type = map.kind?.let { map.typeOf(it != "Movie") })

    override suspend fun rows(): List<Row> = rows {}

    /** Its rows in its order, Home told each time one more has come (a site read out of sight takes seconds a page). */
    override suspend fun rows(some: (List<Row>) -> Unit): List<Row> = coroutineScope {
        val m = map
        if (m.rows.isEmpty()) return@coroutineScope emptyList()
        val done = CompletableDeferred<Unit>().also { rowsReading = it }
        try {
        val groups = runCatching { SiteReader.groups(dom, html(base), base) }.getOrDefault(emptyList())
        val asked = m.rows.filter { it.choices.isEmpty() }.map { r ->
            async {
                // A row of the home page: its part of it. A listing of the site's own (a kind its menu leads to): its first page.
                val g = groups.firstOrNull { it.heading == r.name && ('#' in r.url || it.more == r.url) } ?: r.url.substringAfterLast("#", "").toIntOrNull()?.let { groups.getOrNull(it) }
                when {
                    g != null -> Row(r.name, g.cards.map(::title), r.url, more = true)
                    '#' in r.url -> null
                    else -> runCatching { SiteReader.titlesIn(dom, html(r.url), r.url) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { Row(r.name, it.map(::title), r.url, more = true) }
                }
            }
        }
        val got = ArrayList<Row>()
        for (a in asked) { a.await()?.let { got += it; some(got.toList()) } }
        got
        } finally { done.complete(Unit) }
    }
    /** Home's rows being read: its filters' pages wait for them, as they are of the same few pages read at a time. */
    @kotlin.concurrent.Volatile private var rowsReading: CompletableDeferred<Unit>? = null

    override suspend fun page(section: String, page: Int): Page {
        if ('#' in section) {
            // The site's first page as one list (a page that loads more as it is scrolled): its next pages are the page's.
            if (page > 1) {
                val next = (if (map.rows.count { '#' in it.url } == 1) pagedAddress(section.substringBefore('#'), page) else null) ?: return scrolledPage(section, page)
                val items = runCatching { SiteReader.titlesIn(dom, html(next), next) }.getOrDefault(emptyList()).map(::title)
                return Page(items, items.size >= 6)
            }
            val i = section.substringAfterLast('#').toIntOrNull()
            val g = SiteReader.groups(dom, html(base), base).let { gs -> map.rows.firstOrNull { it.url == section }?.let { r -> gs.firstOrNull { it.heading == r.name } } ?: i?.let { gs.getOrNull(it) } }
            return Page(g?.cards.orEmpty().map(::title), true)
        }
        // A row of the home page that leads to the rest ("More ›"): its first page was the home's few, its next the list's first.
        val n = if (page > 1 && fromHome(section)) page - 1 else page
        val url = if (n <= 1) section else pagedAddress(section, n) ?: return scrolledPage(section, n)
        val items = runCatching { SiteReader.titlesIn(dom, html(url), url) }.getOrDefault(emptyList()).map(::title)
        return Page(items, items.size >= 6)
    }

    /** Whether the row of [section] shows a part of the home page that leads to it (rather than the list's own first page). */
    private suspend fun fromHome(section: String): Boolean {
        val r = map.rows.firstOrNull { it.url == section } ?: return false
        return runCatching { SiteReader.groups(dom, html(base), base).any { it.heading == r.name && it.more == section } }.getOrDefault(false)
    }

    /** Its lists whose pages have filters, each a category with them (the same list's once). */
    override suspend fun categories(): List<Category> = coroutineScope {
        rowsReading?.await()
        map.rows.filter { '#' !in it.url }.map { r ->
            async {
                // A kind of list chosen among (its genres): one choice of them.
                if (r.choices.isNotEmpty()) return@async Category(r.url, r.name, listOf(CategoryFilter("f0", r.name, r.choices.map { Choice(it.url, it.name) })), emptyList())
                runCatching {
                    val page = html(r.url)
                    (SiteReader.formFilters(dom, page, r.url) ?: SiteReader.filtersOf(dom, page, r.url, r.name))?.let { f -> Category(f.base, r.name, f.filters, emptyList()) }
                }.getOrNull()
            }
        }.awaitAll().filterNotNull().distinctBy { it.id }
    }

    override suspend fun categoryPage(category: Category, filters: Map<String, String>, query: String, page: Int): Page {
        // Words typed: the site's search (the site's own takes no filters).
        if (query.isNotBlank()) return searchPage(query, page)
        val chosen = category.filters.mapNotNull { f -> filters[f.key]?.takeIf { v -> f.options.any { it.value == v } } }
        map.rows.firstOrNull { it.url == category.id && it.choices.isNotEmpty() }?.let { r -> return page(chosen.firstOrNull() ?: r.choices.first().url, page) }
        // An A-Z list with no letter chosen: all of it, each letter's titles after the one before (the site's own page
        // without a letter has only a few).
        if (chosen.isEmpty()) category.filters.singleOrNull()?.options?.takeIf { letters(it) }?.let { return byLetter(category.id, it, page) }
        return page(SiteReader.combine(category.id, chosen), page)
    }

    private fun letters(options: List<Choice>) = options.count { o -> o.label.trim().let { it.length == 1 && it[0].isLetter() } } >= 10

    private suspend fun byLetter(id: String, letters: List<Choice>, page: Int): Page {
        if (page == 1) lock.withLock { walks[id] = ArrayList(); walked[id] = HashSet() }
        if (page > 1 && lock.withLock { walks[id]?.size ?: 0 } < page - 1) byLetter(id, letters, page - 1)
        val before = lock.withLock { walks[id]?.getOrNull(page - 2) }
        var (i, n) = when {
            before == null -> 0 to 1
            before.third -> before.first to before.second + 1
            else -> before.first + 1 to 1
        }
        while (i < letters.size) {
            val got = page(letters[i].value, n)
            val fresh = lock.withLock { walked.getOrPut(id) { HashSet() }.let { seen -> got.items.filter { seen.add(it.url) } } }
            if (fresh.isNotEmpty()) {
                lock.withLock { walks.getOrPut(id) { ArrayList() }.let { w -> if (w.size == page - 1) w += Triple(i, n, got.more) } }
                return Page(fresh, got.more || i < letters.size - 1)
            }
            i++; n = 1
        }
        return Page(emptyList(), false)
    }

    override suspend fun search(query: String): List<Title> = searchPage(query, 1).items

    /**
     * A search's results over pages, as many sites give them (a Discord user: only the first page's came): the first as
     * [search] finds it, the next by where it leads, as a row's next pages are ([pagedAddress]). Only where the first page had
     * what was looked for: a guessed address that gave other titles has no next.
     */
    override suspend fun searchPage(query: String, page: Int): Page {
        val q = query.trim()
        if (q.isEmpty()) return Page(emptyList(), false)
        if (page <= 1) return firstSearch(q).let { (items, url) -> lock.withLock { if (url != null) searched[q] = url else searched.remove(q) }; Page(items, url != null && items.size >= 6) }
        val first = lock.withLock { searched[q] } ?: firstSearch(q).second?.also { u -> lock.withLock { searched[q] = u } } ?: return Page(emptyList(), false)
        val next = pagedAddress(first, page) ?: return Page(emptyList(), false)
        val items = runCatching { SiteReader.titlesIn(dom, html(next, map.rendered || map.searchRendered), next) }.getOrDefault(emptyList()).map(::title)
        return Page(items, items.isNotEmpty())
    }

    /** The first page of results for [q], and its address where it had what was looked for. */
    private suspend fun firstSearch(q: String): Pair<List<Title>, String?> {
        // Re-try the common forms too: an added site's saved search can become stale when the site changes themes.
        val searches = (listOfNotNull(map.search) + SiteReader.searchPlaces(base)).distinct()
        val wanted = searchWords(q)
        var first = emptyList<SiteReader.Card>()
        for (s in searches) {
            val url = s.replace("{q}", encodePart(q))
            val cards = runCatching { SiteReader.titlesIn(dom, html(url, map.rendered || map.searchRendered && s == map.search), url, few = true) }.getOrDefault(emptyList())
            if (first.isEmpty()) first = cards
            val matching = cards.filter { c -> searchWords(c.name).containsAll(wanted) || wanted.all { w -> c.name.contains(w, true) } }
            if (matching.isNotEmpty()) return matching.map(::title) to url
        }
        return first.map(::title) to null
    }

    private fun searchWords(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
        .filter { it.isNotBlank() }.toSet()

    override suspend fun details(t: Title): Details {
        val firstHtml = html(t.url)
        var f = SiteReader.facts(dom, firstHtml, t.url)
        // A search result can point at the newest episode instead of the show. Follow its series/breadcrumb link and
        // keep the richest episode list, the same way a person inspecting the site would.
        var show: SiteReader.Facts? = null
        var at = t.url
        if (f.episodes.size <= 2) {
            for (url in SiteReader.seriesPages(dom, firstHtml, t.url, f.name ?: t.name)) {
                val candidate = runCatching { SiteReader.facts(dom, html(url), url) }.getOrNull() ?: continue
                if (show == null) show = candidate
                if (candidate.episodes.size > f.episodes.size) { f = candidate; at = url }
            }
        }
        // An episode's page that says which show it is part of: that show, all of it.
        if (map.kind != MangaParts.KIND) {
            var showHtml = firstHtml
            SiteReader.showOf(firstHtml, t.url)?.let { (url, name) ->
                val page = runCatching { html(url) }.getOrNull() ?: return@let
                val s = SiteReader.facts(dom, page, url)
                showHtml = page; at = url
                f = s.copy(name = name.ifEmpty { null } ?: s.name, episodes = if (s.episodes.size > f.episodes.size) s.episodes else f.episodes)
            }
            // Its seasons on pages of their own (its own page has only its newest episodes): every season's.
            val seasons = SiteReader.seasonPages(dom, showHtml, at)
            if (seasons.isNotEmpty()) {
                val all = coroutineScope { seasons.map { (n, url) -> async { runCatching { SiteReader.facts(dom, html(url), url).episodes.map { it.copy(season = n) } }.getOrNull().orEmpty() } }.awaitAll() }.flatten().distinctBy { it.url }
                if (all.size >= f.episodes.size) f = f.copy(episodes = all)
            }
        }
        // An episode's page goes by its show's name ("Warriors Brisk in Snow", not "… Episode 4"), where the show's page says it.
        show?.name?.takeIf { s -> s.isNotBlank() && f.name?.let { it.contains(s, true) && it.length > s.length } == true }?.let { f = f.copy(name = it) }
        // A site of comics: its chapters, read.
        if (map.kind == MangaParts.KIND) return comic(t, at, f)
        // A Play button that isn't a link: its player's page where the site keeps it, as one with a player on it says
        // (cinezo.st's /movie/550 plays at /watch/movie/550; the page itself shows only its trailer). Found once, the same
        // way for its other titles, not looked at again.
        val guesses = SiteReader.watchGuesses(t.url)
        val watch = f.watch ?: if (f.episodes.isEmpty() && f.plays) (watchWay?.let { guesses.getOrNull(it) } ?: guesses.withIndex().firstOrNull { (_, u) ->
            runCatching { html(u) }.getOrNull()?.let { p -> SiteReader.embedsOf(dom, p, u).isNotEmpty() || SiteReader.macCmsVideo(p) != null || Regex("(?i)<video[\\s>]").containsMatchIn(p) } == true
        }?.also { watchWay = it.index }?.value) else null
        // A show whose page names no episode but says its seasons: at its player's page, by season and episode.
        val links = f.episodes.ifEmpty {
            if (watch != null && f.seasons.isNotEmpty()) f.seasons.flatMap { (sn, n) -> (1..n).map { e -> SiteReader.EpisodeLink(e, null, watch + (if ('?' in watch) "&" else "?") + "season=$sn&episode=$e", sn) } } else emptyList()
        }
        // A person's, a channel's or a list's page (wowxxx.to's /models/<name>/), with no player of its own: its titles are what
        // plays, each at its own page, not whatever its page would play out of sight (its ads).
        // Not a title: a page of them, opened as one, each title to its own page (its next pages as it is scrolled).
        if (links.isEmpty() && watch == null && !f.plays) (SiteReader.listedTitles(dom, firstHtml, t.url).takeIf { it.isNotEmpty() }
            // Asked plainly, a list's page may be only its frame, its titles put in by its scripts (cinezo.st's /platform/netflix):
            // read again in a browser out of sight.
            ?: if (!map.rendered && SiteReader.listAddress(t.url)) runCatching { loads.withPermit { readPage(platform, t.url, true) } }.getOrNull()?.let { SiteReader.listedTitles(dom, it, t.url) }?.takeIf { it.isNotEmpty() } else null)?.let { listed ->
            return Details(t.copy(name = SiteReader.nameOf(t.name, f.name)), f.plot, null, emptyList(), null, null, emptyList(), emptyList(), listing = listed.map(::title))
        }
        val eps = links.map { e -> Episode(e.name, e.season, e.number, e.url, null, null, null) }
        val type = if (eps.isNotEmpty()) "TvSeries" else "Movie"
        // The year its name says, before a card's (another title's, on some sites' pages), and the name without it.
        val (named, namedYear) = SiteReader.yearInName(SiteReader.nameOf(t.name, f.name))
        val title = t.copy(name = named, poster = t.poster ?: f.poster, type = map.typeOf(eps.isNotEmpty()) ?: t.type ?: type, year = namedYear ?: t.year ?: f.year)
        return Details(title, f.plot, f.poster, f.tags, null, if (eps.isEmpty()) (watch ?: t.url) else null, eps, f.related.map(::title), cast = f.cast, ids = f.ids)
    }

    /**
     * A comic's page of a site of them ([SiteMap.kind] Manga): its chapters, first to last, each read in the reader. Where its
     * page shows some of them a page at a time (webtoons.com's ten), all of them: as a chapter's own page lists them, else
     * its list's next pages until one brings none new. A page that is a chapter itself (a one-shot) is its one chapter.
     */
    private suspend fun comic(t: Title, at: String, f: SiteReader.Facts): Details {
        val page = runCatching { html(at) }.getOrNull()
        var chapters = f.episodes
        val next = if (page != null && chapters.size >= 2) runCatching { SiteReader.nextPage(dom, page, at, 2) }.getOrNull() else null
        if (next != null) {
            val first = chapters.minBy { it.number }
            val there = runCatching { SiteReader.facts(dom, html(first.url), first.url).episodes }.getOrNull().orEmpty()
            val known = chapters.map { it.url }.toSet()
            if (there.size > chapters.size && there.count { it.url in known } * 2 >= known.size) {
                val named = chapters.associateBy { it.url }
                chapters = there.map { c -> named[c.url]?.let { c.copy(name = c.name ?: it.name) } ?: c }
            } else {
                val all = LinkedHashMap<String, SiteReader.EpisodeLink>().apply { chapters.forEach { put(it.url, it) } }
                var url: String? = next; var n = 2
                while (url != null && n <= 60) {
                    val h = runCatching { html(url) }.getOrNull() ?: break
                    val fresh = SiteReader.facts(dom, h, url).episodes.filter { it.url !in all }
                    if (fresh.isEmpty()) break
                    fresh.forEach { all[it.url] = it }
                    n++; url = runCatching { SiteReader.nextPage(dom, h, url!!, n) }.getOrNull()
                }
                chapters = all.values.groupBy { it.number }.map { it.value.first() }.sortedBy { it.number }
            }
        }
        // Its number, and its own name where it has one: not a button's word ("Read" on webtoons.com's first), nor a season's mark
        // alone ("(S2)"), nor its number again ("Episode 1BGM": a badge's word after it). "(S2) Episode 12 - The End": "(S2) The End".
        fun own(name: String?) = name?.trim()?.replace(Regex("^(\\([^)]*\\))\\s*[-–:|·]\\s*"), "$1 ")?.takeIf { w -> w.count { it.isLetter() } >= 3 && !chapterButton.matches(w) }
        var eps = chapters.map { c -> Episode(own(c.name)?.let { tr("Chapter {1}: {2}", c.number, it) } ?: tr("Chapter {1}", c.number), null, c.number, c.url, null, null, null) }
        if (eps.isEmpty() && page != null && SiteReader.chapterPictures(dom, page, at).isNotEmpty()) eps = listOf(Episode(tr("Chapter {1}", 1), null, 1, at, null, null, null))
        val (named, namedYear) = SiteReader.yearInName(SiteReader.nameOf(t.name, f.name))
        val title = t.copy(name = named, poster = t.poster ?: f.poster, type = MangaParts.KIND, year = namedYear ?: t.year ?: f.year)
        return Details(title, f.plot, f.poster, f.tags, null, null, eps, f.related.map(::title), ids = f.ids)
    }

    private val chapterButton = Regex("(?i)(read|start reading|read now|read first|first|latest|newest|new|continue|continue reading|up|free)( (chapter|episode|ep\\.?))?|(chapter|episode|ep\\.?|ch\\.?)\\s*\\d+\\S*")

    /**
     * A chapter's pages ([url], a chapter's page of a site of comics): its pictures as [SiteReader.chapterPictures] finds them,
     * read after it loads out of sight where its scripts put them in. Each asked for as from that page (the site's pictures
     * refuse others: webtoons.com's answer 403 to a picture asked for with no page it was on).
     */
    override suspend fun chapterPages(url: String): List<MangaPage> {
        var pictures = SiteReader.chapterPictures(dom, html(url), url)
        if (pictures.isEmpty() && !map.rendered) pictures = loads.withPermit { readPage(platform, url, true) }?.let { SiteReader.chapterPictures(dom, it, url) }.orEmpty()
        if (pictures.isEmpty()) throw ServerError(tr("No pages were found in this chapter"))
        val from = buildJsonObject { put("Referer", url) }.toString()
        return pictures.mapIndexed { i, p -> MangaPage(i, p, from) }
    }

    /** Which of [SiteReader.watchGuesses] its titles' players are at, once found. */
    @kotlin.concurrent.Volatile private var watchWay: Int? = null

    override suspend fun streams(data: String): Streams = catch(data)

    /**
     * The [n]th page of a list the site adds to as it is scrolled, or by its "Load more" (a page its scripts make, where
     * no address of its next page was found): the list loaded out of sight and scrolled to its end until new titles have
     * come [n] - 1 times. Its titles so far are the page (the pager keeps those it hadn't); none more where none came.
     */
    private suspend fun scrolledPage(section: String, n: Int): Page {
        if (n > 25) return Page(emptyList(), false)
        val url = section.substringBefore('#')
        val o = buildJsonObject {
            put("url", url); put("timeoutMs", (20_000L + 4_000L * n).coerceAtMost(120_000L)); put("loadImages", "false")
            put("script", scrollScript(n - 1, url)); put("pollScript", "window.__slScrolled || null")
        }
        val r = loads.withPermit { runCatching { platform.runPage(o) }.getOrNull() } ?: return Page(emptyList(), false)
        val said = (r["result"] as? JsonPrimitive)?.contentOrNull
        if (said == "moved") return Page(emptyList(), false)
        val html = (r["html"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.length > 200 } ?: return Page(emptyList(), false)
        val cards = if ('#' in section) {
            val gs = SiteReader.groups(dom, html, url)
            (map.rows.firstOrNull { it.url == section }?.let { row -> gs.firstOrNull { it.heading == row.name } } ?: section.substringAfterLast('#').toIntOrNull()?.let { gs.getOrNull(it) })?.cards.orEmpty()
        } else SiteReader.titles(dom, html, url)
        return Page(cards.map(::title), said == "more")
    }

    /**
     * The [n]th page of a row's or search's ([url]): where the page before it leads ("next", or its number among the
     * page numbers), else as sites number them ("/page/2/", "?page=2"). It must bring titles the page before didn't:
     * a site that gives its first page whatever page is asked has no more. Null where there is none.
     */
    private suspend fun pagedAddress(url: String, n: Int): String? {
        val q = url.substringBefore('#')
        if (n <= 1) return q
        lock.withLock { paged["$q|$n"] }?.let { return it }
        val before = pagedAddress(q, n - 1) ?: return null
        val beforeHtml = runCatching { html(before) }.getOrNull() ?: return null
        val seen = SiteReader.titlesIn(dom, beforeHtml, before).map { it.url }.toSet()
        val known = lock.withLock { ways[q] }?.replace("{n}", "$n")
        val tries = listOfNotNull(known, runCatching { SiteReader.nextPage(dom, beforeHtml, before, n) }.getOrNull()) +
            listOf(q.substringBefore('?').trimEnd('/') + "/page/$n/" + (q.substringAfter('?', "").takeIf { it.isNotEmpty() }?.let { "?$it" } ?: ""), q + (if ('?' in q) "&" else "?") + "page=$n")
        for (w in tries.distinct()) {
            val got = runCatching { SiteReader.titlesIn(dom, html(w), w) }.getOrDefault(emptyList())
            if (got.any { it.url !in seen }) {
                // Its number where the address has it once ("?page=3", "/page/3/"): the way to the pages after it.
                val way = Regex("(?<![0-9])$n(?![0-9])").findAll(w).toList().singleOrNull()?.let { m -> w.replaceRange(m.range, "{n}") }
                lock.withLock { paged["$q|$n"] = w; if (way != null) ways[q] = way }
                return w
            }
        }
        return null
    }

    private fun siteHeaders(url: String): Map<String, String>? = hostIn(url)?.let { mapOf("Referer" to (Regex("^https?://[^/?#]+").find(url)?.value ?: return@let null) + "/") }
}

/**
 * A page's HTML as a browser would have it: asked for with a browser's name and the site's pass from a check; where the
 * site turns that away or gives a page its scripts fill in later ([rendered] says it does), loaded in a browser out of
 * sight until its links with pictures have come. Null where neither gave it.
 */
suspend fun readPage(platform: Platform, url: String, rendered: Boolean): String? {
    var walled = false
    // A site that turns plain asking away (cinezo.st's 403) is read in a browser out of sight from then on, not asked first each time.
    val host = hostIn(url)
    if (!rendered && host !in refusedPlain) {
        var got = askPolitely(platform, url, host)
        // Not there: a no, not a page for a browser to wait for.
        if (got != null && got.code in setOf(400, 404, 405, 410)) return null
        // Turned away as a Chrome that doesn't say what a Chrome of today says with it (cinezo.st's 403): asked again as Safari,
        // which says nothing more, and asked so from then on. Seconds sooner than its page loaded in a browser out of sight.
        if (got != null && got.code == 403 && host != null && host !in asSafari && !SiteWalls.isWall(got.text) && SitePasses.of(url).isNullOrEmpty()) {
            val again = askPlain(platform, url, SAFARI_AGENT)
            if (again != null && again.ok && !SiteWalls.isWall(again.text)) { asSafari = asSafari + host; got = again }
        }
        if (got != null && got.code == 403 && host != null && !SiteWalls.isWall(got.text) && SitePasses.of(url).isNullOrEmpty()) refusedPlain = refusedPlain + host
        val text = got?.takeIf { it.ok }?.text
        if (text != null && !SiteWalls.isWall(text)) return text.also { SiteWalls.passed(url) }
        walled = text != null || got?.code in setOf(403, 429, 503) && got?.text?.let(SiteWalls::isWall) == true
    }
    val o = buildJsonObject {
        put("url", url); put("timeoutMs", 25_000); put("loadImages", "false")
        put("pollScript", SETTLED)
    }
    SiteSignIns.ready(platform, url)
    val r = runCatching { platform.runPage(o) }.getOrNull()
    val html = (r?.get("html") as? JsonPrimitive)?.contentOrNull?.takeIf { it.length > 200 }
    // Still the site's check for robots, or nothing after one: the site keeps automatic reading out.
    if (html != null && !SiteWalls.isWall(html)) return html.also { SiteWalls.passed(url) }
    if (walled || html != null) SiteWalls.hit(url)
    return null
}

/**
 * A page asked for as a browser asks, again after a while where the site said it was asked too much (429) or is busy
 * (503) and it isn't its check for robots: as long as it said to wait (Retry-After, up to 30 s; longer is a no for now),
 * else [tooManyWaits]; a 503 once only, as a site that is down says it too. A site that said 429 is asked one page at a
 * time for two minutes after, so Home's rows don't each run into the same limit.
 */
internal suspend fun askPolitely(platform: Platform, url: String, host: String?): Answer? {
    var tries = 0
    while (true) {
        val slow = host != null && (slowSites[host] ?: 0L) > platform.now()
        val got = if (slow) slowLane(host!!).withLock { askPlain(platform, url) } else askPlain(platform, url)
        if (got == null || got.code != 429 && got.code != 503 || SiteWalls.isWall(got.text)) return got
        if (host != null && got.code == 429) slowSites = slowSites + (host to platform.now() + 2 * 60_000L)
        val said = got.wait?.trim()?.toLongOrNull()
        if (said != null && said > 30) return got
        if (tries >= (if (got.code == 503) 1 else tooManyWaits.size)) return got
        platform.note("website: ${host ?: url} said ${got.code}, asking again in ${said?.let { "$it s" } ?: "${tooManyWaits[tries] / 1000} s"}")
        delay(said?.times(1000) ?: tooManyWaits[tries]); tries++
    }
}
private suspend fun askPlain(platform: Platform, url: String, agent: String = if (hostIn(url) in asSafari) SAFARI_AGENT else SCRIPT_AGENT) = try {
    platform.send(url, mapOf("User-Agent" to agent, "Accept" to "text/html,application/xhtml+xml") + SitePasses.of(url).orEmpty(), null, "GET")
} catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
/** How long to wait before asking again, each time, where a site said it was asked too much and not how long. */
internal var tooManyWaits = listOf(2_000L, 5_000L, 10_000L)
/** Sites that said they were asked too much, until when they are asked one page at a time. */
@kotlin.concurrent.Volatile private var slowSites: Map<String, Long> = emptyMap()
private val lanes = HashMap<String, Mutex>()
private val lanesLock = Mutex()
private suspend fun slowLane(host: String) = lanesLock.withLock { lanes.getOrPut(host) { Mutex() } }
/** Forgets which sites said they were asked too much (tests). */
internal fun forgetSlowSites() { slowSites = emptyMap() }

/** Sites whose pages answered plain asking with a refusal this run: read in a browser out of sight straight away. */
@kotlin.concurrent.Volatile private var refusedPlain: Set<String> = emptySet()
/** Sites that turn the app's Chrome away and answer Safari: asked as Safari this run. */
@kotlin.concurrent.Volatile private var asSafari: Set<String> = emptySet()
/** Forgets which sites were asked as Safari, and which refused plain asking (tests). */
internal fun forgetPlainAsking() { asSafari = emptySet(); refusedPlain = emptySet() }
/** Safari on a Mac: it sends no client hints, so a site can't find it short of them, as it finds a bare Chrome. */
const val SAFARI_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15"

/**
 * A page out of sight is read once it has loaded and its links and pictures stopped changing: three polls (1.5 s) the same
 * with more than five pictures, else eight (4 s). Not as soon as five pictures show: an app's page (kubb.tv) has that many in
 * its header before its results or episodes come.
 */
internal const val SETTLED = "(function(){if(document.readyState!=='complete')return null;var w=window,i=document.querySelectorAll('a[href] img, a[href] [style*=\"background-image\"]').length,k=document.querySelectorAll('a[href]').length+'/'+i;if(w.__slK!==k){w.__slK=k;w.__slS=0;return null}w.__slS++;return (w.__slS>=3&&i>5)||w.__slS>=8?'1':null})()"

/**
 * Sites that answer automatic reading with a check for robots (Anubis's "Making sure you're not a bot!", Cloudflare's
 * "Just a moment…"): their pages are a person's to open, in the app's browser, not a source's to read. Kept for the run.
 */
object SiteWalls {
    @kotlin.concurrent.Volatile private var walled: Set<String> = emptySet()
    fun isWall(html: String) = checkOf(Regex("<title[^>]*>([^<]*)</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1).orEmpty()) != null
    fun hit(url: String) { siteOf(url)?.let { walled = walled + it } }
    fun passed(url: String) { siteOf(url)?.let { if (it in walled) walled = walled - it } }
    fun has(url: String) = siteOf(url)?.let { it in walled } == true
    val says get() = tr("This site blocks automatic reading: open it as a website")
}

/**
 * Scrolls a page to its end (and presses its "Load more", a button, never a link) until its titles with pictures have
 * grown [rounds] times: `window.__slScrolled` says "more" then, or "end" where none came for a while.
 */
fun scrollScript(rounds: Int, url: String) = """
(function () {
  if (window.__slScroll) return; window.__slScroll = 1;
  // Gone from the list (a press led elsewhere): nothing of it here.
  if (location.pathname.replace(/\/$/, '') !== ${Json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive("/" + url.substringBefore('#').substringBefore('?').substringAfter("://").substringAfter('/', "").trimEnd('/')))}.replace(/\/$/, '')) { window.__slScrolled = 'moved'; return; }
  var want = $rounds, done = 0, still = 0, last = -1;
  var words = /^(load more|show more|view more|see more|more results|加载更多|点击加载更多|显示更多|載入更多|더 ?보기|もっと見る|さらに表示|muat lebih banyak|lihat lebih banyak|tải thêm|xem thêm|cargar más|ver más|charger plus|voir plus|mehr laden|mehr anzeigen|carregar mais|ver mais|показать ещё|загрузить ещё|ดูเพิ่มเติม|عرض المزيد|تحميل المزيد)$/;
  function count() { return document.querySelectorAll('a[href] img, a[href] [style*="background-image"]').length; }
  function press() {
    var bs = document.querySelectorAll('button, [role="button"], a:not([href]), a[href="#"], a[href^="javascript"]');
    for (var i = 0; i < bs.length; i++) { var b = bs[i], w = (b.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase().replace(/[›»>→↓]+$/, '').trim();
      if (words.test(w) && !b.closest('header, nav, footer, [class*="header" i], [class*="nav" i], [class*="menu" i], [class*="dropdown" i], [aria-haspopup]') && b.offsetParent !== null) { try { b.click(); } catch (e) {} return; } }
  }
  var t = setInterval(function () {
    var c = count();
    if (last < 0) last = c; else if (c > last) { done++; last = c; still = 0; } else still++;
    if (want <= 0 || done >= want) { clearInterval(t); window.__slScrolled = 'more'; return; }
    if (still >= 6) { clearInterval(t); window.__slScrolled = 'end'; return; }
    window.scrollTo(0, Math.max(document.body ? document.body.scrollHeight : 0, document.documentElement.scrollHeight));
    // A list in a box of its own that scrolls (as many sites' infinite lists are), not the window.
    var els = document.querySelectorAll('body *');
    for (var j = 0; j < els.length; j++) { var e = els[j]; if (e.scrollHeight > e.clientHeight + 50) { var o = getComputedStyle(e).overflowY; if (o === 'auto' || o === 'scroll' || o === 'overlay') e.scrollTop = e.scrollHeight; } }
    press();
  }, 1200);
})();
"""

/** How many of a page's links with pictures there are: whether it is filled in as it is fetched, or by its scripts later. */
fun cardsIn(dom: AidokuDom, html: String, base: String) = SiteReader.titles(dom, html, base).size

/** The steps of looking at a site, as the sheet shows them while it is added. */
enum class SiteStep(val word: String) {
    Opens("The site opens"), Search("Search"), Rows("Rows"), Episodes("Episodes"), Video("Video");
    val label get() = tr(word)
}
enum class StepState { Waiting, Running, Done, None }
@Immutable data class StepSaid(val state: StepState, val note: String? = null)

/**
 * A website looked at once, as it is added (or looked at again): whether it opens (and how its pages must be read), its
 * search, its rows, a title's episodes and whether its video can be caught. [told] hears each step as it changes.
 */
suspend fun lookAtSite(platform: Platform, dom: AidokuDom, address: String, catch: suspend (String) -> List<Caught>, comics: () -> Unit = {}, told: (SiteStep, StepSaid) -> Unit): SiteMap {
    told(SiteStep.Opens, StepSaid(StepState.Running))
    // A TVBox link gives a browser an empty page: it is asked for as such an app asks, before it is read as a page (one that is only a host, where that showed none).
    val whole = address.substringAfter("://").substringAfter('/', "").isNotEmpty()
    if (whole) TvBox.at(platform, address)?.let { return lookAtTvBox(platform, address, it, told) }
    var rendered = false
    var home = readPage(platform, address, false)
    if (home == null || cardsIn(dom, home, address) < 4) {
        if (!whole) TvBox.at(platform, address)?.let { return lookAtTvBox(platform, address, it, told) }
        readPage(platform, address, true)?.let { r -> if (home == null || cardsIn(dom, r, address) > cardsIn(dom, home!!, address)) { home = r; rendered = true } }
    }
    val page = home
    if (page == null) {
        val wall = SiteWalls.has(address)
        told(SiteStep.Opens, StepSaid(StepState.None, if (wall) SiteWalls.says else tr("It didn't open"))); SiteStep.entries.drop(1).forEach { told(it, StepSaid(StepState.None)) }
        return SiteMap(walled = wall)
    }
    // Only its door for members: the person signs in first, and it is looked at again ([SiteMap.signIn]).
    signInAt(dom, page, address)?.let { door ->
        told(SiteStep.Opens, StepSaid(StepState.None, tr("Its titles are for its members: sign in first")))
        SiteStep.entries.drop(1).forEach { told(it, StepSaid(StepState.None)) }
        return SiteMap(signIn = door, rendered = rendered)
    }
    told(SiteStep.Opens, StepSaid(StepState.Done, if (rendered) tr("Read after it loads") else null))
    // Atsumaru (atsu.moe), comics: its pages are its scripts', a title's chapters only some until "Show all"; its API has them all.
    if (AtsuSite.speaks(address)) { comics(); return lookAtAtsu(platform, dom, address, page, told) }
    // AnimeZone: its titles' pages name no episodes, its players are its API's.
    if (AnimeZoneSite.speaks(address)) lookAtAnimeZone(platform, dom, address, page, told)?.let { return it }
    // A Manus site (donghua-ar.me): its page is only its scripts', its titles its API's.
    if (TrpcSite.speaks(platform, address)) return lookAtTrpc(platform, dom, address, page, rendered, told)
    // A site of comics, as it says of itself: its chapters and their pages looked for, said so as it is looked at, never a video.
    val saysComics = runCatching { SiteReader.kindOf(dom, page, address) }.getOrNull() == MangaParts.KIND
    if (saysComics) comics()
    val groups = SiteReader.groups(dom, page, address)

    // Its search: its own form, else where sites' searches usually are, tried with a word of a title on its first page.
    told(SiteStep.Search, StepSaid(StepState.Running))
    // A word of a title: a few characters where its language has no spaces (Chinese, Japanese, Thai), as such searches match a part.
    val words = groups.sortedByDescending { it.cards.size }.flatMap { it.cards }.mapNotNull { c -> c.name.split(Regex("[^\\p{L}\\p{N}]+")).firstOrNull { it.length >= 4 } }.map { w -> if (w.length > 8 && w.any { it.code >= 0x2E80 }) w.take(3) else w }.distinct().take(3).ifEmpty { listOf("love") }
    var word = words.first()
    val origin = Regex("^https?://[^/?#]+").find(address)?.value ?: address.trimEnd('/')
    var search: String? = null; var found = 0
    val form = SiteReader.searchForm(dom, page, address)
    val frontHeadings = groups.mapNotNull { it.heading }.toSet()
    // Pages that opened with no titles on them: a search whose finds its scripts put in, perhaps.
    val empty = mutableListOf<String>()
    suspend fun searches(s: String, loaded: Boolean): Boolean {
        // It must find the word (of one title, else of another). The site's own form is its search; a guessed address must
        // also answer a word no title has otherwise: one that gives back the same page whatever is asked isn't a search.
        var got: List<SiteReader.Card> = emptyList()
        for (w in if (loaded && !rendered) words.take(1) else words) {
            val u = s.replace("{q}", encodePart(w))
            val text = readPage(platform, u, loaded)
            // The front page again, its rows under the same headings (kubb.tv's "/?s="): no search, whatever its titles.
            if (s != form && text != null && frontHeadings.size >= 2 && SiteReader.groups(dom, text, u).mapNotNull { it.heading }.count { it in frontHeadings } >= 2) { got = emptyList(); break }
            got = text?.let { SiteReader.titlesIn(dom, it, u, few = true) }.orEmpty()
            if (text != null && got.isEmpty() && s !in empty) empty += s
            if (got.any { it.name.contains(w, true) }) { word = w; break }
            got = emptyList()
        }
        if (got.isEmpty()) return false
        if (s != form) {
            val v = s.replace("{q}", encodePart("qzxvkjw"))
            val nonsense = readPage(platform, v, loaded)?.let { SiteReader.titlesIn(dom, it, v) }.orEmpty().map { it.url }.toSet()
            if (nonsense.isNotEmpty() && nonsense.containsAll(got.map { it.url }.take(5))) return false
        }
        search = s; found = got.size
        return true
    }
    for (s in (listOfNotNull(form, SiteReader.searchSaid(page, address)) + SiteReader.searchPlaces(address)).distinct()) if (searches(s, rendered)) break
    // None as they come: the first few of those pages once more, after their scripts have run (each takes a browser out of sight).
    var searchRendered = false
    if (search == null && !rendered) for (s in empty.take(3)) if (searches(s, true)) { searchRendered = true; break }
    told(SiteStep.Search, if (search != null) StepSaid(StepState.Done, tr("{1} titles found for “{2}”", found, word)) else StepSaid(StepState.None, tr("None found")))

    told(SiteStep.Rows, StepSaid(StepState.Running))
    val sections = groups.withIndex().filter { it.value.cards.size >= 4 }.mapNotNull { (i, g) -> SiteRow(g.heading ?: return@mapNotNull null, g.more?.takeIf { siteOf(it) == siteOf(address) } ?: "$address#$i") }.distinctBy { it.name }.take(12)
        .ifEmpty { groups.withIndex().maxByOrNull { it.value.cards.size }?.takeIf { it.value.cards.size >= 4 }?.let { listOf(SiteRow(tr("Latest on {1}", hostIn(address) ?: address), "$address#${it.index}")) }.orEmpty() }
    // The listings its menus lead to (its kinds, genres, films, shows), each a row of its own that goes on page by page:
    // those with titles that no row has yet.
    val had = groups.map { g -> g.cards.take(6).map { it.url }.toSet() }.toMutableList()
    val names = sections.map { it.name }.toMutableSet()
    val addresses = sections.map { it.url }.toMutableSet()
    // Not a title of its own the menu shows (its newest show): an address shaped as the titles' on the front page, as rows
    // of titles show them (not a few tiles that lead to lists: vegaplay's Netflix, Prime Video… at /?tag=…).
    fun shape(u: String) = SiteReader.shape(u)
    val titled = groups.filter { it.cards.size >= 6 }
    val titleShapes = titled.flatMap { g -> g.cards.map { shape(it.url) } }.groupingBy { it }.eachCount().filterValues { it >= 3 }.keys
    val cardUrls = titled.flatMap { g -> g.cards.map { it.url.trimEnd('/') } }.toSet()
    val menuAll = SiteReader.menuPages(dom, page, address).filter { (name, url) -> name !in names && url !in addresses && url.trimEnd('/') !in cardUrls && shape(url) !in titleShapes }
    // Four or more of one kind under one place (/genre/action/, /genre/drama/…): its genres, chosen among on a page of
    // their own, not a row each.
    val kinds = menuAll.filter { shape(it.second).second == 2 && '?' !in it.second }.groupBy { shape(it.second).first }.filterValues { it.size >= 4 }
    // So too where each is a page of its own named for it (/genre-action, /genre-drama, /release-year-2025: m4uhdfree's).
    fun flatKind(u: String) = shape(u).takeIf { it.second == 1 && '?' !in u }?.first?.let { SiteReader.flatKind.find(it)?.groupValues?.get(1)?.lowercase() }
    val flat = menuAll.filter { flatKind(it.second) != null }.groupBy { flatKind(it.second)!! }.filterValues { it.size >= 4 }
    val choiceRows = (kinds + flat).map { (seg, links) ->
        val origin = Regex("^https?://[^/?#]+").find(address)?.value.orEmpty()
        SiteRow(seg.replace('-', ' ').replaceFirstChar { it.uppercase() }, "$origin/$seg/", links.map { (n, u) -> SiteRow(n, u) })
    }
    val menu = menuAll.filter { (shape(it.second).first !in kinds.keys || shape(it.second).second != 2) && flatKind(it.second) !in flat.keys }.take(if (rendered) 10 else 24)
    val read = coroutineScope {
        menu.chunked(4).flatMap { part ->
            part.map { (name, url) ->
                async {
                    runCatching {
                        val html = readPage(platform, url, rendered) ?: return@runCatching null
                        val titles = SiteReader.titlesIn(dom, html, url).takeIf { it.size >= 6 } ?: return@runCatching null
                        // A part's front page (its rows each "More ›" to one list of all of it): that list is the row.
                        val leads = SiteReader.groups(dom, html, url).mapNotNull { it.more }.filter { siteOf(it) == siteOf(address) && it != url }
                        val all = leads.groupingBy { it }.eachCount().maxByOrNull { it.value }?.takeIf { it.value >= 2 && it.value * 2 >= leads.size }?.key
                        Triple(name, all ?: url, titles)
                    }.getOrNull()
                }
            }.awaitAll()
        }
    }
    val listings = ArrayList<SiteRow>()
    for ((name, url, titles) in read.filterNotNull()) {
        val first = titles.take(6).map { it.url }.toSet()
        if (name in names || url in addresses || had.any { it.containsAll(first) }) continue
        listings += SiteRow(name, url); names += name; addresses += url; had += first
        if (listings.size >= 16) break
    }
    val rows = sections + listings + choiceRows
    told(SiteStep.Rows, if (rows.isNotEmpty()) StepSaid(StepState.Done, counted(rows.size, "row")) else StepSaid(StepState.None, tr("None on its first page")))

    // A title's page: its episodes, and its video caught.
    told(SiteStep.Episodes, StepSaid(StepState.Running))
    // A few titles, shows first (under a heading of series or episodes, or at an address of one): a film has none.
    // And the first of a row of shows its menus lead to, where its front page has none (kubb.tv's front page is people's
    // videos; its dramas are at /drama).
    val front = SiteReader.likelyShows(groups)
    val showRow = rows.firstOrNull { r -> '#' !in r.url && SiteReader.showsLike(r.name, r.url) }?.takeIf { front.none { c -> SiteReader.showsLike(null, c.url) } }
    val fromRow = showRow?.let { r -> runCatching { readPage(platform, r.url, rendered)?.let { SiteReader.titlesIn(dom, it, r.url) } }.getOrNull() }.orEmpty().take(2)
    val samples = (fromRow + front).distinctBy { it.url }.take(if (rendered) 3 else 5)
    var sample: SiteReader.Card? = null
    var facts: SiteReader.Facts? = null
    for (c in samples) {
        val f = runCatching { readPage(platform, c.url, rendered)?.let { SiteReader.facts(dom, it, c.url) } }.getOrNull() ?: continue
        if (facts == null) { sample = c; facts = f }
        if (f.episodes.isNotEmpty()) { sample = c; facts = f; break }
    }
    if (sample == null) sample = samples.firstOrNull()
    told(SiteStep.Episodes, if (facts != null && facts.episodes.isNotEmpty()) StepSaid(StepState.Done, tr("{1} on a title's page", facts.episodes.size)) else StepSaid(StepState.None, if (sample == null) null else tr("A film, or none found")))
    told(SiteStep.Video, StepSaid(StepState.Running))
    val guessed = if (facts?.watch == null && facts?.episodes.isNullOrEmpty() && facts?.plays == true && sample != null) SiteReader.watchGuesses(sample.url).firstOrNull { u ->
        runCatching { readPage(platform, u, rendered) }.getOrNull()?.let { p -> SiteReader.embedsOf(dom, p, u).isNotEmpty() || Regex("(?i)<video[\\s>]").containsMatchIn(p) } == true
    } else null
    val opens = facts?.episodes?.firstOrNull()?.url ?: facts?.watch ?: guessed ?: sample?.url
    // Named by the page's own player, as it is played ([SiteReader.ownVideos]): not caught, which would catch its ad first.
    val opened = opens?.let { w -> runCatching { readPage(platform, w, rendered) }.getOrNull() }
    // An episode's page that only leads to its player's (animezid.org's): that page is looked at.
    val led = if (opens != null && opened != null) runCatching { SiteReader.playPage(dom, opened, opens) }.getOrNull()?.let { play -> runCatching { readPage(platform, play, rendered) }.getOrNull()?.let { play to it } } else null
    val watch = led?.first ?: opens
    val watchPage = led?.second ?: opened
    val watched = watch.orEmpty()
    val own = watchPage?.let { runCatching { SiteReader.ownVideos(dom, it, watched) }.getOrNull() }.orEmpty()
    // Or a chapter's pictures, one after another: a site of comics, read ([SiteReader.chapterPictures]), with no video to catch.
    // Not a page with a player (a video site's episode with a gallery of its stills).
    // Nor one that says it is an episode's or a film's to watch, or led to its player: its pictures are its app's banner (animezid.org's).
    // Nor of a site that says it is of anime and nothing of comics (animezone.pl's): a gallery or its covers on it.
    val player = watchPage != null && (led != null || runCatching { SiteReader.kindOf(dom, page, address) }.getOrNull() == "Anime" && !SiteReader.namesComics(dom, page, address) || SiteReader.saysVideo(watchPage) || Regex("(?i)<video[\\s>]").containsMatchIn(watchPage) || runCatching { SiteReader.embedsOf(dom, watchPage, watched) }.getOrNull().orEmpty().isNotEmpty() || SiteReader.macCmsVideo(watchPage) != null)
    var pictures = if (own.isNotEmpty() || watchPage == null || player) emptyList() else runCatching { SiteReader.chapterPictures(dom, watchPage, watched) }.getOrNull().orEmpty()
    // A comics site's chapter whose pictures its scripts put in: read after it loads.
    if (pictures.isEmpty() && saysComics && !rendered && watch != null && own.isEmpty() && !player)
        pictures = runCatching { readPage(platform, watch, true)?.let { SiteReader.chapterPictures(dom, it, watch) } }.getOrNull().orEmpty()
    if (pictures.isNotEmpty()) {
        told(SiteStep.Video, StepSaid(StepState.Done, tr("Comics: {1} pages in a chapter", pictures.size)))
        return SiteMap(search = search, rows = rows, rendered = rendered, searchRendered = searchRendered, works = search != null || rows.isNotEmpty(), episodes = facts?.episodes?.isNotEmpty() == true, icon = runCatching { SiteReader.iconOf(dom, page, address) }.getOrNull(), kind = MangaParts.KIND)
    }
    // A comics site whose chapter's pages weren't found: still comics, read (its pages looked for again as a chapter opens), not a video to catch.
    if (saysComics && own.isEmpty() && !player) {
        told(SiteStep.Video, StepSaid(StepState.None, tr("No pages were found in this chapter")))
        return SiteMap(search = search, rows = rows, rendered = rendered, searchRendered = searchRendered, works = search != null || rows.isNotEmpty(), episodes = facts?.episodes?.isNotEmpty() == true, icon = runCatching { SiteReader.iconOf(dom, page, address) }.getOrNull(), kind = MangaParts.KIND)
    }
    // Else its download page's mirrors that lead to the file ([downloadVideos], microtv.cv's), before its page is caught out of sight.
    val downloads = if (own.isNotEmpty() || watchPage == null) emptyList() else runCatching { downloadVideos(platform, dom, watchPage, watched) }.getOrNull().orEmpty()
    val videos = if (own.isNotEmpty() || downloads.isNotEmpty()) emptyList() else watch?.let { runCatching { catch(it) }.getOrNull() }.orEmpty()
    val best = own.firstOrNull()?.second ?: downloads.firstOrNull()?.quality ?: videos.firstOrNull()?.quality
    told(SiteStep.Video, if (own.isNotEmpty() || downloads.isNotEmpty() || videos.isNotEmpty()) StepSaid(StepState.Done, best?.takeIf { it > 0 }?.let { "${it}p" } ?: tr("Caught on the page")) else StepSaid(StepState.None, tr("Not caught out of sight: it may want a press")))
    val icon = runCatching { SiteReader.iconOf(dom, page, address) }.getOrNull()
    // Films only as its page says (the page of its films it was given: m4uhdfree's /new-movies), but its rows have its shows too: all of it.
    val kind = runCatching { SiteReader.kindOf(dom, page, address) }.getOrNull()
        ?.takeUnless { it == "Movie" && rows.any { r -> SiteReader.showsLike(r.name, r.url) } }
    return SiteMap(search = search, rows = rows, rendered = rendered, searchRendered = searchRendered, works = search != null || rows.isNotEmpty(), episodes = facts?.episodes?.isNotEmpty() == true, icon = icon, kind = kind)
}

/** Atsumaru looked at through its API ([AtsuSite]): its lists as rows, its search, a title's chapters (all of them) and a chapter's pages. */
private suspend fun lookAtAtsu(platform: Platform, dom: AidokuDom, address: String, page: String, told: (SiteStep, StepSaid) -> Unit): SiteMap {
    val server = MediaServer(id = "look", name = hostIn(address) ?: address, address = address, kind = ServerKind.Website,
        site = SiteMap(api = AtsuSite.API, works = true, kind = MangaParts.KIND, rows = AtsuSite.rows(address)))
    val shelf = AtsuShelf(platform, server)
    told(SiteStep.Search, StepSaid(StepState.Running))
    val first = runCatching { shelf.page(AtsuSite.rows(address).first().url, 1).items }.getOrDefault(emptyList())
    val word = first.firstNotNullOfOrNull { t -> t.name.split(Regex("[^\\p{L}\\p{N}]+")).firstOrNull { it.length >= 4 } }
    val found = word?.let { w -> runCatching { shelf.search(w) }.getOrDefault(emptyList()) }.orEmpty()
    told(SiteStep.Search, if (found.isNotEmpty()) StepSaid(StepState.Done, tr("{1} titles found for “{2}”", found.size, word!!)) else StepSaid(StepState.None, tr("None found")))
    told(SiteStep.Rows, StepSaid(StepState.Running))
    val rows = AtsuSite.rows(address)
    val shown = runCatching { shelf.rows() }.getOrDefault(emptyList())
    told(SiteStep.Rows, if (shown.isNotEmpty()) StepSaid(StepState.Done, counted(shown.size, "row")) else StepSaid(StepState.None, tr("None on its first page")))
    told(SiteStep.Episodes, StepSaid(StepState.Running))
    val details = first.firstOrNull()?.let { runCatching { shelf.details(it) }.getOrNull() }
    val chapters = details?.episodes.orEmpty()
    told(SiteStep.Episodes, if (chapters.isNotEmpty()) StepSaid(StepState.Done, tr("{1} on a title's page", chapters.size)) else StepSaid(StepState.None, tr("None found")))
    told(SiteStep.Video, StepSaid(StepState.Running))
    val pages = chapters.lastOrNull()?.let { runCatching { shelf.chapterPages(it.data) }.getOrNull() }.orEmpty()
    told(SiteStep.Video, if (pages.isNotEmpty()) StepSaid(StepState.Done, tr("Comics: {1} pages in a chapter", pages.size)) else StepSaid(StepState.None, tr("No pages were found in this chapter")))
    val icon = runCatching { SiteReader.iconOf(dom, page, address) }.getOrNull()
    return SiteMap(search = AtsuSite.origin(address) + "/explore?search={q}", rows = rows, works = first.isNotEmpty() || found.isNotEmpty(), episodes = chapters.isNotEmpty(), icon = icon, kind = MangaParts.KIND, api = AtsuSite.API)
}

/** AnimeZone looked at through its API ([AnimeZoneSite]): its lists as rows, its search, a title's episodes and whether one has players. Null where the API didn't answer: read as any site. */
private suspend fun lookAtAnimeZone(platform: Platform, dom: AidokuDom, address: String, page: String, told: (SiteStep, StepSaid) -> Unit): SiteMap? {
    val rows = AnimeZoneSite.rows(address)
    val site = SiteMap(search = AnimeZoneSite.home(address) + "/series?query={q}", rows = rows, works = true, kind = "Anime", api = AnimeZoneSite.API)
    var players = 0
    val shelf = AnimeZoneShelf(platform, MediaServer(id = "look", name = hostIn(address) ?: address, address = address, kind = ServerKind.Website, site = site)) { p, _, _ -> players = p.size; Streams(emptyList(), emptyList()) }
    val first = runCatching { shelf.page(rows.first().url, 1).items }.getOrDefault(emptyList()).ifEmpty { return null }
    told(SiteStep.Search, StepSaid(StepState.Running))
    val word = first.firstNotNullOfOrNull { t -> t.name.split(Regex("[^\\p{L}\\p{N}]+")).firstOrNull { it.length >= 4 } }
    val found = word?.let { w -> runCatching { shelf.search(w) }.getOrDefault(emptyList()) }.orEmpty()
    told(SiteStep.Search, if (found.isNotEmpty()) StepSaid(StepState.Done, tr("{1} titles found for “{2}”", found.size, word!!)) else StepSaid(StepState.None, tr("None found")))
    told(SiteStep.Rows, StepSaid(StepState.Done, counted(rows.size, "row")))
    told(SiteStep.Episodes, StepSaid(StepState.Running))
    val episodes = runCatching { shelf.details(first.first()).episodes }.getOrDefault(emptyList())
    told(SiteStep.Episodes, if (episodes.isNotEmpty()) StepSaid(StepState.Done, tr("{1} on a title's page", episodes.size)) else StepSaid(StepState.None, tr("A film, or none found")))
    told(SiteStep.Video, StepSaid(StepState.Running))
    episodes.firstOrNull()?.let { runCatching { shelf.streams(it.data) } }
    told(SiteStep.Video, if (players > 0) StepSaid(StepState.Done, tr("Caught on the page")) else StepSaid(StepState.None, tr("Not caught out of sight: it may want a press")))
    return site.copy(episodes = episodes.isNotEmpty(), icon = runCatching { SiteReader.iconOf(dom, page, address) }.getOrNull())
}

/** A Manus site looked at through its API ([TrpcSite]): its rows as its menu names them, its search, a series' episodes and their files. */
private suspend fun lookAtTrpc(platform: Platform, dom: AidokuDom, address: String, page: String, rendered: Boolean, told: (SiteStep, StepSaid) -> Unit): SiteMap {
    val o = TrpcSite.origin(address)
    val shown = if (rendered) page else readPage(platform, address, true) ?: page
    val server = MediaServer(id = "look", name = hostIn(address) ?: address, address = address, kind = ServerKind.Website,
        site = SiteMap(api = TrpcSite.API, works = true))
    val shelf = TrpcShelf(platform, server) { Streams(emptyList(), emptyList()) }
    told(SiteStep.Search, StepSaid(StepState.Running))
    val newest = runCatching { shelf.page("$o/", 1).items }.getOrDefault(emptyList())
    val word = newest.firstNotNullOfOrNull { t -> t.name.split(Regex("[^\\p{L}\\p{N}]+")).firstOrNull { it.length >= 3 } }
    val found = word?.let { w -> runCatching { shelf.search(w) }.getOrDefault(emptyList()) }.orEmpty()
    told(SiteStep.Search, if (found.isNotEmpty()) StepSaid(StepState.Done, tr("{1} titles found for “{2}”", found.size, word!!)) else StepSaid(StepState.None, tr("None found")))
    told(SiteStep.Rows, StepSaid(StepState.Running))
    val rows = TrpcSite.rows(platform, address, shown)
    told(SiteStep.Rows, if (rows.isNotEmpty()) StepSaid(StepState.Done, counted(rows.size, "row")) else StepSaid(StepState.None, tr("None on its first page")))
    told(SiteStep.Episodes, StepSaid(StepState.Running))
    val details = newest.firstOrNull()?.let { runCatching { shelf.details(it) }.getOrNull() }
    val episodes = details?.episodes.orEmpty()
    told(SiteStep.Episodes, if (episodes.isNotEmpty()) StepSaid(StepState.Done, tr("{1} on a title's page", episodes.size)) else StepSaid(StepState.None, tr("A film, or none found")))
    told(SiteStep.Video, StepSaid(StepState.Running))
    val links = episodes.firstOrNull()?.let { runCatching { shelf.streams(it.data) }.getOrNull()?.links }.orEmpty()
    val best = links.maxOfOrNull { it.quality }
    told(SiteStep.Video, if (links.isNotEmpty()) StepSaid(StepState.Done, best?.takeIf { it > 0 }?.let { "${it}p" } ?: tr("Caught on the page")) else StepSaid(StepState.None, tr("Not caught out of sight: it may want a press")))
    val icon = runCatching { SiteReader.iconOf(dom, page, address) }.getOrNull()
    val kind = runCatching { SiteReader.kindOf(dom, page, address) }.getOrNull()
    return SiteMap(search = "$o/api/trpc/globalSearch.search?q={q}", rows = rows, works = newest.isNotEmpty() || found.isNotEmpty(), episodes = episodes.isNotEmpty(), icon = icon, kind = kind, api = TrpcSite.API)
}
