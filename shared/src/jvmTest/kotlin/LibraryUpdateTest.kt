package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals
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

    /** A collection hidden from All keeps its titles out of it, even those also in My list; shown, they are back. */
    @Test fun hiddenCollections() {
        val a = Title("A", "/a", "x/K"); val b = Title("B", "/b", "x/K")
        val hidden = OwnList("c1", "NSFW", listOf(b), hidden = true)
        assertEquals(listOf(a), outOfHidden(listOf(a, b), listOf(hidden)))
        assertEquals(listOf(a, b), outOfHidden(listOf(a, b), listOf(hidden.copy(hidden = false))))
    }
}
