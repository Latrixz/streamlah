package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * An anime TMDB has as one long season, split by its source (the owner: The Apothecary Diaries had pills, no posters): each
 * season's cover is AniList's, of the title that began the day its first episode came out.
 */
class SeasonCoversTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val files = HashMap<String, String>()
    private var asked = 0
    private var down = false
    private fun platform(genre: Int): Platform {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val days = listOf("2023-10-22", "2023-10-29", "2025-01-10", "2025-01-17", "2026-10-02", "2026-10-09")
        val eps = days.withIndex().joinToString(",") { (i, d) -> """{"episode_number":${i + 1},"name":"Name ${i + 1}","still_path":"/${i + 1}.jpg","air_date":"$d"}""" }
        fun media(name: String, format: String, y: Int, m: Int, d: Int, cover: String) = """{"format":"$format","title":{"english":"$name"},"startDate":{"year":$y,"month":$m,"day":$d},"coverImage":{"extraLarge":"https://a/$cover.jpg"}}"""
        return object : Platform by real {
            override suspend fun read(name: String): String? = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun fetch(url: String): String = when {
                "/tv/220542" in url -> """{"name":"The Apothecary Diaries","original_name":"薬屋のひとりごと","genres":[{"id":$genre}],"seasons":[{"season_number":1,"poster_path":"/one.jpg"}],"season/1":{"episodes":[$eps]}}"""
                else -> throw java.io.IOException("not here: $url")
            }
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
                if ("anilist" !in url) throw java.io.IOException("not here: $url")
                asked++; if (down) return Answer(500, ByteArray(0))
                return Answer(200, """{"data":{"n0":{"media":[${listOf(
                    media("The Apothecary Diaries Shorts", "ONA", 2025, 1, 10, "shorts"),
                    media("Another Show", "TV", 2026, 10, 2, "another"),
                    media("The Apothecary Diaries Season 2", "TV", 2025, 1, 10, "two"),
                    media("The Apothecary Diaries Season 3", "TV", 2026, 10, 3, "three")).joinToString(",")}]},"n1":{"media":[]}}}""".encodeToByteArray())
            }
        }
    }
    private val t = Title("The Apothecary Diaries", "tv/220542", TMDB, type = "Anime")
    private val eps = (1..3).flatMap { s -> (1..2).map { Episode(null, s, it, "$s-$it", null, null, null) } }
    private val d = Details(t, null, null, emptyList(), null, null, eps, emptyList())
    private suspend fun store(genre: Int = 16) = Store(platform(genre), scope).also { it.start().join(); it.setKeys { k -> k.copy(tmdb = "k") } }

    @Test fun eachItsOwn() = runBlocking<Unit> {
        val s = store(); s.findLooks(t, d, eps)
        val p = s.looks(t)!!.posters!!
        assertTrue(p[1]!!.endsWith("/one.jpg")); assertEquals("https://a/two.jpg", p[2]); assertEquals("https://a/three.jpg", p[3])
        assertNotNull(seasonPosters(listOf(1, 2, 3), p, null))
        s.findLooks(t, d, eps); assertEquals(1, asked, "kept, not asked again")
    }

    @Test fun askedAgainWhereItCouldNot() = runBlocking<Unit> {
        down = true
        val s = store(); s.findLooks(t, d, eps)
        assertNotNull(s.looks(t)!!.of(eps[2])?.picture, "the pictures are there all the same"); assertNull(s.looks(t)!!.posters)
        down = false; s.findLooks(t, d, eps)
        assertEquals("https://a/two.jpg", s.looks(t)!!.posters!![2])
    }

    @Test fun onlyAnimated() = runBlocking<Unit> {
        val s = store(18); s.findLooks(t, d, eps)
        assertEquals(setOf(1), s.looks(t)!!.posters!!.keys); assertEquals(0, asked)
    }

    /** Kept by an earlier version with only TMDB's: asked again once. */
    @Test fun keptFromBefore() = runBlocking<Unit> {
        files["looks.json"] = """{"${t.key}":{"unnumbered":1,"seasons":true,"at":${System.currentTimeMillis()},"posters":{"1":"https://x/one.jpg"},"v":1,"eps":[${eps.joinToString(",") { """{"s":${it.season},"n":${it.number},"pic":"https://x/p.jpg"}""" }}]}}"""
        val s = store(); s.findLooks(t, d, eps)
        assertEquals("https://a/two.jpg", s.looks(t)!!.posters!![2])
    }

    /** Against TMDB and AniList themselves: LIVE_LOOKS=1. */
    @Test fun live() = runBlocking<Unit> {
        System.getenv("LIVE_LOOKS") ?: return@runBlocking
        val dir = File(System.getProperty("java.io.tmpdir"), "covers-live").apply { deleteRecursively(); mkdirs() }
        val live = CoroutineScope(Dispatchers.Default); val s = Store(DesktopPlatform(dir, dir, live), live); s.start().join()
        for ((name, id, counts) in listOf(Triple("The Apothecary Diaries", "220542", listOf(24, 24, 12, 12)), Triple("Jujutsu Kaisen", "95479", listOf(24, 23, 12)),
            Triple("Frieren", "209867", listOf(28, 10)), Triple("Solo Leveling", "127532", listOf(12, 13)), Triple("Oshi no Ko", "203737", listOf(11, 13, 11)), Triple("Attack on Titan", "1429", listOf(25, 12, 22, 28)))) {
            val eps = counts.withIndex().flatMap { (i, n) -> (1..n).map { Episode(null, i + 1, it, "${i + 1}-$it", null, null, null) } }
            val t = Title(name, "tv/$id", TMDB, type = "Anime")
            s.findLooks(t, Details(t, null, null, emptyList(), null, null, eps, emptyList()), eps)
            println("COVERS $name (${counts.size} seasons): ${s.looks(t)?.posters?.filterKeys { it > 0 }}")
        }
        live.cancel()
    }
}
