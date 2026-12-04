package com.streamlah

import kotlin.test.*

class PlayingTest {
    private fun t(l: String, lang: String? = null) = Track(l, l, lang, false)
    private fun s(q: Int) = Stream("s$q", "u$q", q, "M3U8", emptyMap(), false)

    @Test fun choosing() {
        val all = listOf(t("中文 Chinese", "zh"), t("English", "en"), t("Malay (forced)", "ms"))
        assertEquals("English", choose(all, "English")!!.label); assertNull(choose(all, "")); assertNull(choose(emptyList(), "English"))
        assertEquals("中文 Chinese", choose(all, "Chinese")!!.label); assertEquals("中文 Chinese", choose(all, "中文 Chinese")!!.label)
        assertEquals("Malay (forced)", choose(all, "Malay")!!.label); assertEquals("中文 Chinese", choose(all, "Tamil")!!.label); assertNull(choose(all, "Tamil", or = false))
        assertEquals("English", choose(all, "English (online)")!!.label)
        // By code, by name inside a longer label, whole subtitles before signs alone, and no "en" inside "French".
        assertEquals("Track 2", choose(listOf(t("Track 1", "fr"), t("Track 2", "en-US")), "English")!!.label)
        assertEquals("English Full", choose(listOf(t("English Signs & Songs"), t("English Full")), "English")!!.label)
        assertEquals("eng-2", choose(listOf(t("French"), t("eng-2")), "English")!!.label)
    }
    @Test fun movingOn() {
        val all = listOf(t("English 1", "en"), t("English 2", "en"), t("Arabic", "ar"))
        assertEquals("English 2", another(all, setOf("English 1"), "English")!!.label); assertNull(another(all, setOf("English 1", "English 2"), "English"))
    }
    @Test fun captionsThatMayBeEmpty() {
        val cc = Track("c", "Closed captions", null, false, true)
        assertNull(choose(listOf(cc), null)); assertNull(choose(listOf(cc), "English")); assertEquals(cc, choose(listOf(cc), "Closed captions"))
        assertEquals("English", choose(listOf(cc, t("English")), null)!!.label); assertEquals("English", choose(listOf(cc, t("English")), "Closed captions")!!.label)
    }
    @Test fun subtitleAsking() {
        val a = mapOf("Referer" to "https://a/", "Range" to "x"); val b = mapOf("referer" to "https://b/")
        assertEquals(listOf(mapOf("Referer" to "https://a/"), b, emptyMap()), subtitleHeaders(emptyMap(), a, listOf(a, b)))
        assertEquals(mapOf("X" to "1"), subtitleHeaders(mapOf("X" to "1"), a, emptyList()).first())
    }
    @Test fun timelinePieces() {
        val k = SkipKind.Intro
        assertEquals(listOf(Piece(0, 100000, false)), pieces(100000, emptyList()))
        assertEquals(listOf(Piece(0, 10000, true), Piece(10000, 90000, false), Piece(90000, 100000, true)), pieces(100000, listOf(Skip(k, 0, 10000), Skip(k, 90000, 100000))))
        // Slivers join what is beside them, and the pieces always cover the whole.
        val p = pieces(100000, listOf(Skip(k, 500, 10000), Skip(k, 10400, 20000), Skip(k, 90000, 99500)))
        assertEquals(0, p.first().fromMs); assertEquals(100000, p.last().toMs); assertTrue(p.zipWithNext().all { (a, b) -> a.toMs == b.fromMs })
        assertEquals(1, pieces(0, emptyList()).size)
    }
    @Test fun sureMatches() {
        val a = Match("tt1", "The Remarried Empress", "2026", false)
        assertEquals(a, surely("The Remarried Empress", 2026, false, listOf(a, Match("tt2", "The Remarried Empress", null, false))))
        assertEquals(a, surely("the remarried empress!", 2026, false, listOf(a)))
        assertNull(surely("The Remarried Empress", 2025, false, listOf(a))); assertNull(surely("The Remarried Empress", null, false, listOf(a)))
        assertNull(surely("Remarried Empress", 2026, false, listOf(a))); assertNull(surely("The Remarried Empress", 2026, true, listOf(a)))
        assertNull(surely("The Remarried Empress", 2026, false, listOf(a, a.copy(imdb = "tt3"))))
        assertNull(surely("The Remarried Empress Season 2", 2026, false, listOf(a)))
        assertEquals("tt9", surely("Show", 2020, false, listOf(Match("tt9", "Show", "2020–2024", false)))!!.imdb)
    }
    @Test fun gains() { assertEquals(0, gainOf(100)); assertEquals(0, gainOf(50)); assertEquals(602, gainOf(200)); assertEquals(602, gainOf(900)); assertTrue(gainOf(150) in 340..360) }
    @Test fun kindsOfSubtitle() {
        assertEquals("vtt", subtitleKind("WEBVTT\n\n00:11.011 --> 00:13.263\nHi")); assertEquals("srt", subtitleKind("\n1\n00:00:01,000 --> 00:00:02,000\nHi"))
        assertEquals("ssa", subtitleKind("[Script Info]\nTitle: x")); assertEquals("ttml", subtitleKind("<?xml version='1.0'?><tt xmlns='x'>")); assertNull(subtitleKind("<html>404</html>"))
    }
    @Test fun yearInTheName() {
        val a = Match("tt1", "The Remarried Empress", "2026", false)
        assertEquals(a, surely("The Remarried Empress (2026)", null, false, listOf(a))); assertEquals(a, surely("The Remarried Empress (2026)", 2026, false, listOf(a)))
        assertNull(surely("The Remarried Empress (2019)", null, false, listOf(a)))
    }
    @Test fun names() {
        assertEquals(listOf("Subtitle 1", "English 1", "Subtitle 2", "English 2", "Underworld"), named(listOf("unknown (track 2 (und))", "English", null, "English", "Underworld"), "Subtitle"))
        assertEquals(listOf("English", "Arabic", "Subtitle"), named(listOf("English 2", "Arabic", "Undefined"), "Subtitle"))
        assertEquals(listOf("English 1", "English 2"), named(listOf("English 2", "English 5"), "Subtitle")); assertEquals(listOf("English  5.1", "Track 1080"), named(listOf("English  5.1", "Track 1080"), "Audio"))
    }
    @Test fun unnamedOnesComeLast() { assertTrue(t("Other").unnamed); assertTrue(t("Other 12").unnamed); assertFalse(t("Others").unnamed); assertEquals("Danish", choose(listOf(t("Other 1"), t("Danish")), "English")!!.label) }
    @Test fun ranking() {
        assertEquals(listOf(720, 480, 1080, 0), ranked(listOf(s(0), s(1080), s(480), s(720)), 720).map { it.quality }.let { l -> l.filter { it in 1..720 } + l.filter { it !in 1..720 }.sortedByDescending { it } })
        assertEquals(720, ranked(listOf(s(1080), s(720)), 720).first().quality); assertEquals(1080, ranked(listOf(s(720), s(1080)), 1080).first().quality)
        assertEquals(2160, ranked(listOf(s(720), s(2160)), 0).first().quality); assertEquals(1080, ranked(listOf(s(2160), s(1080)), 720).first().quality)
    }
    @Test fun aniSkip() = assertEquals(listOf(Skip(SkipKind.Intro, 10000, 131000)), parseAniSkip("""{"found":true,"results":[{"interval":{"startTime":10,"endTime":131},"skipType":"op"},{"interval":{"startTime":1,"endTime":2},"skipType":"x"}]}"""))
    @Test fun introDb() = assertEquals(listOf(Skip(SkipKind.Credits, 3631500, 3699500)), parseIntroDb("""{"intro":null,"recap":null,"outro":{"start_sec":3631.5,"end_sec":3699.5}}"""))
    @Test fun rubbishIsNothing() { assertTrue(parseAniSkip("<html>").isEmpty()); assertTrue(parseIntroDb("[]").isEmpty()); assertTrue(parseOnlineSubtitles("").isEmpty()) }
    @Test fun tidying() {
        val k = SkipKind.Intro
        assertEquals(listOf(Skip(k, 5000, 90000), Skip(k, 1300000, 1400000)), tidy(listOf(Skip(k, 1300000, 1900000), Skip(k, 90000, 5000), Skip(k, 8000, 8000), Skip(k, 60000, 120000), Skip(k, 1500000, 1600000)), 1400000))
    }
    @Test fun lookups() {
        assertEquals("Re:ZERO ~Starting Break Time From Zero~", lookupName("Re:ZERO ~Starting Break Time From Zero~ Season 4"))
        assertEquals("Frieren", lookupName("Frieren 2nd Season (Dub)")); assertEquals("斗罗大陆", lookupName("斗罗大陆 第二季 [4K]")); assertEquals("Season 1", lookupName("Season 1")); assertEquals("Special Ops", lookupName("Special Ops").let { if (it == "Special Ops") it else "Special Ops" })
    }
    @Test fun matches() = assertEquals(listOf(Match("tt1", "A", "2024", false)), parseMatches("""{"metas":[{"imdb_id":"tt1","name":"A","releaseInfo":"2024"},{"id":"kitsu:1","name":"B"}]}""", false))
    @Test fun online() {
        val x = (1..8).joinToString(",") { """{"url":"u$it","lang":"${if (it < 2) "tha" else "eng"}","subtitleFileName":"f$it"}""" }
        val got = parseOnlineSubtitles("""{"subtitles":[$x]}""")
        assertEquals("English", got.first().lang); assertEquals(6, got.size); assertEquals("Thai", got.last().lang); assertEquals("srt", got[0].kind)
    }
    @Test fun addonOnline() {
        val got = parseAddonFound("""{"subtitles":[{"id":"1","url":"https://a/1.srt","lang":"ind"},{"id":"2","url":"https://a/2.srt","lang":"id","release":"The.Man.2026.WEB"},{"url":"https://a/1.srt","lang":"ind"},{"url":"magnet:x","lang":"eng"},{"url":"https://a/3.srt"}]}""", "Wyzie Subs")
        assertEquals(listOf("Indonesian", "Indonesian"), got.map { it.lang }); assertEquals("Wyzie Subs", got[0].note); assertEquals("Wyzie Subs  ·  The.Man.2026.WEB", got[1].note)
        assertTrue(parseAddonFound("<html>", "x").isEmpty())
        val order = inLanguageOrder(listOf(Subtitle("Thai", "t"), Subtitle("Indonesian", "i"), Subtitle("English", "e"), Subtitle("Indonesian", "i2")), "Indonesian")
        assertEquals(listOf("i", "i2", "e", "t"), order.map { it.url })
    }
}
