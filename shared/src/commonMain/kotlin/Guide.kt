package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One programme of a channel's guide: from [start] to [end] (ms), its name, its episode's, and what it is about. */
@Serializable @Immutable data class Programme(val start: Long, val end: Long, val name: String, val episode: String? = null, val about: String? = null)

/** A channel as a guide (XMLTV) has it: its id there, its names, and the guide's address. */
@Serializable @Immutable data class GuideChannel(val id: String, val names: List<String>, val guide: String)

/** What came of a guide's address: how many channels it has, how many of the person's it is for, when; or what it failed with. */
@Serializable @Immutable data class GuideSaid(val channels: Int = 0, val matched: Int = 0, val at: Long = 0, val failed: String? = null)

/** How far back and ahead a guide is kept. */
const val GUIDE_BACK = 2 * 3_600_000L
const val GUIDE_AHEAD = 36 * 3_600_000L
/** A guide's addresses are read again after so long. */
const val GUIDE_FRESH = 6 * 3_600_000L
/** At most so many programmes of a channel are kept. */
private const val MOST_SHOWN = 400

/** A time of the Gregorian calendar, in UTC, as ms since 1970. */
fun utcMs(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int): Long = epochDay(y, mo, d) * 86_400_000L + h * 3_600_000L + mi * 60_000L + s * 1000L

/** XMLTV's times: "20261218200000 +0800" (the zone, the seconds and the minutes may be left out); null where it isn't one. */
fun xmltvTime(x: String): Long? {
    val t = x.trim()
    var i = 0
    while (i < t.length && t[i].isDigit()) i++
    val digits = t.substring(0, i)
    if (digits.length < 8) return null
    fun part(a: Int, b: Int) = if (digits.length >= b) digits.substring(a, b).toInt() else 0
    val base = utcMs(part(0, 4), part(4, 6), part(6, 8), part(8, 10), part(10, 12), part(12, 14))
    val zone = t.substring(i).trim().takeIf { it.length >= 5 && (it[0] == '+' || it[0] == '-') }?.let { z ->
        val d = z.replace(":", ""); runCatching { (if (d[0] == '-') -1 else 1) * (d.substring(1, 3).toInt() * 60 + d.substring(3, 5).toInt()) * 60_000L }.getOrNull()
    } ?: 0L
    return base - zone
}

/** XML's text: its entities and CDATA as they say. */
fun xmlText(x: String): String {
    var s = x.trim()
    if (s.startsWith("<![CDATA[")) return s.removePrefix("<![CDATA[").substringBeforeLast("]]>").trim()
    if ('&' !in s) return s
    val b = StringBuilder(s.length)
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '&') {
            val end = s.indexOf(';', i)
            if (end in (i + 2)..(i + 10)) {
                val name = s.substring(i + 1, end)
                val got: String? = when {
                    name == "amp" -> "&"; name == "lt" -> "<"; name == "gt" -> ">"; name == "quot" -> "\""; name == "apos" -> "'"
                    name.startsWith("#x") || name.startsWith("#X") -> name.substring(2).toIntOrNull(16)?.let(::codePoint)
                    name.startsWith("#") -> name.substring(1).toIntOrNull()?.let(::codePoint)
                    else -> null
                }
                if (got != null) { b.append(got); i = end + 1; continue }
            }
        }
        b.append(c); i++
    }
    s = b.toString()
    return s
}
private fun codePoint(n: Int): String = if (n < 0x10000) n.toChar().toString() else (n - 0x10000).let { v -> charArrayOf((0xD800 + (v shr 10)).toChar(), (0xDC00 + (v and 0x3FF)).toChar()).concatToString() }

/**
 * A channel's name as guides are matched by it: lower case, letters and digits only, without what playlists add to it
 * ("(1080p)", "[Geo-blocked]", "HD", "SD").
 */
fun guideName(x: String): String {
    var s = x.lowercase()
    s = s.replace(Regex("\\([^)]*\\)|\\[[^]]*]"), " ")
    val words = s.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.toMutableList()
    while (words.size > 1 && words.last() in setOf("hd", "sd", "fhd", "uhd", "4k", "hevc", "backup")) words.removeAt(words.lastIndex)
    return words.joinToString("")
}
/** A channel's id in a playlist or a guide as matched: lower case, without iptv-org's feed ("Channel5.sg@SD"). */
fun guideId(x: String): String = x.trim().substringBefore('@').lowercase()

/**
 * Which of [ours] each of a guide's [theirs] is for (its id to their keys): the person's own choice first ("" for none), then the
 * playlist's id for it (tvg-id), then its name. [taken] (by an earlier guide) are left out.
 */
fun matchGuide(ours: List<Channel>, theirs: List<GuideChannel>, chosen: Map<String, String>, taken: Set<String> = emptySet()): Map<String, List<String>> {
    val ids = HashMap<String, String>(); val names = HashMap<String, String>()
    for (g in theirs) { ids.getOrPut(guideId(g.id)) { g.id }; for (n in g.names) guideName(n).takeIf { it.isNotEmpty() }?.let { names.getOrPut(it) { g.id } } }
    val out = HashMap<String, ArrayList<String>>()
    for (c in ours) {
        val key = c.title.key
        if (key in taken) continue
        val id = if (key in chosen) chosen[key]!!.takeIf { it.isNotEmpty() }?.let { ids[guideId(it)] } else c.guide?.let { ids[guideId(it)] } ?: names[guideName(c.title.name)]
        if (id != null) out.getOrPut(id) { ArrayList() } += key
    }
    return out
}

/**
 * An XMLTV guide read as it comes, a piece at a time ([feed]), so a large one never has to be whole in memory: its channels all
 * (names only), and the programmes of those [decide] says are the person's ones (asked once, at the first programme, as
 * XMLTV puts its channels first) between [from] and [to].
 */
class XmltvRead(private val address: String, private val from: Long, private val to: Long, private val decide: (List<GuideChannel>) -> Map<String, List<String>>) {
    val channels = ArrayList<GuideChannel>()
    val shows = HashMap<String, ArrayList<Programme>>()
    private var wanted: Map<String, List<String>>? = null
    private var buf = ByteArray(1 shl 16); private var len = 0
    /** Whether anything in it was XMLTV's. */
    var seen = false; private set

    fun feed(b: ByteArray, n: Int) {
        if (n <= 0) return
        if (len + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, len + n))
        b.copyInto(buf, len, 0, n); len += n
        scan()
    }
    fun end(): XmltvRead { scan(); if (wanted == null) wanted = decide(channels); return this }

    private fun scan() {
        var at = 0; var keep = len
        while (true) {
            val lt = find(LT, at)
            if (lt < 0) { keep = len; break }
            if (len - lt < 12) { keep = lt; break }
            val programme = starts(lt, PROGRAMME); val channel = !programme && starts(lt, CHANNEL)
            if (!programme && !channel) { if (!seen && starts(lt, TV)) seen = true; at = lt + 1; continue }
            val gt = find(GT, lt)
            if (gt < 0) { keep = lt; break }
            val end = if (buf[gt - 1] == SLASH) gt + 1 else find(if (programme) PROGRAMME_END else CHANNEL_END, gt).let { if (it < 0) -1 else it + (if (programme) PROGRAMME_END.size else CHANNEL_END.size) }
            if (end < 0) {
                // A broken one that never ends is let go of rather than kept growing.
                if (len - lt > 4 shl 20) { at = lt + 1; continue }
                keep = lt; break
            }
            seen = true
            if (programme) programme(lt, gt, end) else channel(lt, gt, end)
            at = end
        }
        if (keep > 0) { buf.copyInto(buf, 0, keep, len); len -= keep }
    }

    private fun channel(lt: Int, gt: Int, end: Int) {
        val head = buf.decodeToString(lt, gt + 1)
        val id = attr(head, "id") ?: return
        val body = buf.decodeToString(gt + 1, end)
        channels += GuideChannel(xmlText(id), texts(body, "display-name").distinct(), address)
    }
    private fun programme(lt: Int, gt: Int, end: Int) {
        val wants = wanted ?: decide(channels).also { wanted = it }
        val head = buf.decodeToString(lt, gt + 1)
        val keys = attr(head, "channel")?.let { wants[xmlText(it)] } ?: return
        val start = attr(head, "start")?.let(::xmltvTime) ?: return
        val stop = attr(head, "stop")?.let(::xmltvTime) ?: (start + 1_800_000L)
        if (stop <= from || start >= to || stop <= start) return
        val body = buf.decodeToString(gt + 1, end)
        val name = texts(body, "title").firstOrNull()?.takeIf { it.isNotBlank() } ?: return
        val p = Programme(start, stop, name, texts(body, "sub-title").firstOrNull()?.takeIf { it.isNotBlank() }, texts(body, "desc").firstOrNull()?.takeIf { it.isNotBlank() })
        for (k in keys) { val l = shows.getOrPut(k) { ArrayList() }; if (l.size < MOST_SHOWN) l += p }
    }

    private fun find(p: ByteArray, from: Int): Int {
        var i = from; val last = len - p.size
        while (i <= last) { if (buf[i] == p[0]) { var k = 1; while (k < p.size && buf[i + k] == p[k]) k++; if (k == p.size) return i }; i++ }
        return -1
    }
    /** Whether the tag at [i] is [name] (then a space, '>' or '/'). */
    private fun starts(i: Int, name: ByteArray): Boolean {
        if (i + name.size >= len) return false
        for (k in name.indices) if (buf[i + k] != name[k]) return false
        val c = buf[i + name.size]
        return c == SPACE || c == GT[0] || c == SLASH || c == TAB || c == NL || c == CR
    }

    private companion object {
        val LT = "<".encodeToByteArray(); val GT = ">".encodeToByteArray()
        val PROGRAMME = "<programme".encodeToByteArray(); val CHANNEL = "<channel".encodeToByteArray(); val TV = "<tv".encodeToByteArray()
        val PROGRAMME_END = "</programme>".encodeToByteArray(); val CHANNEL_END = "</channel>".encodeToByteArray()
        const val SLASH = '/'.code.toByte(); const val SPACE = ' '.code.toByte(); const val TAB = '\t'.code.toByte(); const val NL = '\n'.code.toByte(); const val CR = '\r'.code.toByte()
        val attrs = HashMap<String, Regex>()
        val tags = HashMap<String, Regex>()
        fun attr(head: String, name: String): String? = attrs.getOrPut(name) { Regex("\\s$name\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')") }.find(head)?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } }
        fun texts(body: String, tag: String): List<String> = tags.getOrPut(tag) { Regex("<$tag(?:\\s[^>]*)?>([\\s\\S]*?)</$tag>") }.findAll(body).map { xmlText(it.groupValues[1]) }.toList()
    }
}

/** A file's bytes a piece at a time, unpacked where it is gzip's (a guide's .xml.gz). */
expect fun eachChunk(r: ReadAt, each: (ByteArray, Int) -> Unit)

/** The guide's address a playlist names in its first line (#EXTM3U url-tvg="…", x-tvg-url, tvg-url; several split by commas). */
fun m3uGuides(text: String): List<String> {
    val first = text.lineSequence().map { it.trim().removePrefix("\uFEFF") }.firstOrNull { it.isNotEmpty() } ?: return emptyList()
    if (!first.startsWith("#EXTM3U", true)) return emptyList()
    return Regex("(?:url-tvg|x-tvg-url|tvg-url)\\s*=\\s*\"([^\"]*)\"", RegexOption.IGNORE_CASE).findAll(first).flatMap { it.groupValues[1].split(',') }
        .map { it.trim() }.filter { it.startsWith("http://", true) || it.startsWith("https://", true) }.distinct().toList()
}

@Serializable private class GuideKept(val at: Long = 0, val sig: String = "", val xml: Map<String, List<Programme>> = emptyMap(), val own: Map<String, List<Programme>> = emptyMap(),
    val channels: List<GuideChannel> = emptyList(), val said: Map<String, GuideSaid> = emptyMap())
private val guideJson = Json { ignoreUnknownKeys = true }

private const val GUIDE_FILE = "guide.json"
/** How many channels' programmes, or a guide's channels, are on one line of [guideLines]. */
private const val GUIDE_LINE = 100
/** [k] in parts, a line each and each a [GuideKept] of its own: any number of programmes without a text of them all. */
private fun guideLines(k: GuideKept): Sequence<String> = sequence {
    yield(GuideKept(k.at, k.sig, said = k.said))
    for (l in k.xml.entries.asSequence().chunked(GUIDE_LINE)) yield(GuideKept(xml = l.associate { it.key to it.value }))
    for (l in k.own.entries.asSequence().chunked(GUIDE_LINE)) yield(GuideKept(own = l.associate { it.key to it.value }))
    for (l in k.channels.asSequence().chunked(GUIDE_LINE)) yield(GuideKept(channels = l))
}.map { guideJson.encodeToString(GuideKept.serializer(), it) }
/** The parts of [guideLines] together again, or the whole in one line, as it was until 1.5.1; null where there is nothing. */
private fun guideIn(lines: Sequence<String>): GuideKept? {
    var first: GuideKept? = null
    val xml = HashMap<String, List<Programme>>(); val own = HashMap<String, List<Programme>>(); val channels = ArrayList<GuideChannel>()
    for (l in lines) {
        if (l.isBlank()) continue
        val k = guideJson.decodeFromString(GuideKept.serializer(), l)
        if (first == null) first = k
        xml += k.xml; own += k.own; channels += k.channels
    }
    return first?.let { GuideKept(it.at, it.sig, xml, own, channels, it.said) }
}

/**
 * Live TV's programme guide: Jellyfin's and Emby's own for their channels, and for the rest the XMLTV guides the playlists name
 * and the person added (Settings, Live TV). Kept for the next start; the addresses read again after [GUIDE_FRESH].
 */
class LiveGuide(private val store: Store, private val live: LiveTv) {
    /** Each channel's programmes, by its title key, in their order. */
    var shows by mutableStateOf<Map<String, List<Programme>>>(emptyMap()); private set
    /** The channels of the XMLTV guides, to choose one's by hand. */
    var channels by mutableStateOf<List<GuideChannel>>(emptyList()); private set
    /** What came of each guide's address. */
    val said = mutableStateMapOf<String, GuideSaid>()
    var loading by mutableStateOf(false); private set
    private var job: Job? = null
    private var kept: GuideKept? = null
    private var xml: Map<String, List<Programme>> = emptyMap()

    /** Whether there is a guide for any channel. */
    val any get() = store.prefs.liveGuide && shows.isNotEmpty()
    /** The guides' addresses: those the playlists name, then the person's own. */
    fun addresses(): List<String> = (store.saved.playlists.flatMap { live.listGuides[it.url].orEmpty() } + store.prefs.liveGuides).distinct()

    /** What [key] shows at [at]. */
    fun now(key: String, at: Long): Programme? = shows[key]?.let { l -> l.firstOrNull { it.start <= at && at < it.end } }
    /** What it shows next after [at]. */
    fun next(key: String, at: Long): Programme? = shows[key]?.firstOrNull { it.start >= at }

    /** What Home's row's channels show, kept with them ([LiveTv.startRow]): shown until the whole guide is read. */
    fun takeRow(row: Map<String, List<Programme>>) { if (shows.isEmpty() && kept == null) { shows = row; ofRow = true } }
    private var ofRow = false
    /** Once what [load] began has ended. */
    suspend fun loaded() { job?.join() }

    private suspend fun readKept() {
        if (kept != null) return
        val k = withContext(Dispatchers.Default) { try { store.platform.readLines(GUIDE_FILE, ::guideIn) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } } ?: GuideKept()
        kept = k; xml = k.xml
        if (shows.isEmpty() || ofRow) { shows = k.xml + k.own; ofRow = false }
        if (channels.isEmpty()) channels = k.channels
        if (said.isEmpty()) said.putAll(k.said)
    }

    /** Asked again: Jellyfin's each time, the XMLTV guides where they changed, the channels did, or they are old ([force]: always). */
    fun load(force: Boolean = false) {
        job?.cancel()
        job = store.scope.launch {
            if (!store.prefs.liveGuide) { shows = emptyMap(); return@launch }
            readKept()
            val now = store.platform.now(); val from = now - GUIDE_BACK; val to = now + GUIDE_AHEAD
            val all = live.guided()
            loading = true
            try {
                // The person's servers' own guides, for their channels.
                val own = HashMap<String, List<Programme>>()
                for (s in store.saved.servers.filter { it.kind == ServerKind.Jellyfin || it.kind == ServerKind.Emby }) {
                    if (all.none { it.feed == s.sourceId }) continue
                    try { (store.library.shelf(s) as? JellyfinShelf)?.programmes(from, to)?.let { own += it } } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
                }
                val ours = all.filter { !it.title.url.startsWith(JELLYFIN_LIVE) || it.title.source == LIVE }.distinctBy { it.title.key }
                val addresses = addresses()
                val chosen = store.prefs.liveGuideOf
                val sig = md5((addresses + chosen.entries.sortedBy { it.key }.map { it.key + "=" + it.value } + ours.map { it.title.key }.sorted()).joinToString("\n"))
                val k = kept ?: GuideKept()
                var guides = k.channels
                if (force || sig != k.sig || now - k.at > GUIDE_FRESH) {
                    val got = HashMap<String, List<Programme>>(); val theirs = ArrayList<GuideChannel>()
                    said.keys.filter { it !in addresses }.forEach { said.remove(it) }
                    for (a in addresses) {
                        try {
                            val r = readXmltv(a, ours, chosen, got.keys, from, to)
                            if (!r.seen) throw EngineError(tr("That isn't a guide (XMLTV)"))
                            r.shows.forEach { (key, l) -> got[key] = l.sortedBy { it.start } }
                            theirs += r.channels
                            said[a] = GuideSaid(r.channels.size, r.shows.size, store.platform.now())
                        } catch (e: CancellationException) { throw e } catch (t: Throwable) {
                            said[a] = GuideSaid(failed = t.message ?: tr("Could not load {1}", nameOfAddress(a)))
                            // What it gave before stays, until it answers again.
                            k.xml.forEach { (key, l) -> if (key !in got && k.channels.any { it.guide == a }) got[key] = l }
                        }
                    }
                    xml = got; guides = theirs.ifEmpty { k.channels.filter { it.guide in addresses } }
                    kept = GuideKept(now, sig, got, own, guides, said.toMap())
                } else kept = GuideKept(k.at, k.sig, xml, own, k.channels, said.toMap())
                channels = guides
                fun cut(m: Map<String, List<Programme>>) = m.mapValues { (_, l) -> l.filter { it.end > from && it.start < to } }.filterValues { it.isNotEmpty() }
                shows = cut(xml) + cut(own)
                val keep = kept!!
                // Not kept (the disk is full), it is asked for again: no reason to close the app.
                withContext(Dispatchers.Default) {
                    try { store.platform.writeLines(GUIDE_FILE, guideLines(keep).onEach { ensureActive() }) } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
                }
            } finally { loading = false }
        }
    }

    private suspend fun readXmltv(address: String, ours: List<Channel>, chosen: Map<String, String>, taken: Set<String>, from: Long, to: Long): XmltvRead {
        val read = XmltvRead(address, from, to) { theirs -> matchGuide(ours, theirs, chosen, taken) }
        val path = store.platform.download(address, "guide-" + md5(address).take(12) + ".xml")
        try {
            withContext(Dispatchers.Default) { store.platform.readingAt(path) { r -> eachChunk(r) { b, n -> read.feed(b, n) } } }
        } finally { runCatching { store.platform.delete(path) } }
        return read.end()
    }

    /** A guide's address added by the person: read at once; what is said of it. */
    suspend fun add(address: String): String {
        val a = address.trim()
        if (!Regex("^https?://.+", RegexOption.IGNORE_CASE).matches(a)) return tr("That isn't an address. It begins with http:// or https://")
        if (a in addresses()) return tr("It's already there")
        store.setPrefs { it.copy(liveGuides = it.liveGuides + a, liveGuide = true) }
        load(force = true); job?.join()
        val s = said[a]
        return s?.failed ?: tr("{1} of {2} channels have a guide", s?.matched ?: 0, s?.channels ?: 0)
    }
    fun remove(address: String) { store.setPrefs { it.copy(liveGuides = it.liveGuides - address) }; said.remove(address); load(force = true) }
    /** [c]'s guide chosen by hand: a guide's channel id, or "" for none; null lets it be found again by itself. */
    fun choose(c: Channel, id: String?) { store.setPrefs { p -> p.copy(liveGuideOf = if (id == null) p.liveGuideOf - c.title.key else p.liveGuideOf + (c.title.key to id)) }; load(force = true) }
}
