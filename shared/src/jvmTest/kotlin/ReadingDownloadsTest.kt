package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

/** Manga's pages and novels' chapters downloaded several at once (Great_love_immortal, Discord: slow), slower where a site won't have it. */
class ReadingDownloadsTest {
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val dir = File(System.getProperty("java.io.tmpdir"), "reading-downloads-" + System.nanoTime()).apply { mkdirs() }
    private val now = AtomicInteger(); private val most = AtomicInteger(); private val asked = AtomicInteger()
    /** How many at once the site lets be asked for; more, and it answers 429. */
    @Volatile private var lets = 99
    @AfterTest fun end() { scope.cancel(); pool.close(); dir.deleteRecursively() }

    private suspend fun <T> site(f: () -> T): T {
        asked.incrementAndGet(); val n = now.incrementAndGet(); most.accumulateAndGet(n, ::maxOf)
        try { delay(60); if (n > lets) throw EngineError("HTTP error 429"); return f() } finally { now.decrementAndGet() }
    }
    private inner class Fake(real: Platform, override val lowMemory: Boolean) : Platform by real {
        val files = HashMap<String, String>()
        override suspend fun read(name: String) = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
        override fun places() = listOf(KeepPlace(dir.path, "Here"))
        override fun homePlace() = places().first()
        override suspend fun download(url: String, name: String) = "/tmp/none/p"
        override suspend fun readBytes(path: String) = if (path.startsWith(dir.path)) File(path).takeIf { it.isFile }?.readBytes() else "exports.default = {}".encodeToByteArray()
        override val reads = true
        override val readsJars = false
        override suspend fun manga(request: String): String {
            val o = Json.parseToJsonElement(request).jsonObject; val p = o["params"]!!.jsonObject
            val result: JsonElement = when (o["method"]!!.jsonPrimitive.content) {
                "load" -> buildJsonObject { putJsonArray("sources") { addJsonObject { put("id", "9"); put("name", "Fire"); put("lang", "en") } } }
                "pages" -> buildJsonArray { repeat(12) { i -> addJsonObject { put("index", i); put("url", "/p/$i") } } }
                "image" -> try { site { val f = File(p["dir"]!!.jsonPrimitive.content, p["name"]!!.jsonPrimitive.content + ".img"); f.parentFile.mkdirs(); f.writeText(p["url"]!!.jsonPrimitive.content); JsonPrimitive(f.path) } }
                    catch (e: EngineError) { return buildJsonObject { put("error", e.message) }.toString() }
                else -> JsonObject(emptyMap())
            }
            return buildJsonObject { put("result", result) }.toString()
        }
        override suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long, ask: ScriptAsk?): String {
            val v = when { "\"about\"" in call -> buildJsonObject { put("id", "lnr") }; "\"chapter\"" in call -> site { JsonPrimitive("<p>Words.</p>") }; else -> JsonArray(emptyList()) }
            return buildJsonObject { put("value", v) }.toString()
        }
    }
    private fun store(low: Boolean = false) = Store(Fake(DesktopPlatform(dir, dir, scope), low), scope)
    private suspend fun Store.kept(n: Int) = withTimeoutOrNull(40_000) { while (downloads.all.count { it.state == Saved2.Done } != n) delay(20) } ?: fail(downloads.all.joinToString { "${it.state} ${it.why}" })
    private fun chapters(n: Int) = (1..n).map { Episode("Chapter $it", null, it, "{\"url\":\"/c/$it\"}", null, null, null) }

    private suspend fun manga(low: Boolean = false): Store {
        val s = store(low); s.start().join()
        // As pictures in a folder: made one file, its pages are no longer told apart.
        s.setPrefs { it.copy(turning = it.turning.copy(mangaFolders = true)) }
        s.toggleInstall(PluginInfo("fire", "Fire", "b.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        s.downloads.add(Title("Peak", "/m/peak", "fire/Fire", type = MangaParts.KIND), chapters(1), false, null, 0); s.kept(1)
        // In their order, whichever came first.
        assertEquals((0 until 12).map { "/p/$it" }, s.downloads.all[0].pages.map { File(it).readText() })
        return s
    }
    private suspend fun novel(low: Boolean = false, one: Boolean = false) {
        val s = store(low); s.start().join()
        if (one) s.setPrefs { it.copy(downloadsAtOnce = 1) }
        s.toggleInstall(PluginInfo("lnr", "Novel Full", "u", language = "en", tvTypes = listOf(NovelParts.KIND)), Repo("k", "LNReader", novel = true)).join()
        s.downloads.add(Title("Peak", "/n/peak", "lnr/Novel Full", type = NovelParts.KIND), chapters(12), false, null, 0); s.kept(12)
    }

    @Test fun pagesTogether() = runBlocking(pool) { manga(); assertEquals(4, most.get()); assertEquals(12, asked.get()) }
    @Test fun pagesOnLittleMemory() = runBlocking(pool) { manga(low = true); assertEquals(2, most.get()) }
    /** A site that lets one page be asked for at a time: all of them kept all the same, the chapter never begun again. */
    @Test fun pagesWhereRefused() = runBlocking(pool) { lets = 1; manga(); assertTrue(asked.get() < 24, "${asked.get()} asked") }
    @Test fun chaptersTogether() = runBlocking(pool) { novel(); assertEquals(4, most.get()); assertEquals(12, asked.get()) }
    @Test fun chaptersOneAtATimeWhereChosen() = runBlocking(pool) { novel(one = true); assertEquals(1, most.get()) }
    @Test fun chaptersOnLittleMemory() = runBlocking(pool) { novel(low = true); assertEquals(2, most.get()) }
    @Test fun chaptersWhereRefused() = runBlocking(pool) { lets = 2; novel(); assertTrue(asked.get() < 24, "${asked.get()} asked") }
}
