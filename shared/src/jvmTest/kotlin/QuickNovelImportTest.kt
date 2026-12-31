package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/** A library from QuickNovel's backup (JSON, as CloudStream's): its shelves, its Downloads, and where each novel was left. */
class QuickNovelImportTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    /** Its novel plugins give [pages] by a title's address: how many chapters it has. */
    private class Fake(real: Platform, val files: HashMap<String, String>) : Platform by real {
        val pages = HashMap<String, Int>()
        override suspend fun read(name: String): String? = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
        override suspend fun readBytes(path: String): ByteArray? = "plugin".encodeToByteArray()
        override suspend fun follow(url: String): Pair<String, String> = throw java.io.IOException("offline")
        override suspend fun fetch(url: String): String = throw java.io.IOException("offline")
        override suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long, ask: ScriptAsk?): String {
            val (path, n) = pages.entries.firstOrNull { "\"${it.key}\"" in call } ?: return """{"error":"offline"}"""
            return """{"value":{"name":"$path","chapters":[${(1..n).joinToString { """{"name":"Chapter $it","path":"$path/$it"}""" }}]}}"""
        }
    }
    private fun plugin(id: String, name: String, site: String) = PluginInfo(id, name, "https://x/$id.js", 1, 1, site, "en", null, listOf(NovelParts.KIND), sites = listOf(site))
    private val full = plugin("novelfull", "NovelFull", "https://novelfull.com/")
    private val all = plugin("allnovel", "AllNovel", "https://novelfull.com/")
    private val fenrir = plugin("fenrir", "FenrirRealm", "https://fenrirealm.com")
    private val ping = plugin("novelping", "Novel Ping", "https://novelping.com/")
    private fun store(vararg here: PluginInfo): Pair<Store, Fake> = runBlocking {
        val saved = Saved(installed = here.map { Installed(it, it.internalName, listOf(NovelParts.source(it, it.internalName)), NovelParts.LIST) },
            repos = listOf(Repo(NovelParts.LIST, "LNReader", null, listOf(all, full, fenrir, ping), null, novel = true)))
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), hashMapOf("saved.json" to Json.encodeToString(Saved.serializer(), saved)))
        val s = Store(fake, scope); s.start().join(); s to fake
    }

    private fun novel(name: String, url: String, api: String, more: String = "") = """{"source":"$url","name":"$name","apiName":"$api","poster":"https://p/x.jpg","totalChapters":10,"cachedTime":100$more}"""
    private val said = linkedMapOf(
        "result_bookmarked/1" to novel("Remarried Empress", "https://novelfull.com/remarried-empress.html", "NovelFull"), "result_bookmarked_state/1" to "5",
        "result_bookmarked/2" to novel("Shadow Novel | Read Online on NovelArrow", "https://novelarrow.com/novel/shadow", "NovelBin"), "result_bookmarked_state/2" to "1",
        // The same novel by another of its names and addresses: one title.
        "downloads_data/3" to """{"source":"https://novelbin.com/b/shadow","name":"Shadow | NovelPing","posterUrl":"https://p/y.jpg","apiName":"NovelBin","lastUpdated":300}""",
        // On no shelf there, though kept: only looked at once.
        "result_bookmarked/4" to novel("Looked at", "https://novelfull.com/looked-at.html", "NovelFull"),
        "result_bookmarked/5" to novel("Demon Lord", "https://fenrirealm.com/series/demon-lord", "FenrirRealm"), "result_bookmarked_state/5" to "2",
        "result_bookmarked/6" to novel("Nowhere", "https://gone.example/n/1", "Gone Site"), "result_bookmarked_state/6" to "4",
        "result_bookmarked/7" to novel("Night", "https://novelfull.com/night.html", "NovelFull", ""","tags":["Romance","Adult"]"""), "result_bookmarked_state/7" to "3",
        // A file on that phone.
        "downloads_data/8" to """{"source":"","name":"My file","apiName":"Download","lastUpdated":1}""",
        "result_history/9" to novel("Only read", "https://novelfull.com/only-read.html", "NovelFull"), "result_history/1" to novel("Remarried Empress", "https://novelfull.com/remarried-empress.html", "NovelFull"),
        "reader_epub_position/Remarried Empress" to "4", "reader_epub_position_read/Remarried Empress/3" to "5000", "reader_epub_position_read/Remarried Empress/4" to "6000",
        "reader_epub_position/Shadow | NovelPing" to "2", "reader_epub_position_read/Shadow | NovelPing/2" to "7000",
        "reader_epub_position/Only read" to "0", "reader_epub_position_read/Only read/0" to "4000")
    private fun backup(of: Map<String, String> = said) = buildJsonObject {
        putJsonObject("datastore") { putJsonObject("_String") { for ((k, v) in of) put(k, v) }; putJsonObject("_Int") {} }
        putJsonObject("settings") {}
    }.toString()

    @Test fun addresses() {
        fun at(u: String) = quickPlace(u)?.let { (k, a) -> k.removePrefix("QUICKNOVEL_") + " " + a }
        assertEquals("novelfull.com remarried-empress.html", at("https://allnovel.org/remarried-empress.html"))
        assertEquals("novelping.com novel/shadow", at("https://novelbin.com/b/shadow")); assertEquals("novelping.com novel/shadow", at("https://novelarrow.com/novel/shadow"))
        assertEquals("fenrirealm.com demon-lord", at("https://fenrirealm.com/series/demon-lord"))
        assertEquals("wuxiabox.com /novel/6989884.html", at("https://www.wuxiabox.com/novel/6989884.html"))
        assertEquals("wuxiaworld.com novel/unsheathed/", at("https://www.wuxiaworld.com/novel/unsheathed"))
        assertEquals("wtr-lab.com en/serie-10135/sword", at("https://wtr-lab.com/en/novel/10135/sword"))
        assertEquals("ranovel.com novel/cosmic/", at("https://ranovel.com/novel/cosmic/"))
        assertNull(at("")); assertNull(at("https://novelfull.com/")); assertNull(at("content://file/1"))
    }

    @Test fun reads() {
        val b = parseQuickNovelBackup(backup())!!
        assertEquals("QuickNovel", b.app); assertTrue(b.placed); assertFalse(b.plain)
        assertEquals(listOf("Remarried Empress", "Shadow", "Demon Lord", "Nowhere", "Night"), b.library.map { it.title })
        assertEquals(listOf("Reading", "Plan to read", "On hold", "Completed", "Dropped"), b.usedCategories)
        val shadow = b.manga.single { it.title == "Shadow" }
        assertEquals(listOf("Plan to read"), shadow.categories); assertEquals(300, shadow.added); assertEquals(2, shadow.place!!.chapter); assertEquals(7000, shadow.place!!.at)
        assertTrue(b.manga.single { it.title == "Night" }.nsfw)
        assertFalse(b.manga.single { it.title == "Only read" }.favorite)
        assertEquals("Gone Site", b.sources["QUICKNOVEL_gone.example"]); assertEquals(5, b.kinds.single { it.first == "Novels" }.second)
        // CloudStream's is of the same form, and neither is taken for the other; nor is anything else.
        assertNull(parseCloudStreamBackup(backup()))
        assertNull(parseQuickNovelBackup("""{"datastore":{"_String":{"0/result_watch_state/1":"0","0/result_watch_state_data/1":"{}"}}}"""))
        for (x in listOf("", "{}", "[]", "hello", """{"datastore":{"_String":{"result_bookmarked/1":"nonsense","result_bookmarked_state/1":"5"}}}""")) assertNull(parseQuickNovelBackup(x), x)
    }

    /** Titles go to the plugin of their site, at its address; chapters before the one it was left at are read; a second time nothing doubles. */
    @Test fun imports() = runBlocking<Unit> {
        val (store, fake) = store(full, all, fenrir, ping)
        fake.pages["remarried-empress.html"] = 12; fake.pages["novel/shadow"] = 5; fake.pages["only-read.html"] = 3
        val plan = store.planMihon(("\uFEFF" + backup()).encodeToByteArray())!!
        assertEquals(listOf("Night"), plan.nsfw!!.library.map { it.title }); assertEquals(listOf("Gone Site"), plan.missing); assertTrue(plan.install.isEmpty()); assertTrue(plan.closed.isEmpty())
        store.importMihon(plan)
        val s = store.saved; fun t(n: String) = s.library.single { it.name == n }
        assertEquals(setOf("Remarried Empress", "Shadow", "Demon Lord", "Nowhere"), s.library.map { it.name }.toSet())
        // Two plugins read that site: the one of the same name.
        assertEquals("novelfull/NovelFull", t("Remarried Empress").source); assertEquals("fenrir/FenrirRealm", t("Demon Lord").source); assertEquals("demon-lord", t("Demon Lord").url)
        assertEquals("mihon:QUICKNOVEL_gone.example/Gone Site", t("Nowhere").source); assertTrue(s.library.all { it.type == NovelParts.KIND })
        assertEquals(listOf("Remarried Empress"), s.collections.single { it.name == "Reading" }.items.map { it.name })
        assertEquals(setOf("1:1", "1:2", "1:3", "1:4"), s.marks[t("Remarried Empress").key]!!.filterValues { it == 1f }.keys)
        assertEquals(listOf("Shadow" to 3, "Remarried Empress" to 5, "Only read" to 1), s.history.map { it.title.name to it.number })
        store.importMihon(store.planMihon(backup().encodeToByteArray())!!)
        assertEquals(s.library.size, store.saved.library.size); assertEquals(s.history.size, store.saved.history.size); assertEquals(s.collections.map { it.items.size }, store.saved.collections.map { it.items.size })
    }

    /** With nothing installed, what its sites need is found in LNReader's list; one imported without them opens once its plugin is here. */
    @Test fun installsWhatItNeeds() = runBlocking<Unit> {
        val (store, _) = store()
        val plan = store.planMihon(backup().encodeToByteArray())!!
        assertEquals(setOf("NovelFull", "FenrirRealm", "Novel Ping"), plan.install.map { it.second.name }.toSet())
        store.importMihon(plan)
        val t = store.saved.library.single { it.name == "Shadow" }
        assertNull(store.source(t.source))
        store.changeForTests { it.copy(installed = listOf(Installed(ping, "novelping", listOf(NovelParts.source(ping, "novelping")), NovelParts.LIST))) }
        assertEquals("Novel Ping", store.source(t.source)?.name)
    }

    /** A real backup against LNReader's real list and sites: `QN=<file> … --tests '*QuickNovelImportTest.live*'`. */
    @Test fun live() = runBlocking<Unit> {
        val file = System.getenv("QN") ?: return@runBlocking
        val dir = java.nio.file.Files.createTempDirectory("qn").toFile()
        val s = Store(DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope), scope); s.start().join()
        val plan = s.planMihon(File(file).readBytes())!!
        println("LIBRARY ${plan.backup.library.size} nsfw ${plan.nsfw?.library?.size} shelves ${plan.backup.usedCategories}\nINSTALL ${plan.install.map { it.second.name }}\nMISSING ${plan.missing}")
        s.installAll(plan.install)
        val t0 = System.currentTimeMillis(); val counts = MihonCounts(); s.importMihon(plan, counts)
        val now = s.saved
        println("MINE ${counts.mine} reading ${counts.reading} in ${System.currentTimeMillis() - t0} ms; sources gone ${now.library.count { it.source.startsWith(MIHON_GONE) }}; lists ${now.collections.map { it.name to it.items.size }}")
        for (h in now.history) println("  ${h.title.name.take(50)} | ${h.title.source} | ${h.episode} | read before it ${now.marks[h.title.key]?.values?.count { it == 1f }}")
        dir.deleteRecursively()
    }
}
