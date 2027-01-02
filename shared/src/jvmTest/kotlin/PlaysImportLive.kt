package com.streamlah

import kotlinx.coroutines.*
import org.junit.Test
import kotlin.test.*

/** What ListenBrainz really answers, where a public name is given: LISTENBRAINZ=<name>. */
class PlaysImportLive {
    @Test fun listenBrainz() {
        val name = System.getenv("LISTENBRAINZ") ?: return
        val dir = kotlin.io.path.createTempDirectory("plays").toFile(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try { runBlocking {
            val store = Store(DesktopPlatform(dir, dir, scope), scope); store.start().join()
            val t = System.currentTimeMillis(); store.playsImport.listenBrainz(name)
            withTimeout(240_000) { while (store.playsImport.said == null) delay(200) }
            println("${store.playsImport.said} in ${(System.currentTimeMillis() - t) / 1000} s"); assertFalse(store.playsImport.wrong)
            val h = PlayHistory(store.plays.of(store.profile.id)).listening(stretch(StatSpan.All, localDay(System.currentTimeMillis())), localDay(System.currentTimeMillis()))
            println("${h.plays} plays, ${h.artists} artists, ${h.ms / 3_600_000} h, ${h.top[Rank.Artists]?.size} ranked"); assertTrue(h.plays > 0)
        } } finally { scope.cancel(); dir.deleteRecursively() }
    }
}
