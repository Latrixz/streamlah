package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A long anime's seasons as AIOMetadata counts them (TVDB's) against TMDB's and IMDb's (Roni, Discord: Naruto, Dragon Ball). */
class RenumberedTest {
    private fun eps(vararg seasons: Pair<Int, Int>) = seasons.flatMap { (s, count) -> (1..count).map { Episode(null, s, it, "$s-$it", null, null, null) } }

    @Test fun seasonNumberedOnIsItsNth() {
        // TMDB's Naruto Shippuden: season 1 is 1 to 32, season 2 33 to 53.
        val tmdb = (1..32).map { 1 to it } + (33..53).map { 2 to it }
        val m = renumbered(tmdb.toSet(), eps(1 to 32, 2 to 21), 1)
        assertEquals(2 to 33, m[2 to 1]); assertEquals(2 to 53, m[2 to 21])
        assertTrue((1 to 1) !in m, "season 1 lines up")
    }

    @Test fun oneSeasonThereIsCountedOn() {
        // IMDb's and TMDB's Dragon Ball: one season of 153; AIOMetadata's six.
        val one = (1..153).map { 1 to it }.toSet()
        val m = renumbered(one, eps(1 to 13, 2 to 15, 3 to 40, 4 to 33, 5 to 31, 6 to 21), 1)
        assertEquals(1 to 14, m[2 to 1]); assertEquals(1 to 29, m[3 to 1]); assertEquals(1 to 153, m[6 to 21])
        assertTrue((1 to 5) !in m)
    }

    @Test fun seasonsThatLineUpStay() {
        val tmdb = (1..3).flatMap { s -> (1..10).map { s to it } }.toSet()
        assertEquals(emptyMap(), renumbered(tmdb, eps(1 to 10, 2 to 10, 3 to 10), 1))
        // A new season TMDB hasn't yet: nothing there to count on into.
        assertEquals(emptyMap(), renumbered((1..10).map { 1 to it }.toSet(), eps(1 to 10, 2 to 8), 1))
        // A source that numbers on as TMDB does (One Piece's 414 on).
        assertEquals(emptyMap(), renumbered(setOf(1 to 1, 1 to 2, 2 to 3, 2 to 4), listOf(Episode(null, 1, 1, "a", null, null, null), Episode(null, 1, 2, "b", null, null, null), Episode(null, 2, 3, "c", null, null, null), Episode(null, 2, 4, "d", null, null, null)), 1))
    }
}
