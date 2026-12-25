package com.streamlah

import kotlinx.serialization.json.Json
import kotlin.test.*

class PrefsTest {
    private fun s(q: Int) = Stream("$q", "u$q", q, "VIDEO", emptyMap(), false)
    @Test fun hidden() {
        val all = listOf(s(2160), s(1080), s(720), s(0))
        assertEquals(all, kept(all, 0, Hide.Above)); assertEquals(all, kept(all, 1080, Hide.None))
        assertEquals(listOf(1080, 720, 0), kept(all, 1080, Hide.Above).map { it.quality })
        assertEquals(listOf(2160, 1080, 0), kept(all, 1080, Hide.Below).map { it.quality })
        val small = listOf(s(480)); assertEquals(small, kept(small, 1080, Hide.Below))
    }
    @Test fun fromBefore() {
        val json = Json { ignoreUnknownKeys = true }
        val old = json.decodeFromString(Prefs.serializer(), """{"ground":true,"size":140,"quality":720}""")
        assertEquals(70, old.boxSolid); assertEquals(10, old.step); assertEquals(Edge.Outline, old.edge); assertTrue(old.bold)
        val back = old.copy(text = Tint.Red, box = 30, subtitleLang = "Korean").plainText()
        assertEquals(0, back.boxSolid); assertEquals(100, back.size); assertEquals(Tint.White, back.text); assertEquals("Korean", back.subtitleLang); assertEquals(720, back.quality)
        assertEquals(back, json.decodeFromString(Prefs.serializer(), Json.encodeToString(Prefs.serializer(), back)))
    }
    // "Tags on posters" moved into Prefs.posters (Prefs had no room for "Scores on posters"): one turned off before stays off; a whole Saved's prefs too.
    @Test fun posterTagsMoved() {
        val json = Json { ignoreUnknownKeys = true }
        val old = json.decodeFromString(Prefs.serializer(), """{"tags":false,"size":120}""")
        assertFalse(old.tags); assertTrue(old.posters.scores); assertEquals(120, old.size)
        assertTrue(json.decodeFromString(Prefs.serializer(), "{}").let { it.tags && it.posters.scores })
        val now = old.copy(posters = old.posters.copy(scores = false))
        val written = Json.encodeToString(Prefs.serializer(), now)
        assertFalse("\"tags\"" in written.substringBefore("\"posters\"") && "\"tags\"" in written.substringAfter("}"))
        assertEquals(now, json.decodeFromString(Prefs.serializer(), written))
        assertFalse(json.decodeFromString(Saved.serializer(), """{"prefs":{"tags":false}}""").prefs.tags)
    }
    // Issue 32: "Turn the phone with the video" moved into Prefs.turning beside the way the player opens: one turned off before stays off, both old fields together.
    @Test fun turningMoved() {
        val json = Json { ignoreUnknownKeys = true }
        val old = json.decodeFromString(Prefs.serializer(), """{"turn":false,"tags":false,"size":40}""")
        assertFalse(old.turn); assertNull(old.turning.opens); assertFalse(old.tags); assertEquals(40, old.size)
        assertTrue(json.decodeFromString(Prefs.serializer(), "{}").let { it.turn && it.turning.opens == null })
        val now = old.copy(turning = old.turning.copy(opens = Way.Tall))
        val written = Json.encodeToString(Prefs.serializer(), now)
        assertFalse("\"turn\":" in written)
        assertEquals(now, json.decodeFromString(Prefs.serializer(), written))
        assertFalse(json.decodeFromString(Saved.serializer(), """{"prefs":{"turn":false}}""").prefs.turn)
    }
    // Completed's order moved into Prefs.orders (no room for the title page's Newest first): one chosen before stays chosen; a whole Saved's prefs too.
    @Test fun doneSortMoved() {
        val json = Json { ignoreUnknownKeys = true }
        val old = json.decodeFromString(Prefs.serializer(), """{"doneSort":"Name","tags":false,"size":40}""")
        assertEquals(DoneSort.Name, old.orders.done); assertEquals(emptySet(), old.orders.newestFirst); assertFalse(old.tags); assertEquals(40, old.size)
        assertEquals(Orders(), json.decodeFromString(Prefs.serializer(), "{}").orders)
        val now = old.copy(orders = old.orders.copy(newestFirst = setOf(Media.Manga, Media.Anime)))
        val written = Json.encodeToString(Prefs.serializer(), now)
        assertFalse("\"doneSort\"" in written)
        assertEquals(now, json.decodeFromString(Prefs.serializer(), written))
        assertEquals(DoneSort.Score, json.decodeFromString(Saved.serializer(), """{"prefs":{"doneSort":"Score"}}""").prefs.orders.done)
    }
    // The trailer's sound and wait moved into Prefs.trailer (no room for issue 37's language): chosen before stays chosen.
    @Test fun trailersMoved() {
        val json = Json { ignoreUnknownKeys = true }
        val old = json.decodeFromString(Prefs.serializer(), """{"trailerSound":true,"trailerWait":5,"doneSort":"Name"}""")
        assertEquals(TrailerLook(sound = true, wait = 5), old.trailer); assertTrue(old.trailerSound); assertEquals(5, old.trailerWait); assertEquals(DoneSort.Name, old.orders.done)
        assertEquals(TrailerLook(), json.decodeFromString(Prefs.serializer(), "{}").trailer)
        val now = old.copy(trailer = old.trailer.copy(dubbed = false))
        val written = Json.encodeToString(Prefs.serializer(), now)
        assertFalse("\"trailerSound\"" in written || "\"trailerWait\"" in written)
        assertEquals(now, json.decodeFromString(Prefs.serializer(), written))
        assertEquals(3, json.decodeFromString(Saved.serializer(), """{"prefs":{"trailerWait":3}}""").prefs.trailer.wait)
    }
    // Issue 21: Live TV in its own player, or as videos are.
    @Test fun livePlayer() {
        val vlc = Prefs(player = "org.videolan.vlc")
        assertEquals("org.videolan.vlc", vlc.playerFor(true)); assertEquals("org.videolan.vlc", vlc.playerFor(false))
        assertNull(vlc.copy(livePlayer = LIVE_HERE).playerFor(true)); assertEquals("org.videolan.vlc", vlc.copy(livePlayer = LIVE_HERE).playerFor(false))
        val just = Prefs(livePlayer = "com.brouken.player")
        assertEquals("com.brouken.player", just.playerFor(true)); assertNull(just.playerFor(false))
        assertEquals("ask", Prefs(livePlayer = "ask").playerFor(true))
        // Settings from before it: Live TV goes as videos do.
        assertEquals("", Json { ignoreUnknownKeys = true }.decodeFromString(Prefs.serializer(), """{"player":"ask"}""").livePlayer)
    }
    @Test fun answers() { assertEquals(listOf(Reach.Yes, Reach.Page, Reach.Yes, Reach.Gone, Reach.No, Reach.Yes), listOf(reachOf(206, "video/mp4"), reachOf(200, "text/html; charset=utf-8"), reachOf(200, null), reachOf(404, null), reachOf(403, null), reachOf(416, null))) }
    @Test fun oneOfEach() {
        assertEquals(mapOf("user-agent" to "theirs", "Range" to "b"), requestHeaders(mapOf("user-agent" to "theirs", "range" to "a"), mapOf("Range" to "b"), "ours"))
        assertEquals(mapOf("User-Agent" to "ours"), requestHeaders(emptyMap(), emptyMap(), "ours"))
    }
    @Test fun otherLetters() {
        assertTrue(foreign("色戒")); assertTrue(foreign("흑백요리사 2")); assertFalse(foreign("Pokémon")); assertFalse(foreign("Naruto 火")); assertFalse(foreign("2046"))
        val m = listOf(Match("tt1", "Lust, Caution", "2007", true)); assertEquals("tt1", agreed("色戒", 2007, true, m, "tt1")?.imdb)
        assertNull(agreed("色戒", 2007, true, m, "tt2")); assertNull(agreed("色戒", 2008, true, m, "tt1")); assertNull(agreed("色戒", null, true, m, "tt1")); assertNull(agreed("庆余年第二季", 2007, true, m, "tt1"))
        assertEquals("tt9", firstSuggestion("""{"d":[{"id":"nm1"},{"id":"tt9"}]}""")); assertNull(firstSuggestion("x"))
    }
    @Test fun dns() {
        val q = dnsQuestion("a.bc", 1); assertEquals(listOf(0, 0, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 1, 'a'.code, 2, 'b'.code, 'c'.code, 0, 0, 1, 0, 1), q.map { it.toInt() })
        // An alias, then the address, both naming the question by a pointer.
        fun bytes(vararg x: Int) = ByteArray(x.size) { x[it].toByte() }
        val head = bytes(0, 0, 0x81, 0x80, 0, 1, 0, 2, 0, 0, 0, 0) + q.copyOfRange(12, q.size)
        val a = dnsAnswer(head + bytes(0xC0, 12, 0, 5, 0, 1, 0, 0, 0, 9, 0, 2, 0xC0, 12) + bytes(0xC0, 12, 0, 1, 0, 1, 0, 0, 1, 44, 0, 4, 10, 1, 2, 200), 1)!!
        assertEquals(listOf(10, 1, 2, 200), a.addresses.single().map { it.toInt() and 0xff }); assertEquals(300, a.seconds)
        assertTrue(dnsAnswer(bytes(0, 0, 0x81, 0x83, 0, 0, 0, 0, 0, 0, 0, 0), 1)!!.addresses.isEmpty()); assertNull(dnsAnswer(bytes(0, 0, 0x81, 0x82, 0, 0, 0, 0, 0, 0, 0, 0), 1)); assertNull(dnsAnswer(bytes(1, 2), 1)); assertNull(dnsAnswer(head, 1))
    }
    @Test fun mirror() {
        assertEquals("https://cdn.jsdelivr.net/gh/u/r@main/a/b.json", mirrored("https://raw.githubusercontent.com/u/r/main/a/b.json")); assertEquals("https://cdn.jsdelivr.net/gh/u/r@builds/p.cs3", mirrored("https://raw.githubusercontent.com/u/r/refs/heads/builds/p.cs3?x=1"))
        assertEquals("https://x.y/z", mirrored("https://x.y/z"))
    }
    /** GitHub refused here (India's Vega lists): the same file by jsDelivr, mirror on or off; others fail as they did. */
    @Test fun mirrorWhenGitHubRefuses() {
        val raw = "https://raw.githubusercontent.com/vega-org/vega-providers/main/manifest.json"; val cdn = mirrored(raw)
        fun refusing(bad: String): (String) -> String = { u -> if (u == bad) throw IllegalStateException("HTTP 451 $u") else "got $u" }
        assertEquals("got $cdn", orMirror(raw, false, refusing(raw)))
        assertEquals("got $raw", orMirror(raw, true, refusing(cdn)))
        assertEquals("got $raw", orMirror(raw, false, refusing("none")))
        val asked = ArrayList<String>()
        assertEquals("HTTP 451 $raw", assertFailsWith<IllegalStateException> { orMirror(raw, false) { u -> asked += u; throw IllegalStateException("HTTP 451 $u") } }.message)
        assertEquals(listOf(raw, cdn), asked)
        asked.clear()
        assertFailsWith<IllegalStateException> { orMirror("https://x.y/z", false) { u -> asked += u; throw IllegalStateException(u) } }
        assertEquals(listOf("https://x.y/z"), asked)
    }
    @Test fun checks() {
        assertEquals(listOf("b.co.uk", "b.com", "b.com", "1.2.3.4", "x.co", null), listOf("https://a.b.co.uk/x", "http://u@w.b.com:8/q", "https://B.com", "http://1.2.3.4:80/", "https://www.x.co", "nothing").map(::siteOf))
        assertEquals(listOf(false, false, true, true, null, null), listOf("Just a moment...", "请稍候…", "Making sure you're not a bot!", "Vercel Security Checkpoint", "Kisskh", "A moment just for us").map(::checkOf))
    }
    @Test fun sameTitles() {
        fun t(n: String, y: Int? = null, k: String? = null) = Title(n, "u", "s", year = y, type = k)
        assertTrue(same(listOf("Teach You a Lesson"), 2025, false, t("Teach You A Lesson (2025)", 2025, "AsianDrama"))); assertTrue(same(listOf("色戒", "Lust, Caution"), 2007, true, t("Lust Caution", null, "Movie"))); assertTrue(same(listOf("Show"), null, false, t("Show (Sub)", 2020)))
        assertFalse(same(listOf("Show"), 2019, false, t("Show", 2023))); assertFalse(same(listOf("Show"), 2019, false, t("Show", 2019, "Movie"))); assertFalse(same(listOf("Show"), 2019, false, t("Show 2", 2019))); assertFalse(same(listOf("!"), null, false, t("?")))
        fun e(s: Int?, n: Int?, d: String? = null) = Episode(null, s, n, "$s$n$d", null, null, d)
        assertEquals("1" + "5" + "Dub", sameEpisode(e(null, 5, "Dub"), listOf(e(1, 5, "Sub"), e(1, 5, "Dub"), e(2, 5, "Dub")))?.data); assertNull(sameEpisode(e(2, 5), listOf(e(1, 5)))); assertNull(sameEpisode(e(1, null), listOf(e(1, null))))
    }
    @Test fun suggestions() {
        val k = parseHints("""{"d":[{"id":"tt1","l":"Teach You a Lesson","y":2026,"qid":"tvSeries"},{"id":"nm1","l":"A person"},{"id":"tt2","l":"A game","qid":"videoGame"},{"id":"tt3","l":"A film","y":2020,"qid":"movie"},{"id":"tt4","l":"a film","qid":"tvMovie"}]}""")
        assertEquals(listOf("Teach You a Lesson", "A film"), k.map { it.text }); assertEquals("2026  ·  Series", k[0].note); assertTrue(parseHints("x").isEmpty())
        assertEquals(listOf("dune", "Mad Max"), remembered(listOf("Dune", "Mad Max"), " dune ")); assertEquals(listOf("a"), remembered(listOf("a"), "  ")); assertEquals(50, remembered((1..60).map { "$it" }, "x").size)
        assertEquals(listOf("Mad Max", "Batman"), earlier(listOf("Batman", "Mad Max", "ma"), "ma", 4)); assertEquals(2, earlier(listOf("a", "b", "c"), "", 2).size)
        val w = Title("A film", "u", "s"); val h = hints("a f", listOf("a fish", "A film"), listOf(w), listOf(w, Title("Nothing", "n", "s")), k)
        assertEquals(listOf(HintKind.Typed, HintKind.Mine, HintKind.Recent), h.take(3).map { it.kind }); assertEquals(listOf("a f", "A film", "a fish", "Teach You a Lesson"), h.map { it.text }); assertEquals(w, h[1].title)
        assertEquals(listOf("a fish"), hints("", listOf("a fish"), listOf(w), emptyList(), k).map { it.text }); assertEquals("庆余年", hints("余年", emptyList(), listOf(Title("庆余年", "q", "s")), emptyList(), emptyList())[1].text)
    }
    @Test fun tints() { assertEquals(-1, Tint.White.at(100)); assertEquals(0, Tint.Black.at(0)); assertEquals(0x7F000000, Tint.Black.at(50)) }
}
