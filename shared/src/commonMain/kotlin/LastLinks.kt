package com.streamlah

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** A stream that played, with the subtitles it came with, and when; [pick] the name of its title's pick as it did ([Store.picked]), which it may have played in place of. */
@Serializable data class KeptLink(val stream: Stream, val subtitles: List<Subtitle> = emptyList(), val at: Long, val pick: String? = null,
    /** Where [stream]'s address is an extension's own server's on this device: the address out there that it stands for, and what that is asked with. */
    val out: OutThere? = null,
    /** Goes to the person's other devices too ([LastLinks.travelling]): not a short's, of which there are hundreds. */
    val goes: Boolean = false,
    /** Kept since a list's sizes come with their sound (tools/cloudstream-library/0002, [SilentSizes]). */
    val withSound: Boolean = false) {
    /**
     * One size of a list, kept before that: it may be the picture alone (Kisskh's donghua), and played again from here it stayed
     * silent, as its source wasn't asked. Looked for anew, once.
     */
    val maybeSilent get() = !withSound && stream.type == "M3U8" && stream.quality > 0
}
@Serializable data class OutThere(val url: String, val headers: Map<String, String> = emptyMap())
/** [s] by the address out there: asked with what the extension's server asked with, and of the stream's own what that doesn't say. */
fun outside(s: Stream, o: OutThere) = s.copy(url = o.url, headers = s.headers.filterKeys { h -> o.headers.keys.none { it.equals(h, true) } } + o.headers)

/** What plays on one device, given to another with where it is from ([RemoteAsk]): it plays there at once, without being looked for. */
@Serializable data class HandedLink(val title: Title, val data: String, val episode: String? = null, val season: Int? = null, val number: Int? = null, val link: KeptLink) {
    fun play(at: Long, art: String?) = Screen.Play(title, listOf(Episode(episode, season, number, data, null, null, null)), 0, at, art, partial = true)
    fun json(): JsonElement? {
        var l = link.subtitles
        // The relay passes on no more than 48 KB, sealed: subtitles are left out first.
        while (true) { val o = whole.encodeToJsonElement(serializer(), copy(link = link.copy(subtitles = l))); if (o.toString().encodeToByteArray().size <= HANDED_MOST) return o; if (l.isEmpty()) return null; l = l.take(l.size / 2) }
    }
    companion object {
        private const val HANDED_MOST = 18_000
        private val whole = Json { ignoreUnknownKeys = true }
        /** [e] as another device sent it, of [m] and no other title; null for what this one couldn't open. */
        fun of(e: JsonElement?, m: PartyMedia?): HandedLink? = e?.let { runCatching { whole.decodeFromJsonElement(serializer(), it) }.getOrNull() }
            ?.takeIf { h -> m != null && h.title.url == m.itemUrl && token(h.data) == m.videoUrl && h.title.source != LIVE && h.title.source != DIRECT && h.link.stream.url.startsWith("http", true) && !isLocal(h.link.stream.url) }
    }
}

/**
 * The link each episode last played with, so it plays again at once instead of being looked for anew. The latest [MOST] are kept,
 * in links.json; the newest few of them go to the person's other devices ([travelling]), which use them where they have none of
 * their own ([ofOthers]).
 */
class LastLinks(private val platform: Platform, private val scope: CoroutineScope) {
    private val json = Json { ignoreUnknownKeys = true }
    private var all: MutableMap<String, KeptLink>? = null
    private val writing = Mutex()
    /** When the app began, as this is made with it. */
    private val began = platform.now()
    /**
     * An address on the device itself that an extension's own server (Eclipsia's, on 127.0.0.1) or the app gave as it ran before: gone
     * with that run, its port another now, so it could only fail, before the streams that play were taken.
     */
    private fun gone(k: KeptLink) = k.at < began && isLocal(k.stream.url)
    /** What [k] plays with now: its stream, or the address it stood for once the server that gave it is gone (Eclipsia's streams were looked for anew each time the app had been closed). Null where that isn't known. */
    private fun plays(k: KeptLink): Stream? = if (!gone(k)) k.stream else k.out?.let { outside(k.stream, it) }
    /** [k] as another device could play it: by its address out there, with nothing that is only on this one. Null where it has none. */
    private fun travels(k: KeptLink): KeptLink? {
        val s = if (isLocal(k.stream.url)) k.out?.let { outside(k.stream, it) } ?: return null else k.stream
        return if (!s.url.startsWith("http", true)) null else k.copy(stream = s, out = null, subtitles = k.subtitles.filter { it.url.startsWith("http", true) && !isLocal(it.url) }.take(SUBTITLES))
    }
    /** What is in the file, to be looked at without waiting for it. */
    @kotlin.concurrent.Volatile private var seen: Map<String, KeptLink> = emptyMap()
    /** The link [key] last played with here, to be played on another device now ([HandedLink]). */
    fun toHand(key: String, hours: Int): KeptLink? = if (hushed()) null else seen[key]?.takeIf { platform.now() - it.at < hours * 3_600_000L }?.let(::travels)
    /** The newest that go to the person's other devices, as they are sent. */
    suspend fun travelling(): String = withContext(Dispatchers.Default) {
        val l = writing.withLock { read().toMap() }.entries.filter { it.value.goes && platform.now() - it.value.at < 168 * 3_600_000L }.sortedByDescending { it.value.at }
        val out = LinkedHashMap<String, KeptLink>(); var size = 0
        for ((key, v) in l) { val k = travels(v)?.let { it.copy(stream = it.stream.copy(lines = null)) } ?: continue; size += key.length + json.encodeToString(k).length; if (size > SENT_MOST || out.size == SENT) break; out[key] = k }
        json.encodeToString(out.toMap())
    }
    /** What the person's other devices last played with, by key ([Sync.linksOfOthers]). */
    var others: () -> Map<String, KeptLink> = { emptyMap() }
    /** Another device's link given to play here, by key; and those that didn't: not given again. */
    private val lent = HashMap<String, String>(); private val bad = HashSet<String>()
    suspend fun ofOthers(key: String, hours: Int): KeptLink? {
        if (hushed()) return null
        val k = others()[key]?.takeIf { platform.now() - it.at < hours * 3_600_000L && !isLocal(it.stream.url) && !it.maybeSilent } ?: return null
        return writing.withLock { if (k.stream.url in bad) null else k.also { lent[key] = k.stream.url } }
    }
    /** Given by another device just now, to play here at once ([HandedLink]), whatever is kept. */
    private val handed = HashMap<String, KeptLink>()
    suspend fun hand(key: String, k: KeptLink) = writing.withLock { if (!k.maybeSilent) handed[key] = k.copy(at = platform.now()) }
    suspend fun handed(key: String): Streams? = writing.withLock { handed[key]?.takeIf { platform.now() - it.at < HANDED_MS } }?.let { Streams(listOf(it.stream), it.subtitles) }
    /** In a private space: kept here only while it is open, never in the file. */
    var hushed: () -> Boolean = { false }
    private val inSpace = HashMap<String, KeptLink>()
    suspend fun dropSpace() = writing.withLock { inSpace.clear() }

    private suspend fun read(): MutableMap<String, KeptLink> = all ?: (platform.read(FILE)?.takeIf { it.isNotEmpty() }
        ?.let { runCatching { json.decodeFromString<Map<String, KeptLink>>(it) }.getOrNull() }.orEmpty().filterValues { !it.maybeSilent }.toMutableMap()).also { all = it; seen = it.toMap() }

    private suspend fun write(m: Map<String, KeptLink>) { seen = m.toMap(); runCatching { platform.write(FILE, json.encodeToString(seen)) } }

    /** The one [key] played with, while it is younger than [hours]. */
    suspend fun of(key: String, hours: Int): Streams? = withContext(Dispatchers.Default) {
        val k = writing.withLock { if (hushed()) inSpace[key] else read()[key] }?.takeIf { platform.now() - it.at < hours * 3_600_000L } ?: return@withContext null
        Streams(listOf(plays(k) ?: return@withContext null), k.subtitles.filter { !gone(k) || !isLocal(it.url) })
    }

    /** Why [key]'s isn't given, for the log; null where none is kept. */
    suspend fun unused(key: String): String? = withContext(Dispatchers.Default) { writing.withLock { if (hushed()) null else read()[key] } }?.let { if (plays(it) == null) "its server went with the app's last run" else "too old, or another was picked" }

    /** The name of the pick there was as [key]'s link played ([KeptLink.pick]). */
    suspend fun pickOf(key: String): String? = withContext(Dispatchers.Default) { writing.withLock { if (hushed()) inSpace[key] else read()[key] }?.pick }

    fun keep(key: String, stream: Stream, subtitles: List<Subtitle>, pick: String? = null, goes: Boolean = false) = scope.launch(Dispatchers.Default) {
        writing.withLock {
            handed.remove(key); lent.remove(key)
            if (hushed()) { inSpace[key] = KeptLink(stream, subtitles, platform.now(), pick, withSound = true); return@withLock }
            val m = read()
            m.remove(key); m[key] = KeptLink(stream, subtitles, platform.now(), pick, goes = goes, withSound = true)
            m.keys.toList().dropLast(MOST).forEach(m::remove)
            write(m)
        }
    }

    /** What [url], kept for [key], stands for out there ([KeptLink.out]). */
    suspend fun standsFor(key: String, url: String, out: OutThere) = withContext(Dispatchers.Default) {
        writing.withLock {
            if (hushed()) { inSpace[key]?.takeIf { it.stream.url == url }?.let { inSpace[key] = it.copy(out = out) }; return@withLock }
            val m = read(); val k = m[key]?.takeIf { it.stream.url == url && it.out != out } ?: return@withLock
            m[key] = k.copy(out = out)
            write(m)
        }
    }

    /** Subtitles that came once [url] was playing: kept with it, where it is still the one kept for [key]. */
    fun more(key: String, url: String, subtitles: List<Subtitle>) = scope.launch(Dispatchers.Default) {
        writing.withLock {
            if (hushed()) { inSpace[key]?.takeIf { it.stream.url == url && it.subtitles != subtitles }?.let { inSpace[key] = it.copy(subtitles = subtitles) }; return@withLock }
            val m = read(); val k = m[key]?.takeIf { it.stream.url == url && it.subtitles != subtitles } ?: return@withLock
            m[key] = k.copy(subtitles = subtitles)
            write(m)
        }
    }

    /** It didn't play: looked for anew next time too. */
    fun forget(key: String) = scope.launch(Dispatchers.Default) {
        writing.withLock { handed.remove(key); lent.remove(key)?.let { bad += it }; if (hushed()) { inSpace.remove(key); return@withLock }; val m = read(); if (m.remove(key) != null) write(m) }
    }

    /**
     * Those of these sources ([Source.id]): their extension was updated, removed or set otherwise. Only [updated], those whose
     * address out there is known stay, with that one: it needs nothing of the extension (Eclipsia had two updates in an afternoon).
     */
    fun forgetSources(ids: Collection<String>, updated: Boolean = false) = scope.launch(Dispatchers.Default) {
        if (ids.isEmpty()) return@launch
        fun of(k: String) = ids.any { k.startsWith("$it|") }
        writing.withLock {
            fun clear(m: MutableMap<String, KeptLink>): Boolean {
                val these = m.keys.filter(::of); if (these.isEmpty()) return false
                for (k in these) { val l = m.getValue(k); if (updated && l.out != null) m[k] = l.copy(stream = outside(l.stream, l.out), out = null) else m.remove(k) }
                return true
            }
            clear(inSpace)
            val m = read()
            if (clear(m)) write(m)
        }
    }

    companion object { const val FILE = "links.json"; const val MOST = 300
        /** So many go to the other devices, of so many characters at most, each with so many of its subtitles. */ const val SENT = 20; const val SENT_MOST = 60_000; const val SUBTITLES = 30
        /** How long what another device gave waits to be opened. */ const val HANDED_MS = 180_000L }
}
