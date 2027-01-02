package com.streamlah

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

/** How many pieces of a download are asked for at once where the person hasn't chosen ([Prefs.downloadParts] 0). */
fun downloadParts(chosen: Int, lowMemory: Boolean) = if (chosen > 0) chosen else if (lowMemory) 4 else 8
/** How many of a manga chapter's pages are asked for at once: fewer than a file's pieces, as each is a picture its source may have to put together. */
fun pagesAtOnce(chosen: Int, lowMemory: Boolean) = if (chosen > 0) chosen.coerceAtMost(8) else if (lowMemory) 2 else 4
/** The most chapters of novels downloaded at once, where no more downloads were chosen: fewer than the scripts that may run, so one can be read meanwhile. */
internal const val NOVELS_AT_ONCE = 4
/** A server saying it is read too fast: some sites stop a download that asks for many pieces at once. */
internal fun tooFast(e: Throwable) = e.message == "HTTP 429" || e.message == "HTTP 503"
/** How long the engine is waited for to say what an extension does to a stream's requests (iPhone, computers), in ms. */
internal const val RELAY_MS = 15_000L
/** [parallel] pieces at once, one fewer for good each time the server says it is read too fast ([tooFast]), down to one, so a site that limits it doesn't stop the download. */
internal class PieceGate(parallel: Int, private val scope: CoroutineScope) {
    private val gate = Semaphore(parallel.coerceAtLeast(1)); private val lock = Mutex(); private var allowed = parallel.coerceAtLeast(1)
    suspend fun acquire() = gate.acquire()
    fun release() = gate.release()
    /** A place taken and never given back, once one is free. */
    suspend fun slower() { val take = lock.withLock { if (allowed > 1) { allowed--; true } else false }; if (take) scope.launch { gate.acquire() } }
    /** How many at once now. */
    suspend fun now() = lock.withLock { allowed }
}

private val quoted = Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""")
internal fun attributes(line: String): Map<String, String> = quoted.findAll(line.substringAfter(':')).associate { it.groupValues[1] to it.groupValues[2].trim('"') }
internal class Variant(val url: String, val height: Int, val bits: Long, val audio: String?, val subs: String?, val line: String)
internal class Rendition(val type: String, val group: String, val url: String, val language: String, val default: Boolean, val line: String)

internal fun variants(text: String): List<Variant> {
    val lines = text.lines().map { it.trim() }
    return lines.indices.filter { lines[it].startsWith("#EXT-X-STREAM-INF") }.mapNotNull { i ->
        val url = lines.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: return@mapNotNull null
        val a = attributes(lines[i])
        Variant(url, a["RESOLUTION"]?.substringAfter('x')?.toIntOrNull() ?: 0, a["BANDWIDTH"]?.toLongOrNull() ?: 0, a["AUDIO"], a["SUBTITLES"], lines[i])
    }
}
internal fun renditions(text: String): List<Rendition> = text.lines().map { it.trim() }.filter { it.startsWith("#EXT-X-MEDIA:") }.mapNotNull { l ->
    val a = attributes(l)
    Rendition(a["TYPE"] ?: return@mapNotNull null, a["GROUP-ID"].orEmpty(), a["URI"] ?: return@mapNotNull null, (a["LANGUAGE"] ?: a["NAME"]).orEmpty(), a["DEFAULT"] == "YES", l)
}
/**
 * The lists of sizes that scripts read, for their sound. Where a list has its sound beside the picture (Kisskh's), one size of
 * it is the picture alone; a script that gives its sizes one by one and not the list (Vega's KissKH) gives silent streams.
 * What ScriptRunner fetches for any script is looked at here, and [withSound] puts the list back in place of its sizes.
 */
internal object SilentSizes {
    private const val MOST = 600
    /** A size's address, and that of the list it is of; the newest last. */
    private val lists = kotlinx.coroutines.flow.MutableStateFlow<Map<String, String>>(emptyMap())

    /** What a script was answered ([ScriptWorld.fetch]). */
    fun saw(answer: String) {
        if ("#EXT-X-STREAM-INF" !in answer || "#EXT-X-MEDIA" !in answer) return
        val o = runCatching { Json.parseToJsonElement(answer).jsonObject }.getOrNull() ?: return
        read((o["url"] as? JsonPrimitive)?.contentOrNull ?: return, (o["body"] as? JsonPrimitive)?.contentOrNull ?: return)
    }
    fun read(url: String, text: String) {
        val sound = text.lines().map { it.trim() }.filter { it.startsWith("#EXT-X-MEDIA:") }.map(::attributes).filter { it["TYPE"] == "AUDIO" }.groupBy { it["GROUP-ID"].orEmpty() }
        // A sound without an address of its own is in the picture's pieces: such a size is heard by itself.
        val apart = sound.filterValues { g -> g.all { it["URI"] != null } }.keys
        val silent = variants(text).filter { it.audio != null && it.audio in apart }.map { againstBase(url, it.url) }.ifEmpty { return }
        lists.update { m -> LinkedHashMap(m).apply { silent.forEach { remove(it); put(it, url) } }.entries.toList().takeLast(MOST).associate { it.key to it.value } }
    }

    private val size = Regex("""\s*[(\[]?\b(?:\d{3,4}\s*p|[248]k)\b[)\]]?""", RegexOption.IGNORE_CASE)
    private fun unsized(name: String) = name.replace(size, "").trim(' ', '-', '·', '|', ',').ifEmpty { name }

    /** [all] with the silent sizes of a list made that list, once; which size is then the player's to choose, as with any list. */
    fun withSound(all: List<Stream>): List<Stream> {
        val m = lists.value
        if (m.isEmpty() || all.none { it.audio.isEmpty() && it.url in m }) return all
        return all.map { s ->
            val list = m[s.url]?.takeIf { s.audio.isEmpty() } ?: return@map s
            s.copy(name = unsized(s.name), url = list, quality = 0, type = "M3U8", lines = s.lines?.lines()?.joinToString("\n", transform = ::unsized))
        }.distinctBy { it.url }
    }
}
/** The largest within [most]; the smallest where all are over it. */
internal fun fit(all: List<Variant>, most: Int): Variant? {
    if (most <= 0 || all.all { it.height == 0 }) return all.maxWithOrNull(compareBy({ it.height }, { it.bits }))
    // A tall picture's size is told by its height, too; a little over is the same size cut otherwise.
    return all.filter { it.height in 1..most + most / 12 }.maxWithOrNull(compareBy({ it.height }, { it.bits })) ?: all.filter { it.height > 0 }.minByOrNull { it.height }
}
/**
 * An HLS list of MP4 pieces (one EXT-X-MAP, a recording: its end said, nothing locked, no byte ranges, no breaks) as mpv's own
 * list of pieces (EDL, mp4_dash): mpv finds the piece a moment is in by their lengths and reads on from it. FFmpeg 6.0's HLS (Mac's
 * and Windows' mpv) never came out of a seek in cinezo.st's: from a moment on, or sought, it read on for ever without a picture.
 * Null where it isn't such a list.
 */
internal fun mp4Pieces(text: String, resolve: (String) -> String?): String? {
    if (!text.trimStart().startsWith("#EXTM3U") || "#EXT-X-STREAM-INF" in text) return null
    if ("#EXT-X-ENDLIST" !in text && "PLAYLIST-TYPE:VOD" !in text) return null
    if ("#EXT-X-BYTERANGE" in text || "#EXT-X-DISCONTINUITY" in text.replace("#EXT-X-DISCONTINUITY-SEQUENCE", "")) return null
    fun e(v: String) = "%${v.encodeToByteArray().size}%$v"
    val out = StringBuilder("# mpv EDL v0\n"); var maps = 0; var length: String? = null; var pieces = 0
    for (raw in text.lines()) {
        val l = raw.trim()
        when {
            l.isEmpty() -> {}
            l.startsWith("#EXT-X-KEY") -> if (attributes(l)["METHOD"] != "NONE") return null
            l.startsWith("#EXT-X-MAP") -> {
                val a = attributes(l); if (a["BYTERANGE"] != null || ++maps > 1) return null
                out.append("!mp4_dash,init=").append(e(resolve(a["URI"] ?: return null) ?: return null)).append('\n')
            }
            l.startsWith("#EXTINF") -> length = l.substringAfter(':').substringBefore(',').trim().takeIf { it.toDoubleOrNull()?.let { d -> d > 0 } == true }
            l.startsWith("#") -> {}
            else -> { if (maps == 0) return null; out.append(e(resolve(l) ?: return null)).append(",length=").append(length ?: return null).append('\n'); length = null; pieces++ }
        }
    }
    return out.toString().takeIf { maps == 1 && pieces > 0 }
}
internal class HlsPiece(val url: String, val from: Long, val length: Long, val name: String)
/** A list of pieces made to be read from a folder: its text with [prefix]ed names in place of addresses, and what to fetch. */
internal class HlsPieces(val text: String, val all: List<HlsPiece>, val seconds: Double)
internal fun hlsPieces(text: String, prefix: String, resolve: (String) -> String?): HlsPieces {
    if (!text.contains("#EXTINF")) throw SaveError(tr("This stream has nothing in it"))
    if (!text.contains("#EXT-X-ENDLIST")) throw SaveError(tr("This is a live broadcast, which can't be saved"))
    val out = StringBuilder(); val all = ArrayList<HlsPiece>(); var n = 0; var range: Pair<Long, Long>? = null; var end = 0L; var seconds = 0.0
    val made = HashMap<String, String>()
    fun at(u: String) = resolve(u) ?: throw SaveError(tr("This stream has an address that can't be read"))
    fun given(u: String, kind: String, r: Pair<Long, Long>?): String = made.getOrPut("$u|$r") { val name = "$prefix$kind${made.size}"; all += HlsPiece(at(u), r?.first ?: 0, r?.second ?: -1, name); name }
    for (raw in text.lines()) {
        val l = raw.trim()
        when {
            l.isEmpty() -> {}
            l.startsWith("#EXT-X-KEY") || l.startsWith("#EXT-X-SESSION-KEY") -> {
                val a = attributes(l)
                if (a["METHOD"] == "NONE") out.appendLine(l)
                else if (a["METHOD"] != "AES-128" || a["KEYFORMAT"] != null && a["KEYFORMAT"] != "identity") throw SaveError(tr("This video is copy protected, so it can't be saved"))
                else out.appendLine(l.replace(a.getValue("URI"), given(a.getValue("URI"), "k", null)))
            }
            l.startsWith("#EXT-X-MAP") -> {
                val a = attributes(l); val r = a["BYTERANGE"]?.split('@')?.let { (it.getOrNull(1)?.toLongOrNull() ?: 0L) to it[0].toLong() }
                out.appendLine("#EXT-X-MAP:URI=\"${given(a["URI"].orEmpty(), "i", r)}\"")
            }
            l.startsWith("#EXT-X-BYTERANGE") -> { val p = l.substringAfter(':').split('@'); val len = p[0].trim().toLong(); val from = p.getOrNull(1)?.trim()?.toLong() ?: end; range = from to len; end = from + len }
            l.startsWith("#EXTINF") -> { seconds += l.substringAfter(':').substringBefore(',').trim().toDoubleOrNull() ?: 0.0; out.appendLine(l) }
            l.startsWith("#") -> out.appendLine(l)
            else -> { val r = range; range = null; val name = "${prefix}s${n++}"; all += HlsPiece(at(l), r?.first ?: 0, r?.second ?: -1, name); out.appendLine(name) }
        }
    }
    return HlsPieces(out.toString(), all, seconds)
}

/** Every sound a video has, where the languages to keep are said ([downloadSounds]); asked of a saver's wants as a language, whether all are. */
const val ALL_SOUNDS = "*"
/** No more sounds than this are kept of one video. */
private const val MOST_SOUNDS = 24
/** What a list gives to choose from: the heights of its pictures ([heightsIn]), and its sounds' languages, as it says them; none where its sound is in its picture. */
class ListInside(val heights: List<Int>, val sounds: List<String>)
internal suspend fun listInside(url: String, text: suspend (String) -> Pair<String, String>): ListInside {
    val top = text(url).second
    val sounds = top.lines().map { it.trim() }.filter { it.startsWith("#EXT-X-MEDIA:") }.map(::attributes).filter { it["TYPE"] == "AUDIO" }.map { (it["LANGUAGE"] ?: it["NAME"]).orEmpty() }
    return ListInside(heightsOf(top), sounds.filter { it.isNotBlank() }.distinct())
}

/** What keeping a list comes to: the pieces to fetch, the lists to write, and the one to play. */
internal class HlsPlan(val todo: List<HlsPiece>, val writes: Map<String, String>) {
    val sign get() = "${todo.size} ${todo.map { it.name + it.length }.hashCode()}"
}
/** [text] fetches a list: where it led, and the list. */
internal suspend fun hlsPlan(url: String, most: Int, wants: (String, String) -> Boolean, resolve: (String, String) -> String?, text: suspend (String) -> Pair<String, String>): HlsPlan {
    val (at, top) = text(url)
    val todo = ArrayList<HlsPiece>(); val writes = LinkedHashMap<String, String>()
    if ("#EXT-X-STREAM-INF" !in top) { val p = hlsPieces(top, "v") { resolve(at, it) }; return HlsPlan(p.all, mapOf("index.m3u8" to p.text)) }
    val v = fit(variants(top), most) ?: throw SaveError(tr("This stream has nothing in it"))
    val (vUrl, vText) = text(resolve(at, v.url) ?: throw SaveError(tr("This stream has an address that can't be read")))
    val p = hlsPieces(vText, "v") { resolve(vUrl, it) }; todo += p.all; writes["v.m3u8"] = p.text
    val all = renditions(top).filter { it.type == "AUDIO" && it.group == v.audio || it.type == "SUBTITLES" && it.group == v.subs }
    // The sound that goes with the picture always; other languages as they are wanted.
    val sound = all.filter { it.type == "AUDIO" }
    val every = wants("AUDIO", ALL_SOUNDS)
    // A sound with no address of its own is in the picture itself, and comes with it.
    val within = top.lines().map { it.trim() }.filter { l -> l.startsWith("#EXT-X-MEDIA:") && attributes(l).let { it["TYPE"] == "AUDIO" && it["GROUP-ID"].orEmpty() == v.audio && it["URI"] == null } }
    val main = (if (every) null else sound.firstOrNull { wants("AUDIO", it.language) }) ?: if (within.isNotEmpty()) null else sound.firstOrNull { it.default } ?: sound.firstOrNull()
    // Of one language several (a commentary, one for those who can't see): only where every sound is wanted.
    val kept = (if (every) sound.sortedBy { it !== main }.distinctBy { it.url } else sound.filter { it === main || wants("AUDIO", it.language) }.distinctBy { it.language }).take(MOST_SOUNDS) +
        all.filter { it.type == "SUBTITLES" && wants(it.type, it.language) }.distinctBy { it.language }.take(6)
    val lines = ArrayList(within)
    for ((i, r) in kept.withIndex()) {
        val got = try { val (u, t) = text(resolve(at, r.url)!!); hlsPieces(t, "r$i") { resolve(u, it) } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { if (r === main) throw e else null } ?: continue
        todo += got.all; writes["r$i.m3u8"] = got.text
        lines += r.line.replace(Regex("URI=\"[^\"]*\""), "URI=\"r$i.m3u8\"").let { if (r === main) it.replace("DEFAULT=NO", "DEFAULT=YES") else it }
    }
    fun has(type: String) = lines.any { "TYPE=$type" in it }
    var inf = v.line
    if (!has("SUBTITLES")) inf = inf.replace(Regex(",?SUBTITLES=\"[^\"]*\""), "")
    if (!has("AUDIO")) inf = inf.replace(Regex(",?AUDIO=\"[^\"]*\""), "")
    inf = inf.replace(Regex(",?(CLOSED-CAPTIONS|VIDEO)=(\"[^\"]*\"|NONE)"), "")
    writes["index.m3u8"] = "#EXTM3U\n" + lines.joinToString("") { "$it\n" } + inf + "\nv.m3u8\n"
    return HlsPlan(todo, writes)
}

/** A piece of a kept list, and how it is opened: the key's file and the IV, where it is locked (AES-128). */
internal class JoinPiece(val name: String, val key: String?, val iv: ByteArray?)
/** What a list kept in a folder comes to as one file: where its picture begins ([init], fMP4's), its pieces in order, and its subtitles' pieces by language. */
internal class HlsJoin(val init: JoinPiece?, val pieces: List<JoinPiece>, val texts: List<Pair<String, List<String>>>)
/** Its pieces' names: a list's ("v", "r0"…), their kind (s, k, i) and number. */
internal val pieceName = Regex("^(v|r\\d+)[ski]\\d+$")
/** How a list kept here ([read]: a list's text by its name) becomes one file; null where it can't without a muxer: its sound kept apart from its picture, or its picture beginning more than once. */
internal fun hlsJoin(read: (String) -> String?): HlsJoin? {
    val index = read("index.m3u8") ?: return null
    val video: String; val texts: List<Pair<String, List<String>>>
    if ("#EXT-X-STREAM-INF" in index) {
        val r = renditions(index)
        if (r.any { it.type == "AUDIO" }) return null
        video = read(variants(index).firstOrNull()?.url ?: return null) ?: return null
        texts = r.filter { it.type == "SUBTITLES" }.mapNotNull { x -> read(x.url)?.let { t -> x.language.ifEmpty { "text" } to t.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") } } }
    } else { video = index; texts = emptyList() }
    var seq = 0L; var n = 0L; var key: String? = null; var iv: ByteArray? = null; var init: JoinPiece? = null
    val pieces = ArrayList<JoinPiece>()
    // Where no IV is given, a piece's is its number in the list (big-endian, 16 bytes).
    fun numbered(x: Long) = ByteArray(16) { i -> if (i < 8) 0 else (x shr (8 * (15 - i))).toByte() }
    fun hex(s: String) = s.removePrefix("0x").removePrefix("0X").padStart(32, '0').takeLast(32).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    for (raw in video.lines()) {
        val l = raw.trim()
        when {
            l.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> seq = l.substringAfter(':').trim().toLongOrNull() ?: 0
            l.startsWith("#EXT-X-KEY") -> { val a = attributes(l); if (a["METHOD"] == "NONE") { key = null; iv = null } else { key = a["URI"] ?: return null; iv = a["IV"]?.let { runCatching { hex(it) }.getOrNull() ?: return null } } }
            l.startsWith("#EXT-X-MAP") -> { val u = attributes(l)["URI"] ?: return null; if (init != null && init.name != u) return null; if (init == null) init = JoinPiece(u, key, iv ?: numbered(seq + n)) }
            // Its time starting again (a clip before the episode, an advert): as one file, a player stalls there (a user on Discord, at 0:03); as a list, it goes on.
            l.startsWith("#EXT-X-DISCONTINUITY") && !l.startsWith("#EXT-X-DISCONTINUITY-SEQUENCE") && pieces.isNotEmpty() -> return null
            l.isEmpty() || l.startsWith("#") -> {}
            else -> { pieces += JoinPiece(l, key, iv ?: numbered(seq + n)); n++ }
        }
    }
    return if (pieces.isEmpty()) null else HlsJoin(init, pieces, texts)
}
/** WebVTT pieces as one file: each one's header (WEBVTT, X-TIMESTAMP-MAP) left out but the first's word. */
internal fun joinVtt(parts: List<String>): String = buildString {
    append("WEBVTT\n\n")
    for (t in parts) {
        val s = t.replace("\r\n", "\n").trimStart('﻿')
        val body = if (s.startsWith("WEBVTT")) s.substringAfter("\n\n", "") else s
        if (body.isNotBlank()) append(body.trim('\n')).append("\n\n")
    }
}

/**
 * How many bytes keeping [url] at [most]'s height comes to, before it is kept: a file's own length; a list's pieces, where
 * it says how long they are, else a few of each kind asked for (at its start, middle and end) and the rest taken to be as
 * large. [length]: a file's bytes, -1 where its server doesn't say, null where it is a list. -1 where it can't be told.
 */
internal suspend fun keptBytes(url: String, hls: Boolean, most: Int, resolve: (String, String) -> String?, text: suspend (String) -> Pair<String, String>, wants: (String, String) -> Boolean = { _, _ -> false }, length: suspend (String) -> Long?): Long = kotlinx.coroutines.coroutineScope {
    if (!hls) return@coroutineScope length(url) ?: keptBytes(url, true, most, resolve, text, wants, length)
    val plan = hlsPlan(url, most, wants, resolve, text)
    // By list and kind: a key is a few bytes; the picture's start and its pieces, and the sound's, are what it comes to.
    val kinds = plan.todo.mapNotNull { p -> pieceName.matchEntire(p.name)?.let { p.name.substring(0, it.groupValues[1].length + 1) }?.takeIf { !it.endsWith('k') }?.let { it to p } }.groupBy({ it.first }, { it.second })
    var sum = 0L
    for ((_, pieces) in kinds) {
        val said = pieces.filter { it.length >= 0 }; val unsaid = pieces.filter { it.length < 0 }
        sum += said.sumOf { it.length }
        if (unsaid.isEmpty()) continue
        val asked = listOf(0, unsaid.size / 2, unsaid.size - 1).distinct().map { unsaid[it] }
        val got = asked.map { p -> async { try { length(p.url) ?: -1 } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { -1L } } }.awaitAll().filter { it > 0 }
        if (got.isEmpty()) return@coroutineScope -1L
        sum += got.sum() / got.size * unsaid.size
    }
    sum.takeIf { it > 0 } ?: -1L
}

/** The heights of the pictures a list gives to choose from; a single 0 where there is nothing to choose: it is one picture's own pieces, or doesn't say. [text] as [hlsPlan]'s. */
internal suspend fun heightsIn(url: String, text: suspend (String) -> Pair<String, String>): List<Int> =
    heightsOf(text(url).second)
private fun heightsOf(top: String): List<Int> = variants(top).map { it.height }.distinct().sortedDescending().ifEmpty { listOf(0) }
/** Which of [heights] is kept at [most] (see [fit]). */
internal fun fitHeight(heights: List<Int>, most: Int): Int = fit(heights.map { Variant("", it, 0, null, null, "") }, most)?.height ?: 0

/** The address of the one key a list of pieces is locked with; null where it has none, or changes it. */
internal fun keyOf(text: String): String? = text.lines().filter { it.startsWith("#EXT-X-KEY") && "METHOD=NONE" !in it }.map { attributes(it)["URI"] }.distinct().singleOrNull()
/**
 * A recording's list of pieces to be read from a file here: every address in it whole, and its key inside it ([key], the bytes at
 * [keyOf]) where it was had. Null where it isn't one, or isn't all there (a live one grows).
 */
@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
internal fun heldList(text: String, key: ByteArray?, resolve: (String) -> String?): String? {
    if (!text.trimStart().startsWith("#EXTM3U") || "#EXT-X-STREAM-INF" in text || "#EXT-X-ENDLIST" !in text) return null
    val inside = key?.takeIf { it.size == 16 }?.let { "data:application/octet-stream;base64," + kotlin.io.encoding.Base64.encode(it) }
    val uri = Regex("URI=\"([^\"]*)\"")
    return text.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { l ->
        when {
            !l.startsWith("#") -> resolve(l) ?: return null
            "URI=\"" in l -> { val at = (if (l.startsWith("#EXT-X-KEY")) inside else null) ?: resolve(uri.find(l)!!.groupValues[1]) ?: return null; uri.replace(l) { "URI=\"$at\"" } }
            else -> l
        }
    }.joinToString("\n", postfix = "\n")
}
