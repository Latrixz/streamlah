package com.streamlah

/**
 * What a Mihon backup (More → Settings → Data and storage → Create backup, a .tachibk) holds for reading. Its forks'
 * (Komikku, TachiyomiSY, J2K, Yōkai) are the same with more beside it, and Tachiyomi's older .proto.gz too. The file is
 * gzipped protobuf (Mihon's `Backup`):
 *  - 1   the manga: source (its id), url, title, genres (7), cover (9), chapters (16), categories (17, by their order), history (104),
 *        favorite (100: in the library; others are kept only for their history)
 *  - 2   the categories: name (1), order (2)
 *  - 101 the sources: name (1), id (2), for those not installed here
 *  - 106 the lists of extensions: their address (1)
 * A chapter: url (1), name (2), its group (3), read (4), bookmarked (5), last page read (6, from 0), number (9). History: the chapter's url (1), when (2).
 *
 * Aniyomi's (and its forks', and what Kototoro makes for it) has anime beside, in the same form, an episode's place in ms (6)
 * and its length (16): the anime at 3 and their categories at 4, or at 501 and 502 since it says so (500); their sources at 103
 * or 503; lists of extensions at 106 (manga; installed .apks in the older ones) and 108, the anime's at 107 or 505.
 * Kototoro's own backup is another thing ([parseKototoroBackup]), read into the same.
 */
@kotlinx.serialization.Serializable
data class MihonBackup(val manga: List<Manga>, val categories: List<String>, val sources: Map<String, String>, val repos: List<String>,
    /** Aniyomi's lists of extensions. */ val animeRepos: List<String> = emptyList(), /** CloudStream's. */ val cloudRepos: List<String> = emptyList(),
    /** The app that made it, as it is called. */ val app: String = "Mihon",
    /** The site of a source, by its key, where its titles say it: a source without a name is found by it. */ val sites: Map<String, String> = emptyMap()) {
    @kotlinx.serialization.Serializable
    data class Chapter(val url: String, val name: String, val read: Boolean, val lastPage: Int, /** Below 0 where the backup says none. */ val number: Float,
        /** An episode's place, and its length, in ms. */ val at: Long = 0, val of: Long = 0,
        /** Bookmarked there: the whole chapter, as Mihon's bookmarks are; and its group, which its source may want to open it. */ val bookmarked: Boolean = false, val by: String? = null)
    @kotlinx.serialization.Serializable
    data class Manga(val source: String, val url: String, val title: String, val cover: String?, val favorite: Boolean, val added: Long,
        val chapters: List<Chapter>, /** Names of its categories. */ val categories: List<String>, /** Chapter url to when it was last read. */ val history: Map<String, Long>,
        /** Where it was left, of Kototoro's own backup, which has no chapters. */ val place: KotoPlace? = null, /** NSFW by its own word. */ val nsfw: Boolean = false, /** What it is, where its source doesn't say. */ val type: String? = null) {
        /** Only what an import uses of its chapters: those read or in its history, and its last (what the library's update counts from). */
        fun slim(): Manga { val last = chapters.maxByOrNull { it.number }; return copy(chapters = chapters.filter { c -> c.read || c.at > 0 || c.url in history || c === last }) }
    }
    /** In the library (not kept for history alone). */
    val library by lazy { manga.filter { it.favorite } }
    private fun marked(anime: Boolean) = manga.sumOf { m -> if ((cameFrom(m.source) == CameFrom.Aniyomi) == anime) m.chapters.count { it.read } else 0 }
    /** Chapters marked read, and episodes watched, of all. */
    val chaptersRead by lazy { marked(false) }
    val episodesSeen by lazy { marked(true) }
    /** Chapters and episodes bookmarked. */
    val bookmarks by lazy { manga.sumOf { m -> m.chapters.count { it.bookmarked } } }
    /** Of manga alone, as Mihon's. */
    val plain get() = app == "Mihon"
    /** Says only how far each title was, not which chapters were read (Kototoro's own). */
    val placed get() = manga.any { it.place != null }
    /** How many of the library are what, by name. */
    val kinds: List<Pair<String, Int>> get() {
        val of = library.groupingBy { m -> when (cameFrom(m.source)) {
            CameFrom.Mihon -> 0; CameFrom.Tsundoku, CameFrom.IReader, CameFrom.LNReader, CameFrom.QuickNovel -> 1; CameFrom.Aniyomi -> 2; CameFrom.CloudStream -> 3
            CameFrom.Other -> when (m.type) { NovelParts.KIND -> 1; "Video" -> 3; else -> 0 } } }.eachCount()
        return listOf(tr("Manga"), tr("Novels"), tr("Anime"), tr("Films and shows")).mapIndexed { i, n -> n to (of[i] ?: 0) }
    }
    /** Read or watched there but never put in its library; not those taken out of its history since (Mihon keeps them without a date), nor those of sources only the other app has, which would never open. */
    val unsaved by lazy { manga.filter { !it.favorite && (it.history.values.any { at -> at > 0 } || (it.place?.at ?: 0) > 0) && cameFrom(it.source) != CameFrom.Other } }
    fun withoutUnsaved() = copy(manga = library)
    /** How many titles an import of it brings. */
    val titles get() = library.size + unsaved.size
    /** Its categories that the library uses. */
    val usedCategories by lazy { val used = library.flatMapTo(HashSet()) { it.categories }; categories.filter { it in used } }
}

/** What a title from a backup is kept under when its source isn't installed: "mihon:<its id, or its key ([cameFrom])>/<its name>". */
const val MIHON_GONE = "mihon:"
fun goneMihonSource(id: String, name: String) = "$MIHON_GONE${id.replace('/', '_')}/$name"
/** The Mihon id of a source [goneMihonSource] stood in for, else null. */
fun goneMihonId(source: String) = source.takeIf { it.startsWith(MIHON_GONE) }?.substring(MIHON_GONE.length)?.substringBefore('/')?.ifEmpty { null }
fun goneMihonName(source: String) = source.substringAfter('/', "")

/** Null when [bytes] aren't a Mihon (or Tachiyomi) backup. */
fun parseMihonBackup(bytes: ByteArray): MihonBackup? = runCatching {
    val raw = if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) gunzip(bytes) else bytes
    val root = Proto(raw)
    if (!root.valid) return null
    fun categories(vararg at: Int) = at.flatMap { root.messages(it) }.map { c -> (c.string(1) ?: "") to c.long(2) }.filter { it.first.isNotBlank() }.sortedBy { it.second }
    val categories = categories(2); val animeCategories = categories(4, 502)
    fun title(m: Proto, key: (Long) -> String, byOrder: Map<Long, String>): MihonBackup.Manga? {
        val url = m.string(2) ?: return null
        val all = m.messages(16)
        // Protobuf leaves out a 0: one chapter alone without a number is chapter 0. Several are of a backup that has none
        // (Kototoro's export), and all were taken for chapter 0.
        val unnumbered = all.count { !it.has(9) }; val none = if (unnumbered == 1 && all.size > 1) 0f else -1f
        val chapters = all.mapNotNull { c ->
            MihonBackup.Chapter(c.string(1) ?: return@mapNotNull null, c.string(2) ?: "", c.bool(4), c.long(6).toInt(), if (c.has(9)) c.float(9) else none, c.long(6), c.long(16), c.bool(5), c.string(3)?.ifBlank { null })
        }
        return MihonBackup.Manga(key(m.long(1)), url, m.string(3)?.ifBlank { null } ?: url, m.string(9)?.ifBlank { null },
            m.has(100).let { has -> !has || m.bool(100) }, m.long(13), chapters,
            m.longs(17).mapNotNull { byOrder[it] }.distinct(),
            m.messages(104).mapNotNull { h -> h.string(1)?.let { it to h.long(2) } }.toMap(), nsfw = nsfwByGenre(m.strings(7)))
    }
    val byOrder = categories.associate { it.second to it.first }; val animeByOrder = animeCategories.associate { it.second to it.first }
    // An episode's place is its time; a chapter's its page.
    val manga = root.messages(1).mapNotNull { m -> title(m, { it.toString() }, byOrder)?.let { t -> t.copy(chapters = t.chapters.map { it.copy(at = 0, of = 0) }) } }
    val anime = (root.messages(3) + root.messages(501)).mapNotNull { m -> title(m, { "ANIYOMI_$it" }, animeByOrder) }
    val sources = root.messages(101).associate { s -> s.long(2).toString() to (s.string(1) ?: "") } +
        (root.messages(103) + root.messages(503)).associate { s -> "ANIYOMI_" + s.long(2) to (s.string(1) ?: "") }
    fun lists(vararg at: Int) = at.flatMap { root.messages(it) }.mapNotNull { it.string(1)?.trim()?.trimEnd('/')?.takeIf { u -> u.startsWith("http") } }.distinct()
    val repos = lists(106, 108); val animeRepos = lists(107, 505)
    val aniyomi = anime.isNotEmpty() || animeRepos.isNotEmpty() || root.has(500) || root.has(103)
    if (manga.isEmpty() && anime.isEmpty() && repos.isEmpty() && animeRepos.isEmpty()) null
    else MihonBackup(manga + anime, (categories + animeCategories).map { it.first }.distinct(), sources, repos, animeRepos, app = if (aniyomi) "Aniyomi" else "Mihon")
}.getOrNull()

/** A protobuf message, its fields by number as they came (a repeated one many times). */
internal class Proto(private val b: ByteArray, from: Int = 0, to: Int = b.size) {
    private class Field(val wire: Int, val value: Long, val start: Int, val end: Int)
    private val fields = HashMap<Int, MutableList<Field>>()
    var valid = true; private set

    init {
        var i = from
        fun varint(): Long {
            var v = 0L; var shift = 0
            while (true) {
                if (i >= to || shift > 63) throw IllegalArgumentException("Cut short")
                val x = b[i++].toInt() and 0xff
                v = v or ((x and 0x7f).toLong() shl shift)
                if (x < 0x80) return v
                shift += 7
            }
        }
        try {
            while (i < to) {
                val tag = varint()
                val n = (tag ushr 3).toInt(); val wire = (tag and 7).toInt()
                if (n <= 0) throw IllegalArgumentException("No field")
                val f = when (wire) {
                    0 -> Field(0, varint(), 0, 0)
                    1 -> { if (i + 8 > to) throw IllegalArgumentException("Cut short"); var v = 0L; for (k in 0 until 8) v = v or ((b[i + k].toLong() and 0xff) shl (8 * k)); i += 8; Field(1, v, 0, 0) }
                    2 -> { val len = varint(); if (len < 0 || i + len > to) throw IllegalArgumentException("Cut short"); val s = i; i += len.toInt(); Field(2, 0, s, i) }
                    5 -> { if (i + 4 > to) throw IllegalArgumentException("Cut short"); var v = 0L; for (k in 0 until 4) v = v or ((b[i + k].toLong() and 0xff) shl (8 * k)); i += 4; Field(5, v, 0, 0) }
                    else -> throw IllegalArgumentException("Wire $wire")
                }
                fields.getOrPut(n) { mutableListOf() } += f
            }
        } catch (_: IllegalArgumentException) { valid = false; fields.clear() }
    }

    fun has(n: Int) = fields[n] != null
    fun long(n: Int) = fields[n]?.lastOrNull()?.takeIf { it.wire != 2 }?.value ?: 0L
    fun bool(n: Int) = long(n) != 0L
    fun float(n: Int) = fields[n]?.lastOrNull()?.takeIf { it.wire == 5 }?.let { Float.fromBits(it.value.toInt()) } ?: 0f
    fun string(n: Int) = fields[n]?.lastOrNull()?.takeIf { it.wire == 2 }?.let { b.decodeToString(it.start, it.end) }
    fun strings(n: Int) = fields[n].orEmpty().filter { it.wire == 2 }.map { b.decodeToString(it.start, it.end) }
    fun messages(n: Int) = fields[n].orEmpty().filter { it.wire == 2 }.map { Proto(b, it.start, it.end) }.filter { it.valid }
    /** A repeated number: packed (as proto3 writes it) or one a field. */
    fun longs(n: Int): List<Long> = fields[n].orEmpty().flatMap { f ->
        if (f.wire != 2) listOf(f.value) else buildList {
            var i = f.start
            while (i < f.end) {
                var v = 0L; var shift = 0
                while (i < f.end) { val x = b[i++].toInt() and 0xff; v = v or ((x and 0x7f).toLong() shl shift); if (x < 0x80) break; shift += 7 }
                add(v)
            }
        }
    }
}

/** A gzip file's contents (RFC 1952, its deflate as RFC 1951), its members one after the other. Throws when it isn't one. */
fun gunzip(src: ByteArray): ByteArray {
    val out = Grow()
    var at = 0
    while (at + 18 <= src.size && src[at] == 0x1f.toByte() && src[at + 1] == 0x8b.toByte()) {
        require(src[at + 2] == 8.toByte()) { "Not deflate" }
        val flags = src[at + 3].toInt()
        var i = at + 10
        if (flags and 4 != 0) i += 2 + ((src[i].toInt() and 0xff) or ((src[i + 1].toInt() and 0xff) shl 8))
        if (flags and 8 != 0) { while (src[i] != 0.toByte()) i++; i++ }
        if (flags and 16 != 0) { while (src[i] != 0.toByte()) i++; i++ }
        if (flags and 2 != 0) i += 2
        val bits = Bits(src, i)
        inflate(bits, out)
        at = bits.byteEnd() + 8
    }
    require(out.size > 0 || at > 0) { "Not gzip" }
    return out.bytes()
}

/** [src], deflated as a zip keeps its files (RFC 1951), as it was. Throws where it is cut short or isn't that. */
fun inflated(src: ByteArray): ByteArray = Grow().also { inflate(Bits(src, 0), it) }.bytes()

private class Grow {
    var a = ByteArray(1 shl 16); var size = 0
    fun add(x: Int) { if (size == a.size) a = a.copyOf(a.size * 2); a[size++] = x.toByte() }
    fun bytes() = a.copyOf(size)
}

private class Bits(val b: ByteArray, var i: Int) {
    private var buf = 0; private var n = 0
    fun bit(): Int { if (n == 0) { require(i < b.size) { "Cut short" }; buf = b[i++].toInt() and 0xff; n = 8 }; val x = buf and 1; buf = buf ushr 1; n--; return x }
    fun bits(count: Int): Int { var v = 0; for (k in 0 until count) v = v or (bit() shl k); return v }
    fun align() { n = 0 }
    fun byteEnd() = i
}

/** Canonical Huffman codes from their lengths, read a bit at a time. */
private class Huffman(lengths: IntArray) {
    val counts = IntArray(16); val symbols = IntArray(lengths.size)
    init {
        for (l in lengths) counts[l]++
        counts[0] = 0
        val offs = IntArray(16)
        for (k in 1 until 16) offs[k] = offs[k - 1] + counts[k - 1]
        for ((s, l) in lengths.withIndex()) if (l != 0) symbols[offs[l]++] = s
    }
    fun decode(r: Bits): Int {
        var code = 0; var first = 0; var index = 0
        for (len in 1 until 16) {
            code = code or r.bit()
            val count = counts[len]
            if (code - first < count) return symbols[index + code - first]
            index += count; first += count; first = first shl 1; code = code shl 1
        }
        throw IllegalArgumentException("Bad code")
    }
}

private val lengthBase = intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258)
private val lengthExtra = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
private val distBase = intArrayOf(1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577)
private val distExtra = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)
private val fixedLit by lazy { Huffman(IntArray(288) { when { it < 144 -> 8; it < 256 -> 9; it < 280 -> 7; else -> 8 } }) }
private val fixedDist by lazy { Huffman(IntArray(30) { 5 }) }
private val order = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)

private fun inflate(r: Bits, out: Grow) {
    do {
        val last = r.bit()
        when (r.bits(2)) {
            0 -> {
                r.align()
                require(r.i + 4 <= r.b.size) { "Cut short" }
                val len = (r.b[r.i].toInt() and 0xff) or ((r.b[r.i + 1].toInt() and 0xff) shl 8)
                r.i += 4
                require(r.i + len <= r.b.size) { "Cut short" }
                for (k in 0 until len) out.add(r.b[r.i + k].toInt())
                r.i += len
            }
            1 -> block(r, out, fixedLit, fixedDist)
            2 -> {
                val hlit = r.bits(5) + 257; val hdist = r.bits(5) + 1; val hclen = r.bits(4) + 4
                val cl = IntArray(19)
                for (k in 0 until hclen) cl[order[k]] = r.bits(3)
                val codes = Huffman(cl)
                val lengths = IntArray(hlit + hdist)
                var k = 0
                while (k < lengths.size) {
                    val s = codes.decode(r)
                    when {
                        s < 16 -> lengths[k++] = s
                        s == 16 -> { require(k > 0) { "Bad lengths" }; val prev = lengths[k - 1]; repeat(3 + r.bits(2)) { lengths[k++] = prev } }
                        s == 17 -> k += 3 + r.bits(3)
                        else -> k += 11 + r.bits(7)
                    }
                }
                require(k == lengths.size) { "Bad lengths" }
                block(r, out, Huffman(lengths.copyOfRange(0, hlit)), Huffman(lengths.copyOfRange(hlit, hlit + hdist)))
            }
            else -> throw IllegalArgumentException("Bad block")
        }
    } while (last == 0)
}

private fun block(r: Bits, out: Grow, lit: Huffman, dist: Huffman) {
    while (true) {
        val s = lit.decode(r)
        when {
            s < 256 -> out.add(s)
            s == 256 -> return
            else -> {
                val li = s - 257
                require(li < 29) { "Bad length" }
                val len = lengthBase[li] + r.bits(lengthExtra[li])
                val di = dist.decode(r)
                require(di < 30) { "Bad distance" }
                val d = distBase[di] + r.bits(distExtra[di])
                require(d <= out.size) { "Too far back" }
                val from = out.size - d
                for (k in 0 until len) out.add(out.a[from + k].toInt())
            }
        }
    }
}
