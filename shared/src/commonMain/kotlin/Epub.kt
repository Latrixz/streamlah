package com.streamlah

import kotlinx.serialization.Serializable

/*
 * An EPUB read as the novel reader reads a novel: what it says of itself, its chapters, and a chapter's words and pictures.
 * An EPUB is a zip of web pages. Only what is asked for is taken out of it, so a big book opens at once and is never held whole.
 */

/** A file that can't be read as a book, and why, as it is said. */
class BookError(message: String) : Exception(message)

/** A zip's files, by their names, each read when it is asked for. */
class BookZip(private val at: ReadAt) {
    class Item(val name: String, val index: Int, val packed: Long, val size: Long, val way: Int, val offset: Long, val locked: Boolean, val crc: Long = 0)
    val items = LinkedHashMap<String, Item>()

    init {
        // Its list of files is at its end, before a note of up to 64 KB.
        val tail = minOf(at.size, 65_557L).toInt(); val b = bytes(at.size - tail, tail)
        var e = tail - 22
        while (e >= 0 && !(b[e] == 0x50.toByte() && b[e + 1] == 0x4b.toByte() && b[e + 2] == 5.toByte() && b[e + 3] == 6.toByte())) e--
        if (e < 0) throw BookError(tr("That file isn't an EPUB book, or it is damaged"))
        val size = int(b, e + 12); val from = int(b, e + 16)
        if (from + size > at.size || size > 64L shl 20) throw BookError(tr("That file isn't an EPUB book, or it is damaged"))
        val l = bytes(from, size.toInt()); var i = 0; var n = 0
        while (i + 46 <= l.size && int(l, i) == 0x02014b50L) {
            val names = short(l, i + 28); val more = short(l, i + 30); val note = short(l, i + 32)
            if (i + 46 + names > l.size) break
            val name = l.decodeToString(i + 46, i + 46 + names).replace('\\', '/')
            if (!name.endsWith("/")) items[name] = Item(name, n, int(l, i + 20), int(l, i + 24), short(l, i + 10), int(l, i + 42), short(l, i + 8) and 1 != 0, int(l, i + 16))
            n++; i += 46 + names + more + note
        }
    }

    private fun short(b: ByteArray, i: Int) = (b[i].toInt() and 0xff) or ((b[i + 1].toInt() and 0xff) shl 8)
    private fun int(b: ByteArray, i: Int) = short(b, i).toLong() or (short(b, i + 2).toLong() shl 16)
    private fun bytes(from: Long, n: Int): ByteArray {
        val out = ByteArray(n); var got = 0
        while (got < n) {
            val part = ByteArray(minOf(n - got, 1 shl 20)); val r = at.read(from + got, part, part.size)
            if (r <= 0) throw BookError(tr("That file isn't an EPUB book, or it is damaged"))
            part.copyInto(out, got, 0, r); got += r
        }
        return out
    }

    /** Named as it is there, or as a page wrote it in other capitals. */
    fun find(name: String): Item? = items[name] ?: items.values.firstOrNull { it.name.equals(name, true) }
    fun read(name: String): ByteArray? = find(name)?.let(::read)
    fun read(x: Item): ByteArray {
        // One file unpacked is held whole: a page or a picture, not a zip made to fill the memory.
        if (x.size > MOST || x.packed > MOST || x.locked) throw BookError(tr("That file isn't an EPUB book, or it is damaged"))
        val b = raw(x)
        return when (x.way) { 0 -> b; 8 -> try { inflated(b) } catch (e: IllegalArgumentException) { throw BookError(tr("That file isn't an EPUB book, or it is damaged")) } catch (e: IndexOutOfBoundsException) { throw BookError(tr("That file isn't an EPUB book, or it is damaged")) }
            else -> throw BookError(tr("That file isn't an EPUB book, or it is damaged")) }
    }
    /** As it lies in the zip, to put in another as it is. */
    fun raw(x: Item): ByteArray { val head = bytes(x.offset, 30); return bytes(x.offset + 30 + short(head, 26) + short(head, 28), x.packed.toInt()) }
    private companion object { const val MOST = 64L shl 20 }
}

/** A chapter of a book: its name (empty where the book gives none), the page it begins on and where on it. */
@Serializable data class BookChapter(val name: String, val page: String, val anchor: String? = null) {
    /** What the reader, the bookmarks and the place read to know it by: the same on every device, as the file is the same. */
    val data get() = page + (anchor?.let { "#$it" } ?: "")
}

/** What a book says of itself, and what is in it. [pages]: its pages in the order they are read. */
class BookFacts(val title: String, val author: String?, val about: String?, val lang: String?, val cover: String?, val chapters: List<BookChapter>, val pages: List<String>)

class Epub(private val zip: BookZip) {
    private fun text(name: String): String? = zip.read(name)?.let(::pageText)

    /** Reads all but the words: throws a [BookError] where it is locked by a shop or no book at all. */
    fun facts(fileName: String): BookFacts {
        locked()
        val box = text("META-INF/container.xml")
        val opfPath = box?.let { x -> tags(x, "rootfile").firstNotNullOfOrNull { it["full-path"] } }?.let { zip.find(unescaped(it))?.name } ?: zip.items.keys.firstOrNull { it.endsWith(".opf", true) }
            ?: throw BookError(tr("That file isn't an EPUB book, or it is damaged"))
        val opf = text(opfPath) ?: throw BookError(tr("That file isn't an EPUB book, or it is damaged"))
        class Part(val id: String, val href: String, val type: String, val props: String)
        val parts = tags(opf, "item").mapNotNull { a -> Part(a["id"] ?: return@mapNotNull null, joined(opfPath, a["href"] ?: return@mapNotNull null).first, a["media-type"].orEmpty(), a["properties"].orEmpty()) }
        val byId = parts.associateBy { it.id }
        fun isPage(p: Part) = "html" in p.type || p.href.substringAfterLast('.').lowercase() in setOf("html", "xhtml", "htm")
        val pages = tags(opf, "itemref").mapNotNull { byId[it["idref"]] }.filter(::isPage).mapNotNull { zip.find(it.href)?.name }.distinct()
            .ifEmpty { parts.filter(::isPage).mapNotNull { zip.find(it.href)?.name }.distinct() }
        if (pages.isEmpty()) throw BookError(tr("That file isn't an EPUB book, or it is damaged"))

        fun said(tag: String) = Regex("(?is)<(?:[\\w-]+:)?$tag\\b[^>]*>(.*?)</(?:[\\w-]+:)?$tag\\s*>").findAll(opf).map { plainLabel(it.groupValues[1]) }.filter { it.isNotEmpty() }.toList()
        val title = said("title").firstOrNull() ?: fileName.substringBeforeLast('.').replace('_', ' ').trim().ifEmpty { tr("Untitled book") }
        val about = Regex("(?is)<(?:[\\w-]+:)?description\\b[^>]*>(.*?)</(?:[\\w-]+:)?description\\s*>").find(opf)?.groupValues?.get(1)?.let { NovelParts.plain(plainEntities(it)) }?.take(4000)

        // Its cover: said by the book (either version's way), else the first picture of its first page.
        val coverId = tags(opf, "meta").firstOrNull { it["name"].equals("cover", true) }?.get("content")
        val cover = (parts.firstOrNull { "cover-image" in it.props.split(' ') } ?: coverId?.let { c -> byId[c] ?: parts.firstOrNull { it.href.endsWith(c) } }?.takeIf { it.type.startsWith("image/") }
            ?: parts.firstOrNull { it.type.startsWith("image/") && "cover" in (it.id + it.href.substringAfterLast('/')).lowercase() })?.let { zip.find(it.href)?.name }
            ?: text(pages[0])?.let { pictures(it, pages[0]).firstOrNull()?.second }

        val nav = parts.firstOrNull { "nav" in it.props.split(' ') }?.let { zip.find(it.href)?.name }
        val ncx = (tags(opf, "spine").firstNotNullOfOrNull { it["toc"] }?.let { byId[it] } ?: parts.firstOrNull { "ncx" in it.type })?.let { zip.find(it.href)?.name }
        val listed = nav?.let { n -> text(n)?.let { fromNav(it, n) } }?.takeIf { it.isNotEmpty() } ?: ncx?.let { n -> text(n)?.let { fromNcx(it, n) } }.orEmpty()
        return BookFacts(title, said("creator").distinct().joinToString(", ").ifEmpty { null }, about, said("language").firstOrNull(), cover, chapters(listed, pages.filter { it != nav || listed.any { l -> l.page == nav } }.ifEmpty { pages }), pages)
    }

    /** A shop's lock (Adobe's, Apple's, Kobo's): what is locked is said there. Letters kept from being copied out of it are no lock. */
    private fun locked() {
        val x = text("META-INF/encryption.xml") ?: return
        val ways = tags(x, "EncryptedData").size to tags(x, "EncryptionMethod").mapNotNull { it["Algorithm"] }
        val letters = setOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC")
        if (ways.first > 0 && (ways.second.isEmpty() || ways.second.any { it !in letters })) throw BookError(tr("This book is locked by the shop it came from, so only that shop's own app can open it"))
    }

    private fun fromNav(html: String, at: String): List<BookChapter> {
        val all = Regex("(?is)<nav\\b([^>]*)>(.*?)</nav\\s*>").findAll(html).toList()
        val body = (all.firstOrNull { Regex("type\\s*=\\s*[\"'][^\"']*\\btoc\\b").containsMatchIn(it.groupValues[1]) } ?: all.firstOrNull())?.groupValues?.get(2) ?: return emptyList()
        return Regex("(?is)<a\\b([^>]*)>(.*?)</a\\s*>").findAll(body).mapNotNull { m -> attrs(m.groupValues[1])["href"]?.let { of(plainLabel(m.groupValues[2].replace(Regex("\\s+"), " ")), at, it) } }.toList()
    }
    private fun fromNcx(xml: String, at: String): List<BookChapter> =
        // A name, then where it leads, one after the other however deep they are.
        Regex("(?is)<(?:\\w+:)?navLabel\\b[^>]*>(.*?)</(?:\\w+:)?navLabel\\s*>\\s*<(?:\\w+:)?content\\b([^>]*)>").findAll(xml.substringBefore("<pageList")).mapNotNull { m ->
            attrs(m.groupValues[2])["src"]?.let { of(plainLabel(m.groupValues[1].replace(Regex("\\s+"), " ")), at, it) } }.toList()
    private fun of(name: String, at: String, href: String): BookChapter? = joined(at, href).let { (p, a) -> zip.find(p)?.name?.let { BookChapter(name.take(300), it, a) } }

    /**
     * The chapters, in the order they are read. The book's own list of them, where it has one: several that begin at the same place are one,
     * named by all of them ("Part One · Chapter 1"); what comes before the first is a chapter without a name. A list that leaves most of
     * the book in one piece says nothing of use, and neither does none: then each page is one, by its first heading.
     */
    private fun chapters(listed: List<BookChapter>, pages: List<String>): List<BookChapter> {
        val order = pages.withIndex().associate { it.value to it.index }
        val html = HashMap<String, String>()
        class Spot(val c: BookChapter, val page: Int, val at: Int)
        val spots = listed.mapNotNull { c -> val p = order[c.page] ?: return@mapNotNull null
            val at = c.anchor?.let { a -> spot(html.getOrPut(c.page) { text(c.page).orEmpty() }, a) }
            Spot(if (at == null) c.copy(anchor = null) else c, p, at ?: 0) }.sortedWith(compareBy({ it.page }, { it.at }))
        val out = ArrayList<BookChapter>(); var last: Spot? = null
        for (s in spots) {
            if (last != null && last.page == s.page && last.at == s.at) { if (s.c.name.isNotEmpty() && s.c.name !in out.last().name) out[out.lastIndex] = out.last().let { it.copy(name = listOf(it.name, s.c.name).filter { n -> n.isNotEmpty() }.joinToString(" · ")) } }
            else out += s.c
            last = s
        }
        fun words(p: String) = passages(body(html[p] ?: text(p).orEmpty()))
        fun shows(p: String) = words(p).isNotEmpty() || pictures(html[p] ?: text(p).orEmpty(), p).isNotEmpty()
        if (out.size < 2 && pages.size > 3 || out.isEmpty()) return pages.filter(::shows).map { p ->
            BookChapter(words(p).firstNotNullOfOrNull { (it as? Passage.Text)?.takeIf { t -> t.heading }?.text }?.take(120).orEmpty(), p) }.ifEmpty { listOf(BookChapter("", pages[0])) }
        val first = spots.first()
        if (first.page > 0 && pages.take(first.page).any(::shows)) out.add(0, BookChapter("", pages[0]))
        return out
    }

    /**
     * Chapter [n] of [all]: from where it begins to where the next one does, over as many pages as that is. Its pictures are written with
     * [write] under a name of their own (their place in the zip), as files of [here]; those there already ([has]) aren't taken out again.
     */
    fun chapter(all: List<BookChapter>, pages: List<String>, n: Int, here: String, has: (String) -> Boolean = { false }, write: (name: String, bytes: ByteArray) -> Unit): List<Passage> {
        val c = all[n]; val next = all.getOrNull(n + 1)
        val from = pages.indexOf(c.page); if (from < 0) return emptyList()
        // Up to the next one's page: into it only where that one begins part of the way down.
        val to = when { next == null -> pages.size; next.anchor == null -> pages.indexOf(next.page); else -> pages.indexOf(next.page) + 1 }.coerceIn(from + 1, pages.size)
        val out = ArrayList<Passage>(); val written = HashSet<String>()
        for (i in from until to) {
            val page = pages[i]; val whole = text(page) ?: continue
            val a = if (i == from) c.anchor?.let { spot(whole, it) } ?: 0 else 0
            val b = if (next != null && next.page == page) next.anchor?.let { spot(whole, it) } ?: whole.length else whole.length
            if (b <= a) continue
            var html = body(whole.substring(a, b))
            // Each picture by its own file's name, right to left so what is before it stays where it is.
            for ((at, src) in pictures(html, page).asReversed()) {
                val x = zip.find(src) ?: continue
                val end = x.name.substringAfterLast('.', "").lowercase().takeIf { e -> e.length in 2..5 && e.all { it in 'a'..'z' } } ?: "jpg"
                val name = "${x.index}.$end"
                if (written.add(name) && !has(name)) try { write(name, zip.read(x)) } catch (_: BookError) { html = html.removeRange(at); continue }
                html = html.replaceRange(at, "<img src=\"$name\">")
            }
            out += passages(html, null, here)
        }
        return out
    }

    fun picture(name: String): ByteArray? = try { zip.read(name) } catch (_: BookError) { null }

    companion object {
        /** Where the element of [id] begins in [html], with those opened just before it (a heading its anchor is the first thing in); null where there is none. */
        internal fun spot(html: String, id: String): Int? {
            val m = Regex("<[a-zA-Z][^>]*?\\s(?:id|name|xml:id)\\s*=\\s*([\"'])" + Regex.escape(id) + "\\1").find(html) ?: return null
            var at = m.range.first
            while (true) {
                val end = html.substring(maxOf(0, at - 400), at).trimEnd()
                if (!end.endsWith(">")) return at
                val open = end.lastIndexOf('<'); if (open < 0) return at
                val tag = end.substring(open)
                if (!Regex("<(?:h[1-6]|p|div|section|span|a|b|i|em|strong|center|header|article)\\b[^>]*[^/]>|<(?:h[1-6]|p|div|section|span|a|b|i|em|strong|center|header|article)>", RegexOption.IGNORE_CASE).matches(tag)) return at
                at = maxOf(0, at - 400) + open
            }
        }
        /** A page's words as [passages] reads them: its body alone, its lines (a file's, not the book's) joined. */
        internal fun body(html: String): String = html.replace(Regex("(?is)^.*?<body\\b[^>]*>"), "").replace(Regex("(?is)<head\\b.*?</head\\s*>"), "").substringBefore("</body").replace(Regex("[\\r\\n\\t]+"), " ")
        /** The pictures of a page: where each is in it (an svg drawn round one with it), and its file in the book. */
        internal fun pictures(html: String, page: String): List<Pair<IntRange, String>> {
            val drawn = Regex("(?is)<svg\\b[^>]*>.*?</svg\\s*>").findAll(html).mapNotNull { m -> Regex("(?is)<(?:\\w+:)?image\\b([^>]*)>").find(m.value)?.let { i -> attrs(i.groupValues[1]).let { it["xlink:href"] ?: it["href"] } }?.let { m.range to it } }.toList()
            val plain = Regex("(?is)<img\\b([^>]*)>").findAll(html).mapNotNull { m -> attrs(m.groupValues[1])["src"]?.takeIf { drawn.none { d -> m.range.first in d.first } }?.let { m.range to it } }
            return (drawn + plain).filter { !it.second.startsWith("http", true) && !it.second.startsWith("data:", true) }.map { (r, s) -> r to joined(page, s).first }.sortedBy { it.first.first }
        }
        private fun plainEntities(s: String) = entities(s.replace("<![CDATA[", "").replace("]]>", ""))
        /** Its tags of [name], whatever comes before it (opf:item), as what each says. */
        internal fun tags(xml: String, name: String): List<Map<String, String>> = Regex("(?is)<(?:[\\w-]+:)?$name\\b([^>]*)>").findAll(xml).map { attrs(it.groupValues[1]) }.toList()
        internal fun attrs(s: String): Map<String, String> = Regex("([\\w:.-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')").findAll(s).associate { it.groupValues[1] to entities(it.groupValues[2].ifEmpty { it.groupValues[3] }) }
        /** [href], written on the page [at], as the file it is in the book, and where on it. */
        internal fun joined(at: String, href: String): Pair<String, String?> {
            val file = unescaped(href.substringBefore('#')); val anchor = href.substringAfter('#', "").takeIf { it.isNotEmpty() }?.let(::unescaped)
            if (file.isEmpty()) return at to anchor
            val out = ArrayList<String>(); if (!file.startsWith("/")) out += at.split('/').dropLast(1)
            for (p in file.split('/')) when (p) { "", "." -> {}; ".." -> out.removeLastOrNull(); else -> out += p }
            return out.joinToString("/") to anchor
        }
        /** A page's bytes as text, in the letters it says it is written in: UTF-8 where it says nothing. */
        internal fun pageText(b: ByteArray): String {
            fun u(i: Int) = b[i].toInt() and 0xff
            if (b.size >= 2 && (u(0) == 0xFF && u(1) == 0xFE || u(0) == 0xFE && u(1) == 0xFF)) {
                val big = u(0) == 0xFE
                return CharArray((b.size - 2) / 2) { i -> val k = 2 + i * 2; (if (big) (u(k) shl 8) or u(k + 1) else (u(k + 1) shl 8) or u(k)).toChar() }.concatToString()
            }
            val said = Regex("encoding\\s*=\\s*[\"']([\\w-]+)").find(b.decodeToString(0, minOf(b.size, 200)))?.groupValues?.get(1)?.lowercase()
            if (said == "iso-8859-1" || said == "windows-1252" || said == "latin1") return CharArray(b.size) { i -> val c = u(i); (if (c in 0x80..0x9f) WINDOWS[c - 0x80].code else c).toChar() }.concatToString()
            return b.decodeToString().removePrefix("\uFEFF")
        }
        private const val WINDOWS = "\u20AC\u0081\u201A\u0192\u201E\u2026\u2020\u2021\u02C6\u2030\u0160\u2039\u0152\u008D\u017D\u008F\u0090\u2018\u2019\u201C\u201D\u2022\u2013\u2014\u02DC\u2122\u0161\u203A\u0153\u009D\u017E\u0178"
    }
}
