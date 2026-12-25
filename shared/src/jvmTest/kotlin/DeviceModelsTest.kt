package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import kotlin.test.*

/**
 * Translating on the device: which model fits a device's memory, and a model's download (from Hugging Face, else ModelScope,
 * on from the same byte), waiting for Wi-Fi or room, a damaged file fetched again, and going on after the app opens again.
 * Its translation asked of the device's engine as the person's own AI is.
 */
class DeviceModelsTest {
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val dir = File(System.getProperty("java.io.tmpdir"), "device-models-" + System.nanoTime()).apply { mkdirs() }
    @AfterTest fun end() { scope.cancel(); pool.close(); dir.deleteRecursively(); deviceModel = { null }; ownAi = { null } }

    /** Files only as their sizes; a fetch reaches [reach] (from the byte it starts at) and fails there where [fails]. */
    private inner class Fake(real: Platform) : Platform by real {
        val files = HashMap<String, String>()
        val sizes = HashMap<String, Long>()
        val fetched = mutableListOf<Pair<String, Long>>()
        @Volatile var onMobile = false
        @Volatile var free = 100_000_000_000L
        @Volatile var damaged = 0
        var reach: (url: String, from: Long, total: Long) -> Pair<Long, Boolean> = { _, _, total -> total to false }
        override val metered get() = onMobile
        override suspend fun read(name: String) = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
        override fun dataPath(name: String) = "${dir.path}/$name"
        override val memoryBytes get() = 7_400_000_000L
        override fun freeBytes(path: String) = free
        override fun fileThere(path: String) = (sizes[path] ?: 0) > 0
        override suspend fun delete(path: String) { sizes.remove(path) }
        override suspend fun moveFile(from: String, to: String): Boolean { sizes[to] = sizes.remove(from) ?: return false; return true }
        override suspend fun fetchTo(url: String, path: String, total: Long, told: (Long) -> Boolean): Long {
            val from = sizes[path] ?: 0L
            fetched += url to from
            val (to, fails) = reach(url, from, total)
            sizes[path] = to; told(to)
            if (fails) throw IOException("cut off")
            return to
        }
        override suspend fun sha256Of(path: String) = if (damaged-- > 0) "0".repeat(64) else DeviceModel.entries.first { path.endsWith(it.file + ".part") }.sha256
        val engine = Engine()
        override val deviceAi: DeviceAi get() = engine
        inner class Engine : DeviceAi {
            @Volatile var short = false
            /** Android's: its pack still to come ([needs]), which fails [engineFails] times. */
            @Volatile var pack = 0L
            @Volatile var engineFails = 0
            override val needs get() = pack
            override suspend fun fetchEngine(told: (Long) -> Boolean): Boolean {
                fetched += "engine" to 0L
                if (engineFails-- > 0) return false
                told(pack); pack = 0; return true
            }
            override suspend fun chat(path: String, ask: String): String {
                if (short) throw DeviceShort()
                val msgs = Json.parseToJsonElement(ask).jsonObject["messages"]!!.jsonArray
                // Numbered, and answered so.
                val texts = Json.parseToJsonElement((msgs[1].jsonObject["content"] as JsonPrimitive).content).jsonObject.mapValues { (it.value as JsonPrimitive).content }
                val said = Json.encodeToString(MapSerializer(String.serializer(), String.serializer()), texts.mapValues { "${it.value} (${path.substringAfterLast('/')})".uppercase() })
                return """{"choices":[{"message":{"content":${JsonPrimitive(said)}}}]}"""
            }
        }
        override fun note(text: String) {}
    }

    private suspend fun until(why: String, f: () -> Boolean) { withTimeoutOrNull(15_000) { while (!f()) delay(20) } ?: fail(why()) }
    private fun why() = "timed out"

    private suspend fun open(f: Fake = Fake(DesktopPlatform(dir, dir, scope))): Pair<Store, Fake> {
        val store = Store(f, scope); store.start().join(); return store to f
    }

    @Test fun memory() {
        assertEquals(8, soldMemory(7_400_000_000L)); assertEquals(6, soldMemory(5_600_000_000L)); assertEquals(4, soldMemory(3_700_000_000L))
        assertEquals(12, soldMemory(11_300_000_000L)); assertEquals(16, soldMemory(17_179_869_184L)); assertEquals(16, soldMemory(17_000_000_000L)); assertEquals(0, soldMemory(0))
        // A phone's best is no bigger than 4B; a computer's 8B from 12 GB.
        assertNull(bestModel(3, true)); assertEquals(DeviceModel.Small, bestModel(4, true)); assertEquals(DeviceModel.Small, bestModel(6, true))
        assertEquals(DeviceModel.Medium, bestModel(8, true)); assertEquals(DeviceModel.Medium, bestModel(16, true)); assertEquals(DeviceModel.Large, bestModel(16, false))
        assertEquals(ModelFit.Best, modelFit(DeviceModel.Small, 6, true)); assertEquals(ModelFit.Slower, modelFit(DeviceModel.Medium, 6, true))
        assertEquals(ModelFit.TooBig, modelFit(DeviceModel.Large, 6, true)); assertEquals(ModelFit.Fits, modelFit(DeviceModel.Small, 16, false))
        assertEquals(DeviceModel.entries.size, DeviceModel.entries.map { it.sha256 }.toSet().size)
        assertTrue(DeviceModel.entries.all { it.sources[0].startsWith("https://huggingface.co/Qwen/") && it.sources[1].startsWith("https://modelscope.cn/models/Qwen/") })
    }

    /** Where the engine comes apart (Android's pack), it is fetched first, counted in the room needed, and asked again where it failed. */
    @Test fun engineFirst() = runBlocking(pool) {
        val (store, f) = open()
        val m = DeviceModel.Small
        f.engine.pack = 13_000_000L
        assertEquals(m.bytes + 13_000_000L + MODEL_SPARE, store.models.room(m).first)
        f.engine.engineFails = 1
        store.models.download(m)
        until("not here") { m in store.models.here }
        assertEquals(listOf("engine" to 0L, "engine" to 0L, m.sources[0] to 0L), f.fetched)
        assertEquals(0L, f.engine.needs)
        // No room for both: nothing is fetched, the engine neither.
        f.fetched.clear(); f.engine.pack = 13_000_000L; f.free = DeviceModel.Medium.bytes + MODEL_SPARE
        store.models.download(DeviceModel.Medium)
        until("not said") { store.models.fetching[DeviceModel.Medium]?.why == ModelWhy.Room }
        assertTrue(f.fetched.isEmpty())
    }

    /** Cut off at Hugging Face, it goes on at ModelScope from the same byte; checked, it is here, and translates once used. */
    @Test fun downloadsOnFromTheSameByte() = runBlocking(pool) {
        val (store, f) = open()
        val m = DeviceModel.Small
        f.reach = { url, from, total -> if ("huggingface" in url) (total * 2 / 5) to true else total to false }
        store.models.download(m)
        until("not here") { m in store.models.here }
        assertEquals(listOf(m.sources[0] to 0L, m.sources[1] to m.bytes * 2 / 5), f.fetched)
        assertTrue(f.fileThere(store.models.path(m))); assertFalse(f.fileThere(store.models.path(m) + ".part"))
        assertTrue(store.models.fetching.isEmpty())
        // Here, it isn't used until chosen; then it translates, asked of the device's engine, nothing sent.
        assertEquals("", store.prefs.translator)
        store.models.use(m)
        assertEquals(DEVICE, store.prefs.translator)
        val ai = ownAiOf(store.prefs, store.saved.keys)!!
        assertTrue(ai.onDevice); assertEquals(store.models.path(m), ai.key)
        assertEquals(listOf("HELLO (QWEN3-1.7B-Q8_0.GGUF)", "..."), translateAll(f, listOf("hello", "..."), "fr", "en"))
        // Deleted, it is gone, and Google translates again.
        store.models.delete(m)
        until("still here") { !f.fileThere(store.models.path(m)) }
        assertEquals("", store.prefs.translator); assertNull(ownAiOf(store.prefs, store.saved.keys))
    }

    /** Only over Wi-Fi, on mobile data: it waits, and Use mobile data starts it. */
    @Test fun waitsForWifi() = runBlocking(pool) {
        val (store, f) = open()
        store.setPrefs { it.copy(downloadWifi = true) }
        f.onMobile = true
        val m = DeviceModel.Medium
        store.models.download(m)
        until("not waiting") { store.models.fetching[m]?.why == ModelWhy.Wifi }
        delay(200); assertTrue(f.fetched.isEmpty())
        store.models.useMobile(m)
        until("not here") { m in store.models.here }
        assertEquals(1, f.fetched.size)
    }

    /** Too little room: it doesn't begin, and says how much it needs; room made, Go on fetches it. */
    @Test fun needsRoom() = runBlocking(pool) {
        val (store, f) = open()
        val m = DeviceModel.Small
        f.free = 1_000_000_000L
        assertFalse(store.models.roomFor(m))
        assertEquals(m.bytes + MODEL_SPARE, store.models.room(m).first)
        store.models.download(m)
        until("not stopped for room") { store.models.fetching[m]?.why == ModelWhy.Room }
        assertTrue(f.fetched.isEmpty())
        f.free = 50_000_000_000L
        store.models.download(m)
        until("not here") { m in store.models.here }
    }

    /** A file damaged on the way is fetched again, from the start, once; damaged twice, it is said. */
    @Test fun damagedFetchedAgain() = runBlocking(pool) {
        val (store, f) = open()
        val m = DeviceModel.Small
        f.damaged = 1
        store.models.download(m)
        until("not here") { m in store.models.here }
        assertEquals(listOf(m.sources[0] to 0L, m.sources[1] to 0L), f.fetched)
        val (store2, f2) = open(Fake(DesktopPlatform(dir, dir, scope)))
        f2.damaged = 2
        store2.models.download(DeviceModel.Medium)
        until("not said damaged") { store2.models.fetching[DeviceModel.Medium]?.why == ModelWhy.Damaged }
        assertFalse(DeviceModel.Medium in store2.models.here)
    }

    /** Closed while it went: opened again, it goes on from where it was. */
    @Test fun goesOnWhenOpenedAgain() = runBlocking(pool) {
        val f = Fake(DesktopPlatform(dir, dir, scope))
        val (store, _) = open(f)
        val m = DeviceModel.Small
        f.reach = { _, _, total -> (total / 4) to true }
        store.models.download(m)
        until("not begun") { f.fetched.isNotEmpty() && f.files["models.json"]?.contains(m.id) == true }
        store.models.pause(m)
        f.reach = { _, _, total -> total to false }
        f.fetched.clear()
        // Paused isn't a choice kept: kept as being fetched, it goes on when the app opens again.
        val again = Models(store, f, scope)
        again.load()
        until("not here again") { m in again.here }
        assertEquals(m.bytes / 4, f.fetched.first().second)
    }

    /** No memory free to run it: said, and not sent anywhere else. */
    @Test fun memoryShort() = runBlocking(pool) {
        val (store, f) = open()
        val m = DeviceModel.Small
        store.models.download(m); until("not here") { m in store.models.here }
        store.models.use(m)
        f.engine.short = true
        ownAi = { ownAiOf(store.prefs, store.saved.keys) }
        assertNull(translateAll(f, listOf("hello"), "fr", "en"))
        // Said as memory, which the reader offers Google for; a chapter that goes again forgets it.
        assertTrue(aiTurnedAway?.short == true)
        f.engine.short = false
        assertNotNull(translateAll(f, listOf("hello"), "fr", "en")); assertNull(aiTurnedAway)
    }

    /** A chapter's paragraphs come as each few dozen are translated, the rest shown as they were meanwhile. */
    @Test fun paragraphsAsTheyCome() = runBlocking(pool) {
        val (store, f) = open()
        val m = DeviceModel.Small
        store.models.download(m); until("not here") { m in store.models.here }
        store.models.use(m)
        ownAi = { ownAiOf(store.prefs, store.saved.keys) }
        val text = (1..70).map { Passage.Text("paragraph $it") }
        val seen = mutableListOf<List<Passage>>()
        val all = translateChapter(f, "t|c-" + System.nanoTime(), text, "fr", "en", sofar = { seen += it })!!
        // Two of three asks shown before the end: 30 translated, then 60, the rest as they were.
        assertEquals(listOf(30, 60), seen.map { s -> s.count { (it as Passage.Text).text.startsWith("PARAGRAPH") } })
        assertEquals("paragraph 70", (seen[0][69] as Passage.Text).text)
        assertTrue(all.all { (it as Passage.Text).text.startsWith("PARAGRAPH") })
    }

    /** A page in the Browser by the model on this device: what is on the screen first, put in by each few dozen as they come. */
    @Test fun pageOnScreenFirst() = runBlocking(pool) {
        val (store, f) = open()
        val m = DeviceModel.Small
        store.models.download(m); until("not here") { m in store.models.here }
        store.models.use(m)
        ownAi = { ownAiOf(store.prefs, store.saved.keys) }
        val puts = mutableListOf<Pair<Int, Int>>()
        val view = object : SiteView("https://site.cn/", false) {
            @androidx.compose.runtime.Composable override fun Page(modifier: androidx.compose.ui.Modifier, toBar: () -> Unit) {}
            override fun focusPage() {}
            override fun back() = false
            override fun reload() {}
            override fun go(url: String) {}
            override fun pause() {}
            override fun resume() {}
            override fun close() {}
            override suspend fun cookies(url: String) = emptyMap<String, String>()
            override suspend fun agent() = ""
            override suspend fun eval(script: String): String? = when {
                script.contains("createTreeWalker(document.body,NodeFilter.SHOW_TEXT,{") -> Json.encodeToString(ListSerializer(String.serializer()), (1..95).map { "words $it" }).let { JsonPrimitive(it).toString() }
                script.contains("window.__slN||[]") -> {
                    val args = script.substringAfter("})(").removeSuffix(")")
                    val t = Json.parseToJsonElement(args.substringBeforeLast(",[")).jsonArray
                    val at = Json.parseToJsonElement("[" + args.substringAfterLast(",[")).jsonArray.map { it.jsonPrimitive.int }
                    puts += at.first() to t.size; ""
                }
                else -> ""
            }
        }
        assertTrue(translateSite(store, view))
        assertEquals(listOf(0 to 8, 8 to 16, 24 to 16, 40 to 16, 56 to 16, 72 to 16, 88 to 7), puts)
        // Shown as it was and translated again: all put back at once from what was kept, nothing asked.
        puts.clear()
        assertTrue(translateSite(store, view))
        assertEquals(listOf(0 to 95), puts)
    }

    /** The real fetch: stopped part way, it goes on from that byte (a Range ask, 206); the whole file's SHA-256 as it should be. */
    @Test fun fetchesOnFromItsByte() = runBlocking<Unit> {
        val body = ByteArray(3_000_000) { (it * 31 + 7).toByte() }
        val ranges = mutableListOf<String?>()
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/m.gguf") { x ->
            val r = x.requestHeaders.getFirst("Range"); ranges += r
            val from = r?.removePrefix("bytes=")?.substringBefore('-')?.toInt() ?: 0
            if (r != null) x.responseHeaders.add("Content-Range", "bytes $from-${body.size - 1}/${body.size}")
            x.sendResponseHeaders(if (r != null) 206 else 200, (body.size - from).toLong())
            x.responseBody.use { it.write(body, from, body.size - from) }
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/m.gguf"
            val path = File(dir, "m.gguf.part").path
            val http = okhttp3.OkHttpClient()
            val first = withContext(Dispatchers.IO) { fetchResuming(http, url, path, body.size.toLong()) { it < 1_000_000 } }
            assertTrue(first in 1_000_000 until body.size, "$first")
            val all = withContext(Dispatchers.IO) { fetchResuming(http, url, path, body.size.toLong()) { true } }
            assertEquals(body.size.toLong(), all)
            assertEquals(listOf(null, "bytes=$first-"), ranges)
            assertContentEquals(body, File(path).readBytes())
            val sha = java.security.MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }
            assertEquals(sha, sha256File(path))
        } finally { server.stop(0) }
    }
}
