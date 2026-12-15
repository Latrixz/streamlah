package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * An extension the engine has let go of (or an engine started again) is loaded again and asked once more, where it needed the
 * app started again; and where the engine's memory is small (an iPhone's), one installed is let go once its sources are named.
 */
class EngineLostTest {
    private val files = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val dir = File.createTempFile("plugins", "").let { it.delete(); it.mkdirs(); it }
    private val asked = java.util.Collections.synchronizedList(ArrayList<String>())
    /** Whether the engine has the extension loaded now. */
    @Volatile private var has = false
    private fun store(keeps: Boolean = true): Store {
        val real = DesktopPlatform(dir, dir, scope)
        val p = object : Platform by real {
            override val keepsInstalled = keeps
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun engine(request: String): String {
                val method = Regex("\"method\":\"([^\"]+)\"").find(request)!!.groupValues[1]
                asked += method
                return when (method) {
                    "loadPlugin" -> { has = true; """{"id":1,"result":{"providers":[{"name":"Films","hasMainPage":false,"sections":[]}]}}""" }
                    "unloadPlugin" -> { has = false; """{"id":1,"result":{}}""" }
                    "loadLinks" -> if (has) """{"id":1,"result":{"links":[{"name":"S","url":"https://x/v.m3u8","type":"M3U8"}],"subtitles":[]}}"""
                        else """{"id":1,"error":{"message":"no loaded provider named 'Films'"}}"""
                    else -> """{"id":1,"result":{}}"""
                }
            }
            override suspend fun download(url: String, name: String) = File(dir, name).apply { writeText("dex") }.path
        }
        return Store(p, scope)
    }
    private fun on(f: suspend () -> Unit) = runBlocking { withContext(pool) { f() } }
    @AfterTest fun end() { scope.cancel(); dir.deleteRecursively() }

    @Test fun loadedAgainWhenTheEngineLostIt() = on {
        val s = store(); s.start().join()
        s.toggleInstall(PluginInfo("Films", "Films", "u1", 1), Repo("r", "R")).join()
        val films = s.sources.first { it.name == "Films" }
        // The engine started again behind the app's back: what it had is gone.
        has = false; asked.clear()
        val got = s.links(Title("A", "t", films.id), "d")
        assertEquals(listOf("https://x/v.m3u8"), got.links.map { it.url })
        assertEquals(listOf("loadLinks", "loadPlugin", "loadLinks"), asked.toList())
    }

    @Test fun letGoAfterInstallWhereMemoryIsSmall() = on {
        val s = store(keeps = false); s.start().join()
        s.toggleInstall(PluginInfo("Films", "Films", "u1", 1), Repo("r", "R")).join()
        assertEquals(listOf("Films"), s.saved.installed.flatMap { it.sources.map { x -> x.name } })
        assertTrue("unloadPlugin" in asked, "$asked")
        // Used, it loads as after a restart.
        asked.clear()
        s.links(Title("A", "t", s.sources.first { it.name == "Films" }.id), "d")
        assertEquals("loadPlugin", asked.first(), "$asked")
    }

    @Test fun keptLoadedElsewhere() = on {
        val s = store(); s.start().join()
        s.toggleInstall(PluginInfo("Films", "Films", "u1", 1), Repo("r", "R")).join()
        assertFalse("unloadPlugin" in asked, "$asked")
    }
}
