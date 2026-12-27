package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

/** A CloudStream source's Home rows (MovieFox has 24, StreamHubOne 41): asked a few at a time, shown in the source's order. */
class HomeRowsTest {
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val dir = File.createTempFile("rows", "").let { it.delete(); it.mkdirs(); it }
    private val now = AtomicInteger(); private val most = AtomicInteger()
    private fun store(low: Boolean): Store {
        val real = DesktopPlatform(dir, dir, scope)
        return Store(object : Platform by real {
            override val lowMemory = low
            override suspend fun download(url: String, name: String) = File(dir, name).apply { writeText("dex") }.path
            override suspend fun engine(request: String): String {
                val o = Json.parseToJsonElement(request).jsonObject
                val p = o["params"]?.jsonObject
                fun ok(r: JsonElement) = buildJsonObject { put("id", 1); put("result", r) }.toString()
                return when (o["method"]!!.jsonPrimitive.content) {
                    "loadPlugin" -> ok(buildJsonObject { putJsonArray("providers") { addJsonObject { put("name", "Fox"); put("hasMainPage", true); putJsonArray("sections") { (1..12).forEach { add("Row $it") } } } } })
                    "mainPage" -> {
                        val row = p!!["section"]!!.jsonPrimitive.content; val n = row.removePrefix("Row ").toInt()
                        most.accumulateAndGet(now.incrementAndGet(), ::maxOf)
                        delay(if (n % 2 == 1) 60L else 10L); now.decrementAndGet()
                        ok(buildJsonObject { putJsonArray("sections") { addJsonObject {
                            put("name", row); if (n == 3) put("error", "gone") else putJsonArray("items") { addJsonObject { put("name", "T$n"); put("url", "/$n"); put("type", "Movie") } }
                        } } })
                    }
                    else -> ok(JsonObject(emptyMap()))
                }
            }
        }, scope)
    }
    @AfterTest fun end() { scope.cancel(); dir.deleteRecursively() }

    private fun shown(low: Boolean) = runBlocking { withContext(pool) {
        val s = store(low); s.start().join()
        s.toggleInstall(PluginInfo("Fox", "Fox", "u1", 1, tvTypes = listOf("Movie")), Repo("r", "R")).join()
        s.showHome()
        withTimeoutOrNull(10_000) { while (s.homeLoading || s.rows.size < 11) delay(10) } ?: fail("only ${s.rows.map { it.name }}")
        s.rows.map { it.name }
    } }
    private val inOrder = (1..12).filter { it != 3 }.map { "Row $it" }

    @Test fun aFewAtATimeInTheirOrder() { assertEquals(inOrder, shown(low = false)); assertEquals(4, most.get()) }
    @Test fun oneByOneWithLittleMemory() { assertEquals(inOrder, shown(low = true)); assertEquals(1, most.get()) }
}
