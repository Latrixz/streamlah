package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * Long anime as AIOMetadata lists them, by TVDB's seasons and their IMDb ids, against TMDB and IMDb themselves (Roni, Discord:
 * Naruto Shippuden's season 2 and Dragon Ball's 2 to 6 had no pictures or scores). LIVE_LOOKS=1 runs it.
 */
class AioSeasonsLive {
    @Test fun found() = runBlocking<Unit> {
        System.getenv("LIVE_LOOKS") ?: return@runBlocking
        val dir = File(System.getProperty("java.io.tmpdir"), "aio-live").apply { deleteRecursively(); mkdirs() }
        val scope = CoroutineScope(Dispatchers.Default)
        val store = Store(DesktopPlatform(dir, dir, scope), scope); store.start().join()
        fun seasons(vararg c: Int) = c.withIndex().flatMap { (i, n) -> (1..n).map { Episode(null, i + 1, it, "${i + 1}-$it", null, null, null) } }
        for ((name, imdb, eps) in listOf(Triple("Naruto Shippuden", "tt0988824", seasons(32, 21, 18)), Triple("Dragon Ball", "tt0088509", seasons(13, 15, 40, 33, 31, 21)))) {
            val t = Title(name, "series/$imdb", "AIOMetadata/AIOMetadata", type = "Anime")
            val d = Details(t, null, null, emptyList(), null, null, eps, emptyList(), ids = mapOf("imdb" to imdb))
            store.findLooks(t, d, eps); store.findEpisodeScores(t, d, eps)
            val l = store.looks(t)
            for (s in eps.mapNotNull { it.season }.distinct()) {
                val these = eps.filter { it.season == s }
                println("%-17s S%d %d/%d pictured, %d scored; E1 \"%s\" %s".format(name, s, these.count { l?.of(it)?.picture != null }, these.size,
                    these.count { store.episodeScore(t, it) != null }, l?.of(these[0])?.name, store.episodeScore(t, these[0])))
                assertTrue(these.count { l?.of(it)?.picture != null } > these.size / 2, "$name S$s: no pictures")
                assertTrue(these.count { store.episodeScore(t, it) != null } > these.size / 2, "$name S$s: no scores")
            }
        }
        assertEquals("The New Target", store.looks(Title("Naruto Shippuden", "series/tt0988824", "AIOMetadata/AIOMetadata", type = "Anime"))?.of(Episode(null, 2, 1, "2-1", null, null, null))?.name)
        scope.cancel()
    }
}
