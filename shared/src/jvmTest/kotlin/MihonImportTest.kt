package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors
import java.util.zip.Deflater
import java.util.zip.GZIPOutputStream
import kotlin.test.*

/** A Mihon backup (.tachibk), written here as Mihon writes it: gzipped protobuf, its numbers as Mihon's `Backup`. */
class MihonImportTest {
    /** The library less what is kept from sources that aren't here (MangaDex's Solo Leveling). */
    private val Saved.withSource get() = library.filter { goneMihonId(it.source) == null }
    /** A protobuf message, field by field. */
    private class Msg {
        val out = ByteArrayOutputStream()
        private fun varint(v: Long) { var x = v; while (x and 0x7fL.inv() != 0L) { out.write(((x and 0x7f) or 0x80).toInt()); x = x ushr 7 }; out.write(x.toInt()) }
        fun num(n: Int, v: Long) = apply { varint((n shl 3).toLong()); varint(v) }
        fun bool(n: Int, v: Boolean) = num(n, if (v) 1 else 0)
        fun float(n: Int, v: Float) = apply { varint(((n shl 3) or 5).toLong()); val b = v.toRawBits(); for (k in 0 until 4) out.write((b ushr (8 * k)) and 0xff) }
        fun bytes(n: Int, b: ByteArray) = apply { varint(((n shl 3) or 2).toLong()); varint(b.size.toLong()); out.write(b) }
        fun str(n: Int, s: String) = bytes(n, s.encodeToByteArray())
        fun msg(n: Int, m: Msg) = bytes(n, m.out.toByteArray())
    }
    private fun gzip(b: ByteArray, level: Int = Deflater.DEFAULT_COMPRESSION): ByteArray {
        val o = ByteArrayOutputStream()
        object : GZIPOutputStream(o) { init { def.setLevel(level) } }.use { it.write(b) }
        return o.toByteArray()
    }
    private fun chapter(url: String, n: Float, read: Boolean, page: Long = 0) = Msg().str(1, url).str(2, "Chapter ${n.toString().removeSuffix(".0")}").bool(4, read).num(6, page).float(9, n)

    private val backup: ByteArray = Msg()
        .msg(1, Msg().num(1, 9).str(2, "/series/damn").str(3, "Damn Reincarnation").str(9, "https://x/d.jpg")
            .msg(16, chapter("/c/1", 1f, true)).msg(16, chapter("/c/2", 2f, true)).msg(16, chapter("/c/2.5", 2.5f, true)).msg(16, chapter("/c/3", 3f, false, 6))
            .num(13, 2000).num(17, 1).num(17, 4)
            .msg(104, Msg().str(1, "/c/1").num(2, 100)).msg(104, Msg().str(1, "/c/3").num(2, 5000)))
        // Not installed here: its source is named, its extension looked for.
        .msg(1, Msg().num(1, 77).str(2, "/m/solo").str(3, "Solo Leveling").num(13, 1000).num(17, 1))
        // Not in the library: kept for its history only.
        .msg(1, Msg().num(1, 9).str(2, "/series/old").str(3, "Old One").bool(100, false).msg(16, chapter("/o/1", 1f, true)))
        .msg(2, Msg().str(1, "Reading").num(2, 1)).msg(2, Msg().str(1, "Later").num(2, 4))
        .msg(101, Msg().str(1, "Asura Scans").num(2, 9)).msg(101, Msg().str(1, "MangaDex").num(2, 77))
        .msg(106, Msg().str(1, "https://raw.githubusercontent.com/keiyoushi/extensions/repo/"))
        .out.toByteArray()

    @Test fun reads() {
        val b = parseMihonBackup(gzip(backup))!!
        assertEquals(listOf("Reading", "Later"), b.categories)
        val damn = b.manga.first { it.title == "Damn Reincarnation" }
        assertEquals("9", damn.source); assertEquals("/series/damn", damn.url); assertTrue(damn.favorite)
        assertEquals(listOf("Reading", "Later"), damn.categories)
        assertEquals(listOf(true, true, true, false), damn.chapters.map { it.read })
        assertEquals(2.5f, damn.chapters[2].number); assertEquals(6, damn.chapters[3].lastPage)
        assertEquals(5000L, damn.history["/c/3"])
        assertFalse(b.manga.first { it.title == "Old One" }.favorite)
        assertEquals("MangaDex", b.sources["77"])
        assertEquals(listOf("https://raw.githubusercontent.com/keiyoushi/extensions/repo"), b.repos)
        // Not gzipped (some forks), as well.
        assertNotNull(parseMihonBackup(backup))
    }

    @Test fun refusesOthers() {
        assertNull(parseMihonBackup("not a backup".encodeToByteArray()))
        assertNull(parseMihonBackup(gzip("""{"datastore":{}}""".encodeToByteArray())))
        assertNull(parseMihonBackup(ByteArray(0)))
        assertNull(parseMihonBackup(gzip(backup).copyOf(40)))
    }

    @Test fun gunzipsAsJavaDoes() {
        val r = java.util.Random(7)
        val text = buildString { repeat(40_000) { append(listOf("chapter ", "manga ", "/series/", "Asura ", "\n")[r.nextInt(5)]); append(r.nextInt(300)) } }.encodeToByteArray()
        val noise = ByteArray(300_000).also { r.nextBytes(it) }
        for (b in listOf(text, noise, ByteArray(0), "a".encodeToByteArray())) for (level in listOf(0, 1, 6, 9))
            assertContentEquals(b, gunzip(gzip(b, level)))
        // Two members one after the other, as concatenated gzip files are.
        assertContentEquals(text + noise, gunzip(gzip(text) + gzip(noise)))
    }

    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Fake(real: Platform, /** Pages answer once it is done. */ val hold: CompletableDeferred<Unit>? = null, /** Its files, where they are kept. */ val files: MutableMap<String, String>? = null) : Platform by real {
        /** The chapters its page lists, newest first. */
        var chapters = listOf("/c/3" to 3.0, "/c/2.5" to 2.5, "/c/2" to 2.0, "/c/1" to 1.0)
        /** Its chapters as the host gives them ([chapterAddress]): with their group and date, the date [dateStep] later at each asking, as "3 weeks ago" read on another day. */
        var asHost = true; var date = 1_000L; var dateStep = 0L
        fun chapterJson(u: String, n: Double) = buildJsonObject {
            put("url", u); put("name", "Chapter $n"); put("number", n)
            if (asHost) { put("scanlator", JsonNull); put("date", date) }
        }.also { date += dateStep }
        override suspend fun read(name: String): String? = files?.get(name)
        override suspend fun write(name: String, text: String) { files?.set(name, text) }
        override suspend fun download(url: String, name: String) = "p"
        override val reads = true
        override val readsJars = false
        /** Offline: no list is Aidoku's. */
        override suspend fun follow(url: String): Pair<String, String> = throw java.io.IOException("offline")
        /** Lists of manga extensions by their address (an index.pb): its name and its extensions' names. */
        val lists = HashMap<String, Pair<String, List<String>>>()
        val asked = ArrayList<String>()
        override suspend fun manga(request: String): String {
            val o = Json.parseToJsonElement(request).jsonObject
            if (o["method"]!!.jsonPrimitive.content == "details") hold?.await()
            val result: JsonElement = when (o["method"]!!.jsonPrimitive.content) {
                "index" -> {
                    val url = o["params"]?.jsonObject?.get("url")?.jsonPrimitive?.content ?: o["url"]?.jsonPrimitive?.content ?: ""
                    asked += url
                    val (name, exts) = lists[url] ?: return buildJsonObject { put("error", "HTTP 404") }.toString()
                    buildJsonObject { put("name", name); putJsonArray("extensions") { for (e in exts) addJsonObject {
                        put("package", "eu.kanade.tachiyomi.extension.en." + e.lowercase().filter { it.isLetterOrDigit() }); put("name", "Tachiyomi: $e"); put("apk", "$e.apk"); put("version", 1); put("lang", "en")
                    } } }
                }
                "load" -> buildJsonObject { putJsonArray("sources") { addJsonObject { put("id", "9"); put("name", "Asura Scans"); put("lang", "en") } } }
                "details" -> buildJsonObject {
                    putJsonObject("manga") { put("title", "Damn Reincarnation"); put("status", 1) }
                    // Newest first, as sources list them.
                    putJsonArray("chapters") { for ((u, n) in chapters) add(chapterJson(u, n)) }
                }
                else -> JsonObject(emptyMap())
            }
            return buildJsonObject { put("result", result) }.toString()
        }
    }

    @Test fun imports() = runBlocking {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope)
        store.start().join()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        val plan = Store.MihonPlan(parseMihonBackup(gzip(backup))!!, emptyList(), 0)
        val said = store.importMihon(plan)
        val s = store.saved
        // In the library: the one whose source is here, and the other kept under its source's Mihon id (below), which is said to be missing.
        assertEquals(listOf("Damn Reincarnation"), s.withSource.map { it.name })
        val t = s.withSource[0]
        assertEquals("asura/Asura Scans", t.source); assertEquals("/series/damn", t.url); assertEquals(MangaParts.KIND, t.type)
        assertEquals(setOf("Reading", "Later"), s.collections.map { it.name }.toSet())
        // Opened as their covers, as Mihon shows a category, not as a planner.
        assertTrue(s.collections.all { it.grid })
        assertTrue(s.collections.all { c -> c.items.map { it.key }.filter { goneMihonId(it) == null } == listOf(t.key) })
        // Chapters 1, 2 and 2.5 read (2.5 by its place on the page); 3 is where reading goes on, at its 7th page.
        val marks = s.marks[t.key].orEmpty()
        assertEquals(3, marks.values.count { it == 1f }); assertEquals(1f, marks["1:2"])
        val p = s.history.first { it.title.key == t.key }
        assertEquals(3, p.number); assertEquals(7L, p.positionMs); assertEquals(5000L, p.at)
        assertEquals(1f, s.marks["asura/Asura Scans|/series/old"]?.get("1:1"))
        assertTrue("MangaDex" in said, said)
        // Discord: a title whose extension is long gone is kept all the same, under its source's Mihon id and name, in its
        // category too; it opens at a source of that id installed later (here Asura's 9, as one would be).
        val solo = s.library.single { it.name == "Solo Leveling" }
        assertEquals("mihon:77/MangaDex", solo.source); assertEquals(MangaParts.KIND, solo.type); assertEquals("77", goneMihonId(solo.source))
        assertNull(store.source(solo.source))
        assertTrue(s.collections.single { it.name == "Reading" }.items.any { it.key == solo.key })
        assertEquals("asura/Asura Scans", store.source(goneMihonSource("9", "Asura Scans"))?.id)
        // Again: nothing new.
        assertTrue("already" in store.importMihon(plan))
        assertEquals(2, store.saved.collections.size)
    }

    /**
     * Discord: bookmarks didn't come. Each chapter bookmarked in Mihon is one here, at its chapter's start, opened without its title's page;
     * once that is seen it is the source's own chapter, so the reader's key takes it away. None twice, and one of two groups' chapter 2 is that one.
     */
    @Test fun bringsBookmarks() = runBlocking {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope))
        fake.chapters = listOf("/c/2.5" to 2.5, "/other/2" to 2.0, "/c/2" to 2.0, "/c/1" to 1.0)
        val store = Store(fake, scope)
        store.start().join()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        fun one(src: Long, url: String, name: String) = Msg().num(1, src).str(2, url).str(3, name).num(13, 2000).bool(100, true)
            .msg(16, chapter("/c/1", 1f, true)).msg(16, chapter("/c/2", 2f, true).str(3, "Group").bool(5, true)).msg(16, chapter("/c/2.5", 2.5f, false, 4).bool(5, true))
            .msg(104, Msg().str(1, "/c/2").num(2, 9000))
        val b = gzip(Msg().msg(1, one(9, "/series/damn", "Damn Reincarnation")).msg(1, one(77, "/m/solo", "Solo Leveling"))
            .msg(101, Msg().str(1, "Asura Scans").num(2, 9)).msg(101, Msg().str(1, "MangaDex").num(2, 77)).out.toByteArray())
        val read = parseMihonBackup(b)!!
        assertEquals(4, read.bookmarks)
        // As it comes, its title's page not seen: put in by what the backup says.
        fake.chapters = emptyList()
        val counts = MihonCounts(); store.importMihon(Store.MihonPlan(read, emptyList(), 0), counts)
        assertEquals(4, counts.bookmarks); assertEquals(4, store.saved.bookmarks.size)
        val t = store.saved.withSource.single()
        fun own() = store.bookmarks(t).map { it.second }
        assertEquals(listOf("/c/2" to 2, "/c/2.5" to null), own().map { chapterAddress(it.data) to it.number })
        assertEquals(listOf(9000L, 2000L), own().map { it.at }); assertTrue(own().all { it.page == 0 })
        assertEquals("Group", Json.parseToJsonElement(own()[0].data).jsonObject["scanlator"]!!.jsonPrimitive.content)
        assertTrue(openBookmark(own()[0]) is Screen.Read)
        // Again: none twice.
        val again = MihonCounts(); store.importMihon(Store.MihonPlan(read, emptyList(), 0), again); assertEquals(0, again.bookmarks); assertEquals(4, store.saved.bookmarks.size)
        // Its page seen: the source's own chapters, each by its address.
        fake.chapters = listOf("/c/2.5" to 2.5, "/c/2" to 2.0, "/other/2" to 2.0, "/c/1" to 1.0)
        store.forgetKnown(t.key); val d = store.details(t)
        assertEquals(listOf("/c/2", "/c/2.5"), own().map { chapterAddress(it.data) })
        assertTrue(own().all { x -> d.episodes.any { it.data == x.data } }); assertEquals(4, store.saved.bookmarks.size)
        store.importMihon(Store.MihonPlan(read, emptyList(), 0)); assertEquals(4, store.saved.bookmarks.size)
        // The reader's key at that page takes it away.
        val e = d.episodes.single { chapterAddress(it.data) == "/c/2" }
        assertEquals(false, store.toggleBookmark(Bookmark(t, e.data, e.name, e.season, e.number, page = 0))); assertEquals(1, own().size)
        // One of a source not here is kept for when it is.
        assertEquals(2, store.saved.bookmarks.values.count { it.title.name == "Solo Leveling" })
    }

    /**
     * Discord (Great_love_immortal): 17 titles in Keep reading of a Mihon history of 1,300. All of it is kept, whatever its sources
     * answer: more than were opened (20) or kept (200) before, one whose source is gone, and each by its own chapter once opened.
     */
    @Test fun wholeHistory() = runBlocking {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope))
        fake.chapters = listOf("/new/3" to 3.0, "/c/2.5" to 2.5, "/c/2" to 2.0, "/c/1" to 1.0)
        val store = Store(fake, scope)
        store.start().join()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        fun ch(u: String, n: Float, read: Boolean, page: Int = 0) = MihonBackup.Chapter(u, fake.chapterJson(u, n.toDouble())["name"]!!.jsonPrimitive.content, read, page, n)
        val manga = (0 until 400).map { i -> MihonBackup.Manga(if (i % 4 == 3) "77" else "9", "/m/$i", "Tale $i", null, true, 0,
            // Every fourth left in 2.5, another at the end of 2; the rest in 3, whose address the site has changed since.
            listOf(ch("/c/1", 1f, true), ch("/c/2", 2f, true), ch("/c/2.5", 2.5f, false, 4), ch("/c/3", 3f, false, 6)), emptyList(),
            mapOf("/c/1" to 5L, (when (i % 4) { 0 -> "/c/2.5"; 1 -> "/c/2"; else -> "/c/3" }) to 1_000_000L - i)) }
        val plan = Store.MihonPlan(MihonBackup(manga, emptyList(), mapOf("9" to "Asura Scans", "77" to "MangaDex"), emptyList()), emptyList(), 0)
        val counts = MihonCounts(); store.importMihon(plan, counts)
        assertEquals(400, counts.reading)
        assertEquals((0 until 400).map { "Tale $it" }, store.saved.history.map { it.title.name })
        assertEquals(400, store.watchingIn(Media.Manga, true).size)
        fun p(i: Int) = store.saved.history.first { it.title.name == "Tale $i" }
        // The most recent are opened: each at its chapter and page; one read to its end, at the next.
        assertFalse(p(0).unplaced); assertEquals("/c/2.5", chapterAddress(p(0).data) ?: Json.parseToJsonElement(p(0).data).jsonObject["url"]!!.jsonPrimitive.content); assertEquals(5L, p(0).positionMs)
        assertTrue("/c/2.5" in p(1).data, p(1).data); assertEquals(0L, p(1).positionMs)
        assertTrue("/new/3" in p(2).data, p(2).data); assertEquals(7L, p(2).positionMs)
        // The others say their chapter and open their page, which finds it; one of a source not here too.
        assertTrue(p(3).unplaced); assertEquals(3, p(3).number)
        assertTrue(p(300).unplaced); assertTrue(resume(p(300)) is Screen.DetailsOf)
        store.details(p(300).title); assertTrue("/c/2.5" in p(300).data); assertEquals(5L, p(300).positionMs); assertEquals(1_000_000L - 300, p(300).at)
        // Again: nothing twice, and one gone on with here since stays where it is.
        val was = store.saved.history
        val again = MihonCounts(); store.importMihon(plan, again); assertEquals(0, again.reading); assertEquals(was, store.saved.history)
    }

    /**
     * The library's update, as Mihon's: the first time it learns the chapters there are (none new); a chapter added at the
     * source is then found, goes to Updates, and counts as unread on the poster with the one left unread before.
     */
    @Test fun updatesTheLibrary() = runBlocking {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope))
        val store = Store(fake, scope)
        store.start().join()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        store.importMihon(Store.MihonPlan(parseMihonBackup(gzip(backup))!!, emptyList(), 0))
        val t = store.saved.withSource.single()
        store.updateLibrary(byHand = true)
        assertTrue(store.chapterLog.news.isEmpty()); assertEquals(1, store.unread(t)); assertEquals("No new chapters", store.notice)
        assertTrue(store.chapterLog.at > 0)
        fake.chapters = listOf("/c/4" to 4.0) + fake.chapters
        store.updateLibrary(byHand = false)
        assertEquals(listOf("Chapter 4.0"), store.chapterLog.news.map { it.name }); assertEquals(t.key, store.chapterLog.news[0].key)
        assertEquals(2, store.unread(t)); assertEquals("New chapters: 1", store.notice)
        // Asked again with nothing new: Updates stays as it was.
        store.updateLibrary(byHand = true)
        assertEquals(1, store.chapterLog.news.size)
    }

    /**
     * Discord: after an import, updating found nothing new where Mihon did. What the backup had is kept as known, so the
     * chapters after it (here 4, the backup's last being 3) are new the first time the title is asked, not only the second.
     */
    @Test fun firstUpdateAfterMihon() = runBlocking {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope))
        val store = Store(fake, scope)
        store.start().join()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        fake.chapters = listOf("/c/4" to 4.0) + fake.chapters
        store.importMihon(Store.MihonPlan(parseMihonBackup(gzip(backup))!!, emptyList(), 0))
        val t = store.saved.withSource.single()
        // Found as its page was opened for Keep reading, or by the update: in Updates either way, once.
        store.updateLibrary(byHand = true)
        assertEquals(listOf("Chapter 4.0"), store.chapterLog.news.map { it.name })
        assertEquals(2, store.unread(t))
    }

    /** Damn Reincarnation with chapters 1, 2 and 2.5 read and 2.7 and 3 not, nothing in its history: its page isn't opened by the import. */
    private val pointFive = Msg().msg(1, Msg().num(1, 9).str(2, "/series/damn").str(3, "Damn Reincarnation")
        .msg(16, chapter("/c/1", 1f, true)).msg(16, chapter("/c/2", 2f, true)).msg(16, chapter("/c/2.5", 2.5f, true)).msg(16, chapter("/c/2.7", 2.7f, false)).msg(16, chapter("/c/3", 3f, false)))
        .msg(101, Msg().str(1, "Asura Scans").num(2, 9)).out.toByteArray()

    /**
     * Discord (Dusht): chapters such as 44.5, read in Komikku, filled Updates by the hundred, unread, again at every update. Such a
     * chapter was known by all its source said of it, its date among it, which changes; and the import marked only whole numbers
     * read. Now it is known by its address, as Mihon knows it: read from the import on, and new only once, when it is.
     */
    @Test fun pointFiveChapters() = runBlocking {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)).apply { asHost = true; dateStep = 1 }
        fake.chapters = listOf("/c/3" to 3.0, "/c/2.7" to 2.7, "/c/2.5" to 2.5, "/c/2" to 2.0, "/c/1" to 1.0)
        val store = Store(fake, scope)
        store.start().join()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        store.importMihon(Store.MihonPlan(parseMihonBackup(gzip(pointFive))!!, emptyList(), 0))
        val t = store.saved.withSource.single()
        assertEquals(3, store.marks(t).values.count { it == 1f }, "2.5 read before its source was asked")
        store.updateLibrary(byHand = true)
        // Only what was read there is read here: 2.7, a .5 of its kind left unread there, stays unread, as 3 does.
        val unreadHere = store.details(t).episodes.filter { store.marks(t)[it.id] != 1f }.map { it.name }
        assertEquals(listOf("Chapter 2.7", "Chapter 3.0"), unreadHere)
        assertTrue(store.chapterLog.news.isEmpty()); assertEquals(2, store.unread(t))
        fake.chapters = listOf("/c/3.5" to 3.5) + fake.chapters
        repeat(3) { store.updateLibrary(byHand = true) }
        assertEquals(listOf("Chapter 3.5"), store.chapterLog.news.map { it.name })
        assertEquals(3, store.unread(t), "3.5 new and unread, not taken as read")
        // Read, it stays read at the next update.
        store.setWatched(t, store.chapterLog.news.map { it.episode }, true)
        store.updateLibrary(byHand = true)
        assertEquals(2, store.unread(t)); assertEquals(1, store.chapterLog.news.size)
    }

    /**
     * What the app before kept of such a chapter, under the id it had then ([Episode.formerId]): read stays read, the update
     * doesn't find it new, and Updates' many entries of it come together as one, read.
     */
    @Test fun formerChapterIds() = runBlocking {
        val files = HashMap<String, String>()
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), files = files).apply { asHost = true }
        val data = fake.chapterJson("/c/2.5", 2.5).toString()
        val was = Episode("Chapter 2.5", null, null, data, null, null, null)
        val former = was.formerId!!; assertTrue(former.startsWith("d")); assertTrue(was.id.startsWith("u"))
        val key = "asura/Asura Scans|/series/damn"
        val ids = listOf("1:1", "1:2", former, "1:3")
        val now = System.currentTimeMillis()
        files["library-chapters.json"] = Json.encodeToString(ChapterLog.serializer(), ChapterLog(mapOf(key to Shelved(ids, at = now - 9)),
            listOf(NewChapter(key, former, "Chapter 2.5", data = data, at = now - 2), NewChapter(key, "d" + (data + " ").hashCode(), "Chapter 2.5", data = "$data ", at = now - 1))))
        val store = Store(fake, scope)
        store.start().join()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        store.importMihon(Store.MihonPlan(parseMihonBackup(gzip(pointFive))!!, emptyList(), 0))
        val t = store.saved.withSource.single()
        assertEquals(key, t.key)
        store.changeForTests { s -> s.copy(marks = s.marks + (key to (s.marks[key].orEmpty() - was.id + (former to 1f)))) }
        store.updateLibrary(byHand = true)
        assertEquals(1f, store.marks(t)[was.id]); assertEquals(1, store.unread(t))
        assertEquals(listOf(was.id), store.chapterLog.news.map { it.id })
    }

    /**
     * A private space's update knows what it had last time it was open (sealed with it on this device): locked and opened again,
     * a chapter come meanwhile is new. Before, the space forgot all at each lock, so its first update after opening found none.
     */
    @Test fun spaceKeepsItsChapters() = runBlocking {
        val files = HashMap<String, String>()
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), files = files)
        val store = Store(fake, scope)
        store.start().join()
        assertTrue(store.openSpace("hunter22", again = true))
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga"), nsfw = true), Repo("k", "K", manga = true)).join()
        store.importMihon(Store.MihonPlan(parseMihonBackup(gzip(backup))!!, emptyList(), 0))
        val t = store.saved.withSource.single()
        store.updateLibrary(byHand = true)
        assertEquals("No new chapters", store.notice)
        store.lockSpace()
        // Nothing of it outside: not in the profile's own file, nor known to the update there.
        assertTrue(store.chapterLog.titles[t.key] == null)
        assertTrue(files.filterKeys { "chapters" in it && !it.startsWith("space-") }.values.none { "Damn" in it || t.url in it })
        assertTrue(files.keys.any { it.startsWith("space-") && it.endsWith("-chapters.txt") })
        fake.chapters = listOf("/c/4" to 4.0) + fake.chapters
        assertTrue(store.openSpace("hunter22"))
        assertEquals(t.key, store.saved.withSource.single().key)
        store.updateLibrary(byHand = true)
        assertEquals(listOf("Chapter 4.0"), store.chapterLog.news.map { it.name }); assertEquals("New chapters: 1", store.notice)
    }

    /** Waits a little for what goes on by itself (a space's drop box, opened as it opens). */
    /** [block] on one thread, its store's changes too, as the app's are on its screen's: from several at once, one's titles were lost under another's. */
    private fun onOne(block: suspend (CoroutineScope) -> Unit) {
        val one = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        try { runBlocking(one) { val s = CoroutineScope(one); try { block(s) } finally { s.cancel() } } } finally { one.close() }
    }
    private suspend fun until(done: () -> Boolean) { repeat(200) { if (done()) return; delay(25) } }

    /** A store with its files kept, its private space made (its NSFW Asura inside it, its drop box made as it opened) and locked, and the same NSFW Asura outside. */
    private suspend fun spaced(files: MutableMap<String, String>, scope: CoroutineScope): Pair<Store, Fake> {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), files = files)
        val store = Store(fake, scope)
        store.start().join()
        assertTrue(store.openSpace("hunter22", again = true))
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga"), nsfw = true), Repo("k", "K", manga = true)).join()
        store.lockSpace()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga"), nsfw = true), Repo("k", "K", manga = true)).join()
        return store to fake
    }

    /**
     * The tester: a backup's NSFW titles should go to the private space by themselves. Read outside one, they are apart in the
     * plan; kept for the space, they are sealed into its drop box (synced and backed up with it, nothing of them readable
     * outside), and go into it the next time it opens, its drop box then empty.
     */
    @Test fun nsfwKeptForTheSpace() = onOne { one ->
        val files = java.util.concurrent.ConcurrentHashMap<String, String>()
        val (store, _) = spaced(files, one)
        val plan = store.planMihon(gzip(backup))!!
        assertEquals(listOf("Damn Reincarnation"), plan.nsfw!!.library.map { it.title })
        assertTrue(plan.backup.manga.none { it.title == "Damn Reincarnation" || it.title == "Old One" })
        assertTrue(store.canDropForSpace())
        val m = MihonImport(plan, true)
        assertEquals(NsfwWay.Keep, m.way)
        store.runMihon(m, install = false)
        assertEquals(MihonPhase.Done, m.phase); assertEquals(1, m.kept)
        assertTrue(store.saved.withSource.isEmpty())
        // In the space's file, which sync and a locked backup carry, sealed: no name or address of it to be read.
        val synced = store.spaceFiles().keys.map { u -> files[store.spaceFiles()[u]!!]!! }
        assertTrue(synced.single().contains("\"drops\":[\""), synced.single())
        assertTrue(files.values.none { "Damn" in it || "/series/damn" in it })
        assertTrue(store.openSpace("hunter22"))
        until { store.saved.withSource.isNotEmpty() && store.space!!.file.drops.isEmpty() }
        assertEquals(listOf("Damn Reincarnation"), store.saved.withSource.map { it.name })
        assertEquals(1f, store.saved.marks[store.saved.withSource[0].key]?.get("1:2"))
        assertEquals("1 titles from your backup added", store.notice)
        // Written a moment after.
        until { spaceOf(files[spaceFileName(store.space!!.file.id)])!!.drops.isEmpty() }
        assertTrue(spaceOf(files[spaceFileName(store.space!!.file.id)])!!.drops.isEmpty())
        store.lockSpace()
        assertTrue(store.saved.withSource.isEmpty())
        // Opened again: nothing taken twice.
        assertTrue(store.openSpace("hunter22"))
        delay(300)
        assertEquals(1, store.saved.withSource.size)
    }

    /** The library's update stopped by hand (Shadow Monarch): it ends at once, says so, isn't due again straight away, and can be begun again. */
    @Test fun updateStops() = runBlocking {
        val hold = CompletableDeferred<Unit>()
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), hold), scope)
        store.start().join()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        val src = store.sources.single { it.manga == "9" }
        store.toggleSaved(Title("Damn Reincarnation", "/series/damn", src.id, type = MangaParts.KIND))
        val run = launch(Dispatchers.Default) { store.updateLibrary(byHand = false) }
        until { store.updating != null }
        store.stopUpdate()
        withTimeout(5_000) { run.join() }
        assertNull(store.updating); assertEquals("Update stopped", store.notice); assertTrue(store.chapterLog.at > 0)
        hold.complete(Unit)
        store.updateLibrary(byHand = true)
        assertEquals(1, store.chapterLog.titles.size); assertEquals("No new chapters", store.notice)
        // In a collection that is off, the whole library's update leaves it; its own still asks it.
        val id = store.newCollection("Dropped", store.saved.library[0]); store.setUpdates(setOf(id), false)
        store.updateLibrary(byHand = true); assertEquals("There is nothing to update", store.notice)
        store.updateLibrary(byHand = true, only = store.saved.library); assertEquals("No new chapters", store.notice)
    }

    /** Updated from Manga's Library, or a shelf by itself, it says so (a user: "I update just now, but timing is wrong", still 3 h ago). */
    @Test fun updatedWhen() = runBlocking {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope)
        store.start().join()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        val src = store.sources.single { it.manga == "9" }
        store.toggleSaved(Title("Damn Reincarnation", "/series/damn", src.id, type = MangaParts.KIND))
        store.updateLibrary(byHand = true)
        val old = store.platform.now() - 3 * 3_600_000L
        fun aged() { store.chapterLog = store.chapterLog.copy(at = old, kinds = emptyMap(), asked = store.chapterLog.asked.mapValues { old }) }
        aged(); assertEquals(old, store.updatedAt(null, Media.Manga))
        store.updateLibrary(byHand = true, kind = Media.Manga)
        assertTrue(store.updatedAt(null, Media.Manga) > old)
        // Novels weren't, nor the whole library, which is still due by its own time.
        assertEquals(old, store.updatedAt(null, Media.Novels)); assertEquals(old, store.updatedAt(null))
        aged(); store.updateLibrary(byHand = true, only = store.saved.library)
        assertTrue(store.updatedAt(store.saved.library) > old); assertEquals(old, store.updatedAt(null, Media.Manga))
        // A title added since, never asked: the shelf isn't said to be updated by it.
        assertEquals(old, store.updatedAt(store.saved.library + Title("Another", "/series/another", src.id, type = MangaParts.KIND)))
    }

    /** A title for adults by its genres, of a source that has both, is apart in the plan too. */
    @Test fun nsfwByItsGenres() = runBlocking {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope)
        store.start().join()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        val b = Msg().msg(1, Msg().num(1, 9).str(2, "/x").str(3, "Not for all").str(7, "Romance").str(7, "Hentai").bool(100, true)).msg(1, Msg().num(1, 9).str(2, "/y").str(3, "For all").str(7, "Romance").bool(100, true))
        val plan = store.planMihon(gzip(b.out.toByteArray()))!!
        assertEquals(listOf("Not for all"), plan.nsfw!!.library.map { it.title }); assertEquals(listOf("For all"), plan.backup.library.map { it.title })
    }

    /** NSFW titles saved in the profile before go into its space from inside it, with their collection and what was read; and by themselves as it opens where chosen. */
    @Test fun nsfwBroughtIn() = onOne { s1 ->
        val files = java.util.concurrent.ConcurrentHashMap<String, String>()
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), s1), files = files), s1)
        store.start().join()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga"), nsfw = true, adultOnly = true), Repo("k", "K", manga = true)).join()
        val src = store.saved.installed.single().sources[0].id
        val adult = Title("Not for all", "/x", src, type = MangaParts.KIND); val plain = Title("For all", "/y", "m/other", type = MangaParts.KIND)
        store.toggleSaved(adult); store.toggleSaved(plain); store.newCollection("Mine", adult)
        store.keepTerm(adult, Term("Wen", said = "Wen Li")); store.keepTerm(plain, Term("Wen", said = "Wen Bo"))
        assertTrue(store.openSpace("hunter22", again = true))
        // One just made (a mistyped password makes one) takes nothing by itself.
        delay(200); assertTrue(store.saved.library.isEmpty())
        assertEquals(listOf("Not for all"), store.nsfwOutside().map { it.name })
        store.bringNsfwIn()
        assertEquals(listOf("Not for all"), store.saved.library.map { it.name }); assertEquals(listOf("Mine"), store.saved.collections.map { it.name })
        assertTrue(store.nsfwOutside().isEmpty()); assertTrue(store.sources.any { it.id == src })
        // Its glossary goes with it, not to be found outside; the other's stays.
        assertEquals("Wen Li", store.terms(adult).single().second.said); assertTrue(store.terms(plain).isEmpty())
        store.lockSpace()
        assertTrue(store.terms(adult).isEmpty()); assertEquals("Wen Bo", store.terms(plain).single().second.said)
        assertEquals(listOf("For all"), store.saved.library.map { it.name }); assertTrue(store.saved.collections.all { it.items.isEmpty() })
        // Saved outside again, it goes in as the space opens.
        store.toggleSaved(adult.copy(name = "Another", url = "/z"))
        assertTrue(store.openSpace("hunter22"))
        until { store.saved.library.size == 2 }
        store.lockSpace()
        assertEquals(listOf("For all"), store.saved.library.map { it.name })
    }

    /** Titles chosen by hand go into the space, whatever they are (Silent Monarch, Discord): a whole collection with its order and place in the list, a single one alone, with where it was left; the rest stay. */
    @Test fun chosenBroughtIn() = onOne { s1 ->
        val files = java.util.concurrent.ConcurrentHashMap<String, String>()
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), s1), files = files), s1)
        store.start().join()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        val src = store.saved.installed.single().sources[0].id
        fun of(n: String) = Title(n, "/$n", src, type = MangaParts.KIND)
        val all = listOf("A", "B", "C", "D").map(::of)
        store.toggleSaved(all[3]); val whole = store.newCollection("Whole", all[0], listOf(all[1])); store.newCollection("Part", all[1], listOf(all[2]))
        store.arrangeIn(whole, listOf(all[1].key, all[0].key)); val order = store.saved.collections.first { it.id == whole }.order
        store.setWatched(all[0], listOf(Episode("1", null, 1, "a1", null, null, null)), true)
        assertNull(outsideTitles(store), "nothing to choose from with no space open")
        assertTrue(store.openSpace("hunter22", again = true))
        val there = outsideTitles(store)!!
        assertEquals(setOf("A", "B", "C", "D"), there.titles.map { it.name }.toSet()); assertEquals(listOf(Media.Manga.label, "Whole", "Part"), there.groups.map { it.first })
        store.bringIn(there.titles.filter { it.name == "A" || it.name == "B" })
        assertEquals("2 titles moved in", store.notice)
        val here = store.saved.collections; assertEquals(setOf("Whole", "Part"), here.map { it.name }.toSet())
        assertEquals(order, here.first { it.name == "Whole" }.order); assertEquals(listOf("B"), here.first { it.name == "Part" }.items.map { it.name })
        assertEquals(1f, store.marks(all[0]).values.single()); until { store.sources.any { it.id == src } }
        store.lockSpace()
        // The whole one is gone from outside, the other keeps what stayed; the extension is still there for it.
        assertEquals(listOf("Part"), store.saved.collections.map { it.name }); assertEquals(listOf("C"), store.saved.collections.single().items.map { it.name })
        assertEquals(listOf("D"), store.saved.library.map { it.name }); assertTrue(store.marks(all[0]).isEmpty()); assertEquals(1, store.saved.installed.size)
        // And back out by hand.
        assertTrue(store.openSpace("hunter22")); store.bringOut(store.saved.collections.flatMap { it.items }.distinctBy { it.key }).join(); store.lockSpace()
        assertEquals(setOf("Whole", "Part"), store.saved.collections.map { it.name }.toSet())
    }

    /**
     * A source its list marks NSFW because it merely has some (AnimePahe in an older list) loses nothing to the space as it opens (a
     * user: everything went to the private space by itself, without an NSFW tag); one title of it whose genres say so goes, and the
     * extension stays for the rest. What 1.5.1 had taken in goes back out, with its collection and what was read.
     */
    @Test fun markedSourcesStayOutside() = onOne { s1 ->
        val files = java.util.concurrent.ConcurrentHashMap<String, String>()
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), s1), files = files), s1)
        store.start().join()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga"), nsfw = true), Repo("k", "K", manga = true)).join()
        val src = store.saved.installed.single().sources[0].id
        val plain = Title("For all", "/x", src, type = MangaParts.KIND); val inside = Title("Mine alone", "/m", "m/other", type = MangaParts.KIND)
        store.toggleSaved(plain); store.newCollection("Mine", plain)
        assertTrue(store.openSpace("hunter22", again = true)); store.toggleSaved(inside); store.lockSpace()
        assertTrue(store.openSpace("hunter22")); delay(300)
        assertEquals(listOf("Mine alone"), store.saved.library.map { it.name }); assertTrue(store.saved.installed.isEmpty())
        // Asked for, the mark is taken at its word: it is in the space, as 1.5.1 put it by itself.
        store.keepTerm(plain, Term("Wen", said = "Wen Li"))
        store.bringNsfwIn(); assertEquals(setOf("For all", "Mine alone"), store.saved.library.map { it.name }.toSet())
        assertEquals(listOf("asura"), store.saved.installed.map { it.info.internalName })
        // Out again, as told; the space's own stays.
        store.bringOut(store.saved.library.filter { it.name == "For all" }); until { store.saved.library.size == 1 }
        assertEquals(listOf("Mine alone"), store.saved.library.map { it.name }); assertTrue(store.terms(plain).isEmpty())
        store.lockSpace(); assertEquals("Wen Li", store.terms(plain).single().second.said)
        assertEquals(listOf("For all"), store.saved.library.map { it.name }); assertEquals(listOf("For all"), store.saved.collections.single { it.name == "Mine" }.items.map { it.name })
        assertEquals(listOf("asura"), store.saved.installed.map { it.info.internalName })
        // And isn't taken in at the next opening.
        assertTrue(store.openSpace("hunter22")); delay(300); assertEquals(listOf("Mine alone"), store.saved.library.map { it.name })
        assertEquals(listOf("Mine alone"), store.othersInside().map { it.name })
        store.lockSpace(); assertEquals(1, store.saved.library.size)
    }

    /** A whole library imported while the private space is open (a user's backup: 295 titles, all in the space): only its NSFW ones stay, unless asked. */
    @Test fun importedInsideKeepsTheRestOut() = onOne { s1 ->
        val files = java.util.concurrent.ConcurrentHashMap<String, String>()
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), s1), files = files), s1)
        store.start().join()
        fun one(url: String, name: String, genre: String) = Msg().num(1, 9).str(2, url).str(3, name).str(7, genre).num(17, 1).bool(100, true).msg(16, chapter("$url/1", 1f, true).bool(5, true))
        val b = gzip(Msg().msg(1, one("/x", "Not for all", "Hentai")).msg(1, one("/y", "For all", "Romance")).msg(1, one("/z", "There before", "Romance")).msg(2, Msg().str(1, "Later").num(2, 1)).out.toByteArray())
        assertTrue(store.openSpace("hunter22", again = true))
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        store.toggleSaved(Title("There before", "/z", store.saved.installed.single().sources[0].id, type = MangaParts.KIND))
        val m = MihonImport(store.planMihon(b)!!, false)
        assertEquals(setOf("For all", "There before"), m.plan.others!!.library.map { it.title }.toSet())
        store.runMihon(m, install = false)
        assertEquals(setOf("Not for all", "There before"), store.saved.library.map { it.name }.toSet())
        store.lockSpace()
        assertEquals(listOf("For all"), store.saved.library.map { it.name }); assertTrue(store.saved.collections.any { c -> c.name == "Later" && c.items.map { it.name } == listOf("For all") })
        assertTrue(store.sources.any { it.id == store.saved.library.single().source })
        // Its bookmark went out with it; the NSFW title's is the space's, and isn't told of outside.
        assertEquals(listOf("For all"), store.bookmarks().map { it.second.title.name }); assertEquals(1, store.saved.bookmarks.size)
    }

    /** A backup's NSFW titles kept for the space bring their bookmarks with them (the owner): sealed with it, nothing of them outside, none twice. */
    @Test fun nsfwBookmarksForTheSpace() = onOne { one ->
        val files = java.util.concurrent.ConcurrentHashMap<String, String>()
        val (store, fake) = spaced(files, one); fake.chapters = emptyList()
        val b = gzip(Msg().msg(1, Msg().num(1, 9).str(2, "/series/damn").str(3, "Damn Reincarnation").str(7, "Hentai").num(17, 1).bool(100, true)
            .msg(16, chapter("/c/1", 1f, true)).msg(16, chapter("/c/2", 2f, true).bool(5, true))).msg(101, Msg().str(1, "Asura Scans").num(2, 9)).out.toByteArray())
        repeat(2) {
            store.runMihon(MihonImport(store.planMihon(b)!!, true), install = false)
            assertTrue(store.saved.bookmarks.isEmpty()); assertTrue(files.values.none { "Damn" in it })
            assertTrue(store.openSpace("hunter22")); until { store.bookmarks().isNotEmpty() && store.space!!.file.drops.isEmpty() }
            assertEquals(listOf("/c/2"), store.bookmarks().map { chapterAddress(it.second.data) })
            store.lockSpace(); assertTrue(store.bookmarks().isEmpty())
        }
        // Its page seen in the space: the source's own chapter.
        assertTrue(store.openSpace("hunter22")); fake.chapters = listOf("/c/2" to 2.0, "/c/1" to 1.0)
        val t = store.bookmarks().single().second.title; store.forgetKnown(t.key); val d = store.details(t)
        assertEquals(d.episodes.single { chapterAddress(it.data) == "/c/2" }.data, store.bookmarks(t).single().second.data)
        store.lockSpace(); assertTrue(files.values.none { "Damn" in it })
    }

    /** Inside a space with no list of its own, the profile's says which source is NSFW; and what the profile has already isn't there twice. */
    @Test fun importedInsideKnowsTheProfiles() = onOne { s1 ->
        val files = java.util.concurrent.ConcurrentHashMap<String, String>()
        val list = Repo("https://k/index.min.json", "K", plugins = listOf(PluginInfo("night", "Tachiyomi: Night Site", "n.apk", nsfw = true, adultOnly = true)), manga = true)
        files["saved.json"] = Json.encodeToString(Saved.serializer(), Saved(repos = listOf(list)))
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), s1), files = files), s1)
        store.start().join()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        store.toggleSaved(Title("Had already", "/y", store.saved.installed.single().sources[0].id, type = MangaParts.KIND))
        fun one(src: Long, url: String, name: String) = Msg().num(1, src).str(2, url).str(3, name).str(7, "Romance").num(17, 1).bool(100, true)
        val b = gzip(Msg().msg(1, one(5, "/x", "Untagged, of an NSFW site")).msg(1, one(9, "/y", "Had already")).msg(1, one(9, "/w", "New")).msg(2, Msg().str(1, "Later").num(2, 1))
            .msg(101, Msg().str(1, "Night Site").num(2, 5)).msg(101, Msg().str(1, "Asura Scans").num(2, 9)).out.toByteArray())
        assertTrue(store.openSpace("hunter22", again = true))
        store.runMihon(MihonImport(store.planMihon(b)!!, false), install = false)
        assertEquals(listOf("Untagged, of an NSFW site"), store.saved.library.map { it.name })
        store.lockSpace()
        assertEquals(listOf("Had already", "New"), store.saved.library.map { it.name }.sorted())
        assertEquals(listOf("Had already", "New"), store.saved.collections.single { it.name == "Later" }.items.map { it.name }.sorted())
    }

    /** What a list says counts as only for adults: Mihon's newer lists tell those from sites that have some; the older mark doesn't. */
    @Test fun onlyAdultsByItsList() {
        fun list(exact: Boolean) = MangaParts.repo("https://x/index.min.json", buildJsonObject { putJsonArray("extensions") { addJsonObject { put("package", "p"); put("name", "P"); put("apk", "p.apk"); put("nsfw", true) } } }, exact).plugins.single()
        assertTrue(list(true).onlyAdults); assertFalse(list(false).onlyAdults); assertTrue(list(false).forAdults)
        assertTrue(PluginInfo("c", url = "c", tvTypes = listOf("NSFW")).onlyAdults); assertFalse(PluginInfo("c", url = "c", tvTypes = listOf("Movie", "NSFW")).onlyAdults)
    }

    /** "Put them in now": after the rest, the space's password; opened, they go in as it opens, and the page says how many. */
    @Test fun nsfwPutInNow() = onOne { one ->
        val (store, _) = spaced(java.util.concurrent.ConcurrentHashMap(), one)
        val m = MihonImport(store.planMihon(gzip(backup))!!, true)
        m.way = NsfwWay.Now
        store.mihon = m
        store.runMihon(m, install = false)
        assertEquals(MihonPhase.Asking, m.phase)
        assertTrue(store.saved.withSource.isEmpty())
        store.waitForSpace(m.plan.nsfw)
        assertTrue(store.openSpace("hunter22"))
        until { m.phase == MihonPhase.Done }
        assertEquals(MihonPhase.Done, m.phase); assertEquals(1, m.putIn)
        assertEquals(listOf("Damn Reincarnation"), store.saved.withSource.map { it.name })
        // The box closed without opening: kept for it instead.
        store.lockSpace()
        val again = MihonImport(store.planMihon(gzip(backup))!!, true).also { it.way = NsfwWay.Now }
        store.runMihon(again, install = false)
        store.forSpaceNow(again, opened = false)
        assertEquals(MihonPhase.Done, again.phase); assertEquals(NsfwWay.Keep, again.way); assertEquals(1, again.kept)
    }

    /** No space that can be left things: "Keep" isn't offered, "Put them in now" is chosen. */
    @Test fun nothingToKeepIn() = runBlocking {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope)
        store.start().join()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga"), nsfw = true), Repo("k", "K", manga = true)).join()
        val plan = store.planMihon(gzip(backup))!!
        assertNotNull(plan.nsfw)
        assertFalse(store.canDropForSpace())
        assertEquals(NsfwWay.Now, MihonImport(plan, false).way)
        assertFalse(store.dropForSpace(plan.nsfw!!))
    }

    /** Someone's first time, with no space: "Put them in now" makes one with the password typed, and they go in; the box closed, they are left out, never in Manga. */
    @Test fun nsfwWithNoSpaceYet() = onOne { one ->
        for (opens in listOf(true, false)) {
            val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), one), files = java.util.concurrent.ConcurrentHashMap()), one)
            store.start().join()
            store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga"), nsfw = true), Repo("k", "K", manga = true)).join()
            val m = MihonImport(store.planMihon(gzip(backup))!!, store.canDropForSpace())
            assertEquals(NsfwWay.Now, m.way)
            store.mihon = m; store.runMihon(m, install = false); store.waitForSpace(m.plan.nsfw)
            if (opens) {
                assertTrue(store.openSpace("hunter22", again = true))
                until { m.phase == MihonPhase.Done }
                assertEquals(1, m.putIn); assertEquals(listOf("Damn Reincarnation"), store.saved.withSource.map { it.name })
                store.lockSpace()
            } else store.forSpaceNow(m, opened = false)
            assertEquals(MihonPhase.Done, m.phase); assertTrue(store.saved.withSource.isEmpty())
        }
    }

    /** Outside a private space, titles from an extension for adults are left out of the import and it says so: their place is the space. */
    @Test fun nsfwStaysInTheSpace() = runBlocking {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope)
        store.start().join()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga"), nsfw = true), Repo("k", "K", manga = true)).join()
        val said = store.importMihon(Store.MihonPlan(parseMihonBackup(gzip(backup))!!, emptyList(), 0))
        assertTrue(store.saved.withSource.isEmpty())
        assertTrue("NSFW" in said, said)
    }

    /** What needs nothing from the sources is kept before their pages are opened: they may take minutes, and the app be left meanwhile. */
    @Test fun keepsBeforePagesOpen() = runBlocking {
        val hold = CompletableDeferred<Unit>()
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), hold), scope)
        store.start().join()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        val going = scope.async { store.importMihon(Store.MihonPlan(parseMihonBackup(gzip(backup))!!, emptyList(), 0)) }
        // Its last step before the pages, which are held.
        until { store.saved.history.isNotEmpty() }
        val t = store.saved.withSource.single()
        assertEquals("Damn Reincarnation", t.name)
        assertEquals(setOf("Reading", "Later"), store.saved.collections.map { it.name }.toSet())
        // By their numbers, 1 and 2, and 2.5 by its address: none waits for its page.
        val half = Episode(null, null, null, Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)).chapterJson("/c/2.5", 2.5).toString(), null, null, null).id
        assertEquals(setOf("1:1", "1:2", half), store.saved.marks[t.key].orEmpty().filterValues { it == 1f }.keys)
        // Keep reading too, by its number and page; what opens it comes with its page.
        store.saved.history.single().let { assertTrue(it.unplaced); assertEquals(3, it.number); assertEquals(7L, it.positionMs) }
        hold.complete(Unit)
        val said = going.await()
        assertEquals(3, store.saved.marks[t.key].orEmpty().values.count { it == 1f })
        store.saved.history.first { it.title.key == t.key }.let { assertEquals(3, it.number); assertFalse(it.unplaced); assertNull(it.address) }
        assertTrue("1 to Keep reading" in said, said)
    }

    /**
     * Discord (a Komikku backup): it asked to install the sources of titles migrated away from, kept by Mihon for their history
     * alone, and added Keiyoushi's list again where it was here at another of its addresses. Only the library's sources are
     * asked for; a list here already, by any of its addresses or (read) by its name and extensions, isn't added twice.
     */
    @Test fun onlyTheLibrarysSources() = runBlocking {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope))
        val exts = listOf("Asura Scans", "MangaDex", "Manhua Plus")
        val pb = "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.pb"
        fake.lists[pb] = "Keiyoushi" to exts
        fake.lists["https://mirror.example/keiyoushi/index.pb"] = "Keiyoushi" to exts
        fake.lists["https://other.example/repo/index.pb"] = "Other" to listOf("Weeb Central")
        val store = Store(fake, scope)
        store.start().join()
        assertTrue(store.addRepo(pb).await(), store.notice)
        val b = Msg()
            .msg(1, Msg().num(1, 77).str(2, "/m/solo").str(3, "Solo Leveling").num(13, 1000))
            .msg(1, Msg().num(1, 5).str(2, "/m/old").str(3, "Migrated from").bool(100, false).msg(16, chapter("/o/1", 1f, true)).msg(104, Msg().str(1, "/o/1").num(2, 50)))
            .msg(101, Msg().str(1, "MangaDex").num(2, 77)).msg(101, Msg().str(1, "Manhua Plus").num(2, 5))
            .msg(106, Msg().str(1, "https://raw.githubusercontent.com/keiyoushi/extensions/refs/heads/repo"))
            .msg(106, Msg().str(1, "https://mirror.example/keiyoushi"))
            .msg(106, Msg().str(1, "https://other.example/repo/index.pb"))
            .out.toByteArray()
        val plan = store.planMihon(gzip(b))!!
        assertEquals(listOf("Tachiyomi: MangaDex"), plan.install.map { it.second.name })
        assertTrue(plan.missing.isEmpty(), plan.missing.toString())
        assertEquals(1, plan.listsAdded)
        assertEquals(listOf("Keiyoushi", "Other"), store.saved.repos.map { it.name })
        // The same address put another way isn't even read.
        assertTrue(fake.asked.none { "refs/heads" in it }, fake.asked.toString())
        // The title migrated from isn't brought in, nor its source said to be missing.
        val said = store.importMihon(plan)
        assertTrue("Manhua Plus" !in said, said)
        assertTrue(store.saved.library.none { it.name == "Migrated from" }); assertTrue(store.saved.history.none { it.title.name == "Migrated from" })
        // Asked for on its page: in Keep reading, not in My list, and its source still isn't asked for.
        val m = MihonImport(store.planMihon(gzip(b))!!, false); assertTrue(m.keepUnsaved); assertEquals(1, m.plan.backup.unsaved.size)
        store.runMihon(m, false)
        assertTrue("Manhua Plus" !in m.said, m.said); assertEquals(1, m.counts.reading)
        store.saved.history.single().let { assertEquals("Migrated from", it.title.name); assertEquals("5", goneMihonId(it.title.source)); assertEquals(1, it.number) }
        assertTrue(store.saved.library.none { it.name == "Migrated from" })
        // One taken out of Mihon's history has no date there: it isn't one of them.
        assertTrue(m.plan.backup.copy(manga = m.plan.backup.manga.map { it.copy(history = it.history.mapValues { 0L }) }).unsaved.isEmpty())
        // Left out, none of them comes, one whose source is here either.
        assertTrue(m.plan.withUnsaved(false).backup.manga.all { it.favorite })
    }

    @Test fun listAddressesAlike() {
        val k = "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.pb"
        for (o in listOf("https://raw.githubusercontent.com/keiyoushi/extensions/repo", "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.min.json",
            "https://raw.githubusercontent.com/keiyoushi/extensions/refs/heads/repo/", "https://cdn.jsdelivr.net/gh/keiyoushi/extensions@repo/index.min.json",
            "https://github.com/keiyoushi/extensions/raw/repo/index.pb", "http://RAW.githubusercontent.com/Keiyoushi/extensions/repo/index.pb?x=1"))
            assertTrue(sameMangaList(k, o), o)
        assertFalse(sameMangaList(k, "https://raw.githubusercontent.com/yuzono/manga-repo/repo/index.pb"))
        assertFalse(sameMangaList(k, "https://raw.githubusercontent.com/keiyoushi/extensions/main/index.pb"))
    }
}
