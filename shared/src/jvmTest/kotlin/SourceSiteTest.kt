package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * Issue 34: a CloudStream source whose site waits behind Cloudflare's check. Its own address (mainUrl, as its extension
 * names it) is kept, so its site can be opened in the app's own browser from its menu on Sources, or where its Home didn't
 * load, and the check passed there.
 */
class SourceSiteTest {
    private val files = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val dir = File.createTempFile("plugins", "").let { it.delete(); it.mkdirs(); it }
    private val visited = java.util.Collections.synchronizedList(ArrayList<String>())
    private fun store(browser: Boolean = true): Store {
        val real = DesktopPlatform(dir, dir, scope)
        val p = object : Platform by real {
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun engine(request: String): String {
                val path = Regex("\"path\":\"([^\"]+)\"").find(request)?.groupValues?.get(1)
                if ("loadPlugin" !in request || path == null) return """{"id":1,"result":{}}"""
                val name = File(path).name.substringBefore('-')
                val site = if (name == "Reelfren") ""","mainUrl":"https://reelfren.example"""" else if (name == "Odd") ",\"mainUrl\":\"\"" else ""
                return """{"id":1,"result":{"providers":[{"name":"$name","hasMainPage":true,"sections":[]$site}]}}"""
            }
            override suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long, ask: ScriptAsk?) = """{"value":{"id":"webnovel"}}"""
            override suspend fun download(url: String, name: String) = File(dir, name).apply { writeText("dex") }.path
            override val visits get() = browser
            override suspend fun visit(url: String, agent: String?): Map<String, String>? { visited += url; return mapOf("cf_clearance" to "x") }
        }
        return Store(p, scope)
    }
    private fun on(f: suspend () -> Unit) = runBlocking { withContext(pool) { f() } }
    @AfterTest fun end() { scope.cancel(); dir.deleteRecursively() }

    @Test fun keptAndVisited() = on {
        val s = store(); s.start().join()
        s.toggleInstall(PluginInfo("Reelfren", "Reelfren", "u1", 1), Repo("r", "R")).join()
        s.toggleInstall(PluginInfo("Odd", "Odd", "u2", 1), Repo("r", "R")).join()
        val reel = s.sources.first { it.name == "Reelfren" }; val odd = s.sources.first { it.name == "Odd" }
        assertEquals("https://reelfren.example", reel.site)
        // Kept as it was saved: known again before its extension starts.
        withTimeoutOrNull(5000) { while (files["saved.json"]?.contains("reelfren.example") != true) delay(10) } ?: fail("not saved")
        assertNull(odd.site, "an address that isn't one")
        assertTrue(s.hasSite(reel)); assertFalse(s.hasSite(odd))
        assertTrue(s.visitSource(reel)); assertEquals(listOf("https://reelfren.example"), visited.toList())
        assertFalse(s.visitSource(odd)); assertEquals(1, visited.size)
    }

    /** An LNReader plugin's (Lims, Discord): its list names its site, one installed by an older version has it as its description alone; one with none offers nothing. */
    @Test fun novelPlugins() = on {
        val s = store(); s.start().join()
        val list = Repo("n", "LNReader", novel = true)
        val web = NovelParts.plugin(kotlinx.serialization.json.buildJsonObject {
            for ((k, v) in listOf("id" to "webnovel", "name" to "Webnovel", "site" to "https://www.webnovel.com", "lang" to "English", "version" to "1.1.0", "url" to "u1")) put(k, kotlinx.serialization.json.JsonPrimitive(v))
        })!!
        s.toggleInstall(web, list).join()
        s.toggleInstall(PluginInfo("old", "Old", "u2", 1, description = "https://old.example/", tvTypes = listOf(NovelParts.KIND)), list).join()
        s.toggleInstall(PluginInfo("none", "None", "u3", 1, tvTypes = listOf(NovelParts.KIND)), list).join()
        fun named(n: String) = s.sources.first { it.name == n }.also { assertTrue(it.novel) }
        assertTrue(s.hasSite(named("Webnovel"))); assertTrue(s.visitSource(named("Webnovel")))
        assertTrue(s.hasSite(named("Old"))); assertTrue(s.visitSource(named("Old")))
        assertEquals(listOf("https://www.webnovel.com/", "https://old.example/"), visited.toList())
        assertFalse(s.hasSite(named("None"))); assertFalse(s.visitSource(named("None"))); assertEquals(2, visited.size)
    }

    /**
     * Opened in the Browser's own page where the app has one (Lims, Discord): as the source's extension asks, its cookies once it is
     * closed; where this device's Browser has no page, the platform's plain one; taken away unclosed, been there all the same.
     */
    @Test fun inTheBrowsersPage() = on { coroutineScope {
        val s = store(); s.start().join()
        s.toggleInstall(PluginInfo("Reelfren", "Reelfren", "u1", 1), Repo("r", "R")).join()
        val reel = s.sources.first { it.name == "Reelfren" }
        val nav = Nav(); s.keptNav = "p" to nav
        suspend fun opened(): Screen.Site = withTimeout(3000) { while (nav.visiting == null) delay(10); nav.visiting!! }
        var going = async { s.visitSource(reel) }
        var page = opened()
        assertEquals("https://reelfren.example", page.url); assertNotNull(page.visit)
        assertTrue(nav.stack.isEmpty(), "over the pages, not one of them")
        page.visit!!.done.complete(mapOf("cf_clearance" to "y")); nav.visiting = null
        assertTrue(going.await()); assertTrue(visited.isEmpty(), "not the plain page")
        going = async { s.visitSource(reel) }
        page = opened(); page.visit!!.done.complete(null); nav.visiting = null
        assertTrue(going.await()); assertEquals(listOf("https://reelfren.example"), visited.toList())
        going = async { s.visitSource(reel) }
        page = opened(); nav.visiting = null
        assertTrue(withTimeout(4000) { going.await() }); assertEquals(1, visited.size)
    } }

    /** Where the device has no browser of the app's own, nothing is offered. */
    @Test fun noBrowserNothingOffered() = on {
        val s = store(browser = false); s.start().join()
        s.toggleInstall(PluginInfo("Reelfren", "Reelfren", "u1", 1), Repo("r", "R")).join()
        assertFalse(s.hasSite(s.sources.first { it.name == "Reelfren" }))
    }
}
