package com.streamlah

/**
 * What an Aidoku source and its host say to each other: postcard (Rust's serde format), as Aidoku's own SDK (aidoku-rs,
 * MIT) writes it. Lengths and unsigned numbers are LEB128; signed ones zigzag first; floats little-endian; an Option a
 * byte 0/1 before it; a struct its fields in order; an enum its place, then its fields.
 */
internal class Postcard {
    private val out = ArrayList<Byte>()
    fun bytes() = out.toByteArray()
    fun u(v: Long) { var x = v; while (true) { val b = (x and 0x7f).toInt(); x = x ushr 7; if (x == 0L) { out += b.toByte(); return }; out += (b or 0x80).toByte() } }
    fun i(v: Long) = u((v shl 1) xor (v shr 63))
    fun b(v: Boolean) { out += if (v) 1 else 0 }
    fun f32(v: Float) { val x = v.toRawBits(); for (k in 0 until 4) out += (x ushr (8 * k)).toByte() }
    fun f64(v: Double) { val x = v.toRawBits(); for (k in 0 until 8) out += (x ushr (8 * k)).toByte() }
    fun s(v: String) { val t = v.encodeToByteArray(); u(t.size.toLong()); t.forEach { out += it } }
    fun <T> opt(v: T?, f: Postcard.(T) -> Unit) { if (v == null) b(false) else { b(true); f(v) } }
    fun <T> seq(v: List<T>, f: Postcard.(T) -> Unit) { u(v.size.toLong()); v.forEach { f(it) } }
    fun map(v: Map<String, String>) { u(v.size.toLong()); v.forEach { (k, x) -> s(k); s(x) } }
}

internal class PostcardIn(private val d: ByteArray) {
    var at = 0
    fun more() = at < d.size
    fun byte(): Int { if (at >= d.size) throw IllegalStateException("Its answer ended early"); return d[at++].toInt() and 0xff }
    fun u(): Long { var r = 0L; var s = 0; while (true) { val b = byte(); r = r or ((b and 0x7f).toLong() shl s); if (b < 0x80) return r; s += 7; if (s > 63) throw IllegalStateException("A number too long") } }
    fun i(): Long { val x = u(); return (x ushr 1) xor -(x and 1) }
    fun b() = byte() != 0
    fun f32(): Float { var x = 0; for (k in 0 until 4) x = x or (byte() shl (8 * k)); return Float.fromBits(x) }
    fun f64(): Double { var x = 0L; for (k in 0 until 8) x = x or (byte().toLong() shl (8 * k)); return Double.fromBits(x) }
    fun s(): String { val n = u().toInt(); if (n < 0 || at + n > d.size) throw IllegalStateException("A word longer than its answer"); return d.decodeToString(at, at + n).also { at += n } }
    fun <T> opt(f: PostcardIn.() -> T): T? = if (b()) f() else null
    fun <T> seq(f: PostcardIn.() -> T): List<T> = List(u().toInt()) { f() }
    fun map(): Map<String, String> = (0 until u().toInt()).associate { s() to s() }
}

/** A title, as a source gives it and is given it back. */
internal data class AManga(
    val key: String, val title: String, val cover: String? = null, val artists: List<String>? = null, val authors: List<String>? = null,
    val description: String? = null, val url: String? = null, val tags: List<String>? = null, val status: Int = 0, val rating: Int = 0,
    val viewer: Int = 0, val strategy: Int = 0, val nextUpdate: Long? = null, val chapters: List<AChapter>? = null,
)
internal data class AChapter(
    val key: String, val title: String? = null, val number: Float? = null, val volume: Float? = null, val date: Long? = null,
    val scanlators: List<String>? = null, val url: String? = null, val language: String? = null, val thumbnail: String? = null, val locked: Boolean = false,
)
/** A page: its picture's address and what to ask it with ([context]), its words, an image the source drew itself, or a file in an archive. */
internal data class APage(val url: String? = null, val context: Map<String, String>? = null, val text: String? = null, val image: Int? = null, val zip: Pair<String, String>? = null)
internal data class AListing(val id: String, val name: String, val kind: Int = 0)
internal class APageResult(val entries: List<AManga>, val more: Boolean)
/** A link on its home: to a title, a listing of its own, or an address. */
internal class ALink(val title: String, val subtitle: String?, val image: String?, val manga: AManga?, val listing: AListing?, val url: String?)
/** A part of a source's home: its titles (as links, or titles themselves), and the listing that goes on from them. */
internal class AHomePart(val title: String?, val kind: Int, val links: List<ALink>, val listing: AListing?)

/** A filter's value, as a search is asked with. */
internal sealed class AFilterValue(val id: String) {
    class Text(id: String, val value: String) : AFilterValue(id)
    class Sort(id: String, val index: Int, val ascending: Boolean) : AFilterValue(id)
    class Check(id: String, val value: Int) : AFilterValue(id)
    class Select(id: String, val value: String) : AFilterValue(id)
    class Multi(id: String, val included: List<String>, val excluded: List<String>) : AFilterValue(id)
    class Range(id: String, val from: Float?, val to: Float?) : AFilterValue(id)
}

/** One of a source's filters, as its filters.json or get_filters says. */
internal data class AFilter(
    val id: String?, val title: String?, val type: String, val options: List<String> = emptyList(), val ids: List<String>? = null,
    val canAscend: Boolean = true, val canExclude: Boolean = false, val name: String? = null, val defaultText: String? = null,
    val defaultIndex: Int? = null, val defaultAscending: Boolean = false, val defaultIncluded: List<String> = emptyList(), val defaultExcluded: List<String> = emptyList(),
    val defaultCheck: Boolean = false, val isGenre: Boolean = false,
)

/** One of a source's settings, as its settings.json or get_settings says; a group's or a page's own inside. */
internal data class ASetting(
    val type: String, val key: String?, val title: String?, val subtitle: String? = null, val values: List<String> = emptyList(), val titles: List<String>? = null,
    val default: Any? = null, val items: List<ASetting> = emptyList(), val footer: String? = null, val placeholder: String? = null,
    val min: Double? = null, val max: Double? = null, val step: Double? = null, val url: String? = null, val secure: Boolean = false,
)

internal object AidokuWire {
    fun Postcard.manga(m: AManga) {
        s(m.key); s(m.title); opt(m.cover) { s(it) }; opt(m.artists) { seq(it) { s(it) } }; opt(m.authors) { seq(it) { s(it) } }
        opt(m.description) { s(it) }; opt(m.url) { s(it) }; opt(m.tags) { seq(it) { s(it) } }
        u(m.status.toLong()); u(m.rating.toLong()); u(m.viewer.toLong()); u(m.strategy.toLong()); opt(m.nextUpdate) { i(it) }
        opt(m.chapters) { seq(it) { chapter(it) } }
    }
    fun Postcard.chapter(c: AChapter) {
        s(c.key); opt(c.title) { s(it) }; opt(c.number) { f32(it) }; opt(c.volume) { f32(it) }; opt(c.date) { i(it) }
        opt(c.scanlators) { seq(it) { s(it) } }; opt(c.url) { s(it) }; opt(c.language) { s(it) }; opt(c.thumbnail) { s(it) }; b(c.locked)
    }
    fun Postcard.listing(l: AListing) { s(l.id); s(l.name); u(l.kind.toLong()) }
    fun Postcard.filterValue(v: AFilterValue) = when (v) {
        is AFilterValue.Text -> { u(0); s(v.id); s(v.value) }
        is AFilterValue.Sort -> { u(1); s(v.id); i(v.index.toLong()); b(v.ascending) }
        is AFilterValue.Check -> { u(2); s(v.id); i(v.value.toLong()) }
        is AFilterValue.Select -> { u(3); s(v.id); s(v.value) }
        is AFilterValue.Multi -> { u(4); s(v.id); seq(v.included) { s(it) }; seq(v.excluded) { s(it) } }
        is AFilterValue.Range -> { u(5); s(v.id); opt(v.from) { f32(it) }; opt(v.to) { f32(it) } }
    }

    fun PostcardIn.manga(): AManga = AManga(
        s(), s(), opt { s() }, opt { seq { s() } }, opt { seq { s() } }, opt { s() }, opt { s() }, opt { seq { s() } },
        u().toInt(), u().toInt(), u().toInt(), u().toInt(), opt { i() }, opt { seq { chapter() } },
    )
    fun PostcardIn.chapter(): AChapter = AChapter(s(), opt { s() }, opt { f32() }, opt { f32() }, opt { i() }, opt { seq { s() } }, opt { s() }, opt { s() }, opt { s() }, b())
    fun PostcardIn.listing() = AListing(s(), s(), u().toInt())
    fun PostcardIn.pageResult() = APageResult(seq { manga() }, b())
    fun PostcardIn.page(): APage {
        val p = when (u().toInt()) {
            0 -> APage(url = s(), context = opt { map() })
            1 -> APage(text = s())
            2 -> APage(image = i().toInt())
            3 -> APage(zip = s() to s())
            else -> throw IllegalStateException("A page of a kind not known")
        }
        opt { s() }; b(); opt { s() }
        return p
    }
    private fun PostcardIn.link(): ALink {
        val title = s(); val subtitle = opt { s() }; val image = opt { s() }
        var manga: AManga? = null; var listing: AListing? = null; var url: String? = null
        opt { when (u().toInt()) { 0 -> url = s(); 1 -> listing = listing(); 2 -> manga = manga(); else -> throw IllegalStateException("A link of a kind not known") } }
        return ALink(title, subtitle, image, manga, listing, url)
    }
    /** A part of its home ([HomeComponent]); null for those that are no titles (its filters, an image scroller's links are kept). */
    fun PostcardIn.homePart(): AHomePart {
        val title = opt { s() }; opt { s() }
        return when (val k = u().toInt()) {
            0 -> AHomePart(title, k, seq { link() }, null).also { opt { f32() }; opt { i() }; opt { i() } }
            1 -> { val m = seq { manga() }; opt { f32() }; AHomePart(title, k, m.map { ALink(it.title, null, it.cover, it, null, null) }, null) }
            2 -> AHomePart(title, k, seq { link() }, opt { listing() })
            3 -> { b(); opt { i() }; AHomePart(title, k, seq { link() }, opt { listing() }) }
            4 -> { opt { i() }; val e = seq { manga().also { chapter() } }; AHomePart(title, k, e.map { ALink(it.title, null, it.cover, it, null, null) }, opt { listing() }) }
            5 -> { seq { s(); opt { seq { skipFilterValue() } } }; AHomePart(title, k, emptyList(), null) }
            6 -> AHomePart(title, k, seq { link() }, null)
            else -> throw IllegalStateException("A part of its home of a kind not known")
        }
    }
    private fun PostcardIn.skipFilterValue() {
        when (u().toInt()) { 0, 3 -> { s(); s() }; 1 -> { s(); i(); b() }; 2 -> { s(); i() }; 4 -> { s(); seq { s() }; seq { s() } }; 5 -> { s(); opt { f32() }; opt { f32() } } }
    }
    fun PostcardIn.home(): List<AHomePart> = seq { homePart() }
    /** What get_home sends as it goes: its whole layout (0) or one part (1). */
    fun PostcardIn.homePartial(): Pair<List<AHomePart>?, AHomePart?> = when (u().toInt()) { 0 -> home() to null; else -> null to homePart() }

    fun PostcardIn.filter(): AFilter {
        val id = opt { s() }; val title = opt { s() }; opt { b() }
        return when (val type = s()) {
            "text" -> AFilter(id, title, type, defaultText = opt { s() })
            "sort" -> { val asc = opt { b() } ?: true; val o = seq { s() }; val d = opt { i().toInt() to b() }; AFilter(id, title, type, o, canAscend = asc, defaultIndex = d?.first, defaultAscending = d?.second == true) }
            "check" -> { val n = opt { s() }; val ex = opt { b() } == true; AFilter(id, title, type, name = n, canExclude = ex, defaultCheck = opt { b() } == true) }
            "select" -> { val genre = opt { b() } == true; opt { b() }; val o = seq { s() }; val ids = opt { seq { s() } }; AFilter(id, title, type, o, ids, defaultText = opt { s() }, isGenre = genre) }
            "multi-select" -> { val genre = opt { b() } == true; val ex = opt { b() } == true; opt { b() }; val o = seq { s() }; val ids = opt { seq { s() } }
                AFilter(id, title, type, o, ids, canExclude = ex, defaultIncluded = opt { seq { s() } }.orEmpty(), defaultExcluded = opt { seq { s() } }.orEmpty(), isGenre = genre) }
            "note" -> AFilter(id, title, type, name = s())
            "range" -> { opt { f32() }; opt { f32() }; opt { b() }; AFilter(id, title, type) }
            else -> throw IllegalStateException("A filter of a kind not known: $type")
        }
    }

    fun PostcardIn.setting(): ASetting {
        val type = s(); val key = s(); val title = s(); opt { s() }; opt { s() }; opt { s() }; opt { seq { s() } }
        return when (u().toInt()) {
            0 -> { val footer = opt { s() }; ASetting(type, key, title, footer = footer, items = seq { setting() }) }
            1, 12 -> { val v = seq { s() }; val t = opt { seq { s() } }; if (type != "picker") opt { b() }; ASetting(type, key, title, values = v, titles = t, default = opt { s() }) }
            2 -> { val v = seq { s() }; val t = opt { seq { s() } }; opt { b() }; ASetting(type, key, title, values = v, titles = t, default = opt { seq { s() } }) }
            3 -> { val sub = opt { s() }; opt { b() }; ASetting(type, key, title, subtitle = sub, default = b()) }
            4 -> { val lo = f64(); val hi = f64(); val st = opt { f64() }; ASetting(type, key, title, min = lo, max = hi, step = st, default = opt { f64() }) }
            5 -> { val o = seq { s() }; ASetting(type, key, title, values = o, default = opt { i().toInt() }) }
            6 -> { val ph = opt { s() }; opt { i() }; opt { b() }; opt { i() }; opt { i() }; val sec = opt { b() } == true; ASetting(type, key, title, placeholder = ph, secure = sec, default = opt { s() }) }
            7 -> ASetting(type, key, title)
            8 -> { val u = s(); opt { b() }; ASetting(type, key, title, url = u) }
            9 -> { s(); opt { s() }; opt { s() }; opt { s() }; b(); opt { s() }; opt { s() }; b(); opt { seq { s() } }; b(); ASetting(type, key, title) }
            10 -> { val items = seq { setting() }; opt { b() }; opt { b() }; opt { if (s() == "system") { s(); s(); opt { i() } } else s() }; opt { s() }; ASetting(type, key, title, items = items) }
            11 -> { opt { i() }; b(); val ph = opt { s() }; ASetting(type, key, title, placeholder = ph, default = opt { seq { s() } }) }
            else -> throw IllegalStateException("A setting of a kind not known: $type")
        }
    }

    fun encode(f: Postcard.() -> Unit): ByteArray = Postcard().apply(f).bytes()
}
