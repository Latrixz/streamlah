package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

enum class Saved2 { Waiting, Running, Paused, Failed, Done }
@Serializable @Immutable data class SavedText(val lang: String, val path: String, val kind: String? = null)
/** An episode or film kept on this device, or on its way. */
@Serializable @Immutable data class Download(
    val id: String, val title: Title, val name: String?, val season: Int?, val number: Int?, val data: String, val dub: String? = null, val art: String? = null,
    val state: Saved2 = Saved2.Waiting, val dir: String = "", val path: String? = null, val size: Int = 0, /** The stream's name. */ val from: String? = null, val only: Boolean = false, val quality: Int = 0,
    val bytes: Long = 0, val total: Long = -1, val part: Float = 0f, val texts: List<SavedText> = emptyList(), val why: String? = null, val at: Long = 0, val film: Boolean = false,
    /** A manga chapter's pictures, in order. */ val pages: List<String> = emptyList(),
) {
    val manga get() = title.type == MangaParts.KIND
    val episode get() = Episode(name, season, number, data, null, null, dub)
    val label get() = if (film) title.name else if (title.type == MangaParts.KIND) name ?: number?.let { tr("Chapter {1}", it) } ?: tr("Chapter") else listOfNotNull(place(season, number), name?.takeIf { it.isNotBlank() && it != title.name }).joinToString("  ·  ").ifEmpty { tr("Episode") }
}
/** Where they can be kept. */
class KeepPlace(val path: String, val label: String)

fun sizeText(b: Long): String = when { b < 0 -> ""; b < 1_000_000 -> "${b / 1000} KB"; b < 1_000_000_000 -> "${b / 1_000_000} MB"; else -> "${b / 100_000_000 / 10.0} GB" }

class Downloads(private val store: Store, private val platform: Platform, private val scope: CoroutineScope) {
    var all by mutableStateOf<List<Download>>(emptyList()); private set
    private val jobs = HashMap<String, Job>()
    private val json = Json { ignoreUnknownKeys = true }
    private var ready = false; private var writing = false; private var dirty = false; private var written = 0L
    val running get() = all.filter { it.state == Saved2.Running }
    val open get() = all.count { it.state != Saved2.Done }
    fun of(t: Title, data: String) = all.firstOrNull { it.data == data && it.title.key == t.key }

    suspend fun start() {
        val text = withContext(Dispatchers.Default) { platform.read("downloads.json") }
        all = text?.let { runCatching { json.decodeFromString(ListSerializer(Download.serializer()), it) }.getOrNull() }.orEmpty().map { if (it.state == Saved2.Running) it.copy(state = Saved2.Waiting) else it }
        ready = true
        if (all.any { it.state == Saved2.Waiting }) scope.launch { delay(6000); pump() }
    }
    private fun keep(now: Boolean = true) {
        if (!ready) return
        // Progress is worth little: it is told by the files themselves.
        if (!now && platform.now() - written < 5000) return
        written = platform.now(); dirty = true
        // One writer, which goes on until what it wrote is the newest.
        if (writing) return
        writing = true
        scope.launch { try { while (dirty) { dirty = false; val list = all; withContext(Dispatchers.Default) { platform.write("downloads.json", json.encodeToString(ListSerializer(Download.serializer()), list)) } } } finally { writing = false } }
    }
    private fun change(id: String, now: Boolean = true, f: (Download) -> Download) { all = all.map { if (it.id == id) f(it) else it }; keep(now) }

    /** [size] 0 for the best there is; [from] names one stream and no other. */
    fun add(t: Title, episodes: List<Episode>, film: Boolean, art: String?, size: Int, from: String? = null) {
        val base = (store.prefs.downloadPlace?.let { p -> platform.places().firstOrNull { it.path == p } } ?: platform.places().firstOrNull())?.path
        if (base == null) { store.notice = tr("There is nowhere to keep it"); return }
        platform.mayNotify()
        val new = episodes.filter { of(t, it.data).let { d -> d == null || d.state == Saved2.Failed } }
        all = all.filter { d -> new.none { it.data == d.data && d.title.key == t.key } } + new.map { e ->
            val id = fold(t.key + "|" + e.data)
            Download(id, t, e.name, e.season, e.number, e.data, e.dub, art, dir = "$base/$id", size = size, from = from, only = from != null, at = platform.now(), film = film)
        }
        keep(); pump()
        val manga = t.type == MangaParts.KIND
        store.notice = if (new.isEmpty()) tr("Already there") else if (new.size == 1) tr("Downloading {1}", if (film) t.name else (if (manga) null else place(new[0].season, new[0].number)) ?: new[0].name ?: t.name) else if (manga) tr("Downloading {1} chapters", new.size) else tr("Downloading {1} episodes", new.size)
    }
    private fun fold(x: String): String { var h = 1125899906842597L; for (c in x) h = 31 * h + c.code; return h.toULong().toString(36) }
    fun pause(id: String) { jobs.remove(id)?.cancel(); change(id) { if (it.state == Saved2.Done) it else it.copy(state = Saved2.Paused) }; pump() }
    fun resume(id: String) { change(id) { if (it.state == Saved2.Done || it.state == Saved2.Running) it else it.copy(state = Saved2.Waiting, why = null) }; pump() }
    fun pauseAll() { for (d in all) if (d.state == Saved2.Running || d.state == Saved2.Waiting) { jobs.remove(d.id)?.cancel(); change(d.id) { it.copy(state = Saved2.Paused) } }; pump() }
    fun resumeAll() { all = all.map { if (it.state == Saved2.Paused || it.state == Saved2.Failed) it.copy(state = Saved2.Waiting, why = null) else it }; keep(); pump() }
    fun remove(ids: Collection<String>) {
        val gone = all.filter { it.id in ids }; val running = gone.mapNotNull { jobs.remove(it.id) }
        all = all.filter { it.id !in ids }; keep()
        scope.launch { running.forEach { it.cancelAndJoin() }; for (d in gone) platform.deleteTree(d.dir) }
        pump()
    }

    /** Starts as many as may run at once. */
    fun pump() {
        if (!ready) return
        val most = store.prefs.downloadsAtOnce.coerceIn(1, 4)
        while (jobs.size < most) {
            val d = all.firstOrNull { it.state == Saved2.Waiting && it.id !in jobs } ?: break
            jobs[d.id] = scope.launch { try { run(d.id) } finally { if (jobs[d.id] === currentCoroutineContext()[Job]) jobs.remove(d.id); scope.launch { pump() } } }
        }
        tell()
    }
    private fun tell() {
        val r = running
        platform.busy(if (r.isEmpty()) null else if (r.size == 1) (if (r[0].film) r[0].title.name else r[0].title.name + "  " + (place(r[0].season, r[0].number) ?: "")) else tr("{1} downloads", r.size), (r.sumOf { it.part.toDouble() } / r.size.coerceAtLeast(1)).toFloat())
    }
    private fun d(id: String) = all.firstOrNull { it.id == id }

    private suspend fun run(id: String) {
        // Until the connection is one it may use.
        while (store.prefs.downloadWifi && platform.metered) { change(id, false) { it.copy(why = tr("Waiting for Wi-Fi")) }; delay(10_000) }
        change(id) { it.copy(state = Saved2.Running, why = null) }; tell()
        var rounds = 0
        while (true) {
            val d = d(id) ?: return
            try {
                if (platform.freeBytes(d.dir.substringBeforeLast('/')) in 0 until 150_000_000) throw SaveError(tr("There is no room left"), full = true)
                save(d); return
            } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                // Links age, and connections drop: asked for anew a few times.
                if (++rounds < 4 && (e !is SaveError || e.stale)) { delay(3000L * rounds); continue }
                change(id) { it.copy(state = Saved2.Failed, why = if (e.message?.contains("resolve host") == true) tr("There is no connection") else e.message?.take(140) ?: tr("It stopped")) }
                return
            }
        }
    }
    /** A chapter: its pages' pictures, one after another, through its source. */
    private suspend fun saveChapter(d: Download) {
        val pages = store.mangaPages(d.title, d.episode, online = true)
        if (pages.isEmpty()) throw SaveError(tr("This chapter has no pages"), stale = true)
        val got = ArrayList<String>()
        for ((n, p) in pages.withIndex()) {
            got += store.mangaImage(d.title, p, d.dir)
            change(d.id, false) { it.copy(part = (n + 1f) / pages.size) }; tell()
        }
        val bytes = platform.treeBytes(d.dir)
        change(d.id) { it.copy(state = Saved2.Done, pages = got, bytes = bytes, total = bytes, part = 1f, why = null, at = platform.now()) }
        tell(); store.notice = tr("{1} is downloaded", (d.title.name + "  " + d.name.orEmpty()).trim())
    }
    /** A downloaded chapter's pictures, where they are all still here. */
    fun pagesOf(t: Title, data: String): List<String>? = of(t, data)?.takeIf { it.state == Saved2.Done && it.pages.isNotEmpty() }?.pages?.takeIf { it.all(platform::fileThere) }

    private suspend fun save(d: Download) {
        if (d.manga) return saveChapter(d)
        val got = store.links(d.title, d.data)
        val size = if (d.size > 0) d.size else 0
        val able = got.links.filter { it.type != "DASH" && it.url.startsWith("http") }
        if (able.isEmpty()) throw SaveError(if (got.links.isEmpty()) tr("No streams found") else tr("This source's streams can't be saved"), stale = got.links.isEmpty())
        // The one it began with, so what is there can be gone on with; then the size asked for.
        val order = if (d.only) able.filter { it.name == d.from }.ifEmpty { throw SaveError(tr("That stream isn't there any more")) } else ranked(able, size).let { r -> r.filter { it.name == d.from } + r.filter { it.name != d.from } }
        var last: Throwable? = null
        for (s in order.take(6)) {
            // Another stream's pieces are of no use to this one.
            if (last != null || d.from != null && d.from != s.name && !d.only) platform.deleteTree(d.dir)
            change(d.id) { it.copy(from = s.name, quality = s.quality) }
            try {
                val want = languagesOf[store.prefs.subtitleLang].orEmpty(); val sound = store.prefs.audio?.let { languagesOf[it] }.orEmpty()
                fun of(l: String, codes: List<String>) = codes.any { l.equals(it, true) || l.startsWith("$it-", true) || l.contains(it, true) && it.length > 3 }
                val path = platform.save(s, d.dir, size, { type, l -> if (type == "AUDIO") sound.isNotEmpty() && of(l, sound) else of(l, want) || of(l, listOf("en", "english")) }) { bytes, total, part -> scope.launch { if (d(d.id)?.state == Saved2.Running) { change(d.id, false) { it.copy(bytes = bytes, total = total, part = part) }; tell() } } }
                // Its subtitles: this person's language, English, and a few others.
                val mine = got.subtitles.sortedBy { x -> if (of(x.lang, want)) 0 else if (of(x.lang, listOf("en", "english"))) 1 else 2 }.take(8)
                val texts = mine.mapIndexedNotNull { i, x -> val p = "${d.dir}/text$i"; if (platform.saveText(x, s, p)) SavedText(x.lang, p, x.kind ?: x.url.substringBefore('?').substringAfterLast('.').lowercase().takeIf { it in setOf("srt", "ass", "ssa", "vtt", "ttml") }) else null }
                val bytes = platform.treeBytes(d.dir)
                change(d.id) { it.copy(state = Saved2.Done, path = path, bytes = bytes, total = bytes, part = 1f, texts = texts, why = null, at = platform.now()) }
                tell(); store.notice = tr("{1} is downloaded", if (d.film) d.title.name else (d.title.name + "  " + place(d.season, d.number).orEmpty()).trim())
                return
            } catch (e: CancellationException) { throw e } catch (e: Throwable) { last = e; if (e is SaveError && e.full) throw e; /* The line dropped, with some of it here: the same again. */ if (e !is SaveError && (d(d.id)?.part ?: 0f) > .01f) throw e }
        }
        throw last ?: SaveError(tr("No streams found"), stale = true)
    }

    /** What plays it from here; null where it isn't (whole). */
    fun local(t: Title, data: String): Streams? {
        val d = of(t, data)?.takeIf { it.state == Saved2.Done } ?: return null
        val path = d.path?.takeIf { platform.fileThere(it) } ?: return null
        return Streams(listOf(Stream(tr("Downloaded"), "file://$path", d.quality, if (path.endsWith(".m3u8")) "M3U8" else "VIDEO", emptyMap(), false)), d.texts.filter { platform.fileThere(it.path) }.map { Subtitle(it.lang, "file://${it.path}", emptyMap(), it.kind) })
    }
    /** To play one, with the others of its title after it. */
    fun play(d: Download): Screen {
        val line = all.filter { it.title.key == d.title.key && it.state == Saved2.Done && it.dub == d.dub }.sortedWith(compareBy({ it.season ?: 1 }, { it.number ?: 0 }))
        val at = store.progress(d.title)?.takeIf { it.data == d.data }?.positionMs ?: 0
        // A chapter is read, among the title's others (asked for when it opens, as from Keep watching).
        if (d.manga) return Screen.Read(d.title, line.map { it.episode }, line.indexOfFirst { it.id == d.id }.coerceAtLeast(0), at.toInt(), partial = true)
        return Screen.Play(d.title, if (d.film) listOf(Episode(d.title.name, null, null, d.data, null, null, null)) else line.map { it.episode }, if (d.film) 0 else line.indexOfFirst { it.id == d.id }.coerceAtLeast(0), at, d.art)
    }
    /** Watched to the end, and not wanted any more. */
    fun watched(t: Title, data: String) { if (store.prefs.downloadsGo) of(t, data)?.takeIf { it.state == Saved2.Done }?.let { remove(listOf(it.id)) } }
}
