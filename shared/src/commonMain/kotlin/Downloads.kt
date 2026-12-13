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
    /** A song of Music's, kept to play offline. */ val song: Song? = null,
    /** Its sound, where the stream's is in a file of its own beside the picture (Bilibili's, Aniyomi's audio tracks): played with it. */ val audio: List<String> = emptyList(),
    /** The private space it was downloaded in: listed only there (its list sealed in it), its files as any other's. */ val space: String? = null,
    /** Streams that failed it, by name, not tried again (Try another stream). */ val skip: List<String> = emptyList(),
) {
    val manga get() = title.type == MangaParts.KIND
    val episode get() = Episode(name, season, number, data, null, null, dub)
    val label get() = if (film) title.name else if (title.type == MangaParts.KIND) name ?: number?.let { tr("Chapter {1}", it) } ?: tr("Chapter") else listOfNotNull(place(season, number), name?.takeIf { it.isNotBlank() && it != title.name }).joinToString("  ·  ").ifEmpty { tr("Episode") }
}
/** Where they can be kept; [shared] where other apps see them too (Android's Download folder), so each has a folder named for it. */
class KeepPlace(val path: String, val label: String, val shared: Boolean = false)
/** What a computer's folders for downloads are called. */
enum class Folder(val word: String) { Own("StreamLah's own folder"), Downloads("Download folder"), Videos("Videos folder"), Movies("Movies folder"); val label get() = tr(word) }

/** What a video's file may end in. */
internal val videoFileEnds = setOf("mp4", "mkv", "webm", "m4v", "mov", "avi", "ts", "m2ts", "flv", "wmv", "3gp", "mp3", "m4a", "flac", "ogg", "opus", "wav", "aac")
/** What a file is, by what its server says it is. */
internal fun fileEnd(type: String, url: String): String = when {
    "matroska" in type || url.substringBefore('?').endsWith(".mkv", true) -> "mkv"; "webm" in type -> "webm"
    "audio/mpeg" in type || "audio/mp3" in type -> "mp3"; "flac" in type -> "flac"; "ogg" in type -> "ogg"; "opus" in type -> "opus"; "wav" in type -> "wav"
    "audio/mp4" in type || "audio/aac" in type || "audio/x-m4a" in type -> "m4a"
    else -> "mp4"
}
/** A name a file may have on any system: no slashes, colons and the like, and not too long. Nor # or %: a player reads them out of a file:// address. */
internal fun fileName(s: String, most: Int = 120): String {
    val t = s.map { if (it < ' ' || it in "/\\:*?\"<>|#%") ' ' else it }.joinToString("").replace(Regex("\\s+"), " ").trim().trim('.').trim()
    return if (t.length <= most) t else t.take(most).trim()
}
/** The name a source gives its file: in its answer's Content-Disposition, else at the end of its (last) address; null where it gives none that is a video's. */
internal fun sourceName(url: String, disposition: String?): String? {
    val told = disposition?.let { d ->
        Regex("filename\\*\\s*=\\s*[^']*'[^']*'([^;]+)", RegexOption.IGNORE_CASE).find(d)?.groupValues?.get(1)?.trim()?.let(::unescape)
            ?: Regex("filename\\s*=\\s*\"([^\"]+)\"|filename\\s*=\\s*([^;]+)", RegexOption.IGNORE_CASE).find(d)?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2].trim() } }
    }
    val end = unescape(url.substringBefore('#').substringBefore('?').trimEnd('/').substringAfterLast('/'))
    return listOfNotNull(told, end).map { it.substringAfterLast('/').substringAfterLast('\\').trim() }.firstNotNullOfOrNull { n ->
        val ext = n.substringAfterLast('.', "").lowercase(); val stem = fileName(n.substringBeforeLast('.'))
        if (ext in videoFileEnds && stem.isNotEmpty()) "$stem.${n.substringAfterLast('.')}" else null
    }
}
/** The name a saver kept for itself, where it is still one. */
internal fun keptName(s: String?): String? = s?.trim()?.takeIf { it.isNotEmpty() && '/' !in it && '\\' !in it && it.substringAfterLast('.', "").lowercase() in videoFileEnds }
/** %20 and the like, back to what they stand for (UTF-8). */
private fun unescape(s: String): String {
    if ('%' !in s) return s
    val out = ArrayList<Byte>(); var i = 0
    while (i < s.length) {
        val hex = if (s[i] == '%' && i + 3 <= s.length) s.substring(i + 1, i + 3).takeIf { h -> h.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' } }?.toInt(16) else null
        if (hex != null) { out += hex.toByte(); i += 3 } else { out += s[i].toString().encodeToByteArray().toList(); i++ }
    }
    return out.toByteArray().decodeToString()
}
/** The file's name: the source's own, else [fallback] (the title's), with what it is ([ext]) at its end. */
internal fun videoName(source: String?, fallback: String, ext: String): String = source ?: (fileName(fallback).ifEmpty { "video" } + "." + ext)

fun sizeText(b: Long): String = when { b < 0 -> ""; b < 1_000_000 -> "${b / 1000} KB"; b < 1_000_000_000 -> "${b / 1_000_000} MB"; else -> "${b / 100_000_000 / 10.0} GB" }

class Downloads(private val store: Store, private val platform: Platform, private val scope: CoroutineScope) {
    /** Every download known now: the device's, and an open private space's. */
    private var every by mutableStateOf<List<Download>>(emptyList())
    /** The private space open now, whose downloads are those shown; null outside. */
    var inSpace by mutableStateOf<String?>(null); private set
    /** Told the space's list whenever it changes, to keep it sealed in the space. */
    var keepSpace: ((List<Download>) -> Unit)? = null
    /** Those shown here: outside a private space the device's, inside it the space's own. */
    val all get() = every.filter { it.space == inSpace }
    private val jobs = HashMap<String, Job>()
    private val json = Json { ignoreUnknownKeys = true }
    private var ready = false; private var writing = false; private var dirty = false; private var written = 0L
    val running get() = all.filter { it.state == Saved2.Running }
    val open get() = all.count { it.state != Saved2.Done }
    fun of(t: Title, data: String) = all.firstOrNull { it.data == data && it.title.key == t.key }

    /** Tests: these, as if read from disk. */
    internal fun seed(list: List<Download>) { every = list; ready = true }

    suspend fun start() {
        val text = withContext(Dispatchers.Default) { platform.read("downloads.json") }
        every = text?.let { runCatching { json.decodeFromString(ListSerializer(Download.serializer()), it) }.getOrNull() }.orEmpty().map { if (it.state == Saved2.Running) it.copy(state = Saved2.Waiting) else it }
        ready = true
        if (every.any { it.state == Saved2.Waiting }) scope.launch { delay(6000); pump() }
        // Kept before as a list of pieces: made one file, as those kept from now on are.
        val lists = all.filter { it.state == Saved2.Done && it.path?.endsWith("index.m3u8") == true }
        if (lists.isNotEmpty()) scope.launch {
            for (d in lists) {
                val p = platform.joinSaved(d.path!!, fileStem(d.title, d.season, d.number, d.name, d.film)) ?: continue
                val more = streamTexts(d.dir, p, d.texts); val bytes = platform.treeBytes(d.dir)
                change(d.id) { it.copy(path = p, texts = more + it.texts, bytes = bytes, total = bytes) }
            }
        }
    }
    private fun nameOf(path: String) = path.substringAfterLast('/').substringAfterLast('\\')
    /** Subtitles that came in a stream, made files beside [video] as it was made one file ("Name.en.vtt"); not those already [have]. */
    private suspend fun streamTexts(dir: String, video: String, have: List<SavedText>): List<SavedText> {
        val stem = nameOf(video).substringBeforeLast('.')
        return platform.filesIn(dir).map(::nameOf).filter { n -> n.startsWith("$stem.") && n.endsWith(".vtt") && have.none { nameOf(it.path) == n } }.sorted()
            .map { n -> SavedText(n.removePrefix("$stem.").removeSuffix(".vtt").replace(Regex("\\.\\d+$"), ""), "$dir/$n", "vtt") }
    }
    private fun keep(now: Boolean = true) {
        if (!ready) return
        // Progress is worth little: it is told by the files themselves.
        if (!now && platform.now() - written < 5000) return
        written = platform.now(); dirty = true
        // One writer, which goes on until what it wrote is the newest.
        if (writing) return
        writing = true
        scope.launch { try { while (dirty) { dirty = false; val list = every.filter { it.space == null }; keepSpace?.invoke(every.filter { it.space != null && it.space == inSpace }); withContext(Dispatchers.Default) { platform.write("downloads.json", json.encodeToString(ListSerializer(Download.serializer()), list)) } } } finally { writing = false } }
    }
    private fun change(id: String, now: Boolean = true, f: (Download) -> Download) { every = every.map { if (it.id == id) f(it) else it }; keep(now); pace(id) }
    /** How fast each one that runs comes now, in bytes a second, smoothed over the last several seconds; not kept. */
    private val rates = mutableStateMapOf<String, Long>()
    private val samples = HashMap<String, Pair<Long, Long>>()
    private fun pace(id: String) {
        val d = d(id); val now = platform.now()
        if (d == null || d.state != Saved2.Running) { rates.remove(id); samples.remove(id); return }
        val (at, had) = samples[id] ?: run { samples[id] = now to d.bytes; return }
        val dt = now - at
        // Gone back (another stream begun), or a long gap (a wait between tries): counted again from here.
        if (d.bytes < had || dt > 15_000) { samples[id] = now to d.bytes; rates.remove(id); return }
        if (dt < 1000) return
        val r = (d.bytes - had) * 1000 / dt
        rates[id] = rates[id]?.let { (it * .7 + r * .3).toLong() } ?: r
        samples[id] = now to d.bytes
    }
    /** How fast [d] comes, in bytes a second; 0 where it isn't running or it isn't known yet. */
    fun rate(d: Download): Long = if (d.state == Saved2.Running) rates[d.id] ?: 0 else 0
    /** About how long until [d] is in, in milliseconds; -1 where that can't be told yet. */
    fun left(d: Download): Long {
        val r = rate(d); if (r <= 0) return -1
        val rest = if (d.total > 0) d.total - d.bytes else if (d.part in .01f..<1f) (d.bytes * (1 - d.part) / d.part).toLong() else return -1
        return (rest.coerceAtLeast(0) * 1000 / r)
    }
    /** A private space opened: its downloads, from its sealed list, shown and gone on with. */
    fun enter(space: String, list: List<Download>) {
        every = every.filter { it.space == null } + list.map { (if (it.state == Saved2.Running) it.copy(state = Saved2.Waiting) else it).copy(space = space) }
        inSpace = space; pump()
    }
    /** The space locked: its downloads stop (to go on when it opens again) and go from the list; what it had, to keep sealed. */
    fun leave(): List<Download> {
        val sp = inSpace ?: return emptyList()
        val mine = every.filter { it.space == sp }
        for (d in mine) jobs.remove(d.id)?.cancel()
        every = every.filter { it.space == null }; inSpace = null; tell(); pump()
        return mine.map { if (it.state == Saved2.Running) it.copy(state = Saved2.Waiting) else it }
    }
    /** A private space's own after its folder's name where others see them ("Title [3fa2]"): never the same folder as one made
     *  outside it, or in another space, whose list can't be seen from here to tell them apart; nothing said of what it is. */
    private fun spaceMark() = inSpace?.let { " [" + sha256("streamlah-space-folder:$it").take(4) + "]" }.orEmpty()
    /** A private space's folder where others see them: marked so gallery apps (Photos, Gallery) leave it out. Its files stay as
     *  any others are, to copy and play elsewhere. */
    private fun hideFromGalleries(base: String, dir: String) {
        if (inSpace == null) return
        val top = "$base/" + dir.removePrefix("$base/").substringBefore('/')
        scope.launch { runCatching { if (!platform.fileThere("$top/.nomedia")) platform.writeBytes("$top/.nomedia", ByteArray(0)) } }
    }
    /** Downloads taken away with their space: their files too. */
    fun forget(list: List<Download>) { scope.launch { for (d in list) platform.deleteTree(d.dir) } }

    /** [size] 0 for the best there is; [from] names one stream and no other. */
    fun add(t: Title, episodes: List<Episode>, film: Boolean, art: String?, size: Int, from: String? = null) {
        val place = store.prefs.downloadPlace?.let { p -> platform.places().firstOrNull { it.path == p } } ?: platform.places().firstOrNull()
        if (place == null) { store.notice = tr("There is nowhere to keep it"); return }
        val base = place.path
        platform.mayNotify(); platform.mayKeep(place)
        val new = episodes.filter { of(t, it.data).let { d -> d == null || d.state == Saved2.Failed } }
        val kept = every.filter { d -> d.space != inSpace || new.none { it.data == d.data && d.title.key == t.key } }
        val taken = kept.map { it.dir }.toMutableSet()
        every = kept + new.map { e ->
            val id = fold(inSpace.orEmpty() + t.key + "|" + e.data)
            // Where others see them: a folder for the title, and one in it for each episode, named as people would.
            val dir = if (!place.shared) "$base/$id" else {
                val top = "$base/" + fileName(t.name, 80).ifEmpty { id } + spaceMark(); val tag = fileName(fileTag(t, e.season, e.number, e.name), 80).ifEmpty { id }
                // Never one inside another's: removing that one would take this with it.
                fun clash(a: String, b: String) = a == b || a.startsWith("$b/") || b.startsWith("$a/")
                generateSequence(1) { it + 1 }.map { n -> (if (n == 1) top else "$top ($n)").let { if (film) it else "$it/$tag" } }.first { c -> taken.none { clash(c, it) } }
            }
            taken += dir
            if (place.shared) hideFromGalleries(base, dir)
            Download(id, t, e.name, e.season, e.number, e.data, e.dub, art, dir = dir, size = size, from = from, only = from != null, at = platform.now(), film = film, space = inSpace)
        }
        keep(); pump()
        val manga = t.type == MangaParts.KIND
        store.notice = if (new.isEmpty()) tr("Already there") else if (new.size == 1) tr("Downloading {1}", if (film) t.name else (if (manga) null else place(new[0].season, new[0].number)) ?: new[0].name ?: t.name) else if (manga) tr("Downloading {1} chapters", new.size) else tr("Downloading {1} episodes", new.size)
    }
    /** What a file is named where its source gives no name: "Title S01E02 Name", or a film's title. */
    private fun fileStem(t: Title, season: Int?, number: Int?, name: String?, film: Boolean): String = if (film) t.name else listOf(t.name, fileTag(t, season, number, name)).filter { it.isNotBlank() }.joinToString(" ")
    /** An episode's part of it: "S01E02 Name"; a chapter's own name. */
    private fun fileTag(t: Title, season: Int?, number: Int?, name: String?): String {
        val own = name?.takeIf { it.isNotBlank() && it != t.name }
        if (t.type == MangaParts.KIND) return own ?: number?.toString().orEmpty()
        return listOfNotNull(number?.let { n -> (if (season != null && season > 0) "S" + season.toString().padStart(2, '0') else "") + "E" + n.toString().padStart(2, '0') }, own).joinToString(" ")
    }
    private fun fold(x: String): String { var h = 1125899906842597L; for (c in x) h = 31 * h + c.code; return h.toULong().toString(36) }
    fun pause(id: String) { jobs.remove(id)?.cancel(); change(id) { if (it.state == Saved2.Done) it else it.copy(state = Saved2.Paused) }; pump() }
    /** Over mobile data after all, for now (until the app is opened again), where Only over Wi-Fi holds them. */
    var overMobile by mutableStateOf(false); private set
    fun useMobile() { overMobile = true; for (d in all) if (d.state == Saved2.Waiting && jobs[d.id] != null) { jobs.remove(d.id)?.cancel(); change(d.id) { it.copy(why = null) } }; pump() }
    /** A failed one tried again with another stream than the one that failed it, and any before it. */
    fun another(id: String) { change(id) { d -> if (d.state != Saved2.Failed) d else d.copy(state = Saved2.Waiting, why = null, skip = (d.skip + listOfNotNull(d.from)).distinct(), from = null, only = false) }; d(id)?.let { d -> scope.launch { platform.deleteTree(d.dir); pump() } } }
    fun resume(id: String) { change(id) { if (it.state == Saved2.Done || it.state == Saved2.Running) it else it.copy(state = Saved2.Waiting, why = null) }; pump() }
    fun pauseAll() { for (d in all) if (d.state == Saved2.Running || d.state == Saved2.Waiting) { jobs.remove(d.id)?.cancel(); change(d.id) { it.copy(state = Saved2.Paused) } }; pump() }
    fun resumeAll() { every = every.map { if (it.space == inSpace && (it.state == Saved2.Paused || it.state == Saved2.Failed)) it.copy(state = Saved2.Waiting, why = null) else it }; keep(); pump() }
    fun remove(ids: Collection<String>) {
        val gone = all.filter { it.id in ids }; val running = gone.mapNotNull { jobs.remove(it.id) }
        every = every.filter { it !in gone }; keep()
        val places = platform.places().map { it.path }.toSet()
        scope.launch {
            running.forEach { it.cancelAndJoin() }
            // A title's folder in the Download folder goes with its last episode.
            for (d in gone) { platform.deleteTree(d.dir); d.dir.substringBeforeLast('/').takeIf { it !in places && places.any { p -> it.startsWith("$p/") } }?.let { platform.deleteIfEmpty(it) } }
        }
        pump()
    }

    /** Starts as many as may run at once. */
    fun pump() {
        if (!ready) return
        val most = store.prefs.downloadsAtOnce.coerceIn(1, 4)
        while (jobs.size < most) {
            val d = every.firstOrNull { it.state == Saved2.Waiting && it.id !in jobs } ?: break
            jobs[d.id] = scope.launch { try { run(d.id) } finally { if (jobs[d.id] === currentCoroutineContext()[Job]) jobs.remove(d.id); scope.launch { pump() } } }
        }
        tell()
    }
    private fun tell() {
        // The system's notification: every one going, the device's and a space's; one of a space's names no title.
        val r = every.filter { it.state == Saved2.Running }
        platform.busy(if (r.isEmpty()) null else if (r.any { it.space != null }) (if (r.size == 1) tr("Downloading") else tr("{1} downloads", r.size)) else if (r.size == 1) (if (r[0].film) r[0].title.name else r[0].title.name + "  " + (place(r[0].season, r[0].number) ?: "")) else tr("{1} downloads", r.size), (r.sumOf { it.part.toDouble() } / r.size.coerceAtLeast(1)).toFloat())
    }
    private fun d(id: String) = every.firstOrNull { it.id == id }

    private suspend fun run(id: String) {
        // Until the connection is one it may use.
        while (store.prefs.downloadWifi && platform.metered && !overMobile) { change(id, false) { it.copy(why = tr("Waiting for Wi-Fi")) }; delay(10_000) }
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
    /** Songs of Music's, each in a folder of its own, kept as their source lets them be. */
    fun addSongs(songs: List<Song>) {
        val place = store.prefs.downloadPlace?.let { p -> platform.places().firstOrNull { it.path == p } } ?: platform.places().firstOrNull()
        if (place == null) { store.notice = tr("There is nowhere to keep it"); return }
        val able = songs.filter { it.keepable && !it.live }
        if (able.isEmpty()) { store.notice = tr("Its maker doesn't let it be downloaded"); return }
        platform.mayNotify(); platform.mayKeep(place)
        val new = able.filter { s -> song(s)?.let { it.state == Saved2.Failed } ?: true }
        every = every.filter { d -> d.space != inSpace || new.none { it.key == d.song?.key } } + new.map { s ->
            val t = Title(s.album ?: s.artist ?: s.title, "music:" + (s.albumId ?: s.artistId ?: s.id), s.source, s.art, type = MUSIC)
            val id = fold(inSpace.orEmpty() + "music|" + s.key)
            val dir = if (!place.shared) "${place.path}/$id" else "${place.path}/" + fileName(s.artist ?: tr("Music"), 80).ifEmpty { id } + spaceMark() + "/" + fileName(s.title, 80).ifEmpty { id }
            if (place.shared) hideFromGalleries(place.path, dir)
            Download(id, t, s.title, null, null, s.key, null, s.art, dir = dir, at = platform.now(), song = s, space = inSpace)
        }
        keep(); pump()
        store.notice = if (new.isEmpty()) tr("Already there") else if (new.size == 1) tr("Downloading {1}", new[0].title) else tr("Downloading {1} songs", new.size) + if (able.size < songs.size) " " + tr("({1} can't be downloaded)", songs.size - able.size) else ""
    }
    fun song(s: Song) = all.firstOrNull { it.song?.key == s.key }
    /** A song's file, where it is here whole. */
    fun songFile(s: Song): String? = song(s)?.takeIf { it.state == Saved2.Done }?.path?.takeIf { platform.fileThere(it) }
    private suspend fun saveSong(d: Download) {
        val s = d.song!!
        val st = store.music.sources.of(s.source)?.keep(s) ?: throw SaveError(tr("Its maker doesn't let it be downloaded"))
        val path = platform.save(Stream(s.title, st.url, 0, "VIDEO", st.headers, false), d.dir, listOfNotNull(s.artist, s.title).joinToString(" - "), 0, { _, _ -> false }) { bytes, total, part -> scope.launch { if (d(d.id)?.state == Saved2.Running) { change(d.id, false) { it.copy(bytes = bytes, total = total, part = part) }; tell() } } }
        val bytes = platform.treeBytes(d.dir)
        change(d.id) { it.copy(state = Saved2.Done, path = path, bytes = bytes, total = bytes, part = 1f, why = null, at = platform.now()) }
        tell(); store.notice = tr("{1} is downloaded", s.title)
    }
    /** A downloaded chapter's pictures, where they are all still here. */
    fun pagesOf(t: Title, data: String): List<String>? = of(t, data)?.takeIf { it.state == Saved2.Done && it.pages.isNotEmpty() }?.pages?.takeIf { it.all(platform::fileThere) }

    private suspend fun save(d: Download) {
        if (d.manga) return saveChapter(d)
        if (d.song != null) return saveSong(d)
        val got = store.links(d.title, d.data)
        val size = if (d.size > 0) d.size else 0
        // A torrent's magnet through the debrid service, which hands back a link to download as any other.
        val able = got.links.filter { it.type != "DASH" && (if (it.torrent) store.torrents.saveable(it) else it.url.startsWith("http")) }
        if (able.isEmpty()) throw SaveError(if (got.links.isEmpty()) tr("No streams found") else if (got.links.any { it.torrent }) store.torrents.unsaveable() else tr("This source's streams can't be saved"), stale = got.links.isEmpty())
        // The one it began with, so what is there can be gone on with; then the size asked for.
        val order = if (d.only) able.filter { it.name == d.from }.ifEmpty { throw SaveError(tr("That stream isn't there any more")) } else ranked(able.filter { it.name !in d.skip }.ifEmpty { throw SaveError(tr("No other stream to try")) }, size, sound = soundsOf(store.prefs), mine = mineOf(store.prefs)).let { r -> r.filter { it.name == d.from } + r.filter { it.name != d.from } }
        var last: Throwable? = null
        for (s in order.take(6)) {
            // Another stream's pieces are of no use to this one.
            if (last != null || d.from != null && d.from != s.name && !d.only) platform.deleteTree(d.dir)
            change(d.id) { it.copy(from = s.name, quality = s.quality) }
            try {
                // A torrent: the debrid service's link to it, asked for each time (they don't last).
                val link = store.torrents.forSaving(s, d.season, d.number)
                val want = languagesOf[store.prefs.subtitleLang].orEmpty(); val sound = soundsOf(store.prefs).flatMap { languagesOf[languageOf(it) ?: it].orEmpty() }
                fun of(l: String, codes: List<String>) = codes.any { l.equals(it, true) || l.startsWith("$it-", true) || l.contains(it, true) && it.length > 3 }
                val stem = fileStem(d.title, d.season, d.number, d.name, d.film)
                // A picture without its sound (the sound in a file of its own) leaves a little of the way for that.
                val share = if (s.audio.isEmpty()) 1f else .85f
                fun told(before: Long, from: Float, of: Float) = { bytes: Long, total: Long, part: Float -> scope.launch { if (d(d.id)?.state == Saved2.Running) { change(d.id, false) { it.copy(bytes = before + bytes, total = if (total < 0) -1 else before + total, part = from + part * of) }; tell() } }; Unit }
                val path = platform.save(link, d.dir, stem, size, { type, l -> if (type == "AUDIO") sound.isNotEmpty() && of(l, sound) else of(l, want) || of(l, listOf("en", "english")) }, told(0, 0f, share))
                // Its sound, where the picture has none of its own: the person's language, else the first (the best, as sources give them), in a folder of its own,
                // as the saver goes on from what is in one; played with the picture.
                val audio = (s.audio.firstOrNull { it.lang.isNotBlank() && of(it.lang, sound) } ?: s.audio.firstOrNull())?.let { a ->
                    platform.save(Stream(s.name, a.url, 0, "VIDEO", s.headers, false), "${d.dir}/audio", "$stem audio", 0, { _, _ -> false }, told(platform.treeBytes(d.dir), share, 1 - share))
                }
                // Its subtitles: this person's language, English, and a few others; in each, those made for this stream first.
                val mine = forStream(got.subtitles, s).sortedBy { x -> if (of(x.lang, want)) 0 else if (of(x.lang, listOf("en", "english"))) 1 else 2 }.take(8)
                // Named as the video is, so other players find them beside it.
                val video = path.substringAfterLast('/').substringBeforeLast('.').takeIf { !path.endsWith(".m3u8") } ?: fileName(stem).ifEmpty { "video" }
                val inside = if (path.endsWith(".m3u8")) emptyList() else streamTexts(d.dir, path, emptyList())
                val texts = inside + mine.mapIndexedNotNull { i, x ->
                    val kind = x.kind ?: x.url.substringBefore('?').substringAfterLast('.').lowercase().takeIf { it in setOf("srt", "ass", "ssa", "vtt", "ttml") }
                    val p = "${d.dir}/$video.$i.${fileName(x.lang, 24).ifEmpty { "text" }}" + (kind?.let { ".$it" } ?: "")
                    if (platform.saveText(x, link, p)) SavedText(x.lang, p, kind) else null
                }
                val bytes = platform.treeBytes(d.dir) + (if (audio != null) platform.treeBytes("${d.dir}/audio") else 0)
                change(d.id) { it.copy(state = Saved2.Done, path = path, bytes = bytes, total = bytes, part = 1f, texts = texts, why = null, at = platform.now(), audio = listOfNotNull(audio)) }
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
        // Its sound in a file of its own: where that is gone, the picture alone would play mute.
        if (d.audio.any { !platform.fileThere(it) }) return null
        return Streams(listOf(Stream(tr("Downloaded"), "file://$path", d.quality, if (path.endsWith(".m3u8")) "M3U8" else "VIDEO", emptyMap(), false, audio = d.audio.map { AudioFile("", "file://$it") })), d.texts.filter { platform.fileThere(it.path) }.map { Subtitle(it.lang, "file://${it.path}", emptyMap(), it.kind) })
    }
    /** To play one, with the others of its title after it; null where it plays here (a song, in Music's player). */
    fun play(d: Download): Screen? {
        d.song?.let { s -> val songs = all.filter { it.title.key == d.title.key && it.state == Saved2.Done }.mapNotNull { it.song }; store.music.player.play(songs, songs.indexOfFirst { it.key == s.key }.coerceAtLeast(0)); store.music.player.open = true; return null }
        val line = all.filter { it.title.key == d.title.key && it.state == Saved2.Done && it.dub == d.dub }.sortedWith(compareBy({ it.season ?: 1 }, { it.number ?: 0 }))
        val left = store.progress(d.title)?.takeIf { it.data == d.data }; val at = left?.positionMs ?: 0
        // A chapter is read, among the title's others (asked for when it opens, as from Keep watching).
        if (d.manga) return Screen.Read(d.title, line.map { it.episode }, line.indexOfFirst { it.id == d.id }.coerceAtLeast(0), at.toInt(), partial = true, startWithin = left?.within ?: 0f)
        return Screen.Play(d.title, if (d.film) listOf(Episode(d.title.name, null, null, d.data, null, null, null)) else line.map { it.episode }, if (d.film) 0 else line.indexOfFirst { it.id == d.id }.coerceAtLeast(0), at, d.art)
    }
    /** Watched to the end, and not wanted any more. */
    /** [data] of [t] watched to its end: taken away where the person wants it so, and the next few of [after] downloaded where it was and they want that. */
    fun watched(t: Title, data: String, after: List<Episode> = emptyList()) {
        val had = of(t, data)
        if (store.prefs.downloadsGo) had?.takeIf { it.state == Saved2.Done }?.let { remove(listOf(it.id)) }
        // Kept ahead: the next ones that aren't here yet, at the size it was asked at.
        val ahead = store.prefs.downloadsAhead
        if (ahead <= 0 || had == null || had.film || had.manga || had.song != null) return
        val next = after.take(ahead).filter { of(t, it.data) == null }
        if (next.isNotEmpty()) add(t, next, false, had.art, had.size)
    }
}
