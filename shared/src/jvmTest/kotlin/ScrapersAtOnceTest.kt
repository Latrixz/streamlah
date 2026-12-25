package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

/**
 * How many Nuvio scrapers are asked at once is the person's (Raven, Discord: 18-24 on a phone, 8-10 on a TV), Automatic being the
 * device's own; this device's alone, not sent to their others, kept in a backup.
 */
class ScrapersAtOnceTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    @Test fun asManyAsChosen() = runBlocking<Unit> {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val now = AtomicInteger(); val most = AtomicInteger()
        val scrapers = (1..30).joinToString(",") { """{"id":"s$it","name":"S$it","filename":"s$it.js"}""" }
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String = when {
                url == "https://n.b/manifest.json" -> """{"name":"Nuvio one","version":"2","scrapers":[$scrapers]}"""
                url.endsWith("/manifest.json") -> """{"name":"Cinemeta","version":"3.0","types":["movie"],"resources":["catalog","meta"],"catalogs":[{"type":"movie","id":"top","name":"Popular"}]}"""
                "/meta/movie/tt1" in url -> """{"meta":{"name":"A film","moviedb_id":27205}}"""
                else -> ""
            }
            override suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long): String {
                val n = now.incrementAndGet(); most.accumulateAndGet(n, ::maxOf)
                try { delay(150) } finally { now.decrementAndGet() }
                return """{"streams":[]}"""
            }
        }
        val s = Store(p, scope).also { it.start().join() }
        s.addAddon("v3-cinemeta.strem.io").join(); s.addNuvio("n.b").join()
        val film = s.homeSources.first { it.addon != null }
        val t = Title("A film", "movie|tt1", film.id, type = "Movie")
        suspend fun most(): Int { most.set(0); s.streams(t, "movie|tt1"); withTimeout(20_000) { while (now.get() > 0 || s.lateAsking != null) delay(50) }; s.stopScrapers(); return most.get() }
        // Automatic: as many as the device bears.
        assertEquals(0, s.prefs.turning.scrapers)
        assertEquals(real.scriptsAtOnce, s.scrapersAtOnce)
        assertEquals(real.scriptsAtOnce, most())
        // The person's own: that many, fewer or more.
        s.setPrefs { it.copy(turning = it.turning.copy(scrapers = 4)) }
        assertEquals(4, most())
        s.setPrefs { it.copy(turning = it.turning.copy(scrapers = 20)) }
        assertEquals(20, most())
        // Other sources: the device's, else the person's.
        assertEquals(real.sourcesAtOnce, s.sourcesAtOnce)
        s.setPrefs { it.copy(turning = it.turning.copy(sources = 12)) }
        assertEquals(12, s.sourcesAtOnce)
    }

    @Test fun thisDevicesAlone() {
        val p = Prefs().copy(turning = Turning(scrapers = 24))
        assertEquals(0, withPersonal(Prefs(), personal(p)).turning.scrapers, "not sent to the person's other devices")
        val back = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString(PrefsSerializer, kotlinx.serialization.json.Json.encodeToString(PrefsSerializer, p))
        assertEquals(24, back.turning.scrapers, "kept as written (and in a backup)")
        assertTrue(SCRAPERS_AT_ONCE.first() == 0 && 10 in SCRAPERS_AT_ONCE)
        assertTrue(settingsIndex.any { it.first == Part.Player && it.second == "Nuvio scrapers at once" })
        // Other sources at once, the same way.
        val q = Prefs().copy(turning = Turning(sources = 6))
        assertEquals(0, withPersonal(Prefs(), personal(q)).turning.sources)
        assertEquals(6, kotlinx.serialization.json.Json.decodeFromString(PrefsSerializer, kotlinx.serialization.json.Json.encodeToString(PrefsSerializer, q)).turning.sources)
        assertTrue(settingsIndex.any { it.first == Part.Player && it.second == "Other sources at once" })
    }
}
