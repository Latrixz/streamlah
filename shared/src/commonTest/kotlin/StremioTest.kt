package com.streamlah

import kotlin.test.*

class StremioTest {
    /** Rows as the person arranged them: theirs first, the rest as given, the hidden left out; moved among all of them. */
    @Test fun arranged() {
        val a = Addon("https://a", "A"); fun r(k: String) = AddonRow(a, AddonCatalog("movie", k, k), k)
        val all = listOf(r("1"), r("2"), r("3"), r("4"))
        assertEquals(all, arrange(all, null))
        val l = RowsLayout(listOf("3", "gone"), setOf("2"))
        assertEquals(listOf("3", "1", "4"), arrange(all, l).map { it.key }); assertEquals(listOf("3", "1", "2", "4"), arrange(all, l, true).map { it.key })
        val m = l.moved(all, "4", -1); assertEquals(listOf("3", "1", "4", "2"), m.order); assertEquals(setOf("2"), m.hidden)
        assertEquals(l, l.moved(all, "3", -1)); assertEquals(listOf("2", "1", "3", "4"), null.moved(all, "2", -1).order)
    }
    /** Its settings on its own page: read from the manifest; set up again, its groups and rows follow the new address. */
    @Test fun settings() {
        val a = parseAddon("https://a.b/old", """{"id":"aio","name":"AIO","resources":["stream"],"behaviorHints":{"configurable":true}}""")!!
        assertEquals("aio", a.id); assertTrue(a.configurable)
        assertFalse(parseAddon("https://c", """{"id":"c","name":"C","resources":["stream"]}""")!!.configurable)
        assertTrue(parseAddon("https://c", """{"id":"c","name":"C","behaviorHints":{"configurationRequired":true}}""")!!.configurable)
        val p = Prefs(addonGroups = listOf(AddonGroup("g", "G", listOf("https://x", "https://a.b/old"))),
            catalogs = mapOf("https://a.b/old" to RowsLayout(listOf("movie|top"), setOf("series|top")), ADDON_GROUP + "g" to RowsLayout(listOf("https://a.b/old|movie|top", "https://x|movie|t"), setOf("https://a.b/old|series|top"))))
        val m = p.movedAddon("https://a.b/old", "https://a.b/new")
        assertEquals(listOf("https://x", "https://a.b/new"), m.addonGroups[0].addons)
        assertEquals(RowsLayout(listOf("movie|top"), setOf("series|top")), m.catalogs["https://a.b/new"]); assertNull(m.catalogs["https://a.b/old"])
        assertEquals(RowsLayout(listOf("https://a.b/new|movie|top", "https://x|movie|t"), setOf("https://a.b/new|series|top")), m.catalogs[ADDON_GROUP + "g"])
    }
    @Test fun addresses() {
        for (x in listOf("stremio://a.b/manifest.json", "https://a.b/manifest.json", "a.b", "https://a.b/", " https://a.b/manifest.json?x=1 ")) assertEquals("https://a.b", addonBase(x))
        assertEquals("https://a.b/cfg=x|y", addonBase("https://a.b/cfg=x|y/manifest.json"))
    }
    @Test fun manifest() {
        val a = parseAddon("https://a", """{"name":"A","types":["movie","series"],"idPrefixes":["tt"],"resources":["stream",{"name":"meta","types":["series"],"idPrefixes":["kitsu:"]}],"catalogs":[{"type":"movie","id":"top","name":"Popular","extra":[{"name":"search"},{"name":"skip"}]},{"type":"movie","id":"s","extra":[{"name":"search","isRequired":true}]}]}""")!!
        assertTrue(a.gives("stream", "movie", "tt1")); assertFalse(a.gives("stream", "movie", "kitsu:1")); assertTrue(a.gives("meta", "series", "kitsu:1")); assertFalse(a.gives("meta", "movie", "kitsu:1")); assertFalse(a.gives("subtitles", "movie", "tt1"))
        assertEquals(listOf(false, true), a.catalogs.map { it.needs }); assertTrue(a.catalogs[0].skip)
        assertNull(parseAddon("https://a", "<html>")); assertNull(parseAddon("https://a", "{}"))
        // A website's own manifest.json (a phone's home screen's) isn't an add-on's: QuickPlay's is a website.
        assertNull(parseAddon("https://www.quickplay.my.id", """{"name":"QuickPlay","short_name":"QuickPlay","description":"Cinematic Streaming Platform","start_url":"/","display":"standalone","icons":[{"src":"/favicon_io/android-chrome-192x192.png","sizes":"192x192","type":"image/png"}],"orientation":"portrait","scope":"/"}"""))
    }
    /** An add-on's length with its hours: a film of 3h15min was said to be 3m in the player. */
    @Test fun lengths() {
        for ((said, minutes) in listOf("195 min" to 195, "195" to 195, "3h15min" to 195, "3h 15m" to 195, "3 hr 5 min" to 185, "2 hours and 10 minutes" to 130, "3h" to 180, "PT3H15M" to 195, "3:15:00" to 195, "45 min" to 45, "0 min" to null, "N/A" to null, "" to null, null to null))
            assertEquals(minutes, minutesSaid(said), said)
        assertEquals(195, parseMeta("""{"meta":{"name":"F","runtime":"3h15min"}}""", Title("F", "movie|tt2", "s"))!!.minutes)
    }
    @Test fun titles() {
        val t = parseMetas("""{"metas":[{"id":"tt1","type":"series","name":"S","poster":"p","releaseInfo":"2020-2024","imdbRating":"8.1"},{"id":"x"}]}""", "stremio/A").single()
        assertEquals("series|tt1", t.url); assertEquals(2020, t.year)
        val d = parseMeta("""{"meta":{"name":"S","status":"Ended","runtime":"45 min","videos":[{"id":"tt1:0:1","title":"X","season":0,"episode":1},{"id":"tt1:1:2","title":"B","season":1,"episode":2},{"id":"tt1:1:1","name":"A","season":1,"number":1}]}}""", t)!!
        assertEquals(listOf("A", "B", "X"), d.episodes.map { it.name }); assertTrue(d.ended); assertEquals(45, d.minutes); assertEquals("tt1", d.ids["imdb"]); assertNull(d.movieData)
        // AIOMetadata's cast is in app_extras, Cinemeta's in cast, newer add-ons' in links.
        val f = Title("F", "movie|tt2", "s")
        val aio = parseMeta("""{"meta":{"name":"F","app_extras":{"cast":[{"name":"Tim Robbins","character":"Andy","photo":"https://i/t.jpg"},{"name":"Bob","photo":null}]}}}""", f)!!.cast
        assertEquals(listOf(Person("Tim Robbins", "https://i/t.jpg", "Andy"), Person("Bob", null, null)), aio)
        assertEquals(listOf("A", "B"), parseMeta("""{"meta":{"name":"F","cast":["A","B"]}}""", f)!!.cast.map { it.name })
        assertEquals(listOf("C"), parseMeta("""{"meta":{"name":"F","links":[{"name":"C","category":"Cast"},{"name":"D","category":"Directors"}]}}""", f)!!.cast.map { it.name })
        assertEquals("movie|tt2", parseMeta("""{"meta":{"name":"F"}}""", Title("F", "movie|tt2", "s"))!!.movieData)
    }
    @Test fun streams() {
        val r = parseStreams("""{"streams":[{"name":"X\n4K","url":"https://h/a.m3u8?t=1","behaviorHints":{"proxyHeaders":{"request":{"Referer":"r"}}}},{"title":"Y 1080p","url":"https://h/b.mp4"},{"infoHash":"z"},{"name":"T","title":"S 1080p","infoHash":"ABCDEF0123456789ABCDEF0123456789ABCDEF01","fileIdx":3,"sources":["tracker:udp://t:1/a","dht:x"],"behaviorHints":{"filename":"S.mkv"}},{"ytId":"q"},{"url":"magnet:?xt=urn:btih:abc"}]}""", "A")
        assertEquals(listOf(2160, 1080), r.links.map { it.quality }); assertEquals("M3U8", r.links[0].type); assertEquals("r", r.links[0].headers["Referer"]); assertEquals(2, r.torrents.size)
        // Headers where add-ons other than Stremio's own way put them.
        val h = parseStreams("""{"streams":[{"url":"https://h/c","behaviorHints":{"headers":{"Referer":"b","Range":"bytes=0-"}}},{"url":"https://h/d","headers":{"Origin":"o"}}]}""", "A").links
        assertEquals(mapOf("Referer" to "b"), h[0].headers); assertEquals(mapOf("Origin" to "o"), h[1].headers)
        val t = r.torrents[0]; assertTrue(t.torrent); assertEquals(1080, t.quality); assertEquals("S.mkv", t.file)
        assertEquals("magnet:?xt=urn:btih:abcdef0123456789abcdef0123456789abcdef01&tr=udp%3A%2F%2Ft%3A1%2Fa&so=3", t.url); assertEquals(3, soOf(t.url))
        assertTrue(parseStreams("oops", "A").links.isEmpty())
        // Its lines kept beside the name, which stays one: blank ones and a lone line aren't.
        val l = parseStreams("""{"streams":[{"name":"🎟️ Film (1992)\n🔥 4K  UHD","description":"🎥 BluRay\r\n \n\u200b\n📁 19.9 GB","url":"https://h/g.mkv"},{"name":"One 720p","url":"https://h/h.mkv"},{"name":"T\n1080p","infoHash":"${"a".repeat(40)}"}]}""", "A")
        assertEquals("🎟️ Film (1992) 🔥 4K UHD 🎥 BluRay \u200b 📁 19.9 GB", l.links[0].name); assertEquals("🎟️ Film (1992)\n🔥 4K UHD\n🎥 BluRay\n📁 19.9 GB", l.links[0].lines)
        assertEquals(null, l.links[1].lines); assertEquals("T\n1080p", l.torrents[0].lines)
        // A stream's own subtitles, each knowing its stream.
        val w = parseStreams("""{"streams":[{"url":"https://h/e.mp4","subtitles":[{"id":"1","lang":"eng","url":"https://h/e.srt"},{"lang":"fre"}]},{"url":"https://h/f.mp4"}]}""", "A").subtitles
        assertEquals(listOf(Subtitle("English", "https://h/e.srt", of = "https://h/e.mp4")), w)
    }
    @Test fun sizes() {
        for ((text, q) in listOf("Torrentio\n1080p" to 1080, "Movie.2020.1080p.WEB-DL" to 1080, "Movie 1080p10bit HEVC" to 1080, "1920x1080 x264" to 1080, "Comet 4K HDR" to 2160,
            "MediaFusion FHD" to 1080, "X 720p 💾 1.4 GB" to 720, "4K | Movie.2160p.mkv" to 2160, "480p 720 MB" to 480, "HD 720" to 720, "Server 2" to 0, "x264-HEVC" to 0, "Full HD" to 1080, "UHD" to 2160))
            assertEquals(q, qualityIn(text), text)
    }
    @Test fun codes() {
        assertEquals(listOf("https://cutt.ly/CSasian", "https://cutt.ly/csasian"), listAddresses("CSasian")); assertEquals(listOf("https://py.md/abc"), listAddresses("!abc"))
        assertEquals(listOf("https://x.y/repo.json"), listAddresses("x.y/repo.json")); assertEquals(listOf("https://x.y/repo.json"), listAddresses("cloudstreamrepo://x.y/repo.json"))
        assertEquals(listOf("https://x.y/r"), listAddresses("https://cs.repo/?https://x.y/r")); assertEquals(listOf("https://x.y/r"), listAddresses("https://cs.repo/x.y/r")); assertEquals(listOf("http://192.168.0.20:8765/r"), listAddresses("http://192.168.0.20:8765/r")); assertEquals(listOf("https://x.y/r"), listAddresses("http://x.y/r"))
        assertTrue(listAddresses("  ").isEmpty())
    }
}
