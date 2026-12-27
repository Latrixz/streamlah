package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** What filters alone find: which rows of sources say a filter, and what add-ons' catalogs can be asked. */
class FindByFiltersTest {
    @Test fun oneAlone() {
        assertEquals(Seek(genre = "Comedy"), oneFilter(Seek(genre = "Comedy"))); assertEquals(Seek(language = "ko"), oneFilter(Seek(language = "ko"))); assertEquals(Seek(country = "KR"), oneFilter(Seek(country = "KR")))
        assertNull(oneFilter(Seek())); assertNull(oneFilter(Seek(year = 2024))); assertNull(oneFilter(Seek(genre = "Comedy", language = "ko"))); assertNull(oneFilter(Seek(genre = "Comedy", year = 2024)))
    }
    @Test fun rowsThatSayIt() {
        val ko = Seek(language = "ko"); val kr = Seek(country = "KR")
        for (r in listOf("Korean Dramas", "Popular Korean Movies", "K-Drama", "🇰🇷 Korean")) { assertTrue(rowSays(r, ko), r); assertTrue(rowSays(r, kr), r) }
        for (r in listOf("Korean and Japanese", "Hindi Dubbed", "Korean (Hindi Dub)", "Latest", "Chinese Dramas", "Trending")) assertFalse(rowSays(r, ko), r)
        assertTrue(rowSays("Donghua", Seek(language = "zh"))); assertTrue(rowSays("Bollywood", Seek(country = "IN"))); assertFalse(rowSays("Ukrainian", Seek(country = "GB")))
        assertTrue(rowSays("Romance", Seek(genre = "Romance"))); assertTrue(rowSays("Action & Adventure", Seek(genre = "Action"))); assertTrue(rowSays("Sci-Fi Movies", Seek(genre = "Sci-Fi")))
        assertFalse(rowSays("Romantic Comedy", Seek(genre = "Comedy"))); assertFalse(rowSays("Korean Drama", Seek(genre = "Drama"))); assertTrue(rowSays("Drama", Seek(genre = "Drama"))); assertFalse(rowSays("Western", Seek(genre = "Western")))
    }
    @Test fun cards() {
        for (w in Exploring.entries) for (k in if (w == Exploring.Films) listOf(null, "movie", "tv") else listOf(null)) {
            val l = genreCards(w, k); assertEquals(8, l.size, "$w $k: $l"); assertEquals(l.size, l.toSet().size)
            for (g in l) { assertTrue(if (w.tmdb) g in genres else g in animeGenres, "$w: $g"); assertNotSame(genreLook("none").icon, genreLook(g).icon, g) }
            if (k == "tv") for (g in l) assertTrue(genres.getValue(g).second != null || g in showTags, g)
        }
    }
    private val manifest = """{"catalogs":[
        {"type":"movie","id":"top","name":"Popular","extra":[{"name":"genre","options":["Action","Science Fiction"]},{"name":"skip"},{"name":"search"}]},
        {"type":"movie","id":"year","name":"New","extra":[{"name":"genre","isRequired":true,"options":["2026","2025"]}]},
        {"type":"movie","id":"old","name":"Old form","genres":["Comedy"],"extraSupported":["genre","skip"]},
        {"type":"movie","id":"find","name":"Find","extra":[{"name":"search","isRequired":true},{"name":"genre","options":["Action"]}]},
        {"type":"movie","id":"plain","name":"Plain"}]}"""
    @Test fun whatCatalogsAnswer() {
        val got = parseGenres(manifest); assertEquals(listOf("top", "year", "old"), got.map { it.first.id }); assertEquals(listOf("Comedy"), got[2].second)
        assertEquals(emptyList(), parseGenres("{")); assertEquals(emptyList(), parseGenres("{}"))
        assertEquals("Sci-Fi", askedAs("Science Fiction")); assertEquals("Sci-Fi", askedAs("Sci-Fi")); assertEquals("2025", askedAs("2025")); assertNull(askedAs("Top 250")); assertNull(askedAs("1080"))
        val row = AddonRow(Addon("https://a.example", "A"), got[0].first, "k")
        assertEquals("Science Fiction", row.asking(got[0].second, "Sci-Fi")!!.genre); assertNull(row.asking(got[0].second, "Comedy")); assertNotEquals(row.key, row.asking(got[0].second, "Action")!!.key)
        var now: String? = "Action"; val groups = addonFilters(listOf("Action", "Comedy", "2025", "2026"), now) { now = it }
        assertEquals(2, groups.size); assertEquals(listOf("2026", "2025"), groups[1].choices.drop(1).map { it.first }); assertEquals(1, groups[0].chosen); assertEquals(0, groups[1].chosen)
        groups[1].choices[1].second(); assertEquals("2026", now); groups[0].choices[0].second(); assertNull(now); assertEquals(1, addonFilters(listOf("Action"), null) {}.size)
    }
    /** TMDB's, AniList's and Cinemeta's own answers: FIND_LIVE=1 (the key as the app is built with). */
    @Test fun live() { if (System.getenv("FIND_LIVE") == null) return; runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val dir = File("/tmp/find-live").apply { deleteRecursively(); mkdirs() }
        val store = Store(DesktopPlatform(dir, dir, scope), scope); store.start().join(); val x = store.explore
        suspend fun say(name: String, what: Exploring, seek: Seek, kind: String?, order: FindOrder) {
            val at = System.currentTimeMillis(); val p = x.browse(what, seek, kind, order); val n = p.items.size; p.next(); withTimeoutOrNull(15_000) { while (p.more && p.items.size == n) delay(50) }
            println("$name · $order: $n then ${p.items.size} in ${System.currentTimeMillis() - at} ms: ${p.items.take(6).map { "${it.name} (${it.year}, ${it.type})" }}")
            assertTrue(n > 0, name); assertEquals(p.items.size, p.items.distinctBy { it.key }.size, "$name: one twice")
        }
        if (x.hasKey) for (o in FindOrder.entries) { say("Comedy", Exploring.Films, Seek(genre = "Comedy"), null, o); say("Korean romance shows of 2024", Exploring.Films, Seek(genre = "Romance", language = "ko", year = 2024), "tv", o); say("Singapore films", Exploring.Films, Seek(country = "SG"), "movie", o); say("Short dramas", Exploring.Shorts, Seek(language = "zh"), null, o) } else println("no TMDB key")
        for (o in FindOrder.entries) { say("Anime horror", Exploring.Anime, Seek(genre = "Horror"), null, o); say("Manga", Exploring.Manga, Seek(genre = "Romance"), null, o) }
        for (w in listOf(Exploring.Films, Exploring.Shorts, Exploring.Anime, Exploring.Manga, Exploring.Novels)) { x.genrePictures.load(w); println("$w cards: " + x.genrePictures.of(w).mapValues { it.value.size }) }
        scope.cancel()
    } }
}
