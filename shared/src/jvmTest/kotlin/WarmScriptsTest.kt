package com.streamlah
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import java.io.File
import kotlin.test.*

/** An extension's engine kept between its calls: its setup read once, what it left going not carried on, a fault from before tried again fresh. */
class WarmScriptsTest {
    private val poly = File("src/commonMain/composeResources/files/nuvio.js").readText()
    private val call = nuvioCall("1", "movie", null, null)

    @Test fun keptBetweenCalls() = runBlocking {
        val s = Scripts(OkHttpClient())
        // Its own count goes on from one call to the next: the same engine, not read again.
        val code = "globalThis.n=(globalThis.n||0)+1;module.exports={getStreams:async function(){return [{n:globalThis.n}]}}"
        assertEquals("""{"streams":[{"n":1}]}""", s.nuvio(poly, code, "t", "{}", "", call, 8000))
        assertEquals("""{"streams":[{"n":1}]}""", s.nuvio(poly, code, "t", "{}", "", call, 8000))
        // Another scraper, or other settings: an engine of its own.
        assertEquals("""{"streams":[{"n":1}]}""", s.nuvio(poly, code, "t", """{"a":1}""", "", call, 8000))
    }

    @Test fun stateKeptInItsEngine() = runBlocking {
        val s = Scripts(OkHttpClient())
        val code = "var seen=0;module.exports={getStreams:async function(){seen++;return [{seen:seen}]}}"
        assertEquals("""{"streams":[{"seen":1}]}""", s.nuvio(poly, code, "t", "{}", "", call, 8000))
        assertEquals("""{"streams":[{"seen":2}]}""", s.nuvio(poly, code, "t", "{}", "", call, 8000))
    }

    @Test fun noneKept() = runBlocking {
        val s = Scripts(OkHttpClient()).also { it.keep = 0 }
        val code = "var seen=0;module.exports={getStreams:async function(){seen++;return [{seen:seen}]}}"
        repeat(2) { assertEquals("""{"streams":[{"seen":1}]}""", s.nuvio(poly, code, "t", "{}", "", call, 8000)) }
    }

    @Test fun leftGoingNotKept() = runBlocking {
        val s = Scripts(OkHttpClient())
        // A timer it never stops: its answer comes, its engine is let go and the next call starts afresh.
        val code = "var seen=0;module.exports={getStreams:async function(){seen++;setInterval(function(){},50);return [{seen:seen}]}}"
        val t = System.currentTimeMillis()
        assertEquals("""{"streams":[{"seen":1}]}""", s.nuvio(poly, code, "t", "{}", "", call, 8000))
        assertEquals("""{"streams":[{"seen":1}]}""", s.nuvio(poly, code, "t", "{}", "", call, 8000))
        assertTrue(System.currentTimeMillis() - t < 6000)
    }

    @Test fun faultFromBeforeTriedFresh() = runBlocking {
        val s = Scripts(OkHttpClient())
        // Its first call leaves something that trips its second: the second goes again in a new engine, and answers.
        val code = "module.exports={getStreams:async function(){if(globalThis.broken)return globalThis.broken.x.y;globalThis.broken={};return [{ok:1}]}}"
        assertEquals("""{"streams":[{"ok":1}]}""", s.nuvio(poly, code, "t", "{}", "", call, 8000))
        assertEquals("""{"streams":[{"ok":1}]}""", s.nuvio(poly, code, "t", "{}", "", call, 8000))
    }

    @Test fun atOnceEachItsOwn() = runBlocking {
        val s = Scripts(OkHttpClient())
        val code = "module.exports={getStreams:async function(i){await new Promise(function(r){setTimeout(r,100)});return [{i:i}]}}"
        val got = (1..6).map { n -> async(Dispatchers.IO) { s.nuvio(poly, code, "t", "{}", "", nuvioCall("$n", "movie", null, null), 8000) } }.awaitAll()
        assertEquals((1..6).map { """{"streams":[{"i":"$it"}]}""" }, got)
    }

    @Test fun faster() = runBlocking {
        val s = Scripts(OkHttpClient())
        val big = File("src/commonMain/composeResources/files/mangayomi.js").readText()
        val setup = listOf(poly.replace("__NUVIO_SCRAPER_ID__", "\"t\"").replace("__NUVIO_SETTINGS__", "{}").replace("__NUVIO_TMDB_KEY__", "\"\""), big)
        suspend fun once(): Long { val t = System.nanoTime(); assertTrue("\"value\":2" in s.sky(setup, "function search(){return 2}", "__host(\"sky_result\", JSON.stringify({value: globalThis.__sky_exports.search()}));", 8000)); return (System.nanoTime() - t) / 1_000_000 }
        val first = once(); val then = (1..5).map { once() }.sorted()[2]
        println("WARM first $first ms, then $then ms")
        assertTrue(then * 2 < first, "first $first ms, then $then ms")
    }
}
