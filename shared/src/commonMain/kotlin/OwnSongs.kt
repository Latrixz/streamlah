package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

/*
 * The music already on this device, found and played in Music: the files stay where they are. Only what Streamlah hasn't got is added:
 * a song it downloaded itself, one there twice, or one in the person's playlists already is not listed again (that one plays from its
 * file here now). What there is here is told to the person's other devices, sealed, by name; a song itself goes over their Wi-Fi ([Nearby]).
 *
 * Built for tens of thousands: looked through off the screen's thread, each file's tags read once, and compared by an index, never pair by pair.
 */

/** The source of the songs on the person's own devices, as a playlist names it: the same song of the same file has the same id on each. */
const val OWN_SONGS = "device"
/** The address of the picture inside a song's file ([OwnPictures]). */
const val SONG_ART = "own:song:"
const val SONGS_FILE = "own-songs.json"
private const val SONGS_DIR = "own-songs"
private const val SLSONG = "SLSong|"

/** One audio file here. [place]: what it is known by here (its path; under an iPhone's folder, the folder's id and what follows). [dir]: the folder looked in. */
@Serializable @Immutable data class OwnSong(
    val id: String, val place: String, val dir: String, val size: Long, val at: Long, val title: String, val artist: String? = null, val album: String? = null, val ms: Long = 0,
    val art: Boolean = false, /** A ringtone, a voice message, a recording. */ val noise: Boolean = false, /** Fetched from another device, kept in the app's own folder. */ val copy: Boolean = false,
)
fun OwnSong.song() = Song(id, title, OWN_SONGS, artist = artist, album = album, art = if (art) SONG_ART + id else null, ms = ms)

/** A song another app opened with Streamlah. [path]: what plays; [place]: its file's, where it is known; [name]: the file's. */
class HandedSong(val path: String, val place: String?, val name: String, val size: Long, val tags: AudioTags, val art: ByteArray?)

/** Kept on this device alone: what was found, and what the person chose of it. */
@Serializable data class SongsKept(
    val files: List<OwnSong> = emptyList(), /** Looked for once: what is new is looked for from then on. */ val used: Boolean = false,
    /** New songs are added by themselves. */ val auto: Boolean = true, /** Folders not to look in, with all in them ([FolderRules]). */ val out: Set<String> = emptySet(),
    /** Folders to look in though one around them is turned off. */ val on: Set<String> = emptySet(), /** [out] speaks for the folders in each: before, for each alone. */ val deep: Boolean = false,
    /** Taken out of Streamlah by the person: they don't come back. */ val removed: Map<String, String> = emptyMap(),
    /** Added all the same (Add anyway), whatever they are like. */ val anyway: Set<String> = emptySet(),
    val lookedAt: Long = 0,
)

/** Why a file isn't listed as a song of its own. */
enum class SongSkip(val word: String) {
    Downloaded("Downloaded here by Streamlah"), InLists("In your playlists already"), Twice("On this device twice"), NotMusic("Not music");
    val label get() = tr(word)
}
@Immutable class Skipped(val song: OwnSong, val why: SongSkip)
/** What was found, sorted out: [added] are listed; [joined] are songs of the person's lists, by key, played from a file here. */
@Immutable class SongsSorted(val added: List<OwnSong> = emptyList(), val skipped: List<Skipped> = emptyList(), val joined: Map<String, OwnSong> = emptyMap())

/** What the system says is on this device. [tags]: where it knows them itself (Android), so the file needn't be opened. */
class SongFound(val place: String, val path: String, val dir: String, val size: Long, val at: Long, val tags: AudioTags? = null, val noise: Boolean = false)
/** [unseen]: folders that weren't looked in, as the system would have asked the person first: what was found in them before stays. */
class SongsThere(val folders: List<VideoFolder>, val files: List<SongFound>, val unseen: List<String> = emptyList())
/** What a device can say of the audio files on it ([Platform.songFiles]). */
interface SongFiles {
    /** The system knows of every song (Android); else folders are looked through. */ val all: Boolean
    /** It has still to be allowed. */ val asks: Boolean get() = false
    suspend fun allow(): Boolean = true
    fun openSettings(): Boolean = false
    val adds: Boolean get() = false
    fun addFolder(onAdded: (String?) -> Unit) {}
    suspend fun addPaths(paths: List<String>): String? = null
    suspend fun forgetFolder(id: String) {}
    suspend fun list(): SongsThere
    /** What is there without the system asking the person anything: for when they didn't ask to look. */
    suspend fun quietly(): SongsThere = list()
}

/** Another device's songs. */
@Immutable class SongsElsewhere(val device: String, val songs: List<Song>)

/** The audio files among [files], all that is under the folder [root] (at [path]): not hidden ones, nor what is inside another app's library. */
fun songsAmong(root: String, path: String, files: List<FoundFile>): List<SongFound> {
    val top = path.replace('\\', '/').trimEnd('/')
    return files.mapNotNull { f ->
        val whole = f.path.replace('\\', '/'); if (!whole.startsWith("$top/")) return@mapNotNull null
        val rel = whole.removePrefix("$top/"); val dirs = rel.split('/')
        if (f.size <= 0 || rel.substringAfterLast('.', "").lowercase() !in songEnds || dirs.any { it.startsWith('.') } || dirs.dropLast(1).any { it.substringAfterLast('.', "").lowercase() in libraries }) return@mapNotNull null
        SongFound(if (root == path) f.path else "$root/$rel", f.path, root, f.size, f.at)
    }
}
private val libraries = setOf("app", "logicx", "band", "garageband", "photoslibrary", "imovielibrary", "tvlibrary", "musiclibrary", "bundle", "component")

object SongSort {
    fun plain(x: String) = buildString(x.length) {
        // What is in brackets says how it was cut (Remastered 2011, feat. …), not which song it is.
        var deep = 0
        for (c in x) when { c == '(' || c == '[' -> deep++; c == ')' || c == ']' -> { if (deep > 0) deep-- }; deep == 0 && c.isLetterOrDigit() -> append(c.lowercaseChar()) }
    }.ifEmpty { x.lowercase().filter { it.isLetterOrDigit() } }

    /** A song's name and artist as its file's name says them: "03 - Artist - Song.mp3". */
    fun named(file: String): Pair<String, String?> {
        val n = file.replace('\\', '/').substringAfterLast('/').substringBeforeLast('.').replace('_', ' ').replace(Regex("\\s+"), " ").trim()
        val bare = n.replace(Regex("^\\d{1,3}\\s*[.\\-)]\\s*|^0\\d{1,2}\\s+(?=\\D)"), "").trim().ifEmpty { n }
        val parts = bare.split(Regex("\\s+[-–—]\\s+"), limit = 2)
        return if (parts.size == 2 && parts.all { it.isNotBlank() }) parts[1].trim() to parts[0].trim() else bare to null
    }
    private val noises = setOf("ringtones", "notifications", "alarms", "recordings", "voice recorder", "sound recordings", "call recordings", "whatsapp voice notes", "whatsapp audio", "telegram audio", "voice notes")
    /** Not music, by where it is or how short it is. */
    fun noise(path: String, ms: Long): Boolean = ms in 1 until 30_000 || path.replace('\\', '/').lowercase().split('/').dropLast(1).any { it in noises }

    /** Which copy of one song sounds best: one that lost nothing, else the one with more in each second. */
    private fun worth(s: OwnSong): Long = (if (s.place.substringAfterLast('.').lowercase() in setOf("flac", "wav")) 1_000_000_000L else 0) + if (s.ms > 0) s.size * 8 / s.ms else 0

    /** What a song is like, to find those like it at once: by its plain name, then its artist and how long it is. */
    private class Like(val artist: String, val ms: Long, val whole: String)
    private fun like(title: String, artist: String?, ms: Long) = Like(artist?.let(::plain).orEmpty(), ms, title.lowercase().filter { it.isLetterOrDigit() })
    private fun same(a: Like, b: Like): Boolean {
        val named = a.artist.isNotEmpty() && b.artist.isNotEmpty()
        if (named && a.artist != b.artist && a.artist !in b.artist && b.artist !in a.artist) return false
        // How long one is isn't known: alike only by the whole of its name.
        if (a.ms <= 0 || b.ms <= 0) return named && a.whole == b.whole
        return kotlin.math.abs(a.ms - b.ms) <= if (named) 3000 else 1000
    }

    /**
     * [files] sorted out against [lists] (the songs in the person's playlists and liked) and [own] (the files Streamlah downloaded, by path).
     * One song in another cut (live, a remix: another length) is another song. [anyway]: added whatever they are like.
     */
    fun sorted(files: List<OwnSong>, lists: List<Song>, own: Set<String>, removed: Set<String>, anyway: Set<String>, out: Set<String>, on: Set<String> = emptySet()): SongsSorted {
        val rules = FolderRules(out, on)
        val index = HashMap<String, ArrayList<Pair<Like, Song>>>()
        for (s in lists) if (s.source != OWN_SONGS && !s.live) index.getOrPut(plain(s.title)) { ArrayList(1) } += like(s.title, s.artist, s.ms) to s
        val seen = HashMap<String, ArrayList<Pair<Like, Int>>>()
        val added = ArrayList<OwnSong>(); val skipped = ArrayList<Skipped>(); val joined = HashMap<String, OwnSong>()
        // The best copy of each first, so it is the one kept.
        for (f in files.sortedByDescending(::worth)) {
            val at = if (f.copy) null else f.folder
            if (f.id in removed || at != null && rules.putOut(at)) continue
            if (f.id in anyway) { added += f; continue }
            if (at != null && !rules.looksIn(at)) continue
            if (f.noise && !(f.ms !in 1 until 30_000 && at != null && rules.wanted(at))) { skipped += Skipped(f, SongSkip.NotMusic); continue }
            if (f.place in own) { skipped += Skipped(f, SongSkip.Downloaded); continue }
            val name = plain(f.title); val l = like(f.title, f.artist, f.ms)
            val had = index[name]?.filter { same(it.first, l) }
            if (!had.isNullOrEmpty()) { var first = false; for ((_, s) in had) if (s.key !in joined) { joined[s.key] = f; first = true }; skipped += Skipped(f, if (first) SongSkip.InLists else SongSkip.Twice); continue }
            val twins = seen.getOrPut(name) { ArrayList(1) }
            if (twins.any { same(it.first, l) }) { skipped += Skipped(f, SongSkip.Twice); continue }
            twins += l to added.size; added += f
        }
        added.sortWith(compareBy({ it.title.lowercase() }, { it.artist?.lowercase().orEmpty() }))
        return SongsSorted(added, skipped, joined)
    }

    fun idOf(title: String, artist: String?, size: Long) = md5("$title|${artist.orEmpty()}|$size").take(20)

    // As sync carries them

    /** The songs of one device in a few entries, each of those whose ids begin alike: one added changes one entry, not all. */
    fun entries(device: String, songs: List<OwnSong>): Map<String, String> {
        if (songs.isEmpty()) return emptyMap()
        val wide = if (songs.size < 700) 0 else if (songs.size < 11_000) 1 else 2
        return songs.groupBy { it.id.take(wide) }.entries.associate { (k, l) -> "$SLSONG$device|$k" to JsonArray(l.sortedBy { it.id }.map { s ->
            JsonArray(listOf(s.id, s.title.take(200), s.artist?.take(200).orEmpty(), s.album?.take(200).orEmpty(), (s.ms / 1000).toString(), s.place.substringAfterLast('.', "mp3").lowercase().take(5) + if (s.art) "+" else "").map(::JsonPrimitive)) }).toString() }
    }
    /** The other devices' songs, as sync has them; the ends of their files' names by id in [ends]. */
    fun elsewhere(kits: Map<String, String>, me: String, ends: MutableMap<String, String>): List<SongsElsewhere> {
        val by = LinkedHashMap<String, ArrayList<Song>>()
        for ((k, v) in kits) {
            if (!k.startsWith(SLSONG) || v.isEmpty()) continue
            val device = k.removePrefix(SLSONG).substringBefore('|'); if (device == me) continue
            val all = runCatching { Json.parseToJsonElement(v) as JsonArray }.getOrNull() ?: continue
            for (e in all) { val x = (e as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull.orEmpty() } ?: continue
                if (x.size < 6 || !isSongId(x[0])) continue
                val end = x[5].removeSuffix("+"); if (end in songEnds) ends[x[0]] = end
                by.getOrPut(device) { ArrayList() } += Song(x[0], x[1], OWN_SONGS, artist = x[2].ifEmpty { null }, album = x[3].ifEmpty { null }, art = if (x[5].endsWith("+")) SONG_ART + x[0] else null, ms = (x[4].toLongOrNull() ?: 0) * 1000) }
        }
        return by.map { (d, l) -> SongsElsewhere(d, l.sortedWith(compareBy({ it.title.lowercase() }, { it.artist?.lowercase().orEmpty() }))) }
    }
    fun isSongId(id: String) = id.length == 20 && id.all { it in '0'..'9' || it in 'a'..'f' }
    fun ofDevice(key: String, device: String) = key.startsWith("$SLSONG$device|")
}

class OwnSongs(private val store: Store, private val platform: Platform, private val scope: CoroutineScope) {
    /** Not in a private space, nor on the televisions' app, which has no music. */
    val files: SongFiles? get() = platform.songFiles?.takeIf { store.space == null && !platform.lite }
    var kept by mutableStateOf(SongsKept()); private set
    /** Offered in Your music: it was never looked for here, and what was kept has been read. */
    val offers get() = readOnce && !kept.used && looking == null && files != null
    private var readOnce by mutableStateOf(false)
    var sorted by mutableStateOf(SongsSorted()); private set
    /** The songs listed, as Music plays them: made once for each [sorted]. */
    private var plain by mutableStateOf<List<Song>>(emptyList())
    val songs: List<Song> by derivedStateOf { store.music.asSaid(plain).let { if (it === plain) it else it.sortedWith(compareBy({ s -> s.title.lowercase() }, { s -> s.artist?.lowercase().orEmpty() })) } }
    var folders by mutableStateOf<List<VideoFolder>>(emptyList()); private set
    /** [folders] and those in them, as Find my music lists them. */
    var tree by mutableStateOf<List<FolderNode>>(emptyList()); private set
    val rules by derivedStateOf { FolderRules(kept.out, kept.on) }
    /** Looking: how many songs it has come to; null when it isn't. */
    var looking by mutableStateOf<Int?>(null); private set
    private var plainElsewhere by mutableStateOf<List<SongsElsewhere>>(emptyList())
    val elsewhere: List<SongsElsewhere> by derivedStateOf { plainElsewhere.map { x -> store.music.asSaid(x.songs).let { if (it === x.songs) x else SongsElsewhere(x.device, it) } } }
    /** Every song of another device being fetched: how many there are, of how many. */
    var getting by mutableStateOf<Pair<Int, Int>?>(null); private set
    private val ends = HashMap<String, String>()
    @kotlin.concurrent.Volatile private var byId: Map<String, OwnSong> = emptyMap()
    @kotlin.concurrent.Volatile private var paths: Map<String, String> = emptyMap()
    private var read = false
    private val reading = Mutex(); private val writing = Mutex(); private val settling = Mutex()
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private var job: Job? = null; private var getJob: Job? = null

    suspend fun ready() = reading.withLock {
        if (read) return@withLock
        val k = withContext(Dispatchers.Default) { runCatching { platform.read(SONGS_FILE)?.let { json.decodeFromString<SongsKept>(it) } }.getOrNull() }
        if (k != null) kept = if (k.deep) k else { val (out, on) = withContext(Dispatchers.Default) { FolderRules.from(k.out, k.files.map { it.folder }) }; k.copy(out = out, on = on, deep = true) }
        else kept = kept.copy(deep = true)
        read = true; readOnce = true
        settle(); heard()
    }
    private var saveWaits = false
    private fun change(f: (SongsKept) -> SongsKept) {
        val next = f(kept); if (next == kept) return
        kept = next
        if (saveWaits) return
        saveWaits = true
        // A burst of changes is one file written.
        scope.launch { delay(400); saveWaits = false; writing.withLock { val k = kept; withContext(Dispatchers.Default) { runCatching { platform.write(SONGS_FILE, json.encodeToString(k)) } } } }
    }

    /** [sorted] made anew: after a look, and as the person's lists change. */
    suspend fun settle() = settling.withLock {
        if (store.space != null) return@withLock
        val k = kept; val m = store.saved.music; val own = store.downloads.all.mapNotNullTo(HashSet()) { d -> d.path?.takeIf { d.song != null } }
        val (s, l, ids) = withContext(Dispatchers.Default) {
            val s = SongSort.sorted(k.files, (m.liked + m.lists.flatMap { it.songs }).let { l -> if (m.details.isEmpty()) l else l.map { m.detailsFor(it)?.back(it) ?: it } }, own, k.removed.keys, k.anyway, k.out, k.on)
            // Every file by its id, those listed before others like them: a playlist may name either.
            val ids = HashMap<String, OwnSong>(k.files.size * 2); for (f in k.files) ids[f.id] = f; for (f in s.added) ids[f.id] = f
            Triple(s, s.added.map { it.song() }, ids)
        }
        sorted = s; plain = l; byId = ids
        plant()
        tell(s.added)
    }
    private suspend fun plant() { val f = folders; val k = kept.files; tree = withContext(Dispatchers.Default) { folderTree(f, k) } }
    private var listsJob: Job? = null
    /** The person's playlists or liked songs changed: a moment later, once they have stopped changing. */
    fun listsChanged() { if (!read || kept.files.isEmpty()) return; listsJob?.cancel(); listsJob = scope.launch { delay(1500); settle() } }
    private suspend fun tell(added: List<OwnSong>) {
        val d = store.sync.state.device; if (!store.sync.on || d.isEmpty()) return
        val was = store.sync.state.kits.filter { (k, v) -> SongSort.ofDevice(k, d) && v.isNotEmpty() }
        val now = withContext(Dispatchers.Default) { SongSort.entries(d, added) }
        if (was != now) store.sync.friendsChanged(was, now)
    }
    suspend fun entries(): Map<String, String> { ready(); return store.sync.state.device.let { if (it.isEmpty()) emptyMap() else SongSort.entries(it, sorted.added) } }
    private var heardOf: Map<String, String> = emptyMap()
    /** What the other devices have, as sync last said. */
    suspend fun heard() {
        val d = store.sync.state.device; val now = store.sync.state.kits.filterKeys { it.startsWith(SLSONG) && !SongSort.ofDevice(it, d) }
        if (now == heardOf) return
        val e = HashMap<String, String>(); val all = withContext(Dispatchers.Default) { SongSort.elsewhere(now, d, e) }
        heardOf = now; ends.putAll(e); plainElsewhere = all
    }
    /** The other devices' songs that aren't here, each once. */
    fun notHere(): List<SongsElsewhere> { val seen = HashSet<String>(); return elsewhere.map { x -> SongsElsewhere(x.device, x.songs.filter { it.id !in byId && seen.add(it.id) }) }.filter { it.songs.isNotEmpty() } }

    // Looking

    /** Looks for music, now: every file the first time, then only what is new or changed. Stopped, it goes on from there the next time. */
    fun look(byHand: Boolean = true) {
        if (job?.isActive == true) return
        val f = files ?: return
        job = scope.launch {
            ready()
            if (f.asks) { if (!byHand || !f.allow()) return@launch }
            looking = 0
            try {
                val was = sorted.added.mapTo(HashSet()) { it.id }; val first = !kept.used
                through(f, byHand)
                change { it.copy(used = true, lookedAt = platform.now()) }
                settle()
                val new = sorted.added.count { it.id !in was }
                if (!first && !byHand && new > 0) store.notice = tr("{1} added", counted(new, "new song"))
                store.nearby.settle()
            } catch (e: CancellationException) { withContext(NonCancellable) { settle() }; throw e } catch (e: Throwable) { platform.note("Songs: ${e::class.simpleName} ${e.message}"); if (byHand) store.notice = tr("Your music couldn't be looked for") }
            finally { looking = null }
        }
    }
    fun stop() { job?.cancel() }
    private suspend fun through(f: SongFiles, byHand: Boolean) {
        val there = withContext(Dispatchers.Default) { if (byHand) f.list() else f.quietly() }
        folders = there.folders; paths = there.files.filter { it.path != it.place }.associate { it.place to it.path }
        val had = kept.files.associateBy { it.place }; val away = there.folders.filter { !it.there }.mapTo(HashSet()) { it.id }
        // The app's own folders: copies fetched from another device, counted as what they are.
        val out = ArrayList<OwnSong>(there.files.size); val left = kept.files.filter { s -> s.copy || s.dir in away || there.unseen.any { s.place.startsWith("$it/") } }
        var told = 0
        suspend fun keep(whole: Boolean) { val now = if (whole) out + left else { val have = out.mapTo(HashSet()) { it.place }; out + kept.files.filter { it.place !in have } }; change { it.copy(files = now.distinctBy { s -> s.place }) } }
        withContext(Dispatchers.Default) {
            for ((i, x) in there.files.withIndex()) {
                val same = had[x.place]?.takeIf { it.size == x.size && it.at == x.at && it.dir == x.dir }
                out += same ?: run {
                    // Others get their turn between files: nothing on the screen waits for this.
                    yield()
                    val t = x.tags ?: runCatching { platform.readingAt(x.path) { TagReader.read(it) } }.getOrNull() ?: AudioTags()
                    val (name, by) = if (t.title == null) SongSort.named(x.path) else t.title to null
                    val artist = t.artist ?: by
                    OwnSong(SongSort.idOf(name, artist, x.size), x.place, x.dir, x.size, x.at, name, artist, t.album, t.ms, t.artAt >= 0, x.noise || SongSort.noise(x.path, t.ms))
                }
                if (i - told >= 50) { told = i; withContext(Dispatchers.Main) { looking = i } }
                if (same == null && i % 1000 == 999) withContext(Dispatchers.Main) { keep(false) }
            }
        }
        keep(true)
    }
    /** As Music is opened: what is new since, where it was looked for once and may be, not more than every ten minutes; on a small TV only by hand. */
    fun seen() { scope.launch { ready(); if (kept.used && kept.auto && !(platform.isTv && platform.lowMemory) && platform.now() - kept.lookedAt > 10 * 60_000L) look(byHand = false) } }

    // Choosing

    private fun changeAndSettle(f: (SongsKept) -> SongsKept) { change(f); scope.launch { settle() } }
    fun auto(on: Boolean) = change { it.copy(auto = on) }
    /** A folder and all in it, by its [folderKey]. */
    fun lookIn(key: String, on: Boolean) = changeAndSettle { val (o, i) = FolderRules.turned(it.out, it.on, key, on); it.copy(out = o, on = i) }
    fun addAnyway(ids: Collection<String>) = changeAndSettle { it.copy(anyway = it.anyway + ids, removed = it.removed - ids.toSet()) }
    /** Out of Streamlah, its file left alone; a copy fetched from another device is deleted, being only Streamlah's. */
    fun remove(ids: Collection<String>) {
        val gone = kept.files.filter { it.copy && it.id in ids }
        changeAndSettle { k -> k.copy(removed = k.removed + ids.mapNotNull { id -> byId[id]?.takeIf { !it.copy }?.let { id to it.title } }, anyway = k.anyway - ids.toSet(), files = k.files.filter { it !in gone }) }
        if (gone.isNotEmpty()) scope.launch(Dispatchers.Default) { for (g in gone) pathIn(g)?.let { platform.delete(it) } }
    }
    fun putBack(id: String) = changeAndSettle { it.copy(removed = it.removed - id) }
    fun addFolder() { val f = files ?: return; f.addFolder { if (it != null) look() } }
    fun dropped(paths: List<String>) { val f = files ?: return; scope.launch { f.addPaths(paths); job?.join(); look() } }
    fun forgetFolder(id: String) { val f = files ?: return; scope.launch { f.forgetFolder(id); folders = folders.filter { it.id != id }; change { k -> k.copy(files = k.files.filter { it.copy || it.dir != id }, out = FolderRules.turned(k.out, k.on, folderKey(id), true).first, on = k.on - folderKey(id)) }; settle() } }

    // Playing

    /** Songs other apps opened with Streamlah, the last few, while the app runs: played as this device's own, in no list unless the person puts them in one. */
    private var opened by mutableStateOf<Map<String, Pair<OwnSong, HandedSong>>>(emptyMap())
    /** [f] as a song: the library's own where it is that file, else one for now. */
    suspend fun open(f: HandedSong): Song {
        ready()
        (kept.files.firstOrNull { f.place != null && it.place == f.place && platform.fileThere(f.place) })?.let { return store.music.asSaid(listOf(it.song())).first() }
        val (name, by) = if (f.tags.title == null) SongSort.named(f.name) else f.tags.title to null
        val artist = f.tags.artist ?: by
        val o = OwnSong(SongSort.idOf(name, artist, if (f.size > 0) f.size else f.path.hashCode().toLong()), f.path, "", f.size, 0, name, artist, f.tags.album, f.tags.ms, f.art != null)
        opened = (opened.entries.map { it.toPair() }.filter { it.first != o.id }.takeLast(7) + (o.id to (o to f))).toMap()
        return o.song()
    }
    /** Only opened with Streamlah, not one of the person's songs: it isn't kept among those heard lately. */
    fun passing(s: Song) = s.source == OWN_SONGS && s.id in opened && s.id !in byId

    private fun pathIn(s: OwnSong): String? = if (s.copy) platform.dataPath(SONGS_DIR)?.let { "$it/${s.place}" } else paths[s.place] ?: s.place
    fun pathOf(id: String): String? = byId[id]?.let(::pathIn)
    /** The file here of [s], a song of anyone's list that was found on this device; null where there is none. */
    fun fileFor(s: Song): String? = opened[s.id]?.takeIf { s.source == OWN_SONGS }?.second?.path ?: (if (s.source == OWN_SONGS) byId[s.id] else sorted.joined[s.key])?.let(::pathIn)?.takeIf { platform.fileThere(it) }
    /** Read with [sorted], so what shows it is drawn anew as songs come. */
    /** Whether its file is here, asked for each line of a list: not looked for on the disk, as [fileFor] does. */
    fun holds(s: Song) = sorted.let { if (s.source == OWN_SONGS) s.id in byId || s.id in opened else s.key in it.joined }
    fun isHere(s: Song) = sorted.let { s.source != OWN_SONGS || s.id in byId || s.id in opened }
    /** A song's own words are known: its file is here, and it isn't a copy. */
    /** Its file here, where there is one. */
    fun ofFile(s: Song): OwnSong? = sorted.let { if (s.source == OWN_SONGS) byId[s.id] else null }
    fun isFound(s: Song) = sorted.let { s.source == OWN_SONGS && s.id in byId }
    /** The folders as they are now, nothing looked for in them (Find my music opened again after a start). */
    suspend fun seeFolders() { val f = files?.takeIf { !it.asks } ?: return; val l = withContext(Dispatchers.Default) { runCatching { f.quietly() }.getOrNull() } ?: return; folders = l.folders; plant() }
    suspend fun artHere(id: String): ByteArray? = opened[id]?.second?.art ?: pathOf(id)?.let { p -> withContext(Dispatchers.Default) { runCatching { platform.readingAt(p) { TagReader.art(it) } }.getOrNull() } }
    private val noArt = HashSet<String>()
    /** The picture in a song on another device; one that can't be reached isn't asked again for each song, only once the app is opened anew. */
    suspend fun artThere(id: String): ByteArray? {
        val of = holders(id).filter { it.device + it.address !in noArt }
        return store.nearby.small(Hands.Art, id, of) ?: null.also { if (of.isNotEmpty()) withContext(Dispatchers.Main) { noArt += of.map { it.device + it.address } } }
    }
    private fun holders(id: String): List<Holder> { val on = elsewhere.filter { x -> x.songs.any { it.id == id } }.map { it.device }; return store.nearby.holders().filter { it.device in on } }
    private var foldersOpened = false
    /** Where [s] plays from: its file here, else fetched from the device it is on and kept. */
    suspend fun file(s: Song): String {
        ready()
        fileFor(s)?.let { return it }
        // An iPhone's folders are opened anew each time the app starts.
        if (!foldersOpened && byId[s.id]?.copy == false) { foldersOpened = true; files?.takeIf { !it.asks }?.let { f -> val l = withContext(Dispatchers.Default) { f.quietly() }; paths = l.files.filter { it.path != it.place }.associate { it.place to it.path }; folders = l.folders }; fileFor(s)?.let { return it } }
        return fetched(s)
    }
    private suspend fun fetched(s: Song, settles: Boolean = true): String {
        val dir = platform.dataPath(SONGS_DIR); val of = holders(s.id)
        if (dir == null || of.isEmpty() || !SongSort.isSongId(s.id)) throw MusicError(tr("This song's file isn't on this device"))
        val place = s.id + "." + (ends[s.id] ?: "mp3"); val path = "$dir/$place"
        store.nearby.fetch(Hands.Song, s.id, path, of, { tr("This song is on {1}. Open Streamlah there, on the same Wi-Fi, and try again", it) })
        val size = withContext(Dispatchers.Default) { platform.fileSize(path) }
        val o = OwnSong(s.id, place, SONGS_DIR, size, platform.now(), s.title, s.artist, s.album, s.ms, s.art != null, copy = true)
        change { k -> k.copy(files = k.files.filter { it.id != s.id || !it.copy } + o, used = true) }; if (settles) settle()
        return path
    }
    /** All of [songs] fetched, one after the other; stopped with [stopGetting], those had stay. */
    fun getAll(songs: List<Song>) {
        if (getJob?.isActive == true) return
        getJob = scope.launch {
            var failed = 0
            try { for ((i, s) in songs.withIndex()) { getting = i to songs.size; if (i % 20 == 19) settle(); if (s.id !in byId) try { fetched(s, false) } catch (e: AwayError) { store.notice = e.message; return@launch } catch (e: MusicError) { store.notice = e.message; if (++failed > 2) return@launch } } } finally { getting = null; withContext(NonCancellable) { settle(); store.nearby.settle() } }
        }
    }
    fun stopGetting() { getJob?.cancel() }
}

/** The songs on the person's own devices, as Music plays them: never listed among its sources, found by its search. */
class DeviceSound(private val store: Store) : MusicSource {
    override val id = OWN_SONGS
    override val name get() = tr("On device")
    override val playsFirst get() = 0
    override suspend fun home() = emptyList<MusicShelf>()
    override suspend fun search(query: String): MusicFound = withContext(Dispatchers.Default) {
        val words = query.lowercase().split(' ').filter { it.isNotBlank() }
        fun has(s: Song) = (s.title + " " + s.artist.orEmpty() + " " + s.album.orEmpty()).lowercase().let { t -> words.all { it in t } }
        if (words.isEmpty()) MusicFound() else MusicFound(tracks = (store.ownSongs.songs + store.ownSongs.notHere().flatMap { it.songs }).asSequence().filter(::has).take(40).toList())
    }
    override suspend fun page(item: MusicItem): MusicPage = throw MusicError(tr("Nothing found"))
    override suspend fun stream(t: Song): MusicStream = try { MusicStream(store.ownSongs.file(t)) } catch (e: Exception) {
        if (e is CancellationException) throw e
        // Its device is away: the same song from one of Music's sources, where one has it.
        store.music.web.elsewhere(t) ?: throw e
    }
}
