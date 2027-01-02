package com.streamlah

import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The library's update (LibraryUpdate.kt): new chapters found against what was had, unread counts, and the library's order and narrowing. */
class LibraryUpdateTest {
    private fun ch(n: Int) = Episode("Chapter $n", null, n, "c$n", null, null, null)
    private fun details(vararg n: Int, status: String? = null) = Details(Title("Solo", "/s", "m/Asura", type = MangaParts.KIND), null, null, emptyList(), null, null, n.map(::ch), emptyList(), status = status)

    /** Nothing is new the first time; then the chapters not there before, and when; a source that renamed them all says none. */
    @Test fun newChapters() {
        val (first, none) = shelvedAfter(null, details(1, 2, 3), 100)
        assertTrue(none.isEmpty()); assertEquals(listOf("1:1", "1:2", "1:3"), first.ids); assertEquals(0, first.newAt)
        val (second, fresh) = shelvedAfter(first, details(1, 2, 3, 4, 5), 200)
        assertEquals(listOf(4, 5), fresh.map { it.number }); assertEquals(200, second.newAt)
        val (third, again) = shelvedAfter(second, details(1, 2, 3, 4, 5, status = "Completed"), 300)
        assertTrue(again.isEmpty()); assertEquals(200, third.newAt); assertTrue(third.ended)
        val renamed = Details(details().title, null, null, emptyList(), null, null, (1..5).map { Episode("Chapter $it", null, null, "other$it", null, null, null) }, emptyList())
        assertTrue(shelvedAfter(third, renamed, 400).second.isEmpty())
    }

    /** Brought from a Mihon backup ([Shelved.upTo]): asked the first time, the chapters numbered after its last are new. */
    /** A title's chapters of one day are one line in Updates (Discord, mckXsun), another day's and another title's their own. */
    @Test fun byTitle() {
        val a = Title("A", "/a", "P/S", type = MangaParts.KIND); val b = Title("B", "/b", "P/S", type = MangaParts.KIND)
        val noon = 1_798_632_000_000L; val day = 86_400_000L
        fun n(t: Title, k: Int?, at: Long, season: Int? = null) = t to NewChapter(t.key, "$season:$k", "Chapter $k", season, k, "c$k", at)
        val l = newByTitle(listOf(n(a, 52, noon), n(b, 9, noon), n(a, 47, noon - 60_000), n(a, 46, noon - day)))
        assertEquals(listOf("A" to 2, "B" to 1, "A" to 1), l.map { it.title.name to it.chapters.size })
        assertEquals(listOf("47–52", null, null), l.map { it.span }); assertEquals(3, l.map { it.key }.distinct().size)
        // No span where one has no number, or they are of two seasons.
        assertEquals(listOf(null, null), listOf(listOf(n(a, null, noon), n(a, 3, noon)), listOf(n(a, 1, noon, 1), n(a, 3, noon, 2))).map { newByTitle(it).single().span })
    }
    /** Which new chapter a title is gone on with (Discord, mckXsun): the one after what was read, wherever in Updates it is. */
    @Test fun goesOnWith() {
        val ids = (1..12).map { "1:$it" }
        fun n(k: Int, at: Long) = NewChapter("t", "1:$k", "Chapter $k", 1, k, "c$k", at)
        // 11 and 12 found today, 8 to 10 yesterday: the newest first, each lot as it is read.
        val news = listOf(n(11, 200), n(12, 200), n(8, 100), n(9, 100), n(10, 100))
        fun next(vararg read: Int) = nextNew(ids, news, read.associate { "1:$it" to 1f })?.number
        assertEquals(8, next(*(1..7).toList().toIntArray())); assertEquals(11, next(*(1..10).toList().toIntArray()))
        // Half read is still to read; the last read first, the ones passed over are next.
        assertEquals(9, nextNew(ids, news, mapOf("1:8" to 1f, "1:9" to .4f))?.number); assertEquals(8, next(12))
        // Not started, or left before the new ones: its page finds it. All read: none.
        assertNull(next()); assertNull(next(1, 2, 3)); assertNull(next(*(1..12).toList().toIntArray()))
    }
    @Test fun afterMihon() {
        val (s, fresh) = shelvedAfter(Shelved(at = 50, upTo = 3f), details(1, 2, 3, 4, 5), 100)
        assertEquals(listOf(4, 5), fresh.map { it.number }); assertEquals(100, s.newAt); assertEquals(null, s.upTo)
        assertTrue(shelvedAfter(Shelved(at = 50, upTo = 5f), details(1, 2, 3, 4, 5), 100).second.isEmpty())
        // A backup that had none of them (another source's numbering): not all of them new.
        assertTrue(shelvedAfter(Shelved(at = 50, upTo = 0f), details(1, 2), 100).second.isEmpty())
    }

    /** Unread: chapters not read to the end, a chapter of two groups once; what was never asked has none. */
    @Test fun unread() {
        val s = shelvedAfter(null, Details(details().title, null, null, emptyList(), null, null, listOf(ch(1), ch(2), ch(2).copy(data = "group b"), ch(3)), emptyList()), 1).first
        assertEquals(3, unreadOf(s, emptyMap()))
        assertEquals(1, unreadOf(s, mapOf("1:1" to 1f, "1:2" to 1f, "1:3" to .4f)))
        assertEquals(0, unreadOf(null, emptyMap()))
    }

    /** New chapters go first in Updates, as many as are kept; what hasn't been asked in two months goes. */
    @Test fun log() {
        val t = details().title
        var log = ChapterLog().with(t, Shelved(listOf("1:1"), 10), listOf(ch(1)))
        log = log.with(t, Shelved(listOf("1:1", "1:2"), 20), listOf(ch(2)))
        assertEquals(listOf("1:2", "1:1"), log.news.map { it.id })
        assertEquals(1, log.trimmed(20 + ChapterLog.KEPT_MS - 5).news.size)
        assertTrue(log.trimmed(20 + ChapterLog.KEPT_MS).titles.isEmpty())
        val many = (1..ChapterLog.NEWS_KEPT + 10).map(::ch)
        assertEquals(ChapterLog.NEWS_KEPT, ChapterLog().with(t, Shelved(at = 1), many).news.size)
    }

    /** Unread, Downloaded and Started narrow together; each order; a film is never unread. */
    @Test fun arranged() {
        fun m(n: String) = Title(n, "/$n", "m/Asura", type = MangaParts.KIND)
        val a = m("Alpha"); val b = m("Beta"); val c = m("Gamma"); val film = Title("Film", "/f", "x/K")
        val list = listOf(c, film, a, b)
        val unread = mapOf(a.key to 3, b.key to 0, c.key to 7)
        val kept = setOf(c.key, film.key); val started = setOf(a.key, c.key); val last = mapOf(a.key to 5L, c.key to 9L); val newAt = mapOf(b.key to 50L, a.key to 20L)
        fun go(sort: LibrarySort, only: Set<LibraryOnly> = emptySet()) = arrangeLibrary(list, sort, only, { unread[it.key] ?: 0 }, { it.key in kept }, { it.key in started },
            { last[it.key] ?: 0 }, { newAt[it.key] ?: 0 }).map { it.name }
        assertEquals(listOf("Gamma", "Film", "Alpha", "Beta"), go(LibrarySort.Saved))
        assertEquals(listOf("Alpha", "Beta", "Film", "Gamma"), go(LibrarySort.Name))
        assertEquals(listOf("Gamma", "Alpha", "Beta", "Film"), go(LibrarySort.Unread))
        assertEquals(listOf("Gamma", "Alpha"), go(LibrarySort.LastRead, setOf(LibraryOnly.Started)))
        assertEquals(listOf("Beta", "Alpha", "Gamma", "Film"), go(LibrarySort.Latest))
        assertEquals(listOf("Gamma", "Alpha"), go(LibrarySort.Saved, setOf(LibraryOnly.Unread)))
        assertEquals(listOf("Gamma"), go(LibrarySort.Saved, setOf(LibraryOnly.Unread, LibraryOnly.Downloaded)))
    }

    /** Each filter Any, Only or Hide (Silent Monarch, Discord): together, and what an app from before the later ones reads holds none of them. */
    @Test fun filtersHideToo() {
        fun m(n: String) = Title(n, "/$n", "m/Asura", type = MangaParts.KIND)
        val a = m("Alpha"); val b = m("Beta"); val c = m("Gamma"); val film = Title("Film", "/f", "x/K"); val list = listOf(a, b, c, film)
        fun go(only: Set<LibraryOnly>, hide: Set<LibraryOnly>) = arrangeLibrary(list, LibrarySort.Saved, only, { if (it == b) 0 else 3 }, { it == c }, { false }, { 0 }, { 0 }, hide,
            bookmarked = { it == a }, finished = { it == b }, tracked = { it == a || it == c }).map { it.name }
        assertEquals(listOf("Alpha"), go(setOf(LibraryOnly.Unread), setOf(LibraryOnly.Downloaded)))
        assertEquals(listOf("Beta", "Film"), go(emptySet(), setOf(LibraryOnly.Unread)))
        assertEquals(listOf("Alpha"), go(setOf(LibraryOnly.Bookmarked), emptySet())); assertEquals(listOf("Beta"), go(setOf(LibraryOnly.Finished), emptySet()))
        assertEquals(listOf("Beta", "Film"), go(emptySet(), setOf(LibraryOnly.Tracked)))
        var p = Prefs(libraryOnly = setOf(LibraryOnly.Unread))
        assertEquals(Narrow.Only, p.narrowed(LibraryOnly.Unread))
        for (o in LibraryOnly.entries) for (n in listOf(Narrow.Only, Narrow.Hide, Narrow.Only, Narrow.Any, Narrow.Hide)) { p = p.narrow(o, n); assertEquals(n, p.narrowed(o)); assertTrue(p.libraryOnly.none { it.later }) }
        for (o in LibraryOnly.entries) p = p.narrow(o, Narrow.Any)
        assertEquals(Prefs(), p)
    }

    /**
     * Latest chapter goes by when the newest chapter was put up, as Mihon's (and Yugen's) does, not by when this device happened
     * to find it (Discord: "Sorting manga is not correct"); a source that dates none, by when new ones were found.
     */
    @Test fun latestChapter() {
        assertEquals(1_700_000_000_000, uploadedAt("1700000000000")); assertEquals(1_700_000_000_000, uploadedAt("1700000000"))
        assertEquals(null, uploadedAt("0")); assertEquals(null, uploadedAt("3 days ago")); assertEquals(null, uploadedAt(null))
        val mihon = MangaParts.details(Title("Solo", "/s", "mihon/a", type = MangaParts.KIND), kotlinx.serialization.json.Json.parseToJsonElement(
            """{"manga":{"title":"Solo"},"chapters":[{"url":"/3","name":"Chapter 3","number":3,"date":1700000500000},{"url":"/2","name":"Chapter 2","number":2,"date":1700000400000},{"url":"/1","name":"Chapter 1","number":1,"date":0}]}""").jsonObject,
            Source("Asura", "mihon"))
        assertEquals(listOf(null, 1_700_000_400_000, 1_700_000_500_000), mihon.episodes.map { it.date })
        val now = 1_800_000_000_000
        val (s, _) = shelvedAfter(null, mihon, now)
        assertEquals(1_700_000_500_000, s.latest); assertEquals(1_700_000_500_000, s.latestAt)
        // A date ahead of now (a source's mistake) isn't the newest.
        val ahead = mihon.copy(episodes = mihon.episodes + ch(4).copy(date = now + 10 * 86_400_000L))
        assertEquals(1_700_000_500_000, shelvedAfter(s, ahead, now).first.latest)
        // Undated: when new chapters were found.
        val (u, _) = shelvedAfter(Shelved(listOf("1:1"), 10), details(1, 2), 500)
        assertEquals(0, u.latest); assertEquals(500, u.latestAt)
    }

    /** A collection hidden from All keeps its titles out of it, even those also in My list; shown, they are back. */
    @Test fun hiddenCollections() {
        val a = Title("A", "/a", "x/K"); val b = Title("B", "/b", "x/K")
        val hidden = OwnList("c1", "NSFW", listOf(b), hidden = true)
        assertEquals(listOf(a), outOfHidden(listOf(a, b), listOf(hidden)))
        assertEquals(listOf(a, b), outOfHidden(listOf(a, b), listOf(hidden.copy(hidden = false))))
    }

    /** Which collections update: all of one that is on, even what one that is off has too; those in none, as chosen (Shadow Monarch). */
    @Test fun collectionsToUpdate() {
        val a = Title("A", "/a", "m/K"); val b = Title("B", "/b", "m/K"); val c = Title("C", "/c", "m/K"); val d = Title("D", "/d", "m/K"); val all = listOf(a, b, c, d)
        val on = OwnList("1", "Reading", listOf(a, b)); val off = OwnList("2", "Dropped", listOf(b, d), updates = false)
        assertEquals(all, updatedOf(all, listOf(on), true))
        assertEquals(listOf(a, b, c), updatedOf(all, listOf(on, off), true))
        assertEquals(listOf(a, b), updatedOf(all, listOf(on, off), false))
        // It syncs with the collection's order, and back.
        val sent = orderEntries("p", listOf(on, off))
        assertEquals(listOf(true, false), ordersWith("p", listOf(on, off.copy(updates = true)), sent).map { it.updates })
        assertEquals(listOf(true), ordersWith("p", listOf(off), mapOf(orderKey("p", "2") to "")).map { it.updates })
    }

    /** NSFW by its genres: only what says so outright. */
    @Test fun nsfwGenres() {
        assertTrue(nsfwByGenre(listOf("Romance", "Hentai"))); assertTrue(nsfwByGenre(listOf("Content rating: Pornographic"))); assertTrue(nsfwByGenre(listOf("ADULT ")))
        assertTrue(!nsfwByGenre(listOf("Mature", "Ecchi", "Smut", "Adult Cast", "Content rating: Suggestive")))
        assertTrue(shelvedAfter(null, details(1).copy(tags = listOf("Adult")), 1).first.nsfw)
    }
}
