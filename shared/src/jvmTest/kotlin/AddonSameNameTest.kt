package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * Two add-ons of the same name (one installed twice, from two addresses) are two sources with ids of their own, as lists are
 * drawn by them: a user's two named "Absolute Cinema" closed the app on Home at every start (Key "stremio/Absolute Cinema" was
 * already used). One named as the add-ons' streams are is apart from them too.
 */
class AddonSameNameTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    @Test fun ownIds() {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        fun catalog(name: String) = """{"id":"ac","name":"$name","version":"1.0.0","resources":["catalog","meta","stream"],"types":["movie"],"catalogs":[{"type":"movie","id":"top","name":"Top"}]}"""
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String = if ("stremio.x" in url) catalog(STREMIO) else catalog("Absolute Cinema")
        }
        val s = Store(p, scope)
        runBlocking { s.start().join(); for (u in listOf("https://one.x", "https://two.x", "https://three.x", "https://stremio.x")) assertTrue(s.addAddon(u).await(), u) }
        val ids = s.sources.map { it.id }
        assertEquals(ids.distinct(), ids, "$ids")
        assertEquals(s.homeSources.map { it.id }.distinct(), s.homeSources.map { it.id })
        val mine = s.sources.filter { it.addon?.startsWith("https://") == true }.associate { it.addon!! to it.name }
        // The first keeps its name, so what was kept of it still finds it; the others have their place after it.
        assertEquals<Map<String, String>>(mapOf("https://one.x" to "Absolute Cinema", "https://two.x" to "Absolute Cinema (2)", "https://three.x" to "Absolute Cinema (3)", "https://stremio.x" to "$STREMIO (2)"), mine)
        assertTrue(s.sources.any { it.id == STREMIO_ID && it.addon == ADDON_STREAMS })
    }
}
