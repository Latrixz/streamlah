package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * An extension that is the way out of every request (ByeDPI's local proxy, against blocking) starts its proxy as it loads:
 * loaded as the app starts, as in CloudStream, not only when a source of its own is used. The rest wait to be used.
 */
class WaysOutTest {
    private val files = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val dir = File.createTempFile("plugins", "").let { it.delete(); it.mkdirs(); it }
    private val asked = java.util.Collections.synchronizedList(ArrayList<String>())
    /** What the engine says of ByeDPI: a proxy of its own (the engine sees its proxy chooser in place). */
    @Volatile private var proxies = false
    private fun store(): Store {
        val real = DesktopPlatform(dir, dir, scope)
        val p = object : Platform by real {
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun engine(request: String): String {
                val path = Regex("\"path\":\"([^\"]+)\"").find(request)?.groupValues?.get(1)
                if ("loadPlugin" !in request || path == null) return """{"id":1,"result":{}}"""
                val name = File(path).name.substringBefore('-')
                asked += name
                val network = name.startsWith("ByeDPI") && proxies
                return """{"id":1,"result":{"providers":[{"name":"$name","hasMainPage":true,"sections":[]}],"network":$network}}"""
            }
            override suspend fun download(url: String, name: String) = File(dir, name).apply { writeText("dex") }.path
        }
        return Store(p, scope)
    }
    private suspend fun saved(what: String) { withTimeoutOrNull(5000) { while (files["saved.json"]?.contains(what) != true) delay(10) } ?: fail("not saved: $what") }
    private suspend fun askedFor(name: String) { withTimeoutOrNull(5000) { while (name !in asked) delay(10) } ?: fail("$name not loaded") }
    private fun on(f: suspend () -> Unit) = runBlocking { withContext(pool) { f() } }
    @AfterTest fun end() { scope.cancel(); dir.deleteRecursively() }

    @Test fun loadedAsTheAppStarts() = on {
        proxies = true
        val s = store(); s.start().join()
        // Films first: Home's source loads as it shows, whichever it is.
        s.toggleInstall(PluginInfo("Films", "Films", "u2", 1), Repo("r", "R")).join()
        s.toggleInstall(PluginInfo("Shows", "Shows", "u3", 1), Repo("r", "R")).join()
        s.toggleInstall(PluginInfo("ByeDPI", "ByeDPI", "u1", 6), Repo("r", "R")).join()
        saved("\"network\":true")
        assertEquals(listOf(false, false, true), s.saved.installed.map { it.network })
        asked.clear()
        // Started again: ByeDPI loads with nothing of its own opened; Shows waits to be used.
        val again = store(); again.start().join()
        askedFor("ByeDPI"); delay(300)
        assertFalse("Shows" in asked, "$asked")
        // Once loaded, using it loads it no more.
        runCatching { again.links(Title("A", "t", again.sources.first { it.name == "ByeDPI" }.id), "d") }
        assertEquals(1, asked.count { it == "ByeDPI" })
    }

    /** Its source is only a page of its own: never checked, nor said not working and offered for removal, as a user on Discord found. */
    @Test fun neverCheckedNorMarked() = on {
        proxies = true
        val s = store(); s.start().join()
        s.toggleInstall(PluginInfo("Films", "Films", "u2", 1), Repo("r", "R")).join()
        s.toggleInstall(PluginInfo("ByeDPI", "ByeDPI", "u1", 6), Repo("r", "R")).join()
        saved("\"network\":true")
        val bye = s.sources.first { it.name == "ByeDPI" }; val films = s.sources.first { it.name == "Films" }
        assertEquals(listOf("Films"), s.checkable.map { it.name })
        for (x in listOf(bye, films)) s.checks[x.id] = Store.SourceCheck(Store.Health.Broken, "Its home page is empty", at = s.platform.now())
        assertFalse(s.notWorking(bye.id)); assertFalse(s.resting(bye.id))
        assertTrue(s.notWorking(films.id)); assertTrue(s.resting(films.id))
    }

    @Test fun learntWhenUsed() = on {
        // Installed before the engine said so: learnt the first time it loads, and loaded at each start after.
        // Another first: Home's source loads as it shows, whichever it is.
        val s = store(); s.start().join()
        s.toggleInstall(PluginInfo("Films", "Films", "u2", 1), Repo("r", "R")).join()
        s.toggleInstall(PluginInfo("ByeDPI", "ByeDPI", "u1", 6), Repo("r", "R")).join(); saved("\"internalName\":\"ByeDPI\"")
        assertFalse(s.saved.installed.first { it.key == "ByeDPI" }.network)
        proxies = true
        asked.clear()
        val next = store(); next.start().join(); delay(300)
        assertFalse("ByeDPI" in asked, "loaded at start before it said so: $asked")
        runCatching { next.links(Title("A", "t", next.sources.first { it.name == "ByeDPI" }.id), "d") }
        saved("\"network\":true")
        asked.clear()
        val last = store(); last.start().join()
        askedFor("ByeDPI")
    }
}
