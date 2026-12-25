package com.streamlah

import kotlin.test.*

/** Which category a source and a title belong to, as the sources say and as the person changes it. */
class MediaTest {
    private val drama = Source("Kisskh", "x", types = listOf("AsianDrama", "Anime"))
    private val anime = Source("HiAnime", "x", types = listOf("Anime", "AnimeMovie"))
    private val films = Source("SuperStream", "x", types = listOf("Movie", "TvSeries"))
    private val untold = Source("Plain", "x")
    private val manga = Source("MangaDex", "x", manga = "123", types = listOf("Manga"))
    private val aniyomi = Source("AnimePahe", "x", manga = "456", anime = true)
    private val novel = Source("NovelBin", "x", novel = true)
    private val all = listOf(drama, anime, films, untold, manga, aniyomi, novel)

    @Test fun byWhatTheySay() {
        assertEquals(setOf(Media.Films, Media.Anime), drama.mediaDefault())
        assertEquals(setOf(Media.Anime), anime.mediaDefault()); assertEquals(setOf(Media.Films), films.mediaDefault()); assertEquals(setOf(Media.Films), untold.mediaDefault())
        assertEquals(setOf(Media.Manga), manga.mediaDefault()); assertEquals(setOf(Media.Anime), aniyomi.mediaDefault()); assertEquals(setOf(Media.Novels), novel.mediaDefault())
        val p = Prefs()
        assertEquals(listOf(drama, films, untold), p.sourcesIn(all, Media.Films)); assertEquals(listOf(drama, anime, aniyomi), p.sourcesIn(all, Media.Anime))
        assertEquals(listOf(manga), p.sourcesIn(all, Media.Manga)); assertEquals(listOf(novel), p.sourcesIn(all, Media.Novels)); assertEquals(emptyList(), p.sourcesIn(all, Media.Music))
    }

    /** Short dramas' sources go to Shorts by their names; any other video source can be shown there too, and its titles are Shorts' where it is only there. */
    @Test fun shorts() {
        val reels = Source("ReelShort", "x", types = listOf("TvSeries")); val box = Source("DramaBox", "y"); val duanju = Source("短剧", "z")
        for (s in listOf(reels, box, duanju)) assertEquals(setOf(Media.Shorts), s.mediaDefault(), s.name)
        assertEquals(listOf(reels, box), Prefs().sourcesIn(all + reels + box, Media.Shorts))
        assertTrue(Media.Shorts in drama.mediaCan()); assertFalse(Media.Shorts in manga.mediaCan()); assertFalse(Media.Shorts in novel.mediaCan())
        val p = Prefs().showIn(drama, Media.Shorts, true)
        assertEquals(listOf(drama), p.sourcesIn(all, Media.Shorts)); assertEquals(setOf(Media.Films, Media.Shorts, Media.Anime), p.mediaOf(drama))
        assertEquals(Media.Shorts, Prefs().mediaOfTitle(Title("Lucky Strike", "/l", reels.id), reels))
        assertEquals(Exploring.Shorts, Media.Shorts.exploring)
    }

    /** Audiobooks' sources go there by their names or CloudStream's kinds for sound; any video source can be shown there too.
     *  The category is offered only once a source is in it. */
    @Test fun audiobooks() {
        val golden = Source("GoldenAudiobooks", "x", types = listOf("Others")); val libri = Source("Librivox Audiobook", "y", types = listOf("Others"))
        val bay = Source("AudioBookBay", "z"); val pods = Source("Pods", "w", types = listOf("Podcast"))
        for (s in listOf(golden, libri, bay, pods)) assertEquals(setOf(Media.Audiobooks), s.mediaDefault(), s.name)
        assertEquals(setOf(Media.Films), Source("Audio Movies Hub", "v", types = listOf("Movie")).mediaDefault())
        assertTrue(Media.Audiobooks in films.mediaCan()); assertFalse(Media.Audiobooks in manga.mediaCan()); assertFalse(Media.Audiobooks in novel.mediaCan())
        val p = Prefs().showIn(untold, Media.Audiobooks, true).showIn(untold, Media.Films, false)
        assertEquals(listOf(untold, golden), p.sourcesIn(all + golden, Media.Audiobooks)); assertFalse(untold in p.sourcesIn(all, Media.Films))
        // GoldenAudiobook says its books are anime: from a source only in Audiobooks, they are books.
        assertEquals(Media.Audiobooks, Prefs().mediaOfTitle(Title("Becoming Sherlock", "/b", golden.id, type = "Anime"), golden))
        // Heard as books: a source only in Audiobooks always; one of videos also put there (CNCVerse Bridge, added from Audiobooks'
        // Add box: Demon Slayer from Movies came as a book) only while Audiobooks is the category in use.
        assertTrue(Prefs().heardAsBook(golden)); assertTrue(p.heardAsBook(untold)); assertFalse(Prefs().heardAsBook(films))
        val bridge = Source("CNCVerse Bridge · Main", "stremio", types = listOf("Movie", "Live"), addon = "https://b/u/p/")
        val both = Prefs().showIn(bridge, Media.Audiobooks, true)
        assertEquals(setOf(Media.Films, Media.Audiobooks), both.mediaOf(bridge))
        val here = Books.here
        try {
            Books.here = { true }
            assertFalse(both.copy(media = Media.Films).heardAsBook(bridge)); assertTrue(both.copy(media = Media.Audiobooks).heardAsBook(bridge))
            assertFalse(both.copy(media = Media.Audiobooks, categories = false).heardAsBook(bridge))
        } finally { Books.here = here }
        assertNull(Media.Audiobooks.exploring)
        val was = Books.here
        try {
            Books.here = { false }
            assertFalse(Media.Audiobooks in Prefs().mediaShown()); assertFalse(Media.Audiobooks in mediaChoices())
            assertEquals(Media.Films, Prefs(media = Media.Audiobooks).mediaNow)
            Books.here = { true }
            assertTrue(Media.Audiobooks in Prefs().mediaShown()); assertTrue(Media.Audiobooks in mediaChoices())
            assertEquals(Media.Audiobooks, Prefs(media = Media.Audiobooks).mediaNow)
        } finally { Books.here = was }
    }

    /** An extension of music (SimpMusic: CloudStream's Music and Others) is Music's, not a film's; moved to Movies, it is there. */
    @Test fun musicExtension() {
        val simp = Source("SimpMusic", "SimpMusic", types = listOf("Music", "Others"))
        assertTrue(simp.music); assertFalse(films.music); assertFalse(Source("Concerts", "c", types = listOf("Music"), manga = "1").music)
        assertEquals(setOf(Media.Music), simp.mediaDefault()); assertTrue(Prefs().musicOnly(simp))
        assertFalse(simp in Prefs().sourcesIn(all + simp, Media.Films)); assertTrue(Media.Music in simp.mediaCan()); assertFalse(Media.Music in films.mediaCan())
        val moved = Prefs().showIn(simp, Media.Films, true)
        assertTrue(simp in moved.sourcesIn(all + simp, Media.Films)); assertFalse(moved.musicOnly(simp))
        assertEquals(setOf(Media.Films), moved.showIn(simp, Media.Music, false).mediaOf(simp))
        assertEquals(Media.Music, Prefs().mediaOfTitle(Title("晴天", "https://music.youtube.com/watch?v=SJKoWAd5ySo", simp.id, type = "Music"), simp))
    }

    /** SimpMusic's cards and plots read as music: what a card is by its address and tags, a song's length and artist, a page's words. */
    @Test fun musicExtensionCards() {
        assertNull(CloudMusic.kindOf("https://music.youtube.com/watch?v=SJKoWAd5ySo"))
        assertEquals(MusicKind.Album, CloudMusic.kindOf("https://music.youtube.com/album/MPREb_WJwI6tiy8uO"))
        assertEquals(MusicKind.Artist, CloudMusic.kindOf("https://music.youtube.com/channel/UCL2MDNdwEtV6aYUgNjFQGZA"))
        assertEquals(MusicKind.Playlist, CloudMusic.kindOf("https://music.youtube.com/playlist?list=RDCLAK5uy_nDL8K"))
        assertEquals(MusicKind.Album, CloudMusic.kindOf("https://example.org/x/1", listOf("Music", "Album")))
        assertEquals(270_000L to "周杰倫", CloudMusic.facts("4 minutes, 30 seconds • 周杰倫 • 210M plays"))
        assertEquals(0L to "王菲", CloudMusic.facts("王菲 • 199K plays"))
        assertEquals(225_000L to "Ed Sheeran", CloudMusic.facts("3:45 • Ed Sheeran"))
        assertEquals(240_000L, CloudMusic.msOf("4 minutes")); assertEquals(3_780_000L, CloudMusic.msOf("1 hour, 3 minutes")); assertNull(CloudMusic.msOf("Jay Chou"))
        assertEquals("Slow-burning, mellow pop hits", CloudMusic.aboutOf("Playlist • 2026 • 49 songs • 3 hours, 8 minutes • Slow-burning, mellow pop hits"))
        assertEquals("Jay Chou is a Taiwanese singer", CloudMusic.aboutOf("3.44M subscribers • 16M monthly audience • Jay Chou is a Taiwanese singer"))
    }

    /** A source chosen (Discover's Open it) turns Home to a category it is in, where the one in use isn't one. */
    @Test fun chosen() {
        val p = Prefs()
        assertEquals(Media.Films, p.mediaFor(drama)); assertEquals(Media.Anime, p.mediaFor(anime)); assertEquals(Media.Manga, p.mediaFor(manga)); assertEquals(Media.Novels, p.mediaFor(novel))
        assertEquals(Media.Anime, p.copy(media = Media.Anime).mediaFor(drama))
        // Its category put away: Home stays where it is; without categories, there is one Home.
        assertEquals(Media.Films, p.copy(hiddenMedia = setOf(Media.Anime)).mediaFor(anime))
        assertEquals(Media.Films, p.copy(categories = false).mediaFor(manga))
    }

    @Test fun asThePersonSays() {
        // Kisskh out of Anime, SuperStream into it; what is as its own again is forgotten.
        var p = Prefs().showIn(drama, Media.Anime, false).showIn(films, Media.Anime, true)
        assertEquals(listOf(anime, films, aniyomi), p.sourcesIn(all, Media.Anime)); assertEquals(listOf(drama), p.hiddenIn(all, Media.Anime))
        p = p.showIn(drama, Media.Anime, true); assertFalse(drama.id in p.placed)
        // A manga's source can't be put among the videos.
        assertEquals(listOf(manga), Prefs().showIn(manga, Media.Films, true).sourcesIn(all, Media.Manga))
        assertFalse(manga in Prefs().showIn(manga, Media.Films, true).sourcesIn(all, Media.Films))
        // First where it was put first, the rest as they were.
        p = Prefs().toTop(aniyomi, Media.Anime).toTop(anime, Media.Anime)
        assertEquals(listOf(anime, aniyomi, drama), p.sourcesIn(all, Media.Anime))
        // Unpinned: back among the others; the last unpinned leaves nothing behind.
        p = p.offTop(anime, Media.Anime)
        assertEquals(listOf(aniyomi.id), p.mediaOrder["Anime"]); assertEquals(aniyomi, p.sourcesIn(all, Media.Anime).first())
        assertFalse("Anime" in p.offTop(aniyomi, Media.Anime).mediaOrder)
    }

    @Test fun titles() {
        val p = Prefs()
        fun t(type: String?, s: Source) = Title("A", "/a", s.id, type = type)
        assertEquals(Media.Anime, p.mediaOfTitle(t("TvSeries", anime), anime))
        assertEquals(Media.Films, p.mediaOfTitle(t("AsianDrama", drama), drama)); assertEquals(Media.Anime, p.mediaOfTitle(t("Anime", drama), drama))
        assertEquals(Media.Films, p.mediaOfTitle(t(null, drama), drama)); assertEquals(Media.Manga, p.mediaOfTitle(t(MangaParts.KIND, manga), manga))
        assertEquals(Media.Novels, p.mediaOfTitle(t(NovelParts.KIND, novel), novel)); assertEquals(Media.Films, p.mediaOfTitle(t("Movie", films), null))
        // Held aside only where a source has both.
        assertTrue(p.aside(t("Anime", drama), drama, Media.Films)); assertFalse(p.aside(t("AsianDrama", drama), drama, Media.Films))
        assertTrue(p.aside(t("AsianDrama", drama), drama, Media.Anime)); assertFalse(p.aside(t(null, drama), drama, Media.Anime))
        assertFalse(p.aside(t("TvSeries", anime), anime, Media.Anime))
    }

    /** IDLIX's anime are TvSeries tagged Animation: saved from the Anime category, they are kept as anime and go to Anime; from Movies, or Toy Story, a film's. */
    @Test fun savedAsAnimeByItsTags() {
        val idlix = Source("IDLIX", "x", types = listOf("Movie", "TvSeries", "Anime"))
        fun d(t: Title, vararg tags: String) = Details(t, null, null, tags.toList(), null, null, emptyList(), emptyList())
        val violet = Title("Violet Evergarden", "/tv/violet", idlix.id, type = "TvSeries")
        val inAnime = Prefs(media = Media.Anime); val inFilms = Prefs(media = Media.Films)
        assertEquals(Media.Films, inAnime.mediaOfTitleAlways(violet, idlix))
        val kept = inAnime.keptAs(violet, d(violet, "Drama", "Animation", "Fantasy"), idlix)
        assertEquals("Anime", kept.type); assertEquals(violet.key, kept.key); assertEquals(Media.Anime, inAnime.mediaOfTitleAlways(kept, idlix))
        val film = Title("Violet Evergarden: The Movie", "/movie/violet", idlix.id, type = "Movie")
        assertEquals("AnimeMovie", inAnime.keptAs(film, d(film, "Animation"), idlix).type)
        // Animation from Movies stays a film's; a tag saying anime is enough anywhere.
        assertSame(violet, inFilms.keptAs(violet, d(violet, "Animation"), idlix))
        assertEquals("Anime", inFilms.keptAs(violet, d(violet, "Anime"), idlix).type)
        // Nothing animated, a source in one category, or no page yet: as it was.
        assertSame(violet, inAnime.keptAs(violet, d(violet, "Drama"), idlix))
        assertSame(violet, inAnime.keptAs(violet, d(violet, "Animation"), films))
        assertSame(violet, inAnime.keptAs(violet, null, idlix))
    }

    /** AniList's light novels are novels, read on the novel extensions; its manga, manga. */
    @Test fun novelsExplored() {
        fun o(format: String) = kotlinx.serialization.json.Json.parseToJsonElement("{\"id\":1,\"type\":\"MANGA\",\"format\":\"$format\",\"title\":{\"english\":\"Spice & Wolf\"}}") as kotlinx.serialization.json.JsonObject
        assertEquals(NovelParts.KIND, animeTitle(o("NOVEL"))!!.type); assertEquals(MangaParts.KIND, animeTitle(o("MANGA"))!!.type)
        assertEquals(Exploring.Novels, Media.Novels.exploring); assertNull(Media.Music.exploring)
        assertEquals(Media.Novels, Prefs().mediaOfTitle(animeTitle(o("NOVEL"))!!, null))
    }

    @Test fun putAway() {
        assertEquals(Media.Films, Prefs(media = Media.Music, hiddenTabs = setOf(Tab.Music)).mediaNow)
        assertEquals(Media.Shorts, Prefs(media = Media.Films, hiddenMedia = setOf(Media.Films)).mediaNow)
        assertEquals(Media.Anime, Prefs(media = Media.Films, hiddenMedia = setOf(Media.Films, Media.Shorts)).mediaNow)
        assertEquals(listOf(Media.Films), Prefs(hiddenMedia = Media.entries.toSet()).mediaShown())
        assertFalse(Tab.Music in Prefs().tabs(true)); assertTrue(Tab.Home in Prefs().tabs(false))
    }

    /** Categories turned off: one Home, everything in it, nothing held aside, Music a tab again unless put away. */
    @Test fun withoutCategories() {
        val p = Prefs(categories = false, media = Media.Anime)
        assertEquals(Media.Films, p.mediaNow)
        fun t(type: String?, s: Source) = Title("A", "/a", s.id, type = type)
        assertEquals(Media.Films, p.mediaOfTitle(t("Anime", anime), anime)); assertEquals(Media.Films, p.mediaOfTitle(t(MangaParts.KIND, manga), manga))
        assertEquals(Media.Manga, p.mediaOfTitleAlways(t(MangaParts.KIND, manga), manga))
        assertFalse(p.aside(t("Anime", drama), drama, Media.Films))
        assertTrue(Tab.Music in p.tabs(true)); assertFalse(Tab.Music in p.copy(hiddenMedia = setOf(Media.Music)).tabs(true))
        assertFalse(Tab.Music in p.copy(hiddenTabs = setOf(Tab.Music)).tabs(false))
        // Turned on again, the category chosen before comes back.
        assertEquals(Media.Anime, p.copy(categories = true).mediaNow)
    }
}
