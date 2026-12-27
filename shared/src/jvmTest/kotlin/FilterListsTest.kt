package com.streamlah

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The filter lists of ad blockers (EasyList's syntax), as the websites the person browses use them. */
class FilterListsTest {
    private val list = """
[Adblock Plus 2.0]
! Title: EasyList (a piece)
||ads.example^
||tracker.example^${'$'}third-party
||onlyhere.example^${'$'}domain=news.example
||popup.example^${'$'}popup
||image.example^${'$'}image,third-party
||notfirst.example^${'$'}~third-party
||path.example/ads/
@@||ads.example^
||adserver.example^
@@||adserver.example^${'$'}domain=shop.example
##.ad-banner
###sidebar-ad
##div:-abp-has(> .sponsor)
##.sponsored:has-text(Ad)
news.example##.promo
~blog.news.example,news.example##.wide-ad
news.example#@#.ad-banner
#@##sidebar-ad
example.*##.everywhere-ad
news.example#?#.x:has-text(Ad)
news.example##+js(set-constant, x, 1)
""".trimIndent()
    private val f = Filters.parse(listOf(list), "t")

    @Test fun servers() {
        assertTrue(f.refuses("adserver.example", "https://shop.example/"))
        assertTrue(f.refuses("cdn.adserver.example", null))
        // Its exception names no site: let through everywhere.
        assertFalse(f.refuses("ads.example", null))
        // Only from another site's page.
        assertTrue(f.refuses("tracker.example", "https://news.example/a"))
        assertFalse(f.refuses("tracker.example", "https://www.tracker.example/"))
        // One for images alone isn't about the server: which a request is isn't known.
        assertFalse(f.refuses("image.example", "news.example"))
        // Rules for some sites, pop-ups, first parties and paths are left out.
        assertFalse(f.refuses("onlyhere.example", "https://news.example/"))
        assertFalse(f.refuses("popup.example", null))
        assertFalse(f.refuses("notfirst.example", null))
        assertFalse(f.refuses("path.example", null))
        assertFalse(f.refuses("example", null))
    }

    /**
     * Links to SoundCloud, Xing and others were stopped, Google's results too (Neko, Discord): a rule for pings, for what other
     * sites load or a tracker's list was read as "never go there". Only an ad's own page is refused; a listed site's own requests aren't.
     */
    @Test fun pagesOpen() {
        val d = '$'
        val g = Filters.parse(listOf(
            "! Title: EasyList\n||ads.example^\n||pagead.example^${d}document\n||tools.example^${d}third-party\n||frames.example^${d}subdocument\n||ad.shop.example^\n||let.example^\n@@||let.example^",
            "! Title: EasyPrivacy\n||music.example^${d}ping\n||tracks.example^\n||pixel.example^${d}image"), "p")
        for (h in listOf("ads.example", "x.ads.example", "pagead.example", "ad.shop.example")) assertTrue(g.refusesPage(h), h)
        for (h in listOf("tools.example", "frames.example", "music.example", "tracks.example", "pixel.example", "shop.example", "let.example", "")) assertFalse(g.refusesPage(h), h)
        // What a page loads: as before from other sites, but a site's own pages work.
        for (h in listOf("ads.example", "pagead.example", "tools.example", "tracks.example")) { assertTrue(g.refuses(h, "https://news.example/"), h); assertFalse(g.refuses(h, "https://www.$h/"), h) }
        for (h in listOf("music.example", "pixel.example", "frames.example")) assertFalse(g.refuses(h, "https://news.example/"), h)
        assertTrue(g.refuses("ad.shop.example", "https://www.shop.example/"))
    }

    @Test fun hidden() {
        val other = f.hiddenOn("www.other.example")
        assertEquals(listOf(".ad-banner"), other)
        val news = f.hiddenOn("news.example")
        assertEquals(setOf(".promo", ".wide-ad"), news.toSet())
        // Its #@# takes the generic one away there; a sub-site has the site's own, but not where a ~ says.
        val blog = f.hiddenOn("blog.news.example")
        assertEquals(setOf(".promo"), blog.toSet())
        assertTrue(f.hiddenOn("m.news.example").containsAll(listOf(".promo", ".wide-ad")))
    }

    @Test fun webKitRules() {
        val parts = (0 until f.ruleParts).map { Json.parseToJsonElement(f.contentRules(it)).jsonArray }
        assertEquals(1, parts.size)
        val rules = parts.flatten().map { it.toString() }
        assertEquals(f.any.size + f.third.size, rules.size)
        assertTrue(rules.any { "adserver\\\\.example" in it && "third-party" in it })
        assertTrue(rules.any { "tracker\\\\.example" in it && "third-party" in it })
        // Large lists go in pieces of 25,000.
        val big = Filters.parse(listOf((1..60_000).joinToString("\n") { "||s$it.example.org^" }), "b")
        assertEquals(3, big.ruleParts)
        assertEquals(10_000, Json.parseToJsonElement(big.contentRules(2)).jsonArray.size)
    }

    /** The hiding script, in Node with a page stood in for: a rule it can't read doesn't spoil the others. Skipped where Node isn't. */
    @Test fun hideScriptKeepsWhatItCanRead() {
        val node = runCatching { ProcessBuilder("node", "--version").start().waitFor() }.getOrNull() ?: return
        if (node != 0) return
        val g = Filters.parse(listOf("##.a\n##.b\n##.bad!selector\n##.c"), "n")
        val stub = """
var rules = [];
var sheet = { cssRules: rules, insertRule: function(r) { if (r.indexOf('!selector') >= 0 && r.indexOf('{display') > r.indexOf('!selector')) throw new Error('bad'); rules.push(r); } };
var styles = {};
var document = { documentElement: {}, head: { appendChild: function(s) { s.isConnected = true; styles[s.id] = s; } },
  getElementById: function(id) { return styles[id] || null; }, createElement: function() { return { sheet: sheet, remove: function(){} }; } };
"""
        val file = java.io.File.createTempFile("hide", ".js")
        file.writeText(stub + g.hideScript("x.example") + ";\n" + g.hideScript("x.example") + ";\nconsole.log(JSON.stringify(rules));")
        val p = ProcessBuilder("node", file.path).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim().also { p.waitFor(); file.delete() }
        assertEquals("""[".a{display:none!important}",".b{display:none!important}",".c{display:none!important}"]""", out)
    }

    /** The real lists, where FILTERS_DIR holds easylist.txt and easyprivacy.txt: read quickly, and the usual sites left alone. */
    @Test fun realLists() {
        val dir = System.getenv("FILTERS_DIR") ?: return
        val texts = listOf("easylist.txt", "easyprivacy.txt").map { java.io.File(dir, it).readText() }
        val t = System.currentTimeMillis()
        val r = Filters.parse(texts, "real")
        println("parsed in ${System.currentTimeMillis() - t} ms: ${r.any.size} servers, ${r.third.size} third-party, ${r.ruleParts} parts, ${r.hiddenOn("example.com").size} hidden anywhere, ${r.hiddenOn("www.youtube.com").size} on YouTube, script ${r.hideScript("www.youtube.com").length} chars")
        System.getenv("FILTERS_OUT")?.let { out -> for (h in listOf("www.youtube.com", "edition.cnn.com", "www.dailymail.co.uk")) java.io.File(out, "$h.js").writeText(r.hideScript(h)) }
        for (h in listOf("soundcloud.com", "www.xing.com", "www.otto.de", "seznam.cz", "ahrefs.com", "sentry.io", "medal.tv", "www.autoscout24.de")) assertFalse(r.refusesPage(h), h)
        for (h in listOf("popcash.net", "adsco.re", "mgid.com")) assertTrue(r.refusesPage(h), h)
        assertTrue(r.refuses("ad.doubleclick.net", null)); assertTrue(r.refuses("securepubads.g.doubleclick.net", "https://news.example/"))
        for (h in listOf("www.youtube.com", "m.youtube.com", "i.ytimg.com", "rr1---sn-abc.googlevideo.com", "www.google.com", "fonts.googleapis.com", "cdn.jsdelivr.net", "www.themoviedb.org", "image.tmdb.org", "github.com", "raw.githubusercontent.com", "kisskh.co", "www.netflix.com", "cdnjs.cloudflare.com", "ajax.googleapis.com", "www.gstatic.com"))
            assertFalse(r.refuses(h, "https://www.youtube.com/"), h)
    }

    /** A page a video is looked for on goes by the lists, but where they have the player's or the site's own server, or the person let its ads on. */
    @Test fun forVideos() {
        val g = Filters.parse(listOf("||ads.example^\n||listedplayer.example^\n||thirdplayer.example^${'$'}third-party"), "v")
        assertTrue(FilterLists.videosBy(g, "https://player.example/e/1", "https://site.example/ep-1"))
        assertTrue(FilterLists.videosBy(g, "https://site.example/ep-1", null))
        assertFalse(FilterLists.videosBy(g, "https://www.listedplayer.example/e/1", "https://site.example/ep-1"))
        assertFalse(FilterLists.videosBy(g, "https://thirdplayer.example/e/1", null))
        val was = FilterLists.allowed
        try { FilterLists.allowed = setOf("site.example"); assertFalse(FilterLists.videosBy(g, "https://player.example/e/1", "https://site.example/ep-1")) } finally { FilterLists.allowed = was }
    }
}
