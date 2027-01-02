package com.streamlah

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import kotlin.test.*

/** An add-on that says nothing for longer than a page is waited for still gives its streams (Cookie.Dept, Discord: AIOStreams over http add-ons, 22 to 36 s, "could not find any streams"). */
class SlowAddonTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val answer = """{"streams":[{"name":"AIO 1080p","url":"https://h/aio.mp4"}]}"""
    private fun <T> served(silentMs: Long, use: suspend (String) -> T): T {
        val pool = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = pool
            createContext("/") { x ->
                val manifest = x.requestURI.path.endsWith("manifest.json")
                runCatching {
                    if (!manifest) Thread.sleep(silentMs)
                    val b = (if (manifest) """{"id":"aio","name":"AIOStreams","version":"2","types":["movie","series"],"resources":["stream"],"idPrefixes":["tt"],"catalogs":[]}""" else answer).toByteArray()
                    x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.use { it.write(b) }
                }
            }
            start()
        }
        return try { runBlocking { use("http://127.0.0.1:${server.address.port}") } } finally { server.stop(0); pool.shutdownNow() }
    }
    private fun real() = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)

    /** The whole way, over the real network client: silent for 28 s, more than either old limit (10 s without a word, 25 s in all). */
    @Test fun streamsOfASlowOne() = served(28_000) { at ->
        val s = Store(object : Platform by real() {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
        }, scope)
        s.start().join(); assertTrue(s.addAddon(at).await())
        assertEquals(listOf("https://h/aio.mp4"), s.streams(Title("A film", "movie|tt1", STREMIO_ID, type = "Movie"), "movie|tt1").links.map { it.url })
    }
    /** Anything else is given up on as soon as before. */
    @Test fun othersAsBefore() = served(28_000) { at ->
        val from = System.currentTimeMillis(); assertFails { real().fetch("$at/x") }
        assertTrue(System.currentTimeMillis() - from in 9_000..16_000)
    }
    /** No longer wanted: let go at once, not once the server answers. */
    @Test fun letGo() = served(28_000) { at ->
        val asked = scope.launch { withContext(Patience(ADDON_MS)) { real().fetch("$at/x") } }
        delay(1500); val from = System.currentTimeMillis(); asked.cancelAndJoin()
        assertTrue(System.currentTimeMillis() - from < 2000)
    }
}
