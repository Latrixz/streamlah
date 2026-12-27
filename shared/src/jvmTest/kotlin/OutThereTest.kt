package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * Eclipsia's streams come by an address of its own server on the device, which only passes a list on, and as slowly as the extension is
 * busy (9 to 12 s on an iPhone): they are asked for at the address behind it, and by the one given where none of those played.
 */
class OutThereTest {
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val dir = File.createTempFile("outthere", "").let { it.delete(); it.mkdirs(); it }
    private val files = java.util.concurrent.ConcurrentHashMap<String, String>()
    @AfterTest fun end() { scope.cancel(); dir.deleteRecursively() }

    @Test fun askedForDirectly() = runBlocking {
        withContext(pool) {
            val real = DesktopPlatform(dir, dir, scope)
            val p = object : Platform by real {
                override suspend fun read(name: String) = files[name]
                override suspend fun write(name: String, text: String) { files[name] = text }
                override suspend fun engine(request: String): String = when (Regex("\"method\":\"([^\"]+)\"").find(request)!!.groupValues[1]) {
                    "loadPlugin" -> """{"id":1,"result":{"providers":[{"name":"Films","hasMainPage":false,"sections":[]}]}}"""
                    "loadLinks" -> """{"id":1,"result":{"links":[
                        {"name":"Orion","url":"http://127.0.0.1:5000/g/0123456789abcdef.m3u8","type":"M3U8","quality":1080,"referer":"https://own/","headers":{"X-Own":"1"},"out":{"url":"https://far/list.m3u8","headers":{"referer":"https://site/"}}},
                        {"name":"Written","url":"http://127.0.0.1:5000/p/fedcba9876543210.m3u8","type":"M3U8","quality":1080},
                        {"name":"Open","url":"https://cdn/open.m3u8","type":"M3U8","quality":1080}],"subtitles":[]}}"""
                    else -> """{"id":1,"result":{}}"""
                }
                override suspend fun download(url: String, name: String) = File(dir, name).apply { writeText("dex") }.path
            }
            val s = Store(p, scope); s.start().join()
            s.toggleInstall(PluginInfo("Films", "Films", "u1", 1), Repo("r", "R")).join()
            val t = Title("A film", "t", s.sources.first { it.name == "Films" }.id, type = "Movie")
            val got = s.links(t, "d").links
            assertEquals("https://far/list.m3u8", got.first { it.name == "Orion" }.url)
            assertEquals(mapOf("X-Own" to "1", "referer" to "https://site/"), got.first { it.name == "Orion" }.headers, "what its server asks with, before the stream's own")
            assertEquals("http://127.0.0.1:5000/p/fedcba9876543210.m3u8", got.first { it.name == "Written" }.url, "a list the extension wrote itself is only there")
            s.asGiven += "d"
            assertEquals("http://127.0.0.1:5000/g/0123456789abcdef.m3u8", s.links(t, "d").links.first { it.name == "Orion" }.url)
        }
    }
}
