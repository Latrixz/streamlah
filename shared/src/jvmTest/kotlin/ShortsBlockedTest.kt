package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * A Private DNS that blocks cutt.ly (ControlD's free filter answers 0.0.0.0): AIOlist, the app's own directory, found nothing in
 * Discover until it was turned off (Discord, 2026-12-21). Now AIOlist is read at its own address where its short link can't be
 * had, and any other code says why it can't be looked up.
 */
class ShortsBlockedTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val own = "https://raw.githubusercontent.com/Latrixz/cloudstream-asian/main/directory.json"
    private val web = mapOf(
        own to """{"lists":[{"kind":"cloudstream","url":"https://cs/repo.json"}]}""",
        "https://cs/repo.json" to """{"name":"Asian list","pluginLists":["https://cs/plugins.json"]}""",
        "https://cs/plugins.json" to """[{"internalName":"Kisskh","name":"Kisskh","url":"https://cs/k.cs3","version":3,"tvTypes":["AsianDrama"],"language":"en"}]""",
    )

    private fun store(blocked: Boolean): Store {
        val files = HashMap<String, String>()
        val p = object : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope) {
            override suspend fun fetch(url: String): String {
                if (blocked && url.startsWith("https://cutt.ly/")) throw java.net.ConnectException("Connection refused")
                return web[url] ?: throw java.io.IOException("HTTP 404")
            }
            override suspend fun follow(url: String) = url to fetch(url)
            override suspend fun knownHere(host: String) = !(blocked && host == "cutt.ly")
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override val reads = false
        }
        return Store(p, scope).also { runBlocking { it.start().join() } }
    }

    @Test fun aioListReadAtItsOwnAddress() = runBlocking {
        val s = store(blocked = true)
        s.setPrefs { it.copy(directory = "https://cutt.ly/AIOlist") }
        val d = s.discovery; d.reset()
        withTimeout(10_000) { while (d.loading || d.offers.isEmpty()) delay(20) }
        assertEquals(listOf("Kisskh"), d.offers.map { it.name })
        // Still kept (and shown) as its code.
        assertEquals("https://cutt.ly/AIOlist", s.prefs.directory)
    }

    @Test fun otherCodesSayWhy() = runBlocking {
        val s = store(blocked = true)
        assertEquals(tr("This network or its Private DNS blocks {1}, where codes are looked up. Turn on Secure DNS in Settings, or paste the address instead", "cutt.ly"),
            s.shortsBlocked(listAddresses("somecode")))
        // With Secure DNS on, the system's DNS isn't what the app asks.
        s.setPrefs { it.copy(dns = Resolver.Cloudflare) }
        assertNull(s.shortsBlocked(listAddresses("somecode")))
        assertNull(store(blocked = false).shortsBlocked(listAddresses("somecode")))
        // An address that is no short link is never said so.
        assertNull(store(blocked = true).shortsBlocked(listOf("https://cs/repo.json")))
    }
}
