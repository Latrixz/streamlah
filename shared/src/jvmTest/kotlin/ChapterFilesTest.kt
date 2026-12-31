package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import java.util.zip.ZipFile
import kotlin.test.*

/** Downloaded chapters as files other apps read (Discord): a manga's chapter a CBZ, a novel one EPUB with its chapters in it. */
class ChapterFilesTest {
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val dir = File.createTempFile("chapter-files", "").let { it.delete(); it.mkdirs(); it }
    private val base = File(dir, "kept").apply { mkdirs() }
    private val files = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val jpg = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 1, 2, 3); private val png = java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==")
    /** The disk refuses what is written there. */
    @Volatile private var noRoom = false
    @AfterTest fun shut() { scope.cancel(); pool.close(); dir.deleteRecursively() }
    private val real = DesktopPlatform(dir, dir, scope)
    private val platform = object : Platform by real {
        override suspend fun read(name: String) = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
        override fun places() = listOf(KeepPlace(base.path, "Here"))
        override val reads get() = true
        override fun homePlace() = places().first()
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = if (url == "https://pics.example/cover") Answer(200, png) else Answer(404, ByteArray(0))
        override suspend fun appendBytes(path: String, bytes: ByteArray) { if (noRoom) throw SaveError("full"); real.appendBytes(path, bytes) }
        override suspend fun writeBytes(path: String, bytes: ByteArray) { if (noRoom && path.endsWith(".part")) throw SaveError("full"); real.writeBytes(path, bytes) }
    }
    private suspend fun store(): Store = Store(platform, scope).also { it.start().join(); it.setPrefs { p -> p.copy(matchNames = false) }; until("ready") { it.downloads.ready } }
    private suspend fun until(why: String, f: () -> Boolean) { withTimeoutOrNull(15_000) { while (!f()) delay(10) } ?: fail(why) }
    private val manga = Title("The Lighthouse", "/m/1", "s/m", type = MangaParts.KIND)
    private val novel = Title("Salt & Gold", "/n/1", "s/n", poster = "https://pics.example/cover", type = NovelParts.KIND)
    private fun put(path: String, b: ByteArray) = File(base, path).also { it.parentFile.mkdirs(); it.writeBytes(b) }.path
    /** As one downloaded before is kept: a folder of pages, an extension's named by nothing (".img"). */
    private fun oldManga(n: Int, pages: Int = 12): Download {
        val at = "Manga/The Lighthouse/Chapter $n"
        val l = (1..pages).map { p -> put("$at/${p.toString().padStart(4, '0')}.img", (if (p % 2 == 0) png else jpg) + p.toByte()) }
        put("$at/0002.img.ja.words.json", "{\"w\":$n}".encodeToByteArray())
        return Download("m$n", manga, "Chapter $n", null, n, "m$n", state = Saved2.Done, dir = "${base.path}/$at", pages = l, bytes = 99, total = 99, part = 1f)
    }
    private fun oldNovel(n: Int, more: String = ""): Download {
        val at = "Novels/Salt & Gold/Chapter $n"
        put("$at/0001.png", png + n.toByte())
        val words = listOf(Passage.Text("Head $n", true), Passage.Text("a < b & \"c\" $n$more"), Passage.Picture("https://x/a"), Passage.Text("End"), Passage.Picture("https://x/gone.jpg?a=1&b=2"))
        return Download("n$n", novel, "Chapter $n", null, n, "n$n", state = Saved2.Done, dir = "${base.path}/$at", path = put("$at/$NOVEL_PAGE", novelPage("Salt & Gold", "Chapter $n", words, mapOf("https://x/a" to "0001.png")).encodeToByteArray()), bytes = 50, total = 50, part = 1f)
    }
    /** One to look at with epubcheck or another app: KEEP=<folder>. */
    private fun keep(f: File) { System.getenv("KEEP")?.let { f.copyTo(File(it, f.name), true) } }
    private fun names(f: File) = ZipFile(f).use { z -> z.entries().toList().map { it.name } }
    private fun text(f: File, name: String) = ZipFile(f).use { z -> z.getInputStream(z.getEntry(name)).readBytes().decodeToString() }
    /** Strictly: as readers of books read it. */
    private fun parsed(f: File) { ZipFile(f).use { z -> for (e in z.entries()) if (e.name.substringAfterLast('.') in setOf("xhtml", "opf", "ncx", "xml")) javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true; setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }.newDocumentBuilder().parse(z.getInputStream(e)) } }

    @Test fun mangaChapterAsCbz() = runBlocking(pool) {
        val s = store(); val d = s.downloads
        d.seed(listOf(oldManga(1), oldManga(2)))
        assertEquals(2, d.oldWay.size)
        d.changeOld(); assertEquals(0 to 2, d.changing)
        until("changed") { d.changing == null && d.all.all { it.packed } }
        val cbz = File(base, "Manga/The Lighthouse/Chapter 1.cbz")
        assertEquals(listOf("Chapter 1.cbz", "Chapter 2.cbz"), cbz.parentFile.list()!!.sorted())
        // Named by what each page is, not as the extension's were.
        assertEquals(listOf("ComicInfo.xml", "0001.jpg", "0002.png", "0002.png.ja.words.json", "0003.jpg"), names(cbz).take(5)); parsed(cbz)
        text(cbz, "ComicInfo.xml").let { x -> for (w in listOf("<Series>The Lighthouse</Series>", "<Title>Chapter 1</Title>", "<Number>1</Number>", "<PageCount>12</PageCount>", COMIC_MARK)) assertTrue(w in x, x) }
        assertEquals(cbz.length(), d.of(manga, "m1")!!.bytes)
        keep(cbz)
        // Read out of it, in order, with what was read on a page beside it.
        val pages = d.pagesOf(manga, "m1")!!
        assertEquals((1..12).toList(), pages.map { File(it).readBytes().last().toInt() })
        assertEquals("{\"w\":1}", File(pages[1] + ".ja.words.json").readText())
        // Taken away: only its own file, then the folder with the last.
        d.remove(listOf("m1")); until("gone") { !cbz.exists() }
        assertTrue(File(base, "Manga/The Lighthouse/Chapter 2.cbz").isFile)
        d.remove(listOf("m2")); until("folder gone") { !File(base, "Manga").exists() }
    }

    @Test fun novelInOneBook() = runBlocking(pool) {
        val s = store(); val d = s.downloads
        d.seed(listOf(oldNovel(10), oldNovel(2), oldNovel(1)))
        File(base, "Novels/Salt & Gold/Chapter 2/chapter.fr.html").writeText(novelPage("Salt & Gold", "Chapitre 2", listOf(Passage.Text("Le sel"), Passage.Picture("p")), mapOf("p" to "0001.png")))
        d.changeOld(); until("changed") { d.changing == null && d.all.all { it.inBook != null } }
        val book = File(base, "Novels/Salt & Gold/Salt & Gold.epub")
        assertEquals(listOf(book.name), book.parentFile.list()!!.toList()); parsed(book)
        // First, and as it is: how an EPUB is known.
        ZipFile(book).use { z -> z.entries().nextElement().let { assertEquals("mimetype", it.name); assertEquals(java.util.zip.ZipEntry.STORED, it.method) } }
        // As any reader reads it, ours for one: its cover, its chapters by their numbers.
        val f = real.readingAt(book.path) { Epub(BookZip(it)).facts("x.epub") }!!
        assertEquals("Salt & Gold", f.title); assertEquals("OEBPS/cover.png", f.cover); assertEquals(listOf("Chapter 1", "Chapter 2", "Chapter 10"), f.chapters.map { it.name })
        // Each read as it was, no connection: its picture out of the book, the one that couldn't be had still its address.
        val got = d.passagesOf(novel, "n2")!!
        assertEquals(listOf("Head 2", "a < b & \"c\" 2", "End"), got.filterIsInstance<Passage.Text>().map { it.text })
        val (here, gone) = got.filterIsInstance<Passage.Picture>().map { it.url }
        assertEquals(2, File(here.removePrefix("file://")).readBytes().last().toInt()); assertEquals("https://x/gone.jpg?a=1&b=2", gone)
        assertEquals("Le sel", boundChapter(platform, book.path, "n2", "fr", platform::pagePath)!!.filterIsInstance<Passage.Text>().single().text)
        // Another put in, the rest as they were; the same book to the app that has it.
        val id = text(book, "OEBPS/book.opf").substringAfter("id=\"id\">").substringBefore("<")
        d.seed(d.all + oldNovel(3)); d.changeOld(); until("added") { d.changing == null && d.all.all { it.inBook != null } }
        assertEquals(listOf("Chapter 1", "Chapter 2", "Chapter 3", "Chapter 10"), boundIn(platform, book.path)!!.map { it.name }); parsed(book)
        assertEquals(listOf("fr"), boundIn(platform, book.path)!![1].langs); keep(book)
        // One out: the others stay; the last takes the book with it.
        d.remove(listOf("n2")); until("out") { runBlocking { boundIn(real, book.path) }?.size == 3 }
        assertTrue(names(book).none { "n2" in it }); parsed(book); assertTrue(id in text(book, "OEBPS/book.opf"))
        assertEquals("End", d.passagesOf(novel, "n3")!!.filterIsInstance<Passage.Text>().last().text)
        d.remove(listOf("n1", "n3", "n10")); until("book gone") { !File(base, "Novels").exists() }
    }

    /** No room: everything stays as it was, and reads. */
    @Test fun leftAsTheyWereWhereItFails() = runBlocking(pool) {
        val s = store(); val d = s.downloads
        d.seed(listOf(oldNovel(1), oldManga(1))); d.changeOld(); until("changed") { d.changing == null && d.all.all { it.packed } }
        val book = File(base, "Novels/Salt & Gold/Salt & Gold.epub"); val was = book.readBytes()
        d.seed(d.all + oldNovel(2) + oldManga(2)); noRoom = true
        d.changeOld(); until("tried") { d.changing == null }
        assertContentEquals(was, book.readBytes())
        assertEquals(setOf("n2", "m2"), d.all.filter { !it.packed }.map { it.id }.toSet())
        assertEquals(12, d.pagesOf(manga, "m2")!!.size); assertNotNull(d.passagesOf(novel, "n2")); assertNotNull(d.passagesOf(novel, "n1"))
        assertTrue(base.walkTopDown().none { it.name.endsWith(".part") || it.name.endsWith(".old") })
    }

    /** The app closed between the old book put aside and the new one in its place. */
    @Test fun halfSwapped() = runBlocking(pool) {
        val a = put("x.epub.old", png); swapMended(platform, a.removeSuffix(".old"))
        assertTrue(File(base, "x.epub").isFile); assertFalse(File(a).exists())
    }

    /** The list lost, the files there: found again, each chapter of a book; what is taken away then is its own file, never the title's folder. */
    @Test fun foundAgain() = runBlocking(pool) {
        val s = store(); val d = s.downloads
        d.seed(listOf(oldNovel(1), oldNovel(2), oldManga(1), oldManga(2))); d.changeOld(); until("changed") { d.changing == null && d.all.all { it.packed } }
        put("Novels/Another/Bought.epub", smallBook())
        d.seed(emptyList()); d.find()
        assertEquals(setOf("Chapter 1", "Chapter 2"), d.all.filter { it.manga }.map { it.name }.toSet())
        assertEquals(2, d.all.count { it.novel }, "a book of the person's own isn't one of ours"); assertTrue(d.oldWay.isEmpty())
        d.all.first { it.novel && it.name == "Chapter 2" }.let { assertEquals("Head 2", (d.passagesOf(it.title, it.data)!![0] as Passage.Text).text) }
        // Looked for again: none twice.
        val n = d.all.size; d.find(); assertEquals(n, d.all.size)
        d.remove(listOf(d.all.first { it.manga && it.name == "Chapter 1" }.id)); until("gone") { !File(base, "Manga/The Lighthouse/Chapter 1.cbz").exists() }
        assertTrue(File(base, "Manga/The Lighthouse/Chapter 2.cbz").isFile)
    }

    @Test fun oldWayKept() = runBlocking(pool) {
        val s = store(); s.setPrefs { it.copy(turning = it.turning.copy(mangaFolders = true, novelPages = true)) }
        s.downloads.seed(listOf(oldNovel(1), oldManga(1))); assertTrue(s.downloads.oldWay.isEmpty())
        s.downloads.changeOld(); assertNull(s.downloads.changing); assertTrue(s.downloads.all.none { it.pack })
    }

    /** Larger than what is written at once, and a comic of another app's, its pages in a folder and numbered without noughts. */
    @Test fun zips() = runBlocking(pool) {
        val big = kotlin.random.Random(1).nextBytes(3 shl 20); val to = File(base, "big.zip")
        zipTo(platform, to.path, { swapIn(platform, it, to.path) }) { for (i in 1..3) it.add("é$i.bin", big); it.add("w.txt", ByteArray(9000) { 65 }, true) }
        assertEquals(listOf("é1.bin", "é2.bin", "é3.bin", "w.txt"), names(to)); ZipFile(to).use { z -> assertContentEquals(big, z.getInputStream(z.getEntry("é3.bin")).readBytes()); assertTrue(z.getEntry("w.txt").compressedSize < 100) }
        assertEquals(java.util.zip.CRC32().also { it.update(big) }.value, crc32(big))
        val other = File(base, "other.cbz")
        java.util.zip.ZipOutputStream(other.outputStream()).use { z -> for (n in listOf(10, 9, 1)) { z.putNextEntry(java.util.zip.ZipEntry("My comic/p$n.jpg")); z.write(jpg + n.toByte()); z.closeEntry() }; z.putNextEntry(java.util.zip.ZipEntry("__MACOSX/My comic/._p1.jpg")); z.write(1); z.closeEntry() }
        assertEquals(listOf(1, 9, 10), comicPages(platform, other.path) { File(dir, "out/$it").path }!!.map { File(it).readBytes().last().toInt() })
    }
}
