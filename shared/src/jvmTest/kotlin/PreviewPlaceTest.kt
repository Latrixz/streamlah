package com.streamlah

import kotlin.test.*

/** Which episodes and chapters ask before the place moves (PreviewPlace.kt). */
class PreviewPlaceTest {
    private fun e(n: Int, season: Int? = 1, data: String = "$season-$n", name: String = "Episode $n", dub: String? = null) = Episode(name, season, n, data, null, null, null).copy(dub = dub)
    @Test fun ways() {
        val all = (1..12).map { e(it) } + (1..3).map { e(it, 2) } + e(1, 0)
        fun way(here: Episode?, to: Episode) = wayTo(queue(all, to), here, to)
        assertEquals(Way2.Start, way(null, all[0]))
        assertEquals(Way2.Here, way(all[8], all[8])); assertEquals(Way2.Here, way(all[8], all[9]))
        assertEquals(Way2.Back, way(all[8], all[2])); assertEquals(Way2.Ahead, way(all[8], all[10]))
        // The season's last goes on into the next; an extra is only looked in on.
        assertEquals(Way2.Here, way(all[11], all[12])); assertEquals(Way2.Back, way(all[8], all.last()))
        // Kept from another source's address: known by its number.
        assertEquals(Way2.Here, way(e(9, data = "old"), all[8])); assertEquals(Way2.Here, way(e(9, data = "old"), all[9]))
    }
    /** Chapter 44 and 44.5 share a whole number and aren't the same; one chapter by two groups is. */
    @Test fun chapters() {
        val half = listOf(e(43, null, name = "Chapter 43"), e(44, null, name = "Chapter 44"), e(44, null, "half", "Chapter 44.5"), e(45, null, name = "Chapter 45"))
        assertEquals(Way2.Back, wayTo(half, half[2], half[1])); assertEquals(Way2.Here, wayTo(half, half[1], half[2])); assertEquals(Way2.Ahead, wayTo(half, half[1], half[3]))
        val two = listOf(1, 1, 2, 2, 3).mapIndexed { i, n -> e(n, null, "c$i", "Chapter $n") }
        assertEquals(Way2.Here, wayTo(two, two[0], two[1])); assertEquals(Way2.Here, wayTo(two, two[0], two[3])); assertEquals(Way2.Ahead, wayTo(two, two[0], two[4]))
    }
    @Test fun whereOneIs() {
        val all = (1..4).map { e(it) }
        assertNull(hereIn(all, null, emptyMap())); assertEquals(all[2], hereIn(all, null, mapOf(all[0].id to 1f, all[1].id to 1f)))
        val p = Progress(Title("T", "t", "P/S"), all[1].data, "Episode 2", 5, 10, 1, 1, 2)
        assertEquals(all[1], hereIn(all, p, mapOf(all[3].id to 1f)))
    }
}
