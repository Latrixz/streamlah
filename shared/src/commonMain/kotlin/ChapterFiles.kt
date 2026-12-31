package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * Downloaded chapters as files any app reads (asked for on Discord): a manga's chapter one CBZ, as Mihon keeps it, and a novel one
 * EPUB, every downloaded chapter of it in it. Both are zips: written here a file at a time, and read with [BookZip].
 */

private val crcTable = IntArray(256) { n -> var c = n; repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }; c }
/** A zip's sum of [b]. */
internal fun crc32(b: ByteArray): Long {
    var c = -1
    for (x in b) c = crcTable[(c xor x.toInt()) and 0xff] xor (c ushr 8)
    return c.inv().toLong() and 0xffffffffL
}

/** Writes a zip at [path], a file after another: never held whole, so a long chapter's pages don't fill a TV's memory. */
internal class ZipPen(private val platform: Platform, private val path: String) {
    private class Item(val name: ByteArray, val crc: Long, val packed: Long, val size: Long, val way: Int, val at: Long)
    private val items = ArrayList<Item>()
    private val names = HashSet<String>()
    private val waiting = ArrayList<ByteArray>()
    private var held = 0; private var at = 0L; private var begun = false
    val count get() = items.size

    /** [squeeze]: words, made smaller; a picture is as small as it gets, and is kept as it is. */
    suspend fun add(name: String, bytes: ByteArray, squeeze: Boolean = false) {
        if (squeeze && bytes.size > 64) {
            val g = gzip(bytes)
            // A gzip is what a zip holds, after ten bytes of its own (with nothing more said in them) and before its sum and its size.
            if (g.size > 18 && g[3] == 0.toByte() && g.size - 18 < bytes.size) return raw(name, g.copyOfRange(10, g.size - 8), crc32(bytes), bytes.size.toLong(), 8)
        }
        raw(name, bytes, crc32(bytes), bytes.size.toLong(), 0)
    }
    /** A file as another zip holds it. */
    suspend fun raw(name: String, packed: ByteArray, crc: Long, size: Long, way: Int) {
        if (!names.add(name)) return
        val n = name.encodeToByteArray()
        items += Item(n, crc, packed.size.toLong(), size, way, at)
        put(bytes(0x04034b50L to 4, 20L to 2, UTF8 to 2, way.toLong() to 2, 0L to 2, DAY to 2, crc to 4, packed.size.toLong() to 4, size to 4, n.size.toLong() to 2, 0L to 2) + n)
        put(packed)
    }
    /** The list of its files, at its end. */
    suspend fun done() {
        if (items.size > 65_000 || at > 0xfff00000L) throw SaveError(tr("It stopped"))
        val from = at
        for (x in items) put(bytes(0x02014b50L to 4, 20L to 2, 20L to 2, UTF8 to 2, x.way.toLong() to 2, 0L to 2, DAY to 2, x.crc to 4, x.packed to 4, x.size to 4, x.name.size.toLong() to 2, 0L to 2, 0L to 2, 0L to 2, 0L to 2, 0L to 4, x.at to 4) + x.name)
        put(bytes(0x06054b50L to 4, 0L to 2, 0L to 2, items.size.toLong() to 2, items.size.toLong() to 2, at - from to 4, from to 4, 0L to 2))
        flush()
    }
    private suspend fun put(b: ByteArray) { waiting += b; held += b.size; at += b.size; if (held > 2 shl 20) flush() }
    private suspend fun flush() {
        if (held == 0) return
        val all = ByteArray(held); var i = 0
        for (b in waiting) { b.copyInto(all, i); i += b.size }
        waiting.clear(); held = 0
        if (begun) platform.appendBytes(path, all) else { platform.writeBytes(path, all); begun = true }
    }
    private fun bytes(vararg parts: Pair<Long, Int>): ByteArray {
        val out = ByteArray(parts.sumOf { it.second }); var i = 0
        for ((v, n) in parts) repeat(n) { k -> out[i++] = (v ushr (8 * k)).toByte() }
        return out
    }
    private companion object { /** Names in UTF-8. */ const val UTF8 = 0x800L; /** 1 January 1980, a zip's first day: when a page was packed says nothing. */ const val DAY = 0x21L }
}

/** [made] put where [to] is, the one there kept until it is: never neither. False where it can't be ([to] is as it was). */
internal suspend fun swapIn(platform: Platform, made: String, to: String): Boolean = withContext(NonCancellable) {
    if (!platform.fileThere(to)) return@withContext platform.moveFile(made, to)
    val old = "$to.old"
    platform.delete(old)
    if (!platform.moveFile(to, old)) return@withContext false
    if (platform.moveFile(made, to)) { platform.delete(old); true } else { platform.moveFile(old, to); false }
}
/** The app closed in the middle of [swapIn]: the file it had put aside is back. */
internal suspend fun swapMended(platform: Platform, path: String) { if (!platform.fileThere(path) && platform.fileThere("$path.old")) platform.moveFile("$path.old", path) }

/** A zip written with [write] and put at [to], once it is known to be whole; [to] is as it was where anything fails. */
internal suspend fun zipTo(platform: Platform, to: String, swap: suspend (String) -> Boolean, write: suspend (ZipPen) -> Unit) {
    val made = "$to.part"
    try {
        val pen = ZipPen(platform, made)
        write(pen); pen.done()
        if (platform.readingAt(made) { r -> runCatching { BookZip(r).items.size }.getOrNull() } != pen.count) throw SaveError(tr("It stopped"))
        if (!swap(made)) throw SaveError(tr("It stopped"))
    } finally { withContext(NonCancellable) { platform.delete(made) } }
}

/** What a picture is, by its first bytes; null where it is none known. */
internal fun pictureEnd(b: ByteArray): String? {
    fun at(i: Int, s: String) = b.size >= i + s.length && s.indices.all { b[i + it] == s[it].code.toByte() }
    return when {
        b.size > 3 && b[0] == 0xff.toByte() && b[1] == 0xd8.toByte() -> "jpg"
        at(1, "PNG") -> "png"; at(0, "GIF8") -> "gif"; at(0, "RIFF") && at(8, "WEBP") -> "webp"
        at(4, "ftypavi") || at(4, "ftypmif1") || at(4, "ftypmsf1") -> "avif"
        else -> null
    }
}
private val comicEnds = setOf("jpg", "jpeg", "png", "webp", "gif", "avif")
internal fun escaped(x: String) = x.filter { it >= ' ' || it == '\n' || it == '\t' }.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
private fun nameIn(path: String) = path.substringAfterLast('/').substringAfterLast('\\')

/** What a comic app reads of a chapter: ComicInfo.xml, as Mihon and ComicRack write it. */
internal fun comicInfo(series: String, name: String?, number: String?, pages: Int, lang: String?, web: String?, by: String?, tags: List<String>, source: String?): String = buildString {
    append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<ComicInfo xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xmlns:xsd=\"http://www.w3.org/2001/XMLSchema\">\n")
    fun say(tag: String, x: String?) { if (!x.isNullOrBlank()) append("  <$tag>").append(escaped(x)).append("</$tag>\n") }
    say("Title", name); say("Series", series); say("Number", number); say("Notes", COMIC_MARK + (source?.let { " ($it)" } ?: "")); say("Writer", by); say("Genre", tags.joinToString(", "))
    say("Web", web); say("PageCount", pages.toString()); say("LanguageISO", lang)
    append("</ComicInfo>\n")
}
/** What the app's own CBZs say, so they are told from the person's own comics where both may lie. */
internal const val COMIC_MARK = "Downloaded with Streamlah"

/**
 * A chapter's [pages] made one CBZ at [to]: numbered as they are read, and named by what they are (an extension's say nothing of it),
 * with what was read and translated on each kept beside it, as it is in a folder ([translatePage]).
 */
internal suspend fun packComic(platform: Platform, pages: List<String>, to: String, info: String, swap: suspend (String) -> Boolean) {
    val beside = pages.map { it.substringBeforeLast('/') }.distinct().flatMap { platform.filesIn(it) }.filter { it.endsWith(".json") }
    zipTo(platform, to, swap) { pen ->
        pen.add("ComicInfo.xml", info.encodeToByteArray(), true)
        for ((n, p) in pages.withIndex()) {
            val b = platform.readBytes(p)?.takeIf { it.isNotEmpty() } ?: throw SaveError(tr("This chapter has no pages"))
            val name = (n + 1).toString().padStart(4, '0') + "." + (pictureEnd(b) ?: p.substringAfterLast('.').lowercase().takeIf { it in comicEnds } ?: "jpg")
            pen.add(name, b)
            val own = nameIn(p)
            for (x in beside) nameIn(x).let { s -> if (s.startsWith("$own.")) platform.readBytes(x)?.let { pen.add(name + s.removePrefix(own), it, true) } }
        }
    }
}
/** Numbers in names by what they count: page 2 before page 10. */
private fun inOrder(name: String) = Regex("\\d+").replace(name.lowercase()) { it.value.trimStart('0').padStart(12, '0') }
/**
 * The pictures of the CBZ at [path] as files, in order, each where [place] says its name goes; those there already aren't taken out
 * again. A comic of any app's is read. Null where it can't be read, or has none.
 */
internal suspend fun comicPages(platform: Platform, path: String, place: (String) -> String?): List<String>? {
    fun end(n: String) = n.substringAfterLast('.', "").lowercase()
    val items = platform.readingAt(path) { r -> runCatching { BookZip(r).items.values.toList() }.getOrNull() } ?: return null
    val pages = items.filter { end(it.name) in comicEnds && !it.name.startsWith("__MACOSX") && !nameIn(it.name).startsWith(".") }.sortedBy { inOrder(it.name) }.ifEmpty { return null }
    // Named anew: another app's may lie in folders, or share a name.
    val names = pages.mapIndexed { i, x -> x.name to ((i + 1).toString().padStart(4, '0') + "." + end(x.name)) }.toMap()
    val beside = items.mapNotNull { x -> if (!x.name.endsWith(".json")) null else names.entries.firstOrNull { x.name.startsWith(it.key + ".") }?.let { x.name to it.value + x.name.removePrefix(it.key) } }
    val out = (names.entries.map { it.key to it.value } + beside).map { (n, to) -> n to (place(to) ?: return null) }
    val sizes = items.associate { it.name to it.size }
    copyOut(platform, path, out.filter { !platform.fileThere(it.second) }) { sizes[it] ?: 0 } ?: return null
    return out.take(pages.size).map { it.second }
}
/** Files of the zip at [path] written each to its place, a few megabytes at a time. */
private suspend fun copyOut(platform: Platform, path: String, files: List<Pair<String, String>>, size: (String) -> Long): Unit? {
    for (some in inLots(files) { size(it.first) }) {
        val got = platform.readingAt(path) { r -> runCatching { val z = BookZip(r); some.map { (n, to) -> to to z.read(n)!! } }.getOrNull() } ?: return null
        for ((to, b) in got) platform.writeBytes(to, b)
    }
    return Unit
}
private fun <T> inLots(all: List<T>, size: (T) -> Long): List<List<T>> {
    val out = ArrayList<List<T>>(); var now = ArrayList<T>(); var sum = 0L
    for (x in all) { if (now.isNotEmpty() && sum + size(x) > 6L shl 20) { out += now; now = ArrayList(); sum = 0 }; now += x; sum += size(x) }
    if (now.isNotEmpty()) out += now
    return out
}

/** A chapter in a novel's book: its download's [id], which its files in it are named by. [langs]: what it is translated into there. */
@Serializable internal data class Bound(val id: String, val name: String, val number: Int? = null, val at: Long = 0, val bytes: Long = 0, val langs: List<String> = emptyList())
/** What the app keeps in a book of its own making: which chapters are in it. A book without it isn't touched. */
@Serializable private class BoundList(val chapters: List<Bound>)
private const val BOUND = "META-INF/streamlah.json"; private const val IN = "OEBPS/"
private val boundJson = Json { ignoreUnknownKeys = true }

/** A chapter to put in a book: its words (their pictures files here, by their address), and its translations by their language. */
internal class ToBind(val chapter: Bound, val words: List<Passage>, val said: Map<String, List<Passage>> = emptyMap())

/** The chapters of the book at [path], where the app made it; null for any other. */
internal suspend fun boundIn(platform: Platform, path: String): List<Bound>? =
    platform.readingAt(path) { r -> runCatching { BookZip(r).read(BOUND)?.let { boundJson.decodeFromString(BoundList.serializer(), it.decodeToString()).chapters } }.getOrNull() }

/** A chapter's page in a book: strict, as readers of books are. A picture that couldn't be had is kept as its address, unseen there. */
internal fun boundPage(name: String, lang: String?, got: List<Passage>, file: (String) -> String?): String = buildString {
    append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<!DOCTYPE html>\n<html xmlns=\"http://www.w3.org/1999/xhtml\"").append(lang?.let { " lang=\"${escaped(it)}\" xml:lang=\"${escaped(it)}\"" } ?: "").append("><head><title>").append(escaped(name)).append("</title></head><body>\n")
    if (got.none { it is Passage.Text && it.heading }) append("<h2 class=\"streamlah-name\">").append(escaped(name)).append("</h2>\n")
    for (x in got) when (x) {
        is Passage.Text -> append(if (x.heading) "<h2>" else "<p>").append(escaped(x.text)).append(if (x.heading) "</h2>\n" else "</p>\n")
        is Passage.Picture -> file(x.url)?.let { append("<p><img src=\"").append(escaped(it)).append("\" alt=\"\"/></p>\n") } ?: append("<p><span data-picture=\"").append(escaped(x.url)).append("\"></span></p>\n")
    }
    append("</body></html>\n")
}

/**
 * Chapters put in the novel's book at [path] ([add]), and taken out of it ([drop], by id): made where there is none, else written anew with
 * what it had. [order] puts them as they are read. How large each of [add] is in it.
 */
internal suspend fun bindBook(platform: Platform, path: String, id: String, title: String, by: String?, about: String?, lang: String?, add: List<ToBind>, drop: Set<String>, order: (List<Bound>) -> List<Bound>,
                              cover: suspend () -> ByteArray?, swap: suspend (String) -> Boolean): Map<String, Long> {
    val had = if (platform.fileThere(path)) boundIn(platform, path) ?: throw SaveError(tr("It stopped")) else emptyList()
    // The same book to an app that has it, whatever is put in it.
    val id = (if (had.isEmpty()) null else platform.readingAt(path) { r -> runCatching { BookZip(r).read("${IN}book.opf")?.decodeToString() }.getOrNull() })?.let { Regex("<dc:identifier id=\"id\">(.*?)<").find(it)?.groupValues?.get(1) } ?: id
    val new = add.associateBy { it.chapter.id }
    // One translated since keeps its other translations, where it is put in again.
    val gone = drop + new.keys
    fun of(name: String) = name.removePrefix(IN).let { n -> n.substringBefore('.').substringBefore('-') }
    val kept = (if (had.isEmpty()) null else platform.readingAt(path) { r -> runCatching { BookZip(r).items.values.toList() }.getOrNull() }).orEmpty().filter { x ->
        x.name.startsWith(IN) && (nameIn(x.name).startsWith("cover.") || had.any { it.id == of(x.name) } && of(x.name) !in gone) }
    val sizes = HashMap<String, Long>(); val files = ArrayList<String>()
    zipTo(platform, path, swap) { pen ->
        pen.add("mimetype", "application/epub+zip".encodeToByteArray())
        pen.add("META-INF/container.xml", "<?xml version=\"1.0\"?>\n<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"${IN}book.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>".encodeToByteArray(), true)
        for (some in inLots(kept) { it.packed }) {
            val got = platform.readingAt(path) { r -> runCatching { val z = BookZip(r); some.map { x -> z.find(x.name)!! to z.raw(x) } }.getOrNull() } ?: throw SaveError(tr("It stopped"))
            for ((x, b) in got) { pen.raw(x.name, b, x.crc, x.size, x.way); files += x.name.removePrefix(IN) }
        }
        if (files.none { it.startsWith("cover.") }) cover()?.let { b -> pictureEnd(b)?.let { e -> pen.add("${IN}cover.$e", b); files += "cover.$e" } }
        for (x in add) {
            val key = x.chapter.id; val pictures = HashMap<String, String?>(); var size = 0L
            suspend fun put(name: String, b: ByteArray, squeeze: Boolean) { pen.add(IN + name, b, squeeze); files += name; size += b.size }
            suspend fun page(name: String, l: String?, words: List<Passage>) {
                for (p in words.filterIsInstance<Passage.Picture>()) if (p.url !in pictures) {
                    val b = if (p.url.startsWith("file://")) platform.readBytes(p.url.removePrefix("file://"))?.takeIf { it.isNotEmpty() } else null
                    pictures[p.url] = b?.let { val n = "$key-" + (pictures.values.count { v -> v != null } + 1).toString().padStart(4, '0') + "." + (pictureEnd(it) ?: p.url.substringAfterLast('.').lowercase().takeIf { e -> e in comicEnds } ?: "jpg"); put(n, it, false); n }
                }
                put(name, boundPage(x.chapter.name, l, words) { pictures[it] }.encodeToByteArray(), true)
            }
            page("$key.xhtml", lang, x.words)
            for ((l, words) in x.said) page("$key.$l.xhtml", l, words)
            sizes[key] = size
        }
        val chapters = order(had.filter { it.id !in gone } + add.map { it.chapter.copy(bytes = sizes[it.chapter.id] ?: 0, langs = it.said.keys.toList()) })
        pen.add(BOUND, boundJson.encodeToString(BoundList.serializer(), BoundList(chapters)).encodeToByteArray(), true)
        fun link(c: Bound) = "<a href=\"${c.id}.xhtml\">${escaped(c.name)}</a>"
        pen.add("${IN}nav.xhtml", ("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<!DOCTYPE html>\n<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\"><head><title>${escaped(title)}</title></head><body><nav epub:type=\"toc\"><h1>${escaped(title)}</h1><ol>\n" +
            chapters.joinToString("\n") { "<li>${link(it)}</li>" } + "\n</ol></nav></body></html>\n").encodeToByteArray(), true)
        // For readers of the older kind.
        pen.add("${IN}toc.ncx", ("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\"><head><meta name=\"dtb:uid\" content=\"$id\"/></head><docTitle><text>${escaped(title)}</text></docTitle><navMap>\n" +
            chapters.withIndex().joinToString("\n") { (n, c) -> "<navPoint id=\"n${n + 1}\" playOrder=\"${n + 1}\"><navLabel><text>${escaped(c.name)}</text></navLabel><content src=\"${c.id}.xhtml\"/></navPoint>" } + "\n</navMap></ncx>\n").encodeToByteArray(), true)
        val now = platform.now(); val (y, m, d) = civil(now.floorDiv(DAY_MS).toInt()); val s = now.mod(DAY_MS) / 1000
        fun two(n: Long) = n.toString().padStart(2, '0')
        fun type(f: String) = when (val e = f.substringAfterLast('.')) { "xhtml" -> "application/xhtml+xml"; "jpg", "jpeg" -> "image/jpeg"; else -> "image/$e" }
        pen.add("${IN}book.opf", ("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"id\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\n" +
            "<dc:identifier id=\"id\">$id</dc:identifier><dc:title>${escaped(title)}</dc:title><dc:language>${escaped(lang ?: "und")}</dc:language>" + (by?.let { "<dc:creator>${escaped(it)}</dc:creator>" } ?: "") + (about?.let { "<dc:description>${escaped(it)}</dc:description>" } ?: "") +
            "<meta property=\"dcterms:modified\">$y-${two(m.toLong())}-${two(d.toLong())}T${two(s / 3600)}:${two(s / 60 % 60)}:${two(s % 60)}Z</meta>" + (if (files.any { it.startsWith("cover.") }) "<meta name=\"cover\" content=\"cover\"/>" else "") + "</metadata><manifest>\n" +
            "<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/><item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>\n" +
            files.withIndex().joinToString("\n") { (n, f) -> if (f.startsWith("cover.")) "<item id=\"cover\" href=\"$f\" media-type=\"${type(f)}\" properties=\"cover-image\"/>" else "<item id=\"${if (f.count { it == '.' } == 1 && f.endsWith(".xhtml")) "c-" + f.removeSuffix(".xhtml") else "f$n"}\" href=\"${escaped(f)}\" media-type=\"${type(f)}\"/>" } +
            "\n</manifest><spine toc=\"ncx\">\n" + chapters.joinToString("\n") { "<itemref idref=\"c-${it.id}\"/>" } + "\n</spine></package>\n").encodeToByteArray(), true)
    }
    return sizes
}

/** Chapter [id] of the book at [path], translated into [lang] where one is named: its words, its pictures files where [place] says. Null where it isn't in it. */
internal suspend fun boundChapter(platform: Platform, path: String, id: String, lang: String?, place: (String) -> String?): List<Passage>? {
    val named = Regex("<img src=\"(" + Regex.escape(id) + "-\\d+\\.[a-z]+)\"")
    val (html, pictures) = platform.readingAt(path) { r -> runCatching {
        val z = BookZip(r); val page = z.read("$IN$id" + (lang?.let { ".$it" } ?: "") + ".xhtml")!!.decodeToString()
        page to named.findAll(page).map { it.groupValues[1] }.distinct().mapNotNull { n -> z.read(IN + n)?.let { n to it } }.toList()
    }.getOrNull() } ?: return null
    val at = HashMap<String, String>()
    for ((n, b) in pictures) place(n)?.let { p -> try { platform.writeBytes(p, b); at[n] = p } catch (e: CancellationException) { throw e } catch (_: Throwable) {} }
    return withContext(Dispatchers.Default) {
        // Its name, where the book gave the page one the chapter has not, is the book's.
        val own = html.replace(Regex("<h2 class=\"streamlah-name\">.*?</h2>"), "").replace(Regex("<span data-picture=\"([^\"]*)\"></span>")) { "<img src=\"${it.groupValues[1]}\"/>" }
        val here = at.values.firstOrNull()?.let { it.removeSuffix(nameIn(it)).dropLast(1) } ?: "/"
        passages(named.replace(own) { m -> at[m.groupValues[1]]?.let { "<img src=\"file://$here/${nameIn(it)}\"" } ?: "<img src=\"\"" }, here = here)
    }.takeIf { got -> got.any { it is Passage.Text } }
}
