package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/*
 * Videos already on this device, in the folders they are in, played as a plain video player does (Downloads › On device).
 * Nothing of them leaves the device: their names, how far each was watched and what was chosen here are kept in a file of its own
 * ([DEVICE_FILE]), not in what syncs or is backed up, as another device hasn't the files; nor are they in Keep watching on Home,
 * For you, trackers, friends or Discord ([Title.onDevice]).
 */

/** A video here: [id] is what it is known by (its place, its name), [url] what plays, [path] its file, [dir] the folder it is in ([VideoFolder.id], or one inside it). */
@Immutable data class DeviceVideo(val id: String, val url: String, val path: String, val dir: String, val name: String, val size: Long, val at: Long, val durationMs: Long = 0)

/** A folder of videos; one the person added that isn't there now (a drive unplugged) is not [there]. [own]: added by the person, not the system's. */
@Immutable data class VideoFolder(val id: String, val name: String, val there: Boolean = true, val own: Boolean = false)

@Immutable class DeviceList(val folders: List<VideoFolder>, val videos: List<DeviceVideo>)

/** What a device can say and do about the videos on it ([Platform.deviceFiles]). */
interface DeviceFiles {
    /** The system knows of every video (Android), once it is allowed; else folders are looked through, those there from the start and those added. */
    val all: Boolean
    /** It has still to be allowed. */
    val asks: Boolean get() = false
    suspend fun allow(): Boolean = true
    /** This app's page of the system's settings, where what was refused can be allowed; false where there is none. */
    fun openSettings(): Boolean = false
    suspend fun list(): DeviceList
    /** Whether a folder can be added here (not on a TV). */
    val adds: Boolean get() = false
    /** Asks for a folder; its id, null where none was chosen. */
    fun addFolder(onAdded: (String?) -> Unit) {}
    /** Folders dropped on the window: added, the id of the first. */
    suspend fun addPaths(paths: List<String>): String? = null
    suspend fun forgetFolder(id: String) {}
    /** A picture from [v] written to [picture] (a JPEG), and how long it is; null where it can't be read. */
    suspend fun peek(v: DeviceVideo, picture: String): Long?
    /** Its file taken away; false where it couldn't be, or the person said no to the system. */
    suspend fun delete(v: DeviceVideo): Boolean
    /** What is deleted goes to the computer's bin. */
    val bins: Boolean get() = false
    /** The subtitle files beside [v]. */
    suspend fun subtitles(v: DeviceVideo): List<Subtitle> = emptyList()
}

enum class DeviceSort(val word: String) { Newest("Newest"), Name("Name"), Size("Size"), Length("Length"); val label get() = tr(word) }

@Serializable @Immutable data class DevicePlace(val ms: Long, val of: Long, val at: Long)
@Serializable @Immutable data class DeviceKept(
    /** Downloads opens on this half. */ val open: Boolean = false, val sort: DeviceSort = DeviceSort.Newest,
    /** Was asked for once, and not allowed. */ val refused: Boolean = false,
    val hidden: Set<String> = emptySet(),
    /** How far each was watched, by the profile and the video's id. */ val places: Map<String, DevicePlace> = emptyMap(),
    /** Which title the person said a video is. */ val named: Map<String, Title> = emptyMap(),
    /** How long each is, where the system doesn't say, by its picture's name. */ val lengths: Map<String, Long> = emptyMap(),
)

const val DEVICE_FILE = "device-videos.json"
private const val DEVICE_PICTURES = "device-pictures"
/** The address of a folder of the device's as a title. */
private const val DEVICE_AT = "device:"
/** A video of the person's own on this device: kept to it. */
val Title.onDevice get() = source == DIRECT && url.startsWith(DEVICE_AT)

/** What the player opens as videos; lists of pieces and disc images are for others. */
val deviceEnds = playableEnds - setOf("m3u8", "mpd", "iso")

/**
 * The videos among [files], all that is under the folder [root] (at [path]): not hidden ones, nor what is inside another app's library
 * (iMovie's, Photos'), nor in a folder hidden from galleries (.nomedia: a private space's downloads), nor the pieces of a stream kept as a list.
 */
fun videosAmong(root: String, path: String, files: List<FoundFile>, url: (String) -> String): List<DeviceVideo> {
    fun said(p: String) = p.replace('\\', '/')
    val top = said(path).trimEnd('/')
    val inside = files.mapNotNull { f -> val p = said(f.path); if (p.startsWith("$top/")) f to p.removePrefix("$top/") else null }
    val hidden = inside.filter { it.second.substringAfterLast('/') == ".nomedia" }.map { it.second.removeSuffix(".nomedia") }
    val pieces = inside.filter { it.second.endsWith(".m3u8", true) }.map { it.second.substringBeforeLast('/', "") }.toSet()
    return inside.mapNotNull { (f, rel) ->
        val end = rel.substringAfterLast('.', "").lowercase(); val folder = rel.substringBeforeLast('/', "")
        if (end !in deviceEnds || f.size <= 0 || hidden.any(rel::startsWith) || folder in pieces) return@mapNotNull null
        if (rel.split('/').any { it.startsWith('.') } || folder.split('/').any { it.substringAfterLast('.', "").lowercase() in packages }) return@mapNotNull null
        DeviceVideo("$root/$rel", url(f.path), f.path, if (folder.isEmpty()) root else "$root/$folder", rel.substringAfterLast('/'), f.size, f.at)
    }
}
private val packages = setOf("photoslibrary", "imovielibrary", "fcpbundle", "theater", "app", "tvlibrary", "musiclibrary", "aplibrary")

/** The subtitle files among [paths] that are [video]'s: of its name, whatever language follows it. */
fun subtitlesBeside(video: String, paths: List<String>, url: (String) -> String): List<Subtitle> {
    val base = video.replace('\\', '/').substringAfterLast('/').substringBeforeLast('.')
    return paths.filter { p -> val n = p.replace('\\', '/').substringAfterLast('/'); n.substringAfterLast('.', "").lowercase() in subtitleEnds && n.startsWith(base) && n.getOrNull(base.length) == '.' }
        .sorted().map { p -> Subtitle(subtitleLabel(video.replace('\\', '/'), p.replace('\\', '/')), url(p)) }
}

class DeviceVideos(private val store: Store, private val platform: Platform, private val scope: CoroutineScope) {
    /** Not in a private space: what is there is the profile's own, seen by whoever opens Downloads. */
    val files: DeviceFiles? get() = platform.deviceFiles?.takeIf { store.space == null }
    var kept by mutableStateOf(DeviceKept()); private set
    /** All there is, null until it was looked for. */
    var list by mutableStateOf<DeviceList?>(null); private set
    var looking by mutableStateOf(false); private set
    /** Whether it has still to be allowed, as it was when last asked. */
    var asks by mutableStateOf(false); private set
    /** Pictures made in this run, by name: a tile reads its own again. */
    val made = mutableStateMapOf<String, Int>()
    private val tried = mutableSetOf<String>()
    private val reading = Mutex(); private val writing = Mutex()
    var read by mutableStateOf(false); private set
    private val peeks = Semaphore(1)

    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }
    /** What was kept, read once: before the page draws which half it opens on. */
    suspend fun ready() = reading.withLock {
        if (read) return@withLock
        val got = withContext(Dispatchers.Default) { runCatching { platform.read(DEVICE_FILE)?.let { json.decodeFromString<DeviceKept>(it) } }.getOrNull() }
        if (got != null) kept = got
        read = true
    }
    private fun change(f: (DeviceKept) -> DeviceKept) {
        // Not before what is kept was read: it would take this away again.
        if (!read) { scope.launch { ready(); change(f) }; return }
        val next = f(kept); if (next == kept) return
        kept = next
        // What is newest when its turn comes is written.
        scope.launch { writing.withLock { val k = kept; withContext(Dispatchers.Default) { runCatching { platform.write(DEVICE_FILE, json.encodeToString(k)) } } } }
    }

    /** Looked for again: as the page comes up, and now and then while it is there. */
    suspend fun refresh() {
        val f = files ?: return
        ready(); asks = f.asks
        if (asks) return
        if (kept.refused) change { it.copy(refused = false) }
        if (looking) return
        looking = true
        try {
            val got = withContext(Dispatchers.Default) { f.list() }
            // Streamlah's own downloads are under Downloaded.
            val mine = store.downloads.files(); val own = platform.places().filter { !it.shared || it.path.replace('\\', '/').substringAfterLast('/') == "StreamLah" }.map { it.path.replace('\\', '/') + "/" }
            val videos = got.videos.filter { v -> v.path !in mine && own.none { v.path.replace('\\', '/').startsWith(it) } }
            val dirs = videos.mapTo(HashSet()) { it.dir }
            list = DeviceList(if (f.all) got.folders.filter { it.id in dirs } else got.folders, videos)
            sweep(got)
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { if (list == null) list = DeviceList(emptyList(), emptyList()) } finally { looking = false }
    }
    /** Pictures of videos that are gone let go; not while a folder is away. */
    private suspend fun sweep(got: DeviceList) {
        if (got.folders.any { !it.there } || got.videos.isEmpty()) return
        val dir = platform.dataPath(DEVICE_PICTURES) ?: return
        val live = got.videos.mapTo(HashSet()) { nameOf(it) }
        withContext(Dispatchers.Default) { for (p in platform.filesIn(dir)) if (p.replace('\\', '/').substringAfterLast('/').removeSuffix(".jpg") !in live) platform.delete(p) }
        if (kept.lengths.keys.any { it !in live }) change { k -> k.copy(lengths = k.lengths.filterKeys { it in live }) }
    }
    fun allow() { scope.launch { val f = files ?: return@launch; if (!f.allow()) change { it.copy(refused = true) }; refresh() } }
    /** Back from the system's settings, or allowed meanwhile. */
    fun allowedNow() = files?.asks == false

    fun open(on: Boolean) = change { it.copy(open = on) }
    fun sort(s: DeviceSort) = change { it.copy(sort = s) }
    fun hide(dir: String) = change { it.copy(hidden = it.hidden + dir) }
    fun show(dir: String) = change { it.copy(hidden = it.hidden - dir) }
    private fun hidden(dir: String) = kept.hidden.any { dir == it || dir.startsWith("$it/") && files?.all != true }

    fun videos(): List<DeviceVideo> = list?.videos.orEmpty().filter { !hidden(it.dir) }
    /** The folders to begin with: the system's each by itself, else those looked through, with all that is inside. */
    fun folders(): List<VideoFolder> = sortedFolders(list?.folders.orEmpty().filter { !hidden(it.id) && (it.own || inside(it.id).isNotEmpty()) })
    private fun sortedFolders(l: List<VideoFolder>) = l.map { it to inside(it.id) }.let { all -> when (kept.sort) {
        DeviceSort.Name -> all.sortedBy { it.first.name.lowercase() }
        DeviceSort.Size -> all.sortedByDescending { p -> p.second.sumOf { it.size } }
        DeviceSort.Length -> all.sortedByDescending { p -> p.second.sumOf(::length) }
        DeviceSort.Newest -> all.sortedByDescending { p -> p.second.maxOfOrNull { it.at } ?: 0L }
    } }.map { it.first }
    /** All in a folder, in those inside it too (where each isn't one of its own). */
    fun inside(dir: String): List<DeviceVideo> = videos().filter { it.dir == dir || files?.all != true && it.dir.startsWith("$dir/") }
    /** The folders right inside [dir] that have videos somewhere in them. */
    fun foldersIn(dir: String): List<VideoFolder> = if (files?.all == true) emptyList() else
        sortedFolders(inside(dir).filter { it.dir != dir }.map { dir + "/" + it.dir.removePrefix("$dir/").substringBefore('/') }.distinct().map { VideoFolder(it, it.substringAfterLast('/')) })
    fun videosIn(dir: String) = sorted(videos().filter { it.dir == dir })
    fun sorted(l: List<DeviceVideo>) = when (kept.sort) {
        DeviceSort.Newest -> l.sortedByDescending { it.at }
        DeviceSort.Name -> l.sortedWith { a, b -> byNumbers(shown(a), shown(b)) }
        DeviceSort.Size -> l.sortedByDescending { it.size }
        DeviceSort.Length -> l.sortedByDescending(::length)
    }
    fun find(words: String): List<DeviceVideo> {
        val all = words.lowercase().split(' ').filter { it.isNotBlank() }; if (all.isEmpty()) return emptyList()
        return sorted(videos().filter { v -> val text = (v.name + " " + (kept.named[v.id]?.name ?: "") + " " + v.dir.substringAfterLast('/')).lowercase(); all.all { it in text } })
    }

    private fun placeKey(id: String) = store.saved.profile + "|" + id
    fun place(v: DeviceVideo): DevicePlace? = kept.places[placeKey(v.id)]
    /** How much of it was seen, 0 to 1; 1 once watched. */
    fun part(v: DeviceVideo): Float = place(v)?.let { p -> if (p.of <= 0) 0f else if (finished(p.ms, p.of)) 1f else (p.ms.toFloat() / p.of).coerceIn(0f, 1f) } ?: 0f
    fun leftMs(v: DeviceVideo): Long = place(v)?.let { it.of - it.ms } ?: 0
    /** Left partway, the last one first. */
    fun going(): List<DeviceVideo> = videos().filter { v -> place(v)?.let { it.ms >= MARKED_PLACE_MIN_MS && !finished(it.ms, it.of) } == true }.sortedByDescending { place(it)?.at ?: 0 }
    fun watched(e: Episode, ms: Long, of: Long) {
        if (ms <= 0 || of <= 0 || !store.prefs.history) return
        change { k -> k.copy(places = (k.places + (placeKey(e.data) to DevicePlace(ms, of, platform.now()))).let { all -> if (all.size <= MOST) all else all.entries.sortedByDescending { it.value.at }.take(MOST).associate { it.toPair() } }) }
    }
    fun setWatched(v: DeviceVideo, on: Boolean) = change { k ->
        val of = length(v).coerceAtLeast(1); if (on) k.copy(places = k.places + (placeKey(v.id) to DevicePlace(of, of, platform.now()))) else k.copy(places = k.places - placeKey(v.id))
    }
    /** For the player's own marks of episodes ([Store.marks]). */
    fun marks(t: Title): Map<String, Float> { val dir = t.url.removePrefix(DEVICE_AT); return list?.videos.orEmpty().filter { it.dir == dir }.mapNotNull { v -> part(v).takeIf { it > 0f }?.let { episode(v).id to it } }.toMap() }

    fun shown(v: DeviceVideo) = kept.named[v.id]?.name ?: v.name
    fun title(v: DeviceVideo) = kept.named[v.id]
    fun name(v: DeviceVideo, t: Title?) = change { it.copy(named = if (t == null) it.named - v.id else it.named + (v.id to t)) }
    private fun episode(v: DeviceVideo) = Episode(kept.named[v.id]?.name ?: v.name.substringBeforeLast('.'), null, null, v.id, null, null, null)
    /** To play [v], from where it was left or its start, the others of [among] after it. */
    fun play(v: DeviceVideo, among: List<DeviceVideo> = videosIn(v.dir), start: Boolean = false): Screen.Play {
        val l = among.ifEmpty { listOf(v) }.let { if (v in it) it else listOf(v) }
        val p = place(v)?.takeIf { !start && !finished(it.ms, it.of) }
        if (start) change { it.copy(places = it.places - placeKey(v.id)) }
        val folder = folderName(v.dir)
        return Screen.Play(Title(if (l.size == 1) episode(v).name!! else folder, DEVICE_AT + v.dir, DIRECT, type = "Movie"), l.map(::episode), l.indexOf(v), p?.ms ?: 0)
    }
    fun folderName(dir: String) = list?.folders?.firstOrNull { it.id == dir }?.name ?: dir.substringAfterLast('/')
    suspend fun streams(id: String): Streams {
        val v = list?.videos?.firstOrNull { it.id == id } ?: run { refresh(); list?.videos?.firstOrNull { it.id == id } } ?: throw ServerError(tr("This video isn't on the device now"))
        return directStreams(v.url).copy(links = listOf(Stream(v.name, v.url, 0, "VIDEO", emptyMap(), false, plain = true)), subtitles = runCatching { files?.subtitles(v) }.getOrNull().orEmpty())
    }

    private fun nameOf(v: DeviceVideo) = md5(v.id + "|" + v.size + "|" + v.at).take(24)
    fun picture(v: DeviceVideo): String? = platform.dataPath(DEVICE_PICTURES)?.let { "$it/${nameOf(v)}.jpg" }
    fun pictureMade(v: DeviceVideo) = made[nameOf(v)] ?: 0
    fun length(v: DeviceVideo): Long = v.durationMs.takeIf { it > 0 } ?: kept.lengths[nameOf(v)] ?: place(v)?.of ?: 0
    /** Its picture made, one at a time, once a run: asked for by the tile that shows it. */
    suspend fun peek(v: DeviceVideo) {
        val f = files ?: return; val to = picture(v) ?: return; val n = nameOf(v)
        if (n in tried || withContext(Dispatchers.Default) { platform.fileThere(to) } && length(v) > 0) return
        peeks.withPermit {
            if (!tried.add(n)) return
            // Gone from the screen meanwhile, it is made another time.
            val ms = try { withTimeoutOrNull(20_000) { withContext(Dispatchers.Default) { f.peek(v, to) } } } catch (e: CancellationException) { tried -= n; throw e } catch (_: Throwable) { null } ?: return
            made[n] = (made[n] ?: 0) + 1
            if (ms > 0 && v.durationMs <= 0) change { it.copy(lengths = it.lengths + (n to ms)) }
        }
    }

    fun delete(v: DeviceVideo) { scope.launch {
        val f = files ?: return@launch
        val ok = try { withContext(Dispatchers.Default) { f.delete(v) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { false }
        if (!ok) { store.notice = tr("It couldn't be deleted"); return@launch }
        list = list?.let { l -> DeviceList(l.folders, l.videos.filter { it.id != v.id }) }
        change { k -> k.copy(places = k.places.filterKeys { it.substringAfter('|') != v.id }, named = k.named - v.id) }
        picture(v)?.let { runCatching { platform.delete(it) } }
        store.notice = tr("Deleted")
    } }

    fun addFolder(instead: String? = null) { files?.addFolder { id -> if (id != null) scope.launch { added(id, instead) } } }
    fun dropped(paths: List<String>) { scope.launch { files?.addPaths(paths)?.let { added(it, null) } } }
    /** [instead]: the folder it was, moved: the places in its videos go with it. */
    private suspend fun added(id: String, instead: String?) {
        ready()
        if (instead != null && instead != id) {
            fun String.moved() = if (this == instead || startsWith("$instead/")) id + removePrefix(instead) else this
            change { k -> k.copy(places = k.places.mapKeys { (key, _) -> key.substringBefore('|') + "|" + key.substringAfter('|').moved() }, named = k.named.mapKeys { it.key.moved() }) }
            files?.forgetFolder(instead)
        }
        show(id); refresh()
    }
    fun forget(id: String) { scope.launch { files?.forgetFolder(id); show(id); refresh() } }

    private companion object { const val MOST = 3000 }
}

/** Names in order as a person counts: "Part 2" before "Part 10". */
fun byNumbers(a: String, b: String): Int {
    var i = 0; var j = 0
    while (i < a.length && j < b.length) {
        if (a[i].isDigit() && b[j].isDigit()) {
            val x = a.drop(i).takeWhile { it.isDigit() }; val y = b.drop(j).takeWhile { it.isDigit() }
            val m = x.trimStart('0'); val n = y.trimStart('0')
            val c = if (m.length != n.length) m.length - n.length else m.compareTo(n)
            if (c != 0) return c
            i += x.length; j += y.length
        } else {
            val c = a[i].lowercaseChar().compareTo(b[j].lowercaseChar()); if (c != 0) return c
            i++; j++
        }
    }
    return (a.length - i) - (b.length - j)
}
