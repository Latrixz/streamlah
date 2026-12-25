package com.streamlah

import kotlin.test.*

/** Next to watch's sorts (PlanSort): each order, ties as saved, and quick with the hundreds a person puts in one folder. */
class PlanSortTest {
    private fun t(name: String, year: Int? = null, score: Double? = null) = Title(name, "https://k/$name", "Kisskh", year = year, score = score, type = "TvSeries")
    private val a = t("Alpha", 2020, 7.0); private val b = t("bravo", 2024, 9.1); private val c = t("Charlie", null, null); private val d = t("Delta", 2010, 8.0)
    /** Newest saved first, as a planner hands them. */
    private val saved = listOf(d, c, b, a)
    private fun p(at: Long) = Progress(a, "", positionMs = 1, durationMs = 2, at = at)
    private val facts = PlanFacts(
        progress = { when (it.name) { "Alpha" -> p(100); "Delta" -> p(300); "Charlie" -> p(200); else -> null } },
        newOut = { if (it.name == "Charlie") 50L else if (it.name == "bravo") 80L else null },
        left = { when (it.name) { "Alpha" -> 9; "Delta" -> 2; else -> null } })
    private fun names(s: PlanSort) = byPlanSort(saved, s, "x", facts).map { it.name }

    @Test fun eachOrder() {
        assertEquals(listOf("Alpha", "bravo", "Charlie", "Delta"), names(PlanSort.Az))
        assertEquals(listOf("Delta", "Charlie", "bravo", "Alpha"), names(PlanSort.Za))
        assertEquals(listOf("Delta", "Charlie", "Alpha", "bravo"), names(PlanSort.Watched))
        // Started with fewest left, then started where it isn't known, then not started.
        assertEquals(listOf("Delta", "Alpha", "Charlie", "bravo"), names(PlanSort.Closest))
        assertEquals(listOf("bravo", "Charlie", "Delta", "Alpha"), names(PlanSort.NewOut))
        assertEquals(listOf("Delta", "Charlie", "bravo", "Alpha"), names(PlanSort.Added))
        assertEquals(listOf("Alpha", "bravo", "Charlie", "Delta"), names(PlanSort.First))
        assertEquals(listOf("bravo", "Alpha", "Delta", "Charlie"), names(PlanSort.YearNew))
        assertEquals(listOf("Delta", "Alpha", "bravo", "Charlie"), names(PlanSort.YearOld))
        assertEquals(listOf("bravo", "Delta", "Alpha", "Charlie"), names(PlanSort.Score))
        // Shuffle: the same draw for the same seed, another for another.
        assertEquals(byPlanSort(saved, PlanSort.Shuffle, "s1", facts), byPlanSort(saved, PlanSort.Shuffle, "s1", facts))
        assertEquals(saved.toSet(), byPlanSort(saved, PlanSort.Shuffle, "s1", facts).toSet())
        assertEquals("shuffle", PlanSort.of("shuffle:abc")!!.id); assertEquals("abc", PlanSort.seed("shuffle:abc")); assertNull(PlanSort.of(null))
    }

    /** "The" and case aren't counted in A to Z. */
    @Test fun namesAsRead() {
        val l = listOf(t("The Glory"), t("alice"), t("Beef"))
        assertEquals(listOf("alice", "Beef", "The Glory"), byPlanSort(l, PlanSort.Az, "", facts).map { it.name })
    }

    /** 300 titles and a long history: sorted, and their order found, well within a frame's worth of work at a time. */
    @Test fun hundredsQuickly() {
        val many = (1..300).map { t("Title $it", 1990 + it % 30, (it % 90) / 10.0) }
        val history = (1..2000).map { Progress(t("Watched $it"), "", positionMs = 1, durationMs = 2, at = it.toLong()) } + many.take(100).mapIndexed { i, x -> Progress(x, "", positionMs = 1, durationMs = 2, at = 5000L + i) }
        val index = history.associateBy { it.title.key }
        val f = PlanFacts({ index[it.key] }, { null }, { null })
        val order = many.shuffled(kotlin.random.Random(1)).take(150).map { md5(it.key) }
        repeat(3) { for (s in PlanSort.entries) planSorted(many, s.id, order, f) } // warm
        val start = System.nanoTime()
        repeat(10) { for (s in PlanSort.entries) planSorted(many, s.id, order, f) }
        val each = (System.nanoTime() - start) / 1e6 / (10 * PlanSort.entries.size)
        assertTrue(each < 15, "each sort took $each ms")
        val list = OwnList("c", "C", items = many, order = order)
        assertSame(list.planned, list.planned, "worked out once")
    }
}
