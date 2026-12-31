package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*

/** GitHub issue 49: a library from Kototoro's own backup (a zip of lists), and from Aniyomi's, its anime too. */
class KototoroImportTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private class Msg {
        val out = ByteArrayOutputStream()
        private fun varint(v: Long) { var x = v; while (x and 0x7fL.inv() != 0L) { out.write(((x and 0x7f) or 0x80).toInt()); x = x ushr 7 }; out.write(x.toInt()) }
        fun num(n: Int, v: Long) = apply { varint((n shl 3).toLong()); varint(v) }
        fun float(n: Int, v: Float) = apply { varint(((n shl 3) or 5).toLong()); val b = v.toRawBits(); for (k in 0 until 4) out.write((b ushr (8 * k)) and 0xff) }
        fun bytes(n: Int, b: ByteArray) = apply { varint(((n shl 3) or 2).toLong()); varint(b.size.toLong()); out.write(b) }
        fun str(n: Int, s: String) = bytes(n, s.encodeToByteArray())
        fun msg(n: Int, m: Msg) = bytes(n, m.out.toByteArray())
    }
    /** Its host gives [pages] by a title's address (the first chapter first, as address and number); a title without one can't be opened now. */
    private class Fake(real: Platform, val files: HashMap<String, String> = HashMap()) : Platform by real {
        val pages = HashMap<String, List<Pair<String, Double>>>(); var opened = 0
        override suspend fun read(name: String): String? = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
        override val reads = true
        override val readsJars = false
        override suspend fun follow(url: String): Pair<String, String> = throw java.io.IOException("offline")
        override suspend fun manga(request: String): String {
            val o = Json.parseToJsonElement(request).jsonObject
            if (o["method"]!!.jsonPrimitive.content == "load") return if ("\"ani\"" in request) """{"result":{"sources":[{"id":"5","name":"AniSite","lang":"en","anime":true}]}}""" else """{"result":{"sources":[{"id":"9","name":"Asura Scans","lang":"en"}]}}"""
            if ("etails" !in o["method"]!!.jsonPrimitive.content) return """{"error":"offline"}"""
            val page = pages.entries.firstOrNull { "\"${it.key}\"" in request }?.value ?: return """{"error":"HTTP 503"}"""
            opened++
            val list = buildJsonArray { for ((u, n) in page.reversed()) addJsonObject { put("url", u); put("name", "No. $n"); put("number", n); put("scanlator", JsonNull); put("date", 5) } }
            return buildJsonObject { putJsonObject("result") { putJsonObject("manga") { put("title", "T") }; putJsonObject("anime") { put("title", "T") }; put("chapters", list); put("episodes", list) } }.toString()
        }
    }
    private fun installed(p: PluginInfo, vararg s: Source) = Installed(p, p.internalName, s.toList(), "k")
    private val ln = PluginInfo("lnsite", "LN Site", "ln.js", description = "https://ln.site/")
    /** Mihon's 9, Aniyomi's 5, an LNReader plugin and a CloudStream extension, here from the start. */
    private fun store(files: HashMap<String, String> = HashMap(), more: List<Installed> = emptyList()): Pair<Store, Fake> = runBlocking {
        files.getOrPut("saved.json") { Json.encodeToString(Saved.serializer(), Saved(installed = listOf(
            installed(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Source("Asura Scans", "asura", types = listOf("Manga"), manga = "9")),
            installed(PluginInfo("ani", "Ani", "b.apk", anime = true), Source("AniSite", "ani", types = listOf("Anime"), manga = "5", anime = true)),
            installed(ln, Source("LN Site", "lnsite", types = listOf("Novel"), novel = true)),
            installed(PluginInfo("kiss", "Kiss", "k.cs3"), Source("Kisskh", "kiss", types = listOf("AsianDrama")))) + more)) }
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), files)
        val s = Store(fake, scope); s.start().join(); s to fake
    }
    private fun zip(parts: Map<String, String>): ByteArray { val o = ByteArrayOutputStream(); ZipOutputStream(o).use { z -> for ((n, t) in parts) { z.putNextEntry(ZipEntry(n)); z.write(t.encodeToByteArray()); z.closeEntry() } }; return o.toByteArray() }
    private fun hash(s: String) = s.hashCode().toLong() and Long.MAX_VALUE

    private fun content(id: Int, title: String, url: String, source: String, more: String = "") = """{"id":$id,"title":"$title","url":"$url","public_url":"x","rating":-1,"nsfw":false,"cover_url":"https://x/$id.jpg","source":"$source","tags":[]$more}"""
    private val lnKey = "JSON_LNREADER_" + "https://ln.site/".hashCode().toUInt().toString(16).uppercase()
    private val contents = mapOf(
        1 to content(1, "Damn", "/series/damn", "MIHON_9"), 2 to content(2, "Frieren", "/anime/frieren", "ANIYOMI_5"),
        3 to content(3, "Novel", "/n/novel", "TSUNDOKU_7", ""","content_type":"NOVEL""""), 4 to content(4, "Light", "light/1", lnKey, ""","content_type":"NOVEL""""),
        5 to content(5, "Drama", "https://kiss/drama", "CLOUDSTREAM_com.kiss_Kisskh", ""","content_type":"VIDEO""""), 6 to content(6, "Own", "/own/6", "READMANGA_RU"),
        7 to content(7, "On the phone", "/sdcard/x.cbz", "LOCAL"), 8 to content(8, "Night", "/own/8", "SOMEH", ""","content_type":"HENTAI_MANGA""""), 9 to content(9, "Taken out", "/own/9", "MIHON_9"))
    private fun favourite(id: Int, category: Int, at: Int, deleted: Int = 0) = """{"manga_id":$id,"category_id":$category,"sort_key":0,"pinned":false,"created_at":$at,"deleted_at":$deleted,"manga":${contents[id]}}"""
    private fun history(id: Int, chapter: Long, percent: Double, chapters: Int, at: Int, page: Int = 0) = """{"manga_id":$id,"created_at":1,"updated_at":$at,"chapter_id":$chapter,"page":$page,"scroll":0,"percent":$percent,"chapters":$chapters,"manga":${contents[id]}}"""
    private val parts = mapOf(
        "index" to """[{"app_id":"org.skepsun.kototoro","app_version":1,"created_at":1}]""",
        "categories" to """[{"category_id":2,"created_at":1,"sort_key":2,"title":"Later","deleted_at":0},{"category_id":1,"created_at":1,"sort_key":1,"title":"Reading","deleted_at":0},{"category_id":3,"sort_key":3,"title":"Gone","deleted_at":9}]""",
        "favourites" to "[" + listOf(favourite(1, 1, 100), favourite(1, 2, 90), favourite(2, 1, 200), favourite(3, 2, 300), favourite(4, 2, 400), favourite(5, 1, 500), favourite(6, 1, 600), favourite(7, 1, 700), favourite(8, 1, 800), favourite(9, 1, 900, deleted = 5)).joinToString() + "]",
        "history" to "[" + listOf(history(1, hash("MIHON_9|chapter|/series/damn|/c/3"), .55, 4, 5000, page = 6), history(2, hash("ANIYOMI_5|episode|/e/2"), .4, 3, 6000), history(3, 12345, .5, 10, 4000)).joinToString() + "]",
        "source_origins" to """[{"source_key":"TSUNDOKU_7","display_name":"Novel Site"},{"source_key":"READMANGA_RU","display_name":"ReadManga"}]""",
        "extension_repos" to """[{"type":"MIHON","base_url":"https://m.example/repo/"},{"type":"ANIYOMI","base_url":"https://a.example/repo"},{"type":"CLOUDSTREAM","base_url":"https://c.example/repo.json"},{"type":"JAR","base_url":"https://j.example"}]""",
        "auth" to """[{"token":"secret"}]""")

    @Test fun reads() {
        val b = parseKototoroBackup(parts.mapValues { it.value.encodeToByteArray() })!!
        assertEquals("Kototoro", b.app); assertEquals(listOf("Reading", "Later"), b.categories)
        assertEquals(setOf("Damn", "Frieren", "Novel", "Light", "Drama", "Own", "Night"), b.library.map { it.title }.toSet())
        val damn = b.manga.first { it.title == "Damn" }
        assertEquals("9", damn.source); assertEquals(listOf("Reading", "Later"), damn.categories); assertEquals(90, damn.added); assertEquals(6, damn.place!!.page)
        assertEquals("Novel Site", b.sources["TSUNDOKU_7"]); assertEquals("ReadManga", b.sources["READMANGA_RU"]); assertEquals("Kisskh", b.sources["CLOUDSTREAM_com.kiss_Kisskh"])
        assertEquals(listOf("https://m.example/repo"), b.repos); assertEquals(listOf("https://a.example/repo"), b.animeRepos); assertEquals(listOf("https://c.example/repo.json"), b.cloudRepos)
        assertTrue(b.manga.first { it.title == "Night" }.nsfw)
        assertTrue(b.placed); assertFalse(b.plain)
        // Another app's zip isn't one.
        assertNull(parseKototoroBackup(mapOf("index" to "[]".encodeToByteArray())))
        assertNull(parseKototoroBackup(mapOf("readme" to "x".encodeToByteArray())))
    }

    /** Each kind comes to its source here; what isn't here is kept, NSFW apart; read marks by the chapter it was left at; a second time nothing doubles. */
    @Test fun imports() = runBlocking<Unit> {
        val (store, fake) = store()
        fake.pages["/series/damn"] = listOf("/c/1" to 1.0, "/c/2" to 2.0, "/c/3" to 3.0, "/c/4" to 4.0)
        fake.pages["/anime/frieren"] = listOf("/e/1" to 1.0, "/e/2" to 2.0, "/e/3" to 3.0)
        val plan = store.planMihon(zip(parts))!!
        assertEquals(listOf("Night"), plan.nsfw!!.library.map { it.title })
        assertEquals(listOf("Own"), plan.closed.map { it.title }); assertEquals(listOf("Novel Site"), plan.missing)
        val said = store.importMihon(plan)
        val s = store.saved; fun t(n: String) = s.library.single { it.name == n }
        assertEquals(setOf("Damn", "Frieren", "Novel", "Light", "Drama", "Own"), s.library.map { it.name }.toSet())
        assertEquals("asura/Asura Scans", t("Damn").source); assertEquals("Manga", t("Damn").type)
        assertEquals("ani/AniSite", t("Frieren").source); assertEquals(MangaParts.ANIME, t("Frieren").type)
        assertEquals("lnsite/LN Site", t("Light").source); assertEquals(NovelParts.KIND, t("Light").type)
        assertEquals("kiss/Kisskh", t("Drama").source); assertEquals("AsianDrama", t("Drama").type)
        assertEquals("mihon:TSUNDOKU_7/Novel Site", t("Novel").source); assertEquals(NovelParts.KIND, t("Novel").type)
        assertEquals("mihon:READMANGA_RU/ReadManga", t("Own").source)
        assertTrue("Novel Site" in said, said); assertFalse("ReadManga" in said, said)
        assertEquals(setOf("Damn", "Frieren", "Drama", "Own"), s.collections.single { it.name == "Reading" }.items.map { it.name }.toSet())
        // Left at the 7th page of chapter 3: 1 and 2 are read. At episode 2: 1 is watched.
        assertEquals(setOf("1:1", "1:2"), s.marks[t("Damn").key]!!.filterValues { it == 1f }.keys)
        assertEquals(setOf("1:1"), s.marks[t("Frieren").key]!!.filterValues { it == 1f }.keys)
        assertTrue(s.marks[t("Damn").key]!!.keys.none { it.startsWith(PLACE_MARK) })
        val p = s.history.first { it.title.key == t("Damn").key }; assertEquals(3, p.number); assertEquals(7L, p.positionMs); assertEquals(5000L, p.at)
        assertEquals(2, s.history.first { it.title.key == t("Frieren").key }.number)
        // Its source can't be opened here: its place waits.
        assertTrue(s.marks[t("Novel").key]!!.keys.single().startsWith(PLACE_MARK))
        // What the page of one from Kototoro's own source says.
        val fault = runCatching { store.details(t("Own")) }.exceptionOrNull()?.message.orEmpty()
        assertTrue("ReadManga" in fault && "stays in your library" in fault, fault)
        // Again: nothing twice.
        store.importMihon(store.planMihon(zip(parts))!!)
        assertEquals(6, store.saved.library.size); assertEquals(2, store.saved.collections.size)
        assertTrue(store.saved.collections.all { c -> c.items.map { it.key }.toSet().size == c.items.size })
        // Every place is in Keep reading, whether its source is here or its page came; not Kototoro's own source's, which never opens.
        val names = store.saved.history.map { it.title.name }; assertTrue("Novel" in names, "$names"); assertFalse("Own" in names); assertEquals(names.distinct(), names)
    }

    /** What Streamlah can't open is left out where that is chosen on the page. */
    @Test fun closedLeftOut() = runBlocking<Unit> {
        val (store, _) = store()
        val m = MihonImport(store.planMihon(zip(parts))!!, false).also { it.keepClosed = false }
        store.runMihon(m, install = false)
        assertTrue(store.saved.library.none { it.name == "Own" }); assertTrue(store.saved.library.any { it.name == "Novel" })
    }

    /** A title whose source is down (or not here) as it is imported: its place is kept, backed up, and settled when its chapters are first seen. */
    @Test fun placeWaits() = runBlocking<Unit> {
        val files = HashMap<String, String>()
        val (store, _) = store(files)
        store.importMihon(store.planMihon(zip(parts))!!)
        val t = store.saved.library.single { it.name == "Damn" }
        val mark = store.saved.marks[t.key]!!.entries.single()
        assertTrue(mark.key.startsWith(PLACE_MARK)); assertTrue(mark.value < 1f)
        // Through a backup to another device, where the source answers.
        val (other, fake) = store(HashMap())
        other.restore(other.planRestore(store.backup())!!, false)
        assertEquals(mark.key, other.saved.marks[t.key]!!.keys.single())
        fake.pages["/series/damn"] = emptyList(); runCatching { other.details(t) }
        assertEquals(mark.key, other.saved.marks[t.key]?.keys?.single(), "No chapters just now: it waits")
        fake.pages["/series/damn"] = listOf("/c/1" to 1.0, "/c/2" to 2.0, "/c/2.5" to 2.5, "/c/3" to 3.0, "/c/4" to 4.0)
        other.updateLibrary(byHand = true)
        val marks = other.saved.marks[t.key]!!
        assertTrue(marks.keys.none { it.startsWith(PLACE_MARK) }, marks.toString())
        assertEquals(3, marks.values.count { it == 1f }); assertEquals(2, other.unread(t))
    }

    /**
     * As Kototoro 2.7.5 wrote one (tried 2026-12-26): it has no names for Aniyomi's and LNReader's sources, nor any hint of CloudStream's
     * but its key; their extensions are found by their sites and that key. Of an episode it says the ms, and how far through all it was.
     */
    @Test fun nameless() = runBlocking<Unit> {
        fun real(id: Long, title: String, url: String, page: String, source: String, type: String) = """{"id":$id,"title":"$title","alt_title":"","url":"$url","public_url":"$page","rating":-1.0,"nsfw":false,"content_rating":null,"cover_url":"","large_cover_url":"","state":"FINISHED","author":"","source":"$source","content_type":"$type","tags":[],"title_override":null}"""
        val firefly = real(1706900598, "Firefly Wedding", "/anime.php?bhbnn", "https://animeheaven.me/anime.php?bhbnn", "ANIYOMI_8357740258782507555", "VIDEO")
        val demon = real(6485400829658073683, "My Demon", "https://kisskh.is/My Demon/8268", "https://kisskh.is/My Demon/8268", "CLOUDSTREAM_KisskhProvider_Kisskh", "VIDEO")
        val asura = real(1566460935, "Martial God Asura", "martial-god-asura.html", "https://novelfull.com/martial-god-asura.html", "JSON_LNREADER_331E08A0", "NOVEL")
        val all = listOf(1706900598L to firefly, 6485400829658073683L to demon, 1566460935L to asura)
        val real = mapOf("index" to """[{"app_id":"org.skepsun.kototoro","app_version":1300}]""", "categories" to "[]",
            "favourites" to all.joinToString(prefix = "[", postfix = "]") { (id, m) -> """{"manga_id":$id,"category_id":1,"created_at":5,"deleted_at":0,"manga":$m,"folder":null}""" },
            "history" to """[{"manga_id":1706900598,"created_at":1,"updated_at":1798229448636,"chapter_id":${hash("ANIYOMI_8357740258782507555|episode|/e/4")},"page":555670,"scroll":4041.0,"percent":0.28367713,"chapters":12,"deleted_at":0,"manga":$firefly}]""",
            "source_origins" to """[{"source_key":"ANIYOMI_8357740258782507555","kind":"ANIYOMI","display_name":null}]""")
        val b = parseKototoroBackup(real.mapValues { it.value.encodeToByteArray() })!!
        assertEquals(mapOf("ANIYOMI_8357740258782507555" to "animeheaven.me", "CLOUDSTREAM_KisskhProvider_Kisskh" to "Kisskh", "JSON_LNREADER_331E08A0" to "novelfull.com"), b.sources)
        val heaven = PluginInfo("ext.animeheaven", "Aniyomi: Heaven of Anime", "h.apk", anime = true, tvTypes = listOf("Anime"), sites = listOf("https://www.animeheaven.me/"))
        val other = heaven.copy(internalName = "ext.other", name = "Aniyomi: Other", url = "o.apk", sites = listOf("https://other.me"))
        val kisskh = PluginInfo("KisskhProvider", "KisskhProvider", "kk.cs3"); val full = PluginInfo("novelfull", "AllNovel", "f.js", description = "https://novelfull.com/")
        val (store, fake) = store(hashMapOf("saved.json" to Json.encodeToString(Saved.serializer(), Saved(repos = listOf(Repo("https://a.example", "Anime", null, listOf(other, heaven), manga = true, anime = true),
            Repo("https://c.example", "Cloud", null, listOf(kisskh)), Repo("https://n.example", "Novels", null, listOf(full), novel = true))))))
        val plan = store.planMihon(zip(real))!!
        assertEquals(setOf("ext.animeheaven", "KisskhProvider", "novelfull"), plan.install.map { it.second.internalName }.toSet()); assertEquals(emptyList(), plan.missing)
        // Nothing here gives them: said by their sites, not by Kototoro's keys.
        val (bare, _) = store(hashMapOf("saved.json" to Json.encodeToString(Saved.serializer(), Saved())))
        assertEquals(setOf("animeheaven.me", "Kisskh", "novelfull.com"), bare.planMihon(zip(real))!!.missing.toSet())
        // With its source here: on at the 9th minute of the 23 of episode 4, the three before it watched, and counted.
        val (with, host) = store(hashMapOf("saved.json" to Json.encodeToString(Saved.serializer(), Saved(installed = listOf(installed(heaven, Source("AnimeHeaven", "ext.animeheaven", types = listOf("Anime"), manga = "8357740258782507555", anime = true)))))))
        host.pages["/anime.php?bhbnn"] = (1..12).map { "/e/$it" to it.toDouble() }
        val counts = MihonCounts(); with.importMihon(with.planMihon(zip(real))!!, counts)
        val p = with.saved.history.single(); assertEquals(4, p.number); assertEquals(555670L, p.positionMs); assertEquals(22.9, p.durationMs / 60000.0, .1)
        val marks = with.saved.marks[p.title.key]!!
        assertEquals(setOf("1:1", "1:2", "1:3"), marks.filterValues { it == 1f }.keys); assertEquals(.404f, marks["1:4"]!!, .01f); assertEquals(3, counts.chapters)
        val again = MihonCounts(); with.importMihon(with.planMihon(zip(real))!!, again); assertEquals(0, again.chapters); assertEquals(0, again.reading); assertEquals(0, again.mine)
        assertTrue(fake.pages.isEmpty())
    }
    @Test fun sitesAndKeys() {
        assertEquals("animeheaven.me", hostNamed("https://www.AnimeHeaven.me/anime.php?x")); assertEquals("a.b", hostNamed("http://a.b:80?x")); assertNull(hostNamed("x")); assertNull(hostNamed(""))
        assertTrue(ofCloudStream("CLOUDSTREAM_KisskhProvider_Kisskh", "KisskhProvider")); assertFalse(ofCloudStream("CLOUDSTREAM_KisskhProvider_Kisskh", "Kisskh"))
        assertEquals(.5f, KotoPlace(1, 0, .35f, 10).within(3)!!, .01f); assertNull(KotoPlace(1, 0, .35f, 10).within(5)); assertNull(KotoPlace(1, 0, 1f, 10).within(9)); assertNull(KotoPlace(1).within(0))
        // The number a real backup had for My Demon's third episode, which has no season there.
        assertEquals(2, kotoChapter((1..16).map { Episode("E$it", 1, it, "d$it", null, null, null) }, "CLOUDSTREAM_KisskhProvider_Kisskh", "u", 70460819004874372L))
    }

    /** How Kototoro names a chapter, for each kind; and how far it was, where the chapter isn't there any more. */
    @Test fun places() {
        fun e(n: Int, data: String) = Episode("No. $n", 1, n, data, null, null, null)
        fun host(n: Int) = e(n, """{"url":"/c/$n","name":"x","scanlator":null}""")
        val manga = (1..10).map(::host); val ln = (1..10).map { e(it, "n/$it") }; val cs = (1..10).map { e(it, "https://kiss/$it") }
        assertEquals(3, kotoChapter(manga, "9", "/t", hash("MIHON_9|chapter|/t|/c/4"))); assertEquals(3, kotoChapter(manga, "9", "/t", hash("MIHON_9|chapter|/c/4")))
        assertEquals(3, kotoChapter(manga, "ANIYOMI_5", "/t", hash("ANIYOMI_5|episode|/c/4"))); assertEquals(3, kotoChapter(manga, "TSUNDOKU_7", "/t", hash("TSUNDOKU_7|chapter|/t|/c/4")))
        assertEquals(3, kotoChapter(ln, lnKey, "n", ("n/4".hashCode().toLong() and 0x7FFFFFFF) + 3))
        fun long(s: String): Long { var h = 1125899906842597L; for (c in s) h = 31 * h + c.code; return h and Long.MAX_VALUE }
        assertEquals(3, kotoChapter(cs, "CLOUDSTREAM_p_K", "u", long("CLOUDSTREAM_p_K|episode|Subbed|1|4")))
        assertNull(kotoChapter(manga, "READMANGA_RU", "/t", 5))
        assertEquals(3 to 3, placeAt(manga, "9", "/t", KotoPlace(hash("MIHON_9|chapter|/t|/c/4"), 0, .9f, 10)))
        assertEquals(9 to 10, placeAt(manga, "9", "/t", KotoPlace(hash("MIHON_9|chapter|/t|/c/10"), 0, 1f, 10)))
        // Not found: four and a half of nine read then, of ten now.
        assertEquals(4 to 4, placeAt(manga, "9", "/t", KotoPlace(1, 0, .5f, 9)))
        assertNull(placeAt(manga, "9", "/t", KotoPlace(1))); assertNull(placeAt(emptyList(), "9", "/t", KotoPlace(1, 0, .5f, 9)))
        val (k, v) = KotoPlace(77, 3, 1f, 12).asMark("CLOUDSTREAM_a|b"); val (key, p) = placeOf(k, v)!!
        assertEquals("CLOUDSTREAM_a|b", key); assertTrue(p.whole); assertEquals(77, p.chapter); assertEquals(12, p.chapters); assertTrue(v < 1f)
        assertNull(placeOf("1:4", 1f)); assertNull(placeOf("k|x|y", 1f))
    }

    /** Aniyomi's chapters often have no number there: known by their address until the page is seen; a second import marks, and counts, nothing. */
    @Test fun countedOnce() = runBlocking<Unit> {
        val (store, fake) = store(); fake.pages["/anime/frieren"] = (1..5).map { "/e/$it" to it.toDouble() }
        val anime = Msg().num(1, 5).str(2, "/anime/frieren").str(3, "Frieren").num(13, 50)
        for (n in 1..5) anime.msg(16, episode("/e/$n", null, n <= 3, if (n == 4) 60_000 else 0, if (n == 4) 600_000 else 0))
        anime.msg(104, Msg().str(1, "/e/4").num(2, 9000))
        val b = Msg().num(500, 0).msg(501, anime).out.toByteArray()
        val first = MihonCounts(); store.importMihon(store.planMihon(b)!!, first); assertEquals(3, first.chapters)
        val p = store.saved.history.single(); assertEquals(4, p.number); assertEquals(60_000L, p.positionMs); assertEquals(600_000L, p.durationMs)
        val second = MihonCounts(); store.importMihon(store.planMihon(b)!!, second); assertEquals(0, second.chapters); assertEquals(1, store.saved.history.size)
    }

    /** One too large to read is said to be, not taken for an empty one; a zip of something else isn't a backup. */
    @Test fun tooLargeOrNotOne() = runBlocking<Unit> {
        val (store, _) = store()
        assertFailsWith<EngineError> { store.planMihon(zip(parts + ("favourites" to "[" + " ".repeat(KOTOTORO_MOST + 10) + "]"))) }
        assertNull(store.planMihon(zip(mapOf("a.txt" to "hello"))))
        assertNull(store.planMihon("PK".encodeToByteArray()))
    }

    private fun episode(url: String, n: Float?, seen: Boolean, at: Long = 0, of: Long = 0) = Msg().str(1, url).str(2, "Ep").num(4, if (seen) 1 else 0).num(6, at).apply { n?.let { float(9, it) } }.num(16, of)
    private val anime = Msg().num(1, 5).str(2, "/anime/frieren").str(3, "Frieren").num(13, 10).num(17, 1)
        .msg(16, episode("/e/1", 1f, true)).msg(16, episode("/e/2", 2f, false, 600_000, 1_400_000)).msg(16, episode("/e/3", 3f, false)).msg(104, Msg().str(1, "/e/2").num(2, 7000))
    private val book = Msg().num(1, 9).str(2, "/series/damn").str(3, "Damn").num(13, 20).num(17, 1).msg(16, Msg().str(1, "/c/1").str(2, "Chapter 1").num(4, 1).float(9, 1f))

    /** Aniyomi's backups, before (anime at 3) and since it moved them (at 501): both kinds, a category each of the same number kept apart. */
    @Test fun aniyomi() = runBlocking<Unit> {
        val old = Msg().msg(1, book).msg(2, Msg().str(1, "Mangas").num(2, 1)).msg(3, anime).msg(4, Msg().str(1, "Animes").num(2, 1)).msg(101, Msg().str(1, "Asura Scans").num(2, 9)).msg(103, Msg().str(1, "AniSite").num(2, 5))
        val new = Msg().msg(1, book).msg(2, Msg().str(1, "Mangas").num(2, 1)).num(500, 0).msg(501, anime).msg(502, Msg().str(1, "Animes").num(2, 1)).msg(101, Msg().str(1, "Asura Scans").num(2, 9)).msg(503, Msg().str(1, "AniSite").num(2, 5))
        for (raw in listOf(old, new)) {
            val (store, fake) = store()
            fake.pages["/anime/frieren"] = listOf("/e/1" to 1.0, "/e/2" to 2.0, "/e/3" to 3.0); fake.pages["/series/damn"] = listOf("/c/1" to 1.0, "/c/2" to 2.0)
            val plan = store.planMihon(raw.out.toByteArray())!!
            assertEquals("AniSite", plan.backup.sources["ANIYOMI_5"]); assertEquals(1, plan.backup.chaptersRead); assertEquals(1, plan.backup.episodesSeen); assertTrue(plan.missing.isEmpty())
            store.importMihon(plan)
            val s = store.saved; val a = s.library.single { it.name == "Frieren" }
            assertEquals("ani/AniSite", a.source); assertEquals("asura/Asura Scans", s.library.single { it.name == "Damn" }.source)
            assertEquals(listOf("Frieren"), s.collections.single { it.name == "Animes" }.items.map { it.name }); assertEquals(listOf("Damn"), s.collections.single { it.name == "Mangas" }.items.map { it.name })
            assertEquals(1f, s.marks[a.key]!!["1:1"]); assertEquals(600f / 1400, s.marks[a.key]!!["1:2"]!!, .02f)
            val p = s.history.single { it.title.key == a.key }; assertEquals(2, p.number); assertEquals(600_000L to 1_400_000L, p.positionMs to p.durationMs)
        }
    }

    /** Kototoro's export for Mihon has no chapter numbers: before, each was chapter 0. That mark goes as it is imported again, and those read are marked. */
    @Test fun withoutNumbers() = runBlocking<Unit> {
        val m = Msg().num(1, 9).str(2, "/series/damn").str(3, "Damn").num(13, 20)
        for (i in 1..4) m.msg(16, Msg().str(1, "/c/$i").str(2, "Chapter $i").num(4, if (i <= 2) 1 else 0))
        val bytes = Msg().msg(1, m).msg(101, Msg().str(1, "Asura Scans").num(2, 9)).out.toByteArray()
        assertTrue(parseMihonBackup(bytes)!!.manga.single().chapters.all { it.number < 0 })
        val (store, fake) = store()
        store.changeForTests { it.copy(marks = mapOf("asura/Asura Scans|/series/damn" to mapOf("1:0" to 1f))) }
        store.importMihon(store.planMihon(bytes)!!)
        val t = store.saved.library.single()
        assertNull(store.saved.marks[t.key]!!["1:0"])
        fake.pages["/series/damn"] = (1..4).map { "/c/$it" to it.toDouble() }
        store.updateLibrary(byHand = true)
        assertEquals(setOf("1:1", "1:2"), store.saved.marks[t.key]!!.filterValues { it == 1f }.keys)
        assertEquals(2, store.unread(t))
        // One chapter 0 among numbered ones is a chapter 0.
        val zero = Msg().num(1, 9).str(2, "/z").str(3, "Z").msg(16, Msg().str(1, "/z/0").str(2, "Prologue").num(4, 1)).msg(16, Msg().str(1, "/z/1").str(2, "One").float(9, 1f))
        assertEquals(listOf(0f, 1f), parseMihonBackup(Msg().msg(1, zero).msg(101, Msg().str(1, "A").num(2, 9)).out.toByteArray())!!.manga.single().chapters.map { it.number })
    }

    /** 2,500 titles over a few sources: read and imported without going over the library for each. */
    @Test fun large() = runBlocking<Unit> {
        val (store, _) = store()
        val sources = listOf("MIHON_9", "TSUNDOKU_7", "CLOUDSTREAM_com.kiss_Kisskh", "READMANGA_RU")
        val f = (0 until 2500).joinToString(",", "[", "]") { i -> """{"manga_id":${i + 100},"category_id":${1 + i % 2},"created_at":$i,"manga":${content(i + 100, "Title $i", "/t/$i", sources[i % 4])}}""" }
        val t0 = System.nanoTime()
        store.importMihon(store.planMihon(zip(parts + ("favourites" to f) + ("history" to "[]")))!!, say = false)
        val ms = (System.nanoTime() - t0) / 1_000_000; println("2,500 imported in $ms ms")
        assertEquals(2500, store.saved.library.size); assertTrue(ms < 30_000, "$ms")
        scope.cancel()
    }
}
