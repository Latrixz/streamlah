package com.streamlah

import kotlinx.coroutines.*
import kotlin.test.*

class FinderTest {
    private fun s(n: String) = Source(n, n)
    private fun page(sc: CoroutineScope, n: String) = Pager(sc, Page(listOf(Title(n, n, n)), false)) { Page(emptyList(), false) }

    @Test fun oneThatHangsHoldsNobodyUp() = runBlocking {
        val f = Finder(this, 2, 150) { s, _ -> when (s.name) { "hang" -> awaitCancellation(); "down" -> error("x"); "none" -> null; else -> page(this, s.name) } }
        f.run(" hi ", listOf("hang", "a", "down", "none", "b").map(::s))
        withTimeout(3000) { while (f.busy) delay(10) }
        assertEquals("hi", f.query); assertEquals(listOf("a", "b"), f.results.map { it.source.name }); assertEquals(2, f.failed)
    }
    @Test fun slowOnesKeepTheirPlace() = runBlocking {
        val f = Finder(this, 5) { s, _ -> if (s.name == "a") delay(80); page(this, s.name) }
        f.run("x", listOf("a", "b").map(::s)); withTimeout(3000) { while (f.busy) delay(10) }
        assertEquals(listOf("a", "b"), f.results.map { it.source.name })
    }
    @Test fun aNewSearchDropsTheOld() = runBlocking {
        val f = Finder(this, 5) { s, q -> if (q == "old") delay(5000); page(this, q + s.name) }
        f.run("old", listOf(s("a"))); delay(30); f.run("new", listOf(s("a"))); withTimeout(3000) { while (f.busy) delay(10) }
        assertEquals("newa", f.results.single().pager.items.single().name)
        // In other letters: sources of other languages are asked so first, and the other way where that finds nothing.
        val asked = ArrayList<String>(); val g = Finder(this, 1) { x, q -> asked += x.name + ":" + q; if (q == "庆余") null else page(this, x.name) }
        g.run("Joy of Life", listOf(s("e").copy(lang = "en"), s("z").copy(lang = "zh")), "庆余"); withTimeout(3000) { while (g.busy) delay(10) }; assertEquals(listOf("e:Joy of Life", "z:庆余", "z:Joy of Life"), asked)
        f.run("  ", listOf(s("a"))); assertFalse(f.busy); assertTrue(f.results.isEmpty())
    }
    // A TV closed with Key "MoviesDrive/MoviesDrive" was already used: an extension that answers though its search was stopped
    // put its row into the next search beside the one that search got of it.
    @Test fun oneThatAnswersAfterItWasStoppedIsThereOnce() = runBlocking {
        val f = Finder(this, 5) { s, q -> if (q == "old") withContext(NonCancellable) { delay(150) }; page(this, q + s.name) }
        f.run("old", listOf(s("MoviesDrive"))); delay(30)
        f.run("new", listOf(s("MoviesDrive"), s("MoviesDrive"), s("b"))); withTimeout(3000) { while (f.busy) delay(10) }; delay(300)
        assertEquals(listOf("MoviesDrive/MoviesDrive", "b/b"), f.results.map { it.source.id })
        assertEquals("newMoviesDrive", f.results[0].pager.items.single().name)
    }
    // A TV's: shown together, the first at once, a slower one below those there, never put in above (the projector, 2026-12-24).
    @Test fun calmShowsTogetherAndBelow() = runBlocking {
        val f = Finder(this, 8) { s, _ -> delay(mapOf("a" to 120L, "d" to 900L)[s.name] ?: 0L); if (s.name == "x") error("x"); page(this, s.name) }.apply { calm = true }
        f.run("q", listOf("a", "b", "c", "x", "d").map(::s))
        val seen = ArrayList<List<String>>()
        withTimeout(5000) { while (f.busy) { f.results.map { it.source.name }.let { if (seen.lastOrNull() != it) seen += it }; delay(5) } }
        assertEquals(listOf("b", "c", "a", "d"), f.results.map { it.source.name }); assertEquals(1, f.failed); assertEquals(5, f.answered)
        assertTrue(seen.size <= 4, "shown $seen")
        assertEquals(listOf("b"), seen.first { it.isNotEmpty() }, "the first not shown at once: $seen")
    }
}
