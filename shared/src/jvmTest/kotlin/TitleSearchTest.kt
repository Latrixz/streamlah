package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import java.util.concurrent.Executors
import kotlin.test.*

/** The new Search: each title once, the best sources asked first (TitleSearch.kt). */
class TitleSearchTest {
    private fun src(id: String, lang: String? = "en", novel: Boolean = false) = Source(id, "P", lang, novel = novel)
    private fun t(name: String, s: String, year: Int? = null, type: String? = null, url: String = "$s/$name") = Title(name, url, s, type = type, year = year)
    private val scope = CoroutineScope(Dispatchers.Default)
    private fun page(vararg l: Title) = Pager(scope, Page(l.toList(), false)) { Page(emptyList(), false) }
    private fun got(s: Source?, vararg l: Title) = SearchAnswer(s, page(*l))
    private fun names(l: List<OneTitle>) = l.map { it.title.name to it.at.size }

    @Test fun joinedOnce() {
        val a = src("A"); val b = src("B"); val c = src("C")
        val j = joinTitles(listOf(
            got(null, t("Harry Potter and the Philosopher's Stone", TMDB, 2001, "Movie"), t("Harry Potter", TMDB, 2026, "TvSeries")),
            got(a, t("Harry Potter and the Philosopher's Stone (2001)", "A", 2001, "Movie"), t("Popular Thing", "A", 2024)),
            got(b, t("Harry Potter and the Sorcerer's Stone", "B", 2002, "Movie"), t("Harry Potter", "B", 2026, "TvSeries")),
            got(c, t("harry potter and the philosophers stone", "C"))), "harry potter", null, { if (it.source == TMDB && it.year == 2001) listOf("Harry Potter and the Sorcerer's Stone") else emptyList() })
        assertEquals(listOf("Harry Potter and the Philosopher's Stone" to 4, "Harry Potter" to 2), names(j.titles))
        // What a source sends to any words goes at the end.
        assertEquals(listOf("Popular Thing"), j.besides.map { it.title.name })
    }
    @Test fun keptApart() {
        val a = src("A"); val b = src("B"); val c = src("C")
        // Two films of a name, years apart; one that tells no year is neither for sure.
        val j = joinTitles(listOf(got(a, t("The Thing", "A", 1982, "Movie"), t("The Thing", "A", 2011, "Movie", "x")), got(b, t("The Thing", "B")), got(c, t("The Thing", "C", 2011, "Movie"))), "the thing", null)
        assertEquals(listOf(1, 2, 1), j.titles.map { it.at.size })
        // More that tell none are together, once, not each by itself ("Dune" seven times).
        val d = joinTitles(listOf(got(null, t("Dune", TMDB, 2021, "Movie", "1"), t("Dune", TMDB, 1984, "Movie", "2"))) + listOf("A", "B", "C").map { got(src(it), t("Dune", it, type = "Movie")) } + got(src("D"), t("Dune", "D", 2021, "Movie")), "dune", null)
        assertEquals(listOf(2, 1, 3), d.titles.map { it.at.size })
        // A film and a show; a manga and its anime; a novel; a channel.
        val k = joinTitles(listOf(got(a, t("Fargo", "A", 1996, "Movie"), t("Fargo", "A", 1996, "TvSeries", "s")), got(b, t("Fargo", "B", type = "Live"), t("Fargo", "B", type = "Live", url = "2"))), "fargo", null)
        assertEquals(4, k.titles.size)
        val n = joinTitles(listOf(got(a, t("Frieren", "A", type = "Anime")), got(src("N", novel = true), t("Frieren", "N"))), "frieren", null); assertEquals(2, n.titles.size)
        // Books read aloud say no author: never one.
        val bk = joinTitles(listOf(got(a, t("Dracula", "A")), got(b, t("Dracula", "B"))), "dracula", null, books = { true }); assertEquals(2, bk.titles.size)
        // "Avatar - Behind the scenes" isn't Avatar; a name in two languages is both.
        assertEquals(1, namesIn("Avatar - Behind the scenes").size); assertTrue("bigbrother" in namesIn("师兄 - Big Brother"))
    }
    /** As real sources write them (the owner's iPhone, 2026-12-26: each Harry Potter film again and again): in Chinese of either kind, with a number or what it is spoken in, America's name, a wrong year or kind, a site of files. */
    @Test fun joinedAsWritten() {
        val stone = t("Harry Potter and the Philosopher's Stone", TMDB, 2001, "Movie"); val fire = t("Harry Potter and the Goblet of Fire", TMDB, 2005, "Movie")
        val known = mapOf(stone.key to listOf("Harry Potter and the Sorcerer's Stone", "哈利·波特与魔法石", "哈利波特：神秘的魔法石"), fire.key to listOf("哈利·波特与火焰杯"))
        val j = joinTitles(listOf(got(null, stone, fire),
            got(src("A", "zh"), t("哈利·波特與魔法石", "A", type = "TvSeries"), t("哈利波特4火焰杯", "A", type = "Movie")), got(src("B"), t("Harry Potter and the Sorcerer's Stone", "B", 2003, "AsianDrama")),
            got(src("C"), t("Harry Potter and the Goblet of Fire (2005) Dual Audio 720p BluRay", "C")), got(src("D", "zh"), t("哈利·波特与火焰杯（国语）", "D")),
            got(src("Twitch"), t("harrypottertobi", "Twitch", type = "TvSeries"), t("Playing Harry Potter all night", "Twitch", type = "Live"), t("빈센조", "Twitch"))), "harry potter", null, { known[it.key].orEmpty() })
        assertEquals(listOf(stone.name to 3, fire.name to 4), names(j.titles)); assertEquals(3, j.besides.size)
        // The show of 2026 has the first film's name in China: what tells no year is the film.
        val show = t("Harry Potter", TMDB, 2026, "TvSeries", "s")
        val x = joinTitles(listOf(got(null, show, stone), got(src("A"), t("哈利·波特与魔法石", "A", type = "TvSeries"), t("哈利波特与魔法石", "A", type = "Movie", url = "2")), got(src("B"), t("哈利·波特与魔法石", "B", 2026, "TvSeries")), got(src("C"), t("Harry Potter", "C"))), "harry potter", null,
            { if (it.key == show.key) listOf("哈利·波特与魔法石") else known[it.key].orEmpty() })
        assertEquals(listOf(show.name to 3, stone.name to 3), names(x.titles))
        // The person's films a name brings go where a title is so named, and stay where none is.
        val dune = joinTitles(listOf(got(null, t("Dune", TMDB, 2021, "Movie"), t("Ted 2", TMDB, 2015, "Movie"))), "dune", null); assertEquals(1, dune.titles.size)
        assertEquals(2, joinTitles(listOf(got(null, t("Cast Away", TMDB, 2000, "Movie"), t("Big", TMDB, 1988, "Movie"))), "tom hanks", null).titles.size)
        assertEquals(1, joinTitles(listOf(got(src("I"), t("US: ESPN 2 HD East", "I", type = "Live"))), "espn", null).titles.size)
        assertEquals("Dune" to 2021, releaseName("Download Dune (2021) Hindi 1080p WEB-DL")); assertEquals("Blade Runner 2049" to null, releaseName("Blade Runner 2049")); assertEquals("1917" to null, releaseName("1917"))
        assertEquals(joinName("哈利波特與鳳凰會"), joinName("哈利波特与凤凰会"))
    }
    /** "Show 24 left out by filters" showed nothing (the owner's iPhone, 2026-12-26): it had counted what sources send to any words, and copies of what showed. */
    @Test fun leftOutIsWhatAPressShows() {
        val a = src("A"); val b = src("B")
        val all = listOf(got(null, t("Dune", TMDB, 2021, "Movie")), got(a, t("Dune", "A", 2021, "Movie"), t("Popular One", "A"), t("Popular Two", "A", type = "Anime")), got(b, t("Dune", "B", 2021, "Anime"), t("Popular Three", "B", type = "Anime")))
        fun both(l: List<SearchAnswer>, aside: Boolean) = sifted(joinTitles(l, "dune", null, keeps = { x, s -> s == null || x.type != "Anime" }), joinTitles(l, "dune", null), aside)
        assertEquals(0, both(all, false).aside)
        val more = all + got(b, t("Dune Tales", "B", 2020, "Anime"))
        val shut = both(more, false); assertEquals(1, shut.aside); assertEquals(listOf("Dune" to 2), names(shut.titles))
        // Pressed: it is there, first, and the button stays to put it away.
        val open = both(more, true); assertEquals(1, open.aside); assertEquals(listOf("Dune Tales" to 1, "Dune" to 3), names(open.titles))
    }
    /** A source that has each season as a title of its own (All-in-one, on the owner's iPhone 2026-12-26: "Soul Land 2: The Peerless Tang Clan" four times). */
    @Test fun seasonsInTheirShow() {
        val n = "Soul Land 2: The Peerless Tang Clan"; val show = t(n, TMDB, 2023, "TvSeries"); val one = src("All-in-one")
        val seasons = got(one, t(n, "All-in-one", 2023, "TvSeries", "1"), t("$n (Season 2)", "All-in-one", 2023, "TvSeries", "2"), t("$n (Season 3)", "All-in-one", 2025, "TvSeries", "3"), t("$n (Season 4)", "All-in-one", 2023, "TvSeries", "4"))
        val j = joinTitles(listOf(got(null, show), seasons, got(src("B", "zh"), t("斗罗大陆Ⅱ绝世唐门 年番2", "B", 2024, "TvSeries"), t("斗罗大陆Ⅱ绝世唐门 第三季", "B", type = "Anime"))), n, null, { if (it == show) listOf("斗罗大陆Ⅱ绝世唐门") else emptyList() })
        assertEquals(listOf(n to 7), names(j.titles)); assertEquals(0, j.besides.size)
        assertEquals(listOf(null, null, 2, 3, 4, 2, 3), j.titles[0].at.map { it.season }); assertEquals(2, j.titles[0].sources.size); assertEquals(2023, j.titles[0].title.year)
        // The show comes after its seasons: in their place. No show at all: its seasons are one; one alone says which it is.
        val late = joinTitles(listOf(got(src("K"), t("Squid Game Season 3", "K", 2025), t("Squid Game Season 2", "K", 2024)), got(src("L"), t("Squid Game", "L", 2021, "TvSeries"))), "squid game", null)
        assertEquals(listOf("Squid Game" to 3), names(late.titles)); assertEquals(2021, late.titles[0].title.year)
        val only = joinTitles(listOf(got(src("K"), t("The Challenge - Season 1", "K", type = "AsianDrama"), t("The Challenge - Season 2", "K", type = "AsianDrama"), t("The Challenge Two Season 2", "K"))), "the challenge", null)
        assertEquals(listOf("The Challenge" to 2, "The Challenge Two Season 2" to 1), names(only.titles))
        // Films keep their numbers; a season looked for is itself; a show begun after it isn't its show; AniList has seasons of its own.
        assertEquals(2, joinTitles(listOf(got(src("A"), t("Open", "A", type = "Movie"), t("Open Season 2", "A", type = "Movie"))), "open", null).titles.size)
        assertEquals(2, joinTitles(listOf(got(null, show), got(one, t("$n Season 3", "All-in-one", 2025))), "$n season 3", null).let { it.titles.size + it.besides.size })
        assertEquals(2, joinTitles(listOf(got(null, t("Fargo", TMDB, 2014, "TvSeries")), got(one, t("Fargo Season 2", "All-in-one", 1999))), "fargo", null).titles.size)
        val titan = joinTitles(listOf(got(null, t("Attack on Titan", ANILIST, 2013, "Anime"), t("Attack on Titan Season 2", ANILIST, 2017, "Anime")), got(src("A"), t("Attack on Titan 2nd Season", "A", 2017, "Anime"), t("Attack on Titan Season 3", "A", 2018, "Anime"))), "attack on titan", null)
        assertEquals(listOf("Attack on Titan" to 2, "Attack on Titan Season 2" to 2), names(titan.titles))
        for ((x, want) in listOf("Dark Season 2" to 2, "Dark (Season 02)" to 2, "Dark S3" to 3, "Dark 2nd Season" to 2, "Dark Second Season" to 2, "Dark - Season 1 Hindi Dubbed" to 1, "Dark Temporada 2" to 2, "Dark 2ª Temporada" to 2, "Dark Saison 2" to 2, "Dark Staffel 2" to 2,
            "Dark 2. Sezon" to 2, "Dark 2 сезон" to 2, "Dark 시즌2" to 2, "Dark シーズン2" to 2, "Dark 第2期" to 2, "Dark第十二季" to 12, "Dark ซีซั่น 2" to 2, "Dark Musim 2" to 2, "Dark Mùa 2" to 2, "Dark الموسم الثاني" to 2, "Dark الموسم 3" to 3, "Dark सीज़न 2" to 2, "Dark சீசன் 2" to 2, "Dark Season 1-3" to 0, "Dark S01-S03 Complete" to 0))
            assertEquals("Dark" to want, seasonOf(x), x)
        for (x in listOf("Season 2", "Dark", "Open Season", "Dune Part 2", "Making Season 2: The Film", "Phim Phần 2", "Class of 2")) assertNull(seasonOf(x), x)
    }
    /** "The Mentalist" (Discord, anandver, 1.5.1): with a Mentalist of 2023 there too, five sources that told no year were a second card, and each season one of its own. */
    @Test fun mentalist() {
        val m = t("The Mentalist", TMDB, 2008, "TvSeries"); val other = t("Mentalist", TMDB, 2023, "TvSeries", "o")
        val yearless = listOf("A", "B", "C").map { got(src(it), t("The Mentalist", it, type = "TvSeries")) }
        val seasons = got(src("S"), *listOf("The Mentalist - Season 7", "The Mentalist: Season Four", "The Mentalist: The Complete Third Season", "The Mentalist (Season 1)").map { t(it, "S", type = "TvSeries") }.toTypedArray())
        val later = got(src("L"), t("The Mentalist Season 7", "L", 2014, "TvSeries"), t("Mentalistes : dans la tête des stars", "L"), t("The Mentalists", "L"))
        val whole = listOf(got(null, m, other), got(src("D"), t("The Mentalist", "D", 2008, "TvSeries"))) + yearless + seasons + later
        val want = mapOf("The Mentalist" to 10, "Mentalist" to 1, "Mentalistes : dans la tête des stars" to 1, "The Mentalists" to 1)
        // Whoever answers first.
        for (l in listOf(whole, whole.reversed(), yearless + whole, listOf(seasons) + whole, listOf(yearless[0], got(src("M"), t("Mentalist", "M", 2023, "TvSeries"))) + whole))
            assertEquals(want.mapValues { (n, c) -> if (n == "Mentalist" && l.any { it.source?.name == "M" }) c + 1 else c }, names(joinTitles(l, "the mentalist", null).titles).toMap(), l.joinToString { it.source?.name ?: "Explore" })
        assertEquals(4, joinTitles(whole.reversed(), "the mentalist", null).titles.size)
        // Written without The, it is still that title where there is no other.
        assertEquals(listOf("The Mentalist" to 2), names(joinTitles(listOf(got(null, m), got(src("A"), t("Mentalist", "A"))), "mentalist", null).titles))
        // A source that has its year wrong makes no second title for those that tell none, whoever comes first.
        val wrong = got(src("W"), t("The Mentalist", "W", 2011, "TvSeries"))
        for (l in listOf(whole + wrong, listOf(whole[0], wrong) + whole.drop(1), listOf(wrong) + whole, yearless + wrong + whole)) assertEquals(listOf(1, 1, 1, 1, 10), joinTitles(l, "the mentalist", null).titles.map { it.at.size }.sorted())
        // Two of the very same name: what tells no year is neither, once, its seasons with it.
        val two = joinTitles(listOf(got(null, m, t("The Mentalist", TMDB, 2023, "TvSeries", "o"))) + yearless + seasons, "the mentalist", null); assertEquals(listOf(1, 1, 7), two.titles.map { it.at.size })
        val before = joinTitles(listOf(got(null, m, t("The Mentalist", TMDB, 2023, "TvSeries", "o")), seasons) + yearless, "the mentalist", null); assertEquals(listOf(1, 1, 7), before.titles.map { it.at.size })
        for ((x, n) in listOf("Dark Season Two" to 2, "Dark: The Complete Second Season" to 2, "Dark Complete Season 2" to 2)) assertEquals("Dark" to n, seasonOf(x), x)
    }
    /** "hail Mary" (Telegram 3515): the film of 2026 again at the end, twice. TMDB has a The Hail Mary of 2026 too, and ten more so named. */
    @Test fun hailMary() {
        fun m(name: String, year: Int?, id: String) = t(name, TMDB, year, "Movie", id)
        val hail = m("Hail Mary", 2026, "1"); val the = m("The Hail Mary", 2026, "2"); val godard = m("Hail Mary", 1985, "3")
        val explore = got(null, hail, godard, m("Hail Mary", 2011, "4"), the, m("Hail Mary", 2025, "5"), m("Hail Mary", null, "6"), m("The Hail Mary", 2021, "7"))
        val views = mapOf(hail.key to 16.3, godard.key to 1.7, the.key to 1.5)
        val dated = got(src("S"), t("Hail Mary (2026)", "S", 2026)); val bare = got(src("C"), t("Hail Mary", "C", type = "Movie")); val other = got(src("T"), t("The Hail Mary", "T", 2026, "Movie"))
        fun at(l: List<SearchAnswer>, views: Map<String, Double>) = joinTitles(l, "hail mary", null, popular = { views[it.key] }).titles.associate { it.title.key to it.at.mapNotNull { a -> a.source?.name }.sorted() }
        for (l in listOf(listOf(explore, dated, bare, other), listOf(explore, other, bare, dated), listOf(dated, other, explore, bare), listOf(other, explore, dated, bare))) {
            val j = at(l, views); assertEquals(7, j.size); assertEquals(listOf("C", "S"), j[hail.key]); assertEquals(listOf("T"), j[the.key])
        }
        // Written with The and told no year, it isn't the better known one without.
        assertTrue("U" !in at(listOf(explore, got(src("U"), t("The Hail Mary", "U", type = "Movie"))), views)[hail.key].orEmpty())
        // None of them far better known: neither for sure, as before.
        val even = at(listOf(explore, dated, bare), views + (godard.key to 9.0)); assertEquals(8, even.size); assertEquals(listOf("S"), even[hail.key])
    }
    /** A channel isn't a show, whatever its source calls it. */
    @Test fun channelsApart() {
        assertTrue(channelOf(t("📺 24/7 The Mentalist", "P", type = "TvSeries"), "the mentalist")); assertTrue(channelOf(t("ESPN", "P", type = "Live"), "espn"))
        assertTrue(!channelOf(t("24/7 Mayweather", "P", 2007, "TvSeries"), "mayweather")); assertTrue(!channelOf(t("24/7 Heaven", "P"), "24/7 heaven")); assertTrue(!channelOf(t("24/7", "P"), "24")); assertTrue(!channelOf(t("The Mentalist", "P"), "the mentalist"))
        assertTrue(!searchFits(t("ESPN", "P", type = "Live"), "tv", null, null)); assertTrue(searchFits(t("ESPN", "P", type = "Live"), null, null, null))
    }
    /** "फास्ट एंड फ्यूरियस" (the owner's iPhone, 2026-12-26): TMDB has two films by it, F9 first, and all were asked for "F9". */
    @Test fun oneOfASeries() {
        val f = listOf("F9" to listOf("फ़ास्ट एंड फ्यूरियस 9: द फास्ट सागा"), "The Fast and the Furious" to listOf("दि फास्ट एंड द फ्यूरियस")); val q = "फास्ट एंड फ्यूरियस"
        assertTrue(oneOfMany(q, englishName(q, f)!!, f)); assertEquals("The Fast and the Furious", seriesName("The Fast and the Furious Collection"))
        // Called just so, or what several begin with, it is what was meant.
        assertTrue(!oneOfMany("기생충", "Parasite", listOf("Parasite" to listOf("기생충"), "Parasite Eve" to listOf("기생충 이브"))))
        assertTrue(!oneOfMany("हैरी पॉटर", "Harry Potter", listOf("Harry Potter" to listOf("x"), "Harry Potter and the Order of the Phoenix" to listOf("हैरी पॉटर और मायापंछी का समूह"))))
        assertTrue(oneOfMany("हैरी पॉटर", "Harry Potter and the Order of the Phoenix", listOf("Harry Potter and the Order of the Phoenix" to listOf("हैरी पॉटर और मायापंछी का समूह"))))
        assertEquals("Harry Potter", seriesName("Harry Potter Collection")); assertNull(seriesName("Collection"))
    }
    /** Every language, not English and Chinese alone: its letters, its accents, and what its sites write about a name. */
    @Test fun everyLanguage() {
        val film = t("Harry Potter and the Goblet of Fire", TMDB, 2005, "Movie")
        val own = listOf("해리 포터와 불의 잔", "ハリー・ポッターと炎のゴブレット", "แฮร์รี่ พอตเตอร์กับถ้วยอัคนี", "Harry Potter và Chiếc cốc lửa", "Гарри Поттер и Кубок огня", "هاري بوتر وكأس النار", "Harry Potter ve Ateş Kadehi",
            "Harry Potter y el cáliz de fuego", "Harry Potter e o Cálice de Fogo", "Harry Potter und der Feuerkelch", "हैरी पॉटर और आग का प्याला", "ஹாரி பாட்டர் அண்ட் தி கோப்லெட் ஆஃப் பயர்", "ဟယ်ရီပေါ်တာနှင့် မီးဖလား", "הארי פוטר וגביע האש")
        val asSitesDo = listOf("해리포터와 불의 잔 (더빙)", "ハリー・ポッターと炎のゴブレット 吹替版", "แฮร์รี่ พอตเตอร์กับถ้วยอัคนี พากย์ไทย", "Phim Harry Potter Và Chiếc Cốc Lửa Vietsub", "Гарри Поттер и кубок огня (2005) смотреть онлайн", "مشاهدة فيلم هارى بوتر وكأس النار 2005 مترجم", "Harry Potter ve Ates Kadehi izle",
            "Harry Potter y el caliz de fuego Latino", "Harry Potter e o Cálice de Fogo Dublado", "Harry Potter und der Feuerkelch", "हैरी पॉटर और आग का प्याला (2005)", "ஹாரி பாட்டர் அண்ட் தி கோப்லெட் ஆஃப் பயர்", "ဟယ်ရီပေါ်တာနှင့် မီးဖလား", "הארי פוטר וגביע האש")
        val j = joinTitles(listOf(got(null, film)) + asSitesDo.mapIndexed { i, n -> got(src("S$i"), t(n, "S$i")) }, "harry potter", null, { own })
        assertEquals(listOf(film.name to asSitesDo.size + 1), names(j.titles)); assertEquals(0, j.besides.size)
        // Typed in each, the title is one of what was looked for.
        for (q in listOf("해리 포터", "ハリー・ポッター", "แฮร์รี่ พอตเตอร์", "Гарри Поттер", "هاري بوتر", "हैरी पॉटर", "ஹாரி பாட்டர்", "ဟယ်ရီပေါ်တာ", "caliz de fuego", "cálice de fogo", "feuerkelch"))
            assertEquals(q to 1, q to joinTitles(listOf(got(null, film), got(src("X"), t("Another", "X"))), q, null, { own }).titles.size)
        assertTrue(joinName("दिल") != joinName("दाल")); assertEquals(joinName("Amélie"), joinName("Amelie")); assertEquals("Phim", releaseName("Phim").first)
        // Words in our letters that aren't English find the English name; English ones need none.
        val rings = listOf("The Lord of the Rings: The Fellowship of the Ring" to emptyList<String>(), "The Lord of the Rings: The Two Towers" to emptyList(), "The Lord of the Rings" to emptyList())
        assertEquals("The Lord of the Rings", englishOfOurs("El señor de los anillos", rings, true)); assertEquals("The Lord of the Rings", englishOfOurs("El señor de los anillos", listOf("El Señor de los Anillos" to listOf("El Señor de los Anillos")) + rings, true)); assertNull(englishOfOurs("lord of the rings", rings, true)); assertNull(englishOfOurs("el senor", rings, false))
        assertEquals("Attack on Titan", englishOfOurs("Shingeki no Kyojin", listOf("Attack on Titan" to listOf("Shingeki no Kyojin", "進撃の巨人")), false))
    }
    /** As more come, those shown keep their places and their names. */
    @Test fun nothingMoves() {
        val one = listOf(got(src("A"), t("Dune", "A", 2021), t("Dune: Part Two", "A", 2024)))
        val more = one + got(null, t("Dune", TMDB, 1984, "Movie"), t("Dune", TMDB, 2021, "Movie", "m2")) + got(src("B"), t("Dune: Part Two", "B", 2024), t("Dune: Prophecy", "B", 2024))
        val a = joinTitles(one, "dune", null).titles; val b = joinTitles(more, "dune", null).titles
        assertEquals(a.map { it.title.name }, b.take(a.size).map { it.title.name }); assertEquals(4, b.size); assertEquals(2, b[0].at.size)
    }
    @Test fun leftOut() {
        val j = joinTitles(listOf(got(src("A"), t("Dune", "A", 2021, "Movie"), t("Dune Show", "A", 2021, "TvSeries"))), "dune", null, keeps = { x, _ -> x.type == "Movie" })
        assertEquals(1, j.titles.size); assertEquals(1, j.aside)
    }
    @Test fun inEnglish() {
        val hp = listOf("Harry Potter and the Philosopher's Stone" to listOf("哈利·波特与魔法石"), "Harry Potter and the Chamber of Secrets" to listOf("哈利·波特与密室"), "Creating the World of Harry Potter" to listOf("哈利·波特的魔法世界"), "Harry Potter and the Goblet of Fire" to listOf("哈利·波特与火焰杯"))
        assertEquals("Harry Potter", englishName("哈利波特", hp))
        assertEquals("Parasite", englishName("기생충", listOf("Parasite" to listOf("기생충"), "Parasite Eve" to listOf("기생충 이브"))))
        assertNull(englishName("แฮร์รี่", emptyList()))
    }
    @Test fun asked() {
        assertEquals(listOf("harry potter"), waysFor("en", "harry potter", null))
        assertEquals(listOf("Harry Potter", "哈利波特"), waysFor("en", "哈利波特", "Harry Potter"))
        assertEquals(listOf("哈利波特", "Harry Potter"), waysFor("zh", "哈利波特", "Harry Potter"))
        assertEquals(listOf("แฮร์รี่ พอตเตอร์", "Harry Potter"), waysFor("th", "แฮร์รี่ พอตเตอร์", "Harry Potter"))
        assertEquals(listOf("Harry Potter", "แฮร์รี่ พอตเตอร์"), waysFor(null, "แฮร์รี่ พอตเตอร์", "Harry Potter"))
    }
    @Test fun order() {
        val l = listOf("a", "b", "c", "d", "e").map { src(it) }; fun id(x: String) = "P/$x"
        assertEquals(listOf("d", "c", "b", "e", "a"), bestFirst(l, id("d"), mapOf(id("c") to 3), mapOf(id("b") to .9, id("a") to .1), { if (it == id("a")) 9000 else 0 }).map { it.name })
        assertEquals(l, bestFirst(l, null, emptyMap(), emptyMap()) { 0 }, "alike: their own order")
    }

    // ---- who is asked, and when: on one thread, as the app's.
    private inner class Bench(val slowMs: Long = 200, best: Int = 10, rest: Int = 8, var on: Boolean = true, val inside: Int = Int.MAX_VALUE, val how: suspend (Source, String) -> Pager?) {
        val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher(); val s = CoroutineScope(thread + SupervisorJob())
        val asked = ArrayList<String>(); var now = 0; var most = 0; val times = ArrayList<Pair<String, Boolean>>(); var clock: Long? = null; @Volatile var room = true
        val f = TitleFinder(s, { clock ?: System.currentTimeMillis() }, best, rest, 20, slowMs, 2_000, 6, { on }, inside, { room }, { inside < 99 && it.plugin == "E" }, { x, ms -> times += x.name to (ms != null) }) { x, q ->
            asked += "${x.name}:$q"; now++; most = maxOf(most, now); try { how(x, q) } finally { now-- } }
        fun <T> on(b: suspend TitleFinder.() -> T): T = runBlocking { withContext(thread) { f.b() } }
        fun until(what: String, ms: Long = 5_000, b: TitleFinder.() -> Boolean) = runBlocking { try { withTimeout(ms) { while (!withContext(thread) { f.b() }) delay(10) } } catch (_: TimeoutCancellationException) { fail("never: $what") } }
        fun close() { s.cancel(); thread.close() }
    }
    private val twenty = (1..20).map { src("s$it") }
    private fun one(s: Source) = page(t("Dune", s.id, 2021))
    private fun bench(slowMs: Long = 200, best: Int = 10, rest: Int = 8, on: Boolean = true, inside: Int = Int.MAX_VALUE, how: suspend (Source, String) -> Pager?, then: Bench.() -> Unit) { val b = Bench(slowMs, best, rest, on, inside, how); try { b.then() } finally { b.close() } }

    /** A phone or computer: the best ten at one moment, then the others by themselves. */
    @Test fun bestThenAll() = bench(how = { s, _ -> delay(60); one(s) }) {
        on { find("dune", "x", twenty.take(10), twenty.drop(10)) }; Thread.sleep(30); assertEquals(10, on { asked.size }, "all the best at once")
        until("all asked") { run!!.answered == 20 && !run!!.busy }; assertEquals(20, asked.size); assertEquals(10, most); assertEquals(20, on { run!!.arrivals.size }); assertEquals((1..10).map { "s$it:dune" }.toSet(), asked.take(10).toSet())
    }
    /** One of the best that is slow holds none of the others up; nor does an empty answer the first titles. */
    @Test fun othersDontWait() = bench(slowMs = 3_000, how = { s, _ -> when (s.name) { "s1" -> { delay(1_200); one(s) }; "s2" -> null; else -> { delay(20); one(s) } } }) {
        val began = System.currentTimeMillis(); on { find("dune", "x", twenty.take(10), twenty.drop(10)) }
        until("all but the slow") { run!!.arrivals.size == 18 }; assertTrue(System.currentTimeMillis() - began < 1_000, "waited for the slow one"); until("done") { !run!!.busy }
    }
    /** A TV: the others only as the end is come to; at once where the best have nothing. */
    @Test fun waitsOnTv() = bench(best = 4, rest = 2, on = false, how = { s, _ -> delay(10); one(s) }) {
        on { find("dune", "x", twenty.take(10), twenty.drop(10)) }; until("waiting") { run!!.waiting && !run!!.busy }; assertEquals(10, asked.size); assertTrue(most <= 4)
        Thread.sleep(150); assertEquals(10, asked.size); on { more() }; until("others") { run!!.answered == 20 && !run!!.busy }; assertEquals(20, asked.size)
    }
    /** An iPhone: those in its engine a few at a time, and the rest of them only as the end is come to; the others by themselves; none where it has no room. */
    @Test fun fewInTheEngine() { var now = 0; var most = 0; val e = (1..30).map { src("e$it").copy(plugin = "E") }
        bench(inside = 4, how = { s, _ -> if (s.plugin == "E") { now++; most = maxOf(most, now); try { delay(30) } finally { now-- } }; one(s) }) {
            on { find("dune", "x", e.take(8) + twenty.take(2), e.drop(8) + twenty.drop(2)) }; until("the light and the best") { run!!.waiting && !run!!.busy }
            assertEquals(8, asked.count { it[0] == 'e' }); assertEquals(20, asked.count { it[0] == 's' }); assertEquals(4, most)
            on { more() }; until("a step more") { run!!.waiting && !run!!.busy }; assertEquals(8 + TitleFinder.ENGINE_STEP, asked.count { it[0] == 'e' }); assertEquals(4, most)
            room = false; on { more() }; Thread.sleep(300); assertEquals(20, asked.count { it[0] == 'e' }, "asked without room"); room = true; until("room again", 6_000) { run!!.answered == 50 && !run!!.busy }
        } }
    @Test fun othersWhereBestHaveNone() = bench(on = false, how = { s, _ -> if (s.name == "s15") one(s) else null }) {
        on { find("dune", "x", twenty.take(10), twenty.drop(10)) }; until("found") { run!!.answered == 20 && !run!!.busy }; assertEquals(1, on { run!!.arrivals.size })
    }
    /** One that hangs gives its place up soon, and what it answers in the end still comes. */
    @Test fun slowGivesWay() = bench(slowMs = 100, best = 2, rest = 2, how = { s, _ -> if (s.name in setOf("s1", "s2")) delay(900); one(s) }) {
        val began = System.currentTimeMillis(); on { find("dune", "x", twenty.take(6), emptyList()) }
        until("the quick ones") { run!!.arrivals.size >= 4 }; assertTrue(System.currentTimeMillis() - began < 800, "held by the slow")
        until("the slow too") { run!!.arrivals.size == 6 && !run!!.busy }
    }
    /** A title opened: nothing more is asked; back again, only those without an answer. */
    @Test fun stopsAndGoesOn() = bench(best = 3, how = { s, _ -> delay(if (s.name == "s1") 1 else 300); one(s) }) {
        on { find("dune", "x", twenty.take(6), emptyList()) }; until("the first") { run!!.arrivals.isNotEmpty() }; on { pause() }
        val had = asked.size; Thread.sleep(500); assertEquals(had, asked.size); assertFalse(on { run!!.busy })
        on { go() }; until("all") { run!!.answered == 6 && !run!!.busy }; assertEquals(6, on { run!!.arrivals.size }); assertEquals(1, asked.count { it == "s1:dune" })
        assertTrue(times.none { !it.second }, "one stopped isn't one that failed")
    }
    /** The same words again: as it was, nobody asked; after ten minutes, anew. */
    @Test fun keptAWhile() = bench(how = { s, _ -> one(s) }) {
        clock = 1; on { find("dune", "x", twenty.take(3), emptyList()) }; until("done") { run!!.answered == 3 && !run!!.busy }; on { find("alien", "x", twenty.take(3), emptyList()) }; until("done") { run!!.answered == 3 && !run!!.busy }
        on { find("Dune ", "x", twenty.take(3), emptyList()) }; assertEquals(3, on { run!!.arrivals.size }); assertEquals(6, asked.size)
        clock = TitleFinder.KEEP_MS + 5; on { find("dune", "x", twenty.take(3), emptyList()) }; until("again") { asked.size == 9 }
    }
    @Test fun failedAndSkipped() = bench(how = { s, _ -> if (s.name == "s2") error("HTTP 500") else one(s) }) {
        on { find("dune", "x", twenty.take(3), emptyList(), skipped = twenty.drop(18)) }; until("done") { run!!.answered == 3 && !run!!.busy }
        assertEquals(1, on { run!!.failed }); assertEquals(listOf("s2"), times.filter { !it.second }.map { it.first }); assertEquals(3, asked.size)
        on { askSkipped() }; until("those too") { run!!.answered == 5 && !run!!.busy }; assertTrue(on { run!!.skipped.isEmpty() }); assertEquals(5, on { run!!.total })
    }
    /** Typed in another language: its English name first, looked for again where that was cut short. */
    @Test fun englishFirst() = bench(how = { s, q -> if (q == "Harry Potter") one(s) else null }) {
        var looked = 0; val zh = src("zh", "zh")
        on { find("哈利波特", "x", listOf(src("en"), zh), emptyList(), english = { looked++; delay(150); "Harry Potter" }) }; Thread.sleep(50); on { pause() }; assertEquals(0, asked.size)
        on { go() }; until("done") { run!!.answered == 2 && !run!!.busy }; assertEquals(2, looked); assertEquals(setOf("en:Harry Potter", "zh:哈利波特", "zh:Harry Potter"), asked.toSet()); assertEquals("Harry Potter", on { run!!.english })
    }
    /** Explore's titles are first where they come soon, and don't hold the others for long. */
    @Test fun exploreLeads() = bench(how = { s, _ -> one(s) }) {
        on { find("dune", "x", twenty.take(3), emptyList(), explores = true) }; Thread.sleep(100); assertEquals(0, on { run!!.arrivals.size })
        on { explored(run!!, page(t("Dune", TMDB, 2021))) }; until("all") { run!!.arrivals.size == 4 && !run!!.busy }; assertNull(on { run!!.arrivals.first().source })
        on { find("alien", "x", twenty.take(3), emptyList(), explores = true) }; until("without it", 2_500) { run!!.arrivals.size == 3 && !run!!.busy }
        on { explored(run!!, page(t("Alien", TMDB, 1979))) }; assertNull(on { run!!.arrivals.last().source }, "what shows moved")
    }
    /** What Explore has by the English name comes right after what it had by the words typed, each title once; other filters begin both again. */
    @Test fun exploreByTheEnglishNameToo() = bench(how = { s, _ -> one(s) }) {
        val f9 = t("F9", TMDB, 2021); fun named() = on { joinTitles(run!!.arrivals, run!!.query, "The Fast and the Furious").titles.map { it.title.name } }
        on { find("dune", "x", twenty.take(3), emptyList(), explores = true); explored(run!!, page(f9)) }; until("all") { run!!.arrivals.size == 4 && !run!!.busy }
        on { exploredToo(run!!, page(t("Fast X", TMDB, 2023), f9)) }; assertEquals(listOf(true, true, false, false, false), on { run!!.arrivals.map { it.source == null } })
        assertEquals(listOf("F9", "Fast X"), named().take(2)); assertEquals(1, named().count { it == "F9" })
        on { explored(run!!, page(f9)) }; assertEquals(4, on { run!!.arrivals.size }); assertNull(on { run!!.exploreToo })
    }
}
