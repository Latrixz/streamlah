package com.streamlah

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*

/** An EPUB as the shops and Project Gutenberg make them: its files, deflated but the first. */
internal fun epubOf(vararg files: Pair<String, Any>): ByteArray = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z ->
    val kind = "application/epub+zip".toByteArray()
    z.putNextEntry(ZipEntry("mimetype").apply { method = ZipEntry.STORED; size = kind.size.toLong(); compressedSize = size; crc = CRC32().apply { update(kind) }.value }); z.write(kind); z.closeEntry()
    for ((n, x) in files) { z.putNextEntry(ZipEntry(n)); z.write(x as? ByteArray ?: x.toString().toByteArray()); z.closeEntry() }
} }.toByteArray()
internal const val BOX = """<?xml version="1.0"?><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>"""
internal fun opf(items: String, spine: String, more: String = "", toc: String = "") = """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:title>The Kopitiam &amp; the Sea</dc:title><dc:creator>Tan Mei</dc:creator><dc:language>en</dc:language><dc:description>&lt;p&gt;A story.&lt;/p&gt;&lt;p&gt;In two parts.&lt;/p&gt;</dc:description>$more</metadata><manifest>$items</manifest><spine$toc>$spine</spine></package>"""
internal val PIXEL = java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==")
/** A small whole book: a cover page, two chapters on one page and a third with a picture. */
internal fun smallBook(title: String = "", lang: String? = "en") = epubOf("META-INF/container.xml" to BOX,
    "OEBPS/book.opf" to opf("""<item id="cov" href="img/cover.png" media-type="image/png" properties="cover-image"/><item id="n" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="a" href="text/front.xhtml" media-type="application/xhtml+xml"/><item id="b" href="text/one%20two.xhtml" media-type="application/xhtml+xml"/><item id="c" href="text/three.xhtml" media-type="application/xhtml+xml"/>""",
        """<itemref idref="a"/><itemref idref="b"/><itemref idref="c"/>""").let { if (title.isEmpty()) it else it.replace("The Kopitiam &amp; the Sea", title) }.replace("<dc:language>en</dc:language>", if (lang == null) "" else "<dc:language>$lang</dc:language>"),
    "OEBPS/img/cover.png" to PIXEL, "OEBPS/img/map.png" to PIXEL,
    "OEBPS/nav.xhtml" to """<html xmlns:epub="x"><body><nav epub:type="landmarks"><ol><li><a href="text/front.xhtml">Cover</a></li></ol></nav><nav epub:type="toc"><ol><li><a href="text/one%20two.xhtml#p1">Part One</a><ol><li><a href="text/one%20two.xhtml#p1">Rain</a></li><li><a href="text/one%20two.xhtml#c2">The <i>Ferry</i></a></li></ol></li><li><a href="text/three.xhtml">Home</a></li></ol></nav></body></html>""",
    "OEBPS/text/front.xhtml" to "<html><head><title>No</title></head><body class='x'><p>For my\nmother.</p></body></html>",
    "OEBPS/text/one two.xhtml" to "<html><head><title>No</title></head><body><section><h2 id=\"p1\">Rain</h2><p>It rained on\nthe kopitiam&#8212;all day.</p></section><section class=\"c\"><h2><a id=\"c2\"></a>The Ferry</h2><p>She <em>left</em> at six.</p></section></body></html>",
    "OEBPS/text/three.xhtml" to "<html><body><h1>Home</h1><svg viewBox='0 0 1 1'><image xlink:href=\"../img/map.png\"/></svg><p>The end.</p><img src='../img/gone.png'/></body></html>")

class EpubTest {
    private fun read(b: ByteArray) = Epub(BookZip(BytesAt(b)))
    private fun words(l: List<Passage>) = l.map { when (it) { is Passage.Text -> (if (it.heading) "# " else "") + it.text; is Passage.Picture -> "[" + it.url + "]" } }

    @Test fun wholeBook() {
        val e = read(smallBook()); val f = e.facts("x.epub")
        assertEquals("The Kopitiam & the Sea", f.title); assertEquals("Tan Mei", f.author); assertEquals("en", f.lang)
        assertEquals("A story.\nIn two parts.", f.about); assertEquals("OEBPS/img/cover.png", f.cover)
        // The words before the first chapter are one without a name; two that begin at one place are one.
        assertEquals(listOf("", "Part One · Rain", "The Ferry", "Home"), f.chapters.map { it.name })
        val got = HashMap<String, ByteArray>()
        fun ch(n: Int) = words(e.chapter(f.chapters, f.pages, n, "/b") { name, b -> got[name] = b })
        assertEquals(listOf("For my mother."), ch(0))
        assertEquals(listOf("# Rain", "It rained on the kopitiam—all day."), ch(1))
        assertEquals(listOf("# The Ferry", "She left at six."), ch(2))
        val last = ch(3)
        assertEquals("# Home", last[0]); assertEquals("The end.", last[2]); assertEquals(3, last.size)
        assertTrue(Regex("^\\[file:///b/\\d+\\.png]$").matches(last[1]), last[1])
        assertContentEquals(PIXEL, got.values.single())
        // Those there already aren't taken out again.
        e.chapter(f.chapters, f.pages, 3, "/b", { true }) { _, _ -> fail() }
    }
    @Test fun olderListOfChapters() {
        val b = epubOf("META-INF/container.xml" to BOX, "OEBPS/book.opf" to opf("""<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/><item id="a" href="a.html" media-type="application/xhtml+xml"/><item id="b" href="b.html" media-type="application/xhtml+xml"/><item id="im" href="c.jpg" media-type="image/jpeg"/>""",
            """<itemref idref="a"/><itemref idref="b"/>""", """<meta name="cover" content="im"/>""", " toc=\"ncx\""),
            "OEBPS/toc.ncx" to """<ncx><docTitle><text>x</text></docTitle><navMap><navPoint id="1"><navLabel><text>One</text></navLabel><content src="a.html"/><navPoint id="2"><navLabel><text>Two</text></navLabel><content src="b.html#nowhere"/></navPoint></navPoint></navMap></ncx>""",
            "OEBPS/a.html" to "<html><body><p>1</p></body></html>", "OEBPS/b.html" to "<html><body><p>2</p></body></html>", "OEBPS/c.jpg" to PIXEL)
        val f = read(b).facts("x"); assertEquals(listOf("One", "Two"), f.chapters.map { it.name }); assertEquals("OEBPS/c.jpg", f.cover)
        assertNull(f.chapters[1].anchor, "a place that isn't there is its page's top")
        assertEquals(listOf("2"), words(read(b).chapter(f.chapters, f.pages, 1, "/b") { _, _ -> }))
    }
    @Test fun noList() {
        val n = 5; val items = (1..n).joinToString("") { """<item id="p$it" href="p$it.xhtml" media-type="application/xhtml+xml"/>""" }
        val pages = (1..n).map { "OEBPS/p$it.xhtml" to if (it == 2) "<html><body></body></html>" else "<html><body><h1>Day $it</h1><p>x</p></body></html>" }
        val f = read(epubOf("META-INF/container.xml" to BOX, "OEBPS/book.opf" to opf(items, (1..n).joinToString("") { """<itemref idref="p$it"/>""" }), *pages.toTypedArray())).facts("x")
        assertEquals(listOf("Day 1", "Day 3", "Day 4", "Day 5"), f.chapters.map { it.name })
    }
    @Test fun lockedAndWrong() {
        fun enc(way: String) = epubOf("META-INF/container.xml" to BOX, "META-INF/encryption.xml" to """<encryption><enc:EncryptedData><enc:EncryptionMethod Algorithm="$way"/></enc:EncryptedData></encryption>""",
            "OEBPS/book.opf" to opf("""<item id="a" href="a.html" media-type="application/xhtml+xml"/>""", """<itemref idref="a"/>"""), "OEBPS/a.html" to "<html><body><p>1</p></body></html>")
        assertTrue("locked" in assertFailsWith<BookError> { read(enc("http://www.w3.org/2001/04/xmlenc#aes128-cbc")).facts("x") }.message!!)
        read(enc("http://www.idpf.org/2008/embedding")).facts("x")
        assertFailsWith<BookError> { read(ByteArray(5000) { it.toByte() }) }
        assertFailsWith<BookError> { read(ByteArray(3)) }
        assertFailsWith<BookError> { read(epubOf("a.txt" to "x")).facts("x") }
        // Cut short, at any place: said, never a crash.
        val b = smallBook(); for (n in 0 until b.size step 97) assertFailsWith<BookError> { read(b.copyOf(n)).facts("x") }
        // A byte wrong anywhere: read or said, never another fault.
        for (i in 0 until b.size step 13) { val x = b.copyOf(); x[i] = (x[i] + 77).toByte(); try { read(x).let { e -> e.facts("x").let { f -> f.chapters.indices.forEach { n -> e.chapter(f.chapters, f.pages, n, "/b") { _, _ -> } } } } } catch (_: BookError) { } }
    }
    @Test fun letters() {
        assertEquals("<?xml version=\"1.0\" encoding=\"windows-1252\"?>é“", Epub.pageText("<?xml version=\"1.0\" encoding=\"windows-1252\"?>".toByteArray() + byteArrayOf(0xE9.toByte(), 0x93.toByte())))
        assertEquals("héllo", Epub.pageText(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "héllo".toByteArray(Charsets.UTF_16LE)))
        assertEquals("a/c.html" to "x y", Epub.joined("a/b/d.html", "../c.html#x%20y"))
    }
    /** A long book: its list read and any chapter opened without waiting. */
    @Test fun long() {
        val para = "<p>" + "The ferry went out past the breakwater and the city grew small behind it. ".repeat(12) + "</p>"
        val n = 400; val items = (1..n).joinToString("") { """<item id="p$it" href="p$it.xhtml" media-type="application/xhtml+xml"/>""" }
        val nav = "<html><body><nav epub:type=\"toc\"><ol>" + (1..n).joinToString("") { "<li><a href=\"p$it.xhtml\">Chapter $it</a></li>" } + "</ol></nav></body></html>"
        val b = epubOf("META-INF/container.xml" to BOX, "OEBPS/book.opf" to opf(items + """<item id="n" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""", (1..n).joinToString("") { """<itemref idref="p$it"/>""" }), "OEBPS/nav.xhtml" to nav,
            *(1..n).map { "OEBPS/p$it.xhtml" to "<html><body><h1>Chapter $it</h1>${para.repeat(40)}</body></html>" }.toTypedArray())
        val t0 = System.nanoTime(); val e = read(b); val f = e.facts("x"); val t1 = System.nanoTime(); val c = e.chapter(f.chapters, f.pages, 200, "/b") { _, _ -> }; val t2 = System.nanoTime()
        println("Long book: ${b.size / 1000} KB, read in ${(t1 - t0) / 1_000_000} ms, a chapter in ${(t2 - t1) / 1_000_000} ms")
        assertEquals(n, f.chapters.size); assertEquals(41, c.size); assertTrue((t1 - t0) < 5_000_000_000)
    }
    /** What a chapter is read aloud in: its source's language, the book's, the device's where it is written so, else one it is written in. */
    @Test fun readIn() {
        val en = listOf("The ferry left at six."); val zh = listOf("渡轮六点开走了。"); val ja = listOf("フェリーは六時に出ました。")
        assertEquals("zh-Hant", languageRead("zh-Hant", null, "en-SG", "en", zh)); assertEquals("en", languageRead("all", null, "en-SG", "en", en))
        assertEquals("fr", languageRead(null, "fra", "en-SG", "en", en)); assertEquals("en", languageRead(null, "und", "zh-Hans-SG", "zh", en))
        assertEquals("zh", languageRead(null, null, "en_US", "en", zh)); assertEquals("ja", languageRead(null, "jpn", "zh", "zh", ja)); assertEquals("ja", languageRead(null, null, "zh", "zh", ja))
        assertEquals("ru", languageRead(null, "English", "en", "en", listOf("Паром ушёл."))); assertEquals("ms", languageRead(null, null, "ms", "en", emptyList()))
    }
}
