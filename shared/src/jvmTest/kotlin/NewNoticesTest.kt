package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Notifications of what is new (NewNotices.kt): what each says, and which are said. */
class NewNoticesTest {
    private val show = Title("A show", "/a", "k/K", type = "TvSeries")
    private val other = Title("B show", "/b", "k/K", type = "TvSeries")

    @Test fun whatTheySay() {
        assertEquals("New episode: E7", episodeNote(1, 7, "Episode 7"))
        assertEquals("New episode: S2 E4", episodeNote(2, 4, null))
        assertEquals("New episode: The finale", episodeNote(null, null, "The finale"))
        assertEquals("New episode", episodeNote(null, null, " "))
        assertEquals("New chapters: 3", chaptersNote((1..3).map { Episode("Chapter $it", null, it, "c$it", null, null, null) }))
        assertEquals("New chapter: Chapter 44.5", chaptersNote(listOf(Episode("Chapter 44.5", null, null, "c", null, null, null))))
        assertEquals("New chapter: 12", chaptersNote(listOf(Episode(null, null, 12, "c", null, null, null))))
        // A manga in Keep reading: a chapter, not an episode (Discord: "New episode: E140").
        val manga = Title("A manhua", "/m", "m/M", type = MangaParts.KIND)
        fun read(n: Int, new: Boolean) = Progress(manga, "c$n", "Chapter $n", 1, 1, 0, number = n, caughtUp = !new, newEpisode = new)
        assertEquals("New chapter: 140", episodeNoteOf(read(139, false), read(140, true))!!.text)
        assertEquals("New episode: E8", episodeNoteOf(Progress(show, "e7", null, 1, 1, 0, number = 7, caughtUp = true), Progress(show, "e8", null, 1, 1, 0, number = 8, newEpisode = true))!!.text)
    }

    /** Said once each, a title once among them, a show not again within [AGAIN_MS] whichever way found it; chapters any time. */
    @Test fun whichAreSaid() {
        val now = 10 * DAY_MS
        val a = NewNote("a|1|7", show, "x", true); val a2 = NewNote("a|e|1|7", show, "y", true); val b = NewNote("b|1|2", other, "z", true)
        assertEquals(listOf(a, b), toSay(listOf(a, a2, b), emptySet(), emptyMap(), now))
        assertEquals(listOf(b), toSay(listOf(a, b), setOf("a|1|7"), emptyMap(), now))
        assertTrue(toSay(listOf(a2), emptySet(), mapOf(show.key to now - AGAIN_MS + 1), now).isEmpty())
        assertEquals(listOf(a2), toSay(listOf(a2), emptySet(), mapOf(show.key to now - AGAIN_MS), now))
        val chapter = NewNote("a|c|9", show, "c", false)
        assertEquals(listOf(chapter), toSay(listOf(chapter), emptySet(), mapOf(show.key to now), now))
    }

    /** By their dates: an episode out since this device began looking and in the last two days; not one from before. */
    @Test fun byDates() {
        val now = 100 * DAY_MS + 12 * 3_600_000L
        fun aired(at: Long, n: Int) = Aired(n, 1, at, true)
        val airing = mapOf(show.key to AiringOf(now, listOf(aired(now - 3_600_000L, 5))), other.key to AiringOf(now, listOf(aired(now - 3 * DAY_MS, 2))))
        val theirs = listOf(Theirs(show, "My list"), Theirs(other, "My list"))
        assertEquals(listOf("New episode: E5"), airedNotes(theirs, airing, now, 0).map { it.text })
        assertTrue(airedNotes(theirs, airing, now, now - 60_000).isEmpty())
    }
}
