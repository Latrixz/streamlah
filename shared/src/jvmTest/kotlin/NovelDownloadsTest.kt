package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/** A novel's chapters downloaded: their words and pictures kept as a page of their own, read from it when there is no connection. */
class NovelDownloadsTest {
    /** One thread, as the app's own: the downloads' list is changed on it alone. */
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val dir = File(System.getProperty("java.io.tmpdir"), "novel-downloads-" + System.nanoTime()).apply { mkdirs() }
    private val picture = byteArrayOf(1, 2, 3, 4, 5)
    @Volatile private var online = true
    private inner class Fake(real: Platform) : Platform by real {
        val files = HashMap<String, String>()
        override suspend fun read(name: String) = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
        override fun places() = listOf(KeepPlace(dir.path, "Here"))
        override fun homePlace() = places().first()
        override suspend fun download(url: String, name: String) = "/tmp/none/p.js"
        override suspend fun readBytes(path: String) = if (path.startsWith(dir.path)) File(path).takeIf { it.isFile }?.readBytes() else "exports.default = {}".encodeToByteArray()
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer = when {
            online && url == "https://pics.example/a.png" -> Answer(200, picture)
            // Google's translator, as capitals.
            online && "translate" in url -> { val qs = body.orEmpty().split('&').map { java.net.URLDecoder.decode(it.removePrefix("q="), "UTF-8") }; Answer(200, qs.joinToString(",", "[", "]") { "\"${it.uppercase().replace("\"", "\\\"")}\"" }.encodeToByteArray()) }
            else -> Answer(404, ByteArray(0))
        }
        override suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long, ask: ScriptAsk?): String {
            val v: JsonElement = when {
                "\"about\"" in call -> buildJsonObject { put("id", "lnr") }
                "\"chapter\"" in call -> if (online) JsonPrimitive("<h3>Chapter 1: The Road Home</h3><p>Lin Feng & the <b>sect</b> said \"5 < 6\".</p><img src=\"https://pics.example/a.png\"><p>The end.</p><img src=\"https://pics.example/gone.png\">") else throw EngineError("No connection")
                else -> JsonArray(emptyList())
            }
            return buildJsonObject { put("value", v) }.toString()
        }
    }
    @AfterTest fun end() { scope.cancel(); pool.close(); dir.deleteRecursively() }

    private suspend fun until(why: String, f: () -> Boolean) { withTimeoutOrNull(10_000) { while (!f()) delay(20) } ?: fail(why) }

    @Test fun keptAndReadOffline() = runBlocking(pool) {
        val store = Store(Fake(DesktopPlatform(dir, dir, scope)), scope)
        store.start().join()
        // As web pages: in a book, ChapterFilesTest.
        store.setPrefs { it.copy(turning = it.turning.copy(novelPages = true)) }
        store.toggleInstall(PluginInfo("lnr", "Novel Bin", "u", language = "en", tvTypes = listOf(NovelParts.KIND)), Repo("k", "LNReader", novel = true)).join()
        val t = Title("Martial Peak", "/n/peak", "lnr/Novel Bin", type = NovelParts.KIND)
        val chapters = (1..2).map { n -> Episode("Chapter $n", null, n, "/c/$n", null, null, null) }
        val online1 = store.novelChapter(t, chapters[0])
        store.downloads.add(t, chapters, false, null, 0)
        withTimeoutOrNull(10_000) { while (store.downloads.all.count { it.state == Saved2.Done } != 2) delay(20) } ?: fail(store.downloads.all.joinToString { "${it.state} ${it.why}" })
        val d = store.downloads.of(t, chapters[0].data)!!
        // In the Novels folder, under its title's name, as a page of its own with its picture beside it.
        assertTrue(d.dir.startsWith("${dir.path}/Novels/Martial Peak/"), d.dir)
        assertEquals("${d.dir}/$NOVEL_PAGE", d.path)
        val page = File(d.path!!).readText()
        assertTrue("<img src=\"0001.png\">" in page, page)
        assertTrue("&amp; the sect said &quot;5 &lt; 6&quot;" in page, page)
        assertContentEquals(picture, File(d.dir, "0001.png").readBytes())
        assertEquals(d.bytes, d.total); assertTrue(d.bytes > 0)

        // No connection: read from the page, its picture from its file, the one that couldn't be had still its address.
        online = false
        val got = store.novelChapter(t, chapters[1])
        assertEquals(online1.filterIsInstance<Passage.Text>(), got.filterIsInstance<Passage.Text>())
        assertEquals(listOf("file://${store.downloads.of(t, chapters[1].data)!!.dir}/0001.png", "https://pics.example/gone.png"), got.filterIsInstance<Passage.Picture>().map { it.url })
        assertTrue(got.any { it is Passage.Text && it.text == "Lin Feng & the sect said \"5 < 6\"." }, got.toString())

        // Opened from Downloads: the novel reader, at that chapter among the title's others downloaded.
        val opened = store.downloads.play(store.downloads.of(t, chapters[1].data)!!)
        assertIs<Screen.Novel>(opened)
        assertEquals(1, opened.index)
        assertEquals("Chapter 2", store.downloads.of(t, chapters[1].data)!!.label)
    }

    /** Translated as they download, as the reader translates them: kept as a page beside the chapter's own, read so with no connection; one already here translated too. */
    @Test fun translatedAsDownloaded() = runBlocking(pool) {
        val store = Store(Fake(DesktopPlatform(dir, dir, scope)), scope)
        store.start().join()
        // As web pages: in a book, ChapterFilesTest.
        store.setPrefs { it.copy(turning = it.turning.copy(novelPages = true)) }
        store.toggleInstall(PluginInfo("lnr", "Novel Bin", "u", language = "en", tvTypes = listOf(NovelParts.KIND)), Repo("k", "LNReader", novel = true)).join()
        val t = Title("Martial Peak", "/n/peak", "lnr/Novel Bin", type = NovelParts.KIND)
        val c = (1..2).map { n -> Episode("Chapter $n", null, n, "/c/$n", null, null, null) }
        // Not wanted: none asked for.
        assertNull(store.downloads.readInFor(t))
        store.setPrefs { it.copy(novelTranslate = true, translateTo = "fr", turning = it.turning.copy(readDownloads = true)) }
        assertEquals("fr", store.downloads.readInFor(t))
        store.downloads.add(t, c.take(1), false, null, 0)
        until("translated") { store.downloads.of(t, c[0].data)?.saidIn == "fr" }
        val d = store.downloads.of(t, c[0].data)!!
        assertEquals(0, d.unsaid); assertEquals("Translated into Français", translatedSaid(d))
        assertTrue(File(d.dir, "chapter.fr.html").isFile)
        // The reader turned off: downloaded without, then Translate it.
        store.setPrefs { it.copy(turning = it.turning.copy(readDownloads = false)) }
        store.downloads.add(t, c.drop(1), false, null, 0)
        until("downloaded") { store.downloads.of(t, c[1].data)?.state == Saved2.Done }
        assertNull(store.downloads.of(t, c[1].data)!!.readIn)
        store.downloads.translateKept(store.downloads.of(t, c[1].data)!!.id, "fr")
        until("translated after") { store.downloads.of(t, c[1].data)?.saidIn == "fr" }

        online = false
        val said = store.downloads.saidOf(t, c[0].data, "fr")!!
        assertTrue(said.any { it is Passage.Text && it.text == "LIN FENG & THE SECT SAID \"5 < 6\"." }, said.toString())
        assertEquals("file://${d.dir}/0001.png", said.filterIsInstance<Passage.Picture>().first().url)
        assertNotNull(store.downloads.saidOf(t, c[1].data, "fr"))
        // Another language than it was translated into: none kept.
        assertNull(store.downloads.saidOf(t, c[0].data, "de"))
    }

    @Test fun pageReadAgain() {
        val page = novelPage("T", "C", listOf(Passage.Text("Head", true), Passage.Text("a < b & c"), Passage.Picture("https://x/y.jpg")), mapOf("https://x/y.jpg" to "0001.jpg"))
        assertEquals(listOf(Passage.Text("Head", true), Passage.Text("a < b & c"), Passage.Picture("file:///k/0001.jpg")), passages(page, here = "/k"))
        // A site's own page names no file of ours: only addresses are read from it, as before.
        assertEquals(emptyList(), passages("<img src=\"0001.jpg\">").filterIsInstance<Passage.Picture>())
    }
}
