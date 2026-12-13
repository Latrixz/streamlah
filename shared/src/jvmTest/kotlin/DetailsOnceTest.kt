package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

/**
 * A title asked for by two at once (its page and the banner, the reader, the check for new chapters) is asked of its
 * source once: Mihon's BatCave refuses a second while the first runs ("getMangaUpdate must not be called concurrently
 * for same manga").
 */
class DetailsOnceTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private class Fake(real: Platform) : Platform by real {
        val asked = AtomicInteger()
        private val running = ConcurrentHashMap<String, Boolean>()
        var fails = false
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        override suspend fun download(url: String, name: String) = "p"
        override val reads = true
        override val readsJars = false
        override suspend fun manga(request: String): String {
            val o = Json.parseToJsonElement(request).jsonObject
            val p = o["params"]!!.jsonObject
            val result: JsonElement = when (o["method"]!!.jsonPrimitive.content) {
                "load" -> buildJsonObject { putJsonArray("sources") { addJsonObject { put("id", "9"); put("name", "BatCave"); put("lang", "en") } } }
                "details" -> {
                    asked.incrementAndGet()
                    val url = p["url"]!!.jsonPrimitive.content
                    // As BatCave does.
                    if (running.putIfAbsent(url, true) != null) return buildJsonObject { put("error", "getMangaUpdate must not be called concurrently for same manga") }.toString()
                    try { delay(300) } finally { running.remove(url) }
                    if (fails) return buildJsonObject { put("error", "HTTP 500") }.toString()
                    buildJsonObject {
                        putJsonObject("manga") { put("title", "Comic Freaks"); put("status", 1) }
                        putJsonArray("chapters") { addJsonObject { put("url", "/c/1"); put("name", "Chapter 1"); put("number", 1.0) } }
                    }
                }
                else -> JsonObject(emptyMap())
            }
            return buildJsonObject { put("result", result) }.toString()
        }
    }

    @Test fun once() = runBlocking {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope))
        val store = Store(fake, scope)
        store.start().join()
        store.toggleInstall(PluginInfo("batcave", "BatCave", "b.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        val t = Title("Comic Freaks", "/comic/freaks", "batcave/BatCave", type = MangaParts.KIND)
        val both = List(3) { async(Dispatchers.Default) { store.details(t) } }.awaitAll()
        assertTrue(both.all { it.title.name == "Comic Freaks" })
        assertEquals(1, fake.asked.get())

        // A failure is told to each who waited, and the next asking asks again.
        val other = t.copy(url = "/comic/other")
        fake.fails = true
        val failed = List(2) { async(Dispatchers.Default) { runCatching { store.details(other) } } }.awaitAll()
        assertTrue(failed.all { it.exceptionOrNull()?.message == "HTTP 500" }, failed.toString())
        assertEquals(2, fake.asked.get())
        assertTrue(scope.isActive)
        fake.fails = false
        assertEquals("Comic Freaks", store.details(other).title.name)
        assertEquals(3, fake.asked.get())
    }
}
