package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.Test

class ScoresLive {
    /** LIVE=1: the scores a real film and show get from IMDb, Rotten Tomatoes and Metacritic, each with its page. */
    @Test fun scores() = runBlocking<Unit> {
        if (System.getenv("LIVE") == null) return@runBlocking
        val scope = CoroutineScope(Dispatchers.Default)
        val d = DesktopPlatform(File("/tmp/scores-live"), File("/tmp/none"), scope)
        val on = object : Platform by d { override suspend fun read(name: String): String? = null; override suspend fun write(name: String, text: String) {} }
        val s = Store(on, scope); s.start().join()
        for ((imdb, film) in listOf("tt1375666" to true, "tt0903747" to false, "tt0118688" to true)) {
            val t = Title("x", "u$imdb", "x/y", type = if (film) "Movie" else "TvSeries")
            val got = s.scoresOf(t, Details(t, null, null, emptyList(), null, if (film) "d" else null, if (film) emptyList() else listOf(Episode(null, 1, 1, "e", null, null, null)), emptyList(), ids = mapOf("imdb" to imdb)))
            println("SCORES $imdb -> " + got.joinToString { "${it.by.label} ${it.shown} ${if (it.good) "" else "(bad) "}${it.page}" })
        }
        // As a title from TMDB opens: its details from TMDB, then its scores.
        for (u in listOf("movie/771", "movie/671", "tv/1396")) {
            val t = Title("x", u, TMDB, type = if (u.startsWith("movie")) "Movie" else "TvSeries")
            val d = s.explore.details(t)
            val began = System.currentTimeMillis()
            val all = s.scoresOf(d.title, d) { some -> println("SCORES $u at ${System.currentTimeMillis() - began} ms: " + some.joinToString { it.by.label }) }
            println("SCORES $u ids=${d.ids} all at ${System.currentTimeMillis() - began} ms -> " + all.joinToString { "${it.by.label} ${it.shown} ${it.page}" })
        }
    }
}
