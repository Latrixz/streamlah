package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/**
 * Neko on Discord: the app's folder on Windows was hundreds of home-<n>.json beside its own files. Home's rows of each source,
 * kept only to show sooner, are in a folder of their own ([CACHE]) that can be deleted whole; those from before are moved there.
 */
class HomeCacheTest {
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val dir = File.createTempFile("data", "").let { it.delete(); it.mkdirs(); it }
    private fun store(): Store {
        val real = DesktopPlatform(dir, dir, scope)
        return Store(object : Platform by real {
            override suspend fun download(url: String, name: String) = File(dir, name).apply { writeText("dex") }.path
            override suspend fun engine(request: String): String {
                val o = Json.parseToJsonElement(request).jsonObject
                val p = o["params"]?.jsonObject
                fun ok(r: JsonElement) = buildJsonObject { put("id", 1); put("result", r) }.toString()
                return when (o["method"]!!.jsonPrimitive.content) {
                    "loadPlugin" -> ok(buildJsonObject { putJsonArray("providers") { addJsonObject { put("name", (p!!["url"] as JsonPrimitive).content); put("hasMainPage", true); putJsonArray("sections") {} } } })
                    "mainPage" -> ok(buildJsonObject { putJsonArray("sections") { addJsonObject { put("name", "Popular"); put("hasNext", false); putJsonArray("items") {
                        addJsonObject { put("name", "A drama"); put("url", "/a"); put("type", "TvSeries") } } } } })
                    else -> ok(JsonObject(emptyMap()))
                }
            }
        }, scope)
    }
    private fun on(f: suspend () -> Unit) = runBlocking { withContext(pool) { f() } }
    @AfterTest fun end() { scope.cancel(); dir.deleteRecursively() }

    @Test fun oldOnesMovedAndNewOnesInTheFolder() = on {
        File(dir, "home-1229631459.json").writeText("[]")
        File(dir, "home--1460662203.json").writeText("")
        File(dir, "space-a7bzcfqzrsjj9w88-home-7209e54539fbd531.txt").writeText("sealed")
        File(dir, "space-a7bzcfqzrsjj9w88.txt").writeText("the space")
        val s = store(); s.start().join()
        assertEquals("[]", File(dir, "$CACHE/home-1229631459.json").readText())
        assertEquals("sealed", File(dir, "$CACHE/space-a7bzcfqzrsjj9w88-home-7209e54539fbd531.txt").readText())
        assertFalse(File(dir, "$CACHE/home--1460662203.json").exists(), "an empty one (a source taken away) just goes")
        assertTrue(dir.list()!!.none { it.startsWith("home-") || "-home-" in it }, dir.list()!!.joinToString())
        assertEquals("the space", File(dir, "space-a7bzcfqzrsjj9w88.txt").readText(), "the space itself stays")

        s.toggleInstall(PluginInfo("Kisskh", "Kisskh", "u1", 1, tvTypes = listOf("TvSeries")), Repo("r", "R")).join()
        s.showHome()
        val kept = File(dir, CACHE).let { c -> withTimeoutOrNull(5000) { while (c.list()!!.none { f -> File(c, f).readText().contains("A drama") }) delay(10); true } }
        assertNotNull(kept, "Home's rows kept in the folder")
        assertTrue(dir.list()!!.none { it.startsWith("home-") }, dir.list()!!.joinToString())

        // Deleted whole, Home's rows are only asked again.
        File(dir, CACHE).deleteRecursively()
        s.showHome()
        withTimeoutOrNull(5000) { while (File(dir, CACHE).list()?.isNotEmpty() != true) delay(10) } ?: fail("not kept again")
        assertEquals("A drama", s.rows.single().items.single().name)
    }
}
