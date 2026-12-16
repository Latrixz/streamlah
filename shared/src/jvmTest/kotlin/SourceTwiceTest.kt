package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import java.io.File
import kotlin.test.*

/**
 * A source listed twice with one id is there once, as pages key their lists by it: the owner's iPhone hung on the Sources page
 * at a fresh start (Key "MovieFox/MovieFox" was already used), a phone's one column giving each copy a line of its own.
 */
class SourceTwiceTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    @AfterTest fun end() { scope.cancel() }
    @Test fun once() {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val fox = Source("MovieFox", "MovieFox", "hi", true, types = listOf("Movie"))
        val info = PluginInfo("MovieFox", url = "https://x/MovieFox.cs3", version = 26)
        val kept = Saved(installed = listOf(Installed(info, "/tmp/none/MovieFox.cs3", listOf(fox, fox), "https://x/repo.json", "MovieFox")), currentSource = fox.id)
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = if (name == "saved.json") kotlinx.serialization.json.Json.encodeToString(kept) else null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String = throw Exception("offline")
        }
        val s = Store(p, scope)
        runBlocking { s.start().join() }
        assertEquals(listOf(fox.id), s.sources.filter { it.plugin == "MovieFox" }.map { it.id })
        assertEquals(listOf(fox.id), s.homeSources.map { it.id })
        assertEquals(listOf(fox.id), s.mediaSources.map { it.id })
    }
}
