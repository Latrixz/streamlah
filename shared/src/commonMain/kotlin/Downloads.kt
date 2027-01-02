package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

enum class Saved2 { Waiting, Running, Paused, Failed, Done }
/** A subtitle kept with a download: its language, its file and its form; where it came from ([from]: the source's or a service's name), and what it was translated from ([of], a language) [by] which translator. */
@Serializable @Immutable data class SavedText(val lang: String, val path: String, val kind: String? = null, val from: String? = null, val of: String? = null, val by: String? = null, /** Where it was fetched from: the source's are told apart by it. */ val url: String? = null, /** Copied out of the video file, to translate from. */ val inside: Boolean = false)
/** An episode or film kept on this device, or on its way. */
@Serializable @Immutable data class Download(
    val id: String, val title: Title, val name: String?, val season: Int?, val number: Int?, val data: String, val dub: String? = null, val art: String? = null,
    val state: Saved2 = Saved2.Waiting, val dir: String = "", val path: String? = null, val size: Int = 0, /** The stream's name. */ val from: String? = null, val only: Boolean = false, val quality: Int = 0,
    val bytes: Long = 0, val total: Long = -1, val part: Float = 0f, val texts: List<SavedText> = emptyList(), val why: String? = null, val at: Long = 0, val film: Boolean = false,
    /** A manga chapter's pictures, in order. */ val pages: List<String> = emptyList(),
    /** A song of Music's, kept to play offline. */ val song: Song? = null,
    /** Its sound, where the stream's is in a file of its own beside the picture (Bilibili's, Aniyomi's audio tracks): played with it. */ val audio: List<String> = emptyList(),
    /** What each of [audio] is in, as its source says it; blank where it doesn't. */ val audioLangs: List<String> = emptyList(),
    /** The languages of the sound to keep (see [downloadSounds]); null: as that says when it begins. */ val sounds: List<String>? = null,
    /** The private space it was downloaded in: listed only there (its list sealed in it), its files as any other's. */ val space: String? = null,
    /** Streams that failed it, by name, not tried again (Try another stream). */ val skip: List<String> = emptyList(),
    /** The subtitles' languages to keep, as [languagesOf] names them (empty: none); null: as [Prefs.downloadSubs] says when it begins. */ val langs: List<String>? = null,
    /** A language of [langs] found nowhere is translated from one that is. */ val translate: Boolean = false,
    /** The languages of the subtitles inside its video file (a Matroska one's tracks); null where it isn't looked at yet. */ val inside: List<String>? = null,
    /** Of its source's files of one quality, the largest rather than the smallest. */ val larger: Boolean = false,
    /** The language its subtitles are translated from, where it has it; null: English, else the first ([translateBase]). */ val translateFrom: String? = null,
    /** Languages of [langs] found nowhere, nor translated. */ val missing: List<String> = emptyList(),
    /** Its files lie in its title's folder with the other episodes' (where others see them), [dir] the folder it was downloaded in, gone since. */ val loose: Boolean = false,
    /** A manga's or a novel's chapter: translated into this language once it is here ([Downloads.translateKept]), as its reader would. */ val readIn: String? = null,
    /** A song fetched by itself, as one of the person's other devices has it ([MusicStore.fetchWanted]): said in a card a moment, then a ring, never in the bar. */ val quiet: Boolean = false,
    /** The language it is translated into, once that is done; [unsaid] of its pages (a novel's chapter: 1) couldn't be. */ val saidIn: String? = null, val unsaid: Int = 0,
    /** How far its translation is: [turned] of [toTurn] pages (a novel's chapter: 0 of 1). */ val turned: Int = 0, val toTurn: Int = 0,
    /** A chapter to be made a file of its own ([path] a CBZ), or put in its novel's book ([path] the EPUB): done when it can be ([Downloads.pack]). */ val pack: Boolean = false,
    /** Which chapter of its novel's book it is ([Bound.id]), [path] the book. */ val inBook: String? = null,
    /** Found in the folder rather than downloaded under this list ([Downloads.find]): never moved nor renamed, and its title may be chosen again. */ val found: Boolean = false,
    /** A novel's chapter kept as sound, and who says it ([Downloads.addSpoken]); [title] is then its book ([spokenOf]). */ val spoken: SpokenBy? = null,
) {
    val manga get() = title.type == MangaParts.KIND
    val novel get() = title.type == NovelParts.KIND
    /** A manga's or a novel's chapter: read, not played. */
    val reading get() = title.read
    /** Here, and being translated (or to be, once the app opens again). */
    val translating get() = state == Saved2.Done && readIn != null && saidIn == null
    /** A chapter in a file any app reads: its own CBZ, or its novel's EPUB. */
    val packed get() = reading && path != null && !path.endsWith(".html")
    val episode get() = Episode(name, season, number, data, null, null, dub)
    val label get() = if (film) title.name else if (spoken != null) name ?: tr("Chapter") else if (title.read) name ?: number?.let { tr("Chapter {1}", it) } ?: tr("Chapter") else listOfNotNull(place(season, number), name?.takeIf { it.isNotBlank() && it != title.name }).joinToString("  ·  ").ifEmpty { tr("Episode") }
}
/** Where they can be kept; [shared] where other apps see them too (Android's Download folder): a private space's folders there are hidden from galleries. */
/** Where files of one kind are kept and chosen ([Platform.pickText]): remembered by [name] on this device, [first] the folder (a path) to open before anything is. */
class FilePlace(val name: String, val first: String? = null)
class KeepPlace(val path: String, val label: String, val shared: Boolean = false)
/** These and the folders the person chose ([paths]) on Android, whose storage takes a name in any case: one that is among these already (Download/StreamLah chosen by hand) isn't a second place. */
fun List<KeepPlace>.withChosen(paths: List<String>): List<KeepPlace> = this + paths.filter { p -> none { it.at(p) } }.map { p -> KeepPlace(p, p.trimEnd('/').substringAfterLast('/').ifEmpty { p }, shared = true) }
/** Whether it is the folder [path], as Android's storage sees it. */
fun KeepPlace.at(path: String) = this.path.trimEnd('/').equals(path.trimEnd('/'), ignoreCase = true)
/** What a computer's folders for downloads are called. */
enum class Folder(val word: String) { Own("Streamlah's own folder"), Downloads("Download folder"), Videos("Videos folder"), Movies("Movies folder"); val label get() = tr(word) }

/**
 * The folder of its kind a title's downloads go in, inside the place they are kept (issue 39): Anime, Shows, Shorts (short dramas),
 * Movies, Manga, Novels, Music, Audiobooks. In English whatever the app's language, so a folder stays one as the language changes, and media servers
 * (Plex, Jellyfin, Kodi) read Movies and Shows as they are.
 */
internal fun kindFolder(t: Title, film: Boolean, anime: Boolean = false, book: Boolean = false, song: Boolean = false, shorts: Boolean = false): String = when {
    song || t.type == MUSIC -> "Music"
    t.type == MangaParts.KIND -> "Manga"
    t.type == NovelParts.KIND -> "Novels"
    anime || t.type in setOf("Anime", "AnimeMovie", "OVA") -> "Anime"
    book -> "Audiobooks"
    shorts || t.type == SHORTS_KIND -> "Shorts"
    film || t.type == "Movie" -> "Movies"
    else -> "Shows"
}
internal val kindFolders = setOf("Anime", "Shows", "Shorts", "Movies", "Manga", "Novels", "Music", "Audiobooks")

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

/** The languages a download keeps subtitles in: as chosen, else the person's own and English. */
fun downloadLangs(p: Prefs): List<String> = p.downloadSubs ?: listOfNotNull(spokenIn(p.subtitleLang), "English").distinct()

/** The languages of the sound a download keeps where nothing else is chosen for it: as last chosen ([Turning.downloadSounds]), else those the person listens in; empty: the video's main one. */
fun downloadSounds(p: Prefs): List<String> = p.turning.downloadSounds ?: soundsOf(p).mapNotNull(::languageOf).distinct()
/** Whether a sound said to be [said] is one of [sounds] ([downloadSounds]). */
fun wantsSound(sounds: List<String>, said: String): Boolean = ALL_SOUNDS in sounds || said.isNotBlank() && sounds.any { l ->
    saysLanguage(said, l) || languagesOf[l].orEmpty().any { said.equals(it, true) || said.startsWith("$it-", true) || said.contains(it, true) && it.length > 3 } }
/** Which of a stream's sounds in files of their own are kept: one in each language of [sounds], in that order, else the first (the best, as sources give them). */
internal fun soundsKept(all: List<AudioFile>, sounds: List<String>): List<AudioFile> =
    (if (ALL_SOUNDS in sounds) all.distinctBy { spokenIn(it.lang) ?: it.lang.lowercase() } else sounds.mapNotNull { l -> all.firstOrNull { wantsSound(listOf(l), it.lang) } }.distinct()).ifEmpty { all.take(1) }

/** The language [said] is, as [languagesOf] names it ("eng", "English 2", "Indonesia", "pt-BR", "Bahasa Melayu"); null for one it doesn't know ("Default"). */
fun spokenIn(said: String): String? {
    val s = plainTongue(said).trim()
    if (s.isEmpty()) return null
    // The longest name it begins with: "Malayalam" isn't Malay.
    languagesOf.keys.filter { s.startsWith(it.lowercase()) }.maxByOrNull { it.length }?.let { return it }
    val first = s.split(Regex("[^\\p{L}]+")).firstOrNull { it.isNotEmpty() }.orEmpty()
    return tongueWords.entries.firstOrNull { (name, codes) -> codes.any { c -> c == s || s.startsWith("$c-") || s.startsWith("${c}_") || c.length >= 3 && c == first || c.length > 3 && c in s } }?.key
        ?: languagesOf.keys.firstOrNull { first.length >= 4 && it.lowercase().startsWith(first) }
}

/** Whether a subtitle said to be [said] is in [lang]. */
fun saysLanguage(said: String, lang: String) = said.equals(lang, true) || spokenIn(said) == lang

/** [lang] as the translator takes it ("Malay" is "ms"); null for one it can't translate into. */
/** Which of [has] (languages, as [languagesOf] names them) subtitles are translated from: [want] where it is there, else English, else the first; null for none. */
fun translateBase(has: List<String>, want: String?): String? = has.firstOrNull { it == want } ?: has.firstOrNull { it == "English" } ?: has.minOrNull()
fun translateCode(lang: String): String? = languagesOf[lang]?.firstNotNullOfOrNull { c -> translateLanguages.keys.firstOrNull { it.equals(c, true) || it.startsWith("$c-", true) } }

/** A subtitle file's words: UTF-8, else each byte a letter (an old Western one). */
internal fun subtitleTextOf(bytes: ByteArray): String {
    val b = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) bytes.copyOfRange(3, bytes.size) else bytes
    return try { b.decodeToString(throwOnInvalidSequence = true) } catch (_: Exception) { CharArray(b.size) { (b[it].toInt() and 0xff).toChar() }.concatToString() }
}

/** A file's place from its address ("file:///…", "file:/…"). */
internal fun localPath(url: String) = unescape(url.removePrefix("file://").removePrefix("file:"))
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

/** Downloads being moved to another place: [done] of [titles] titles, [part] of all their bytes. */
@Immutable data class Moving(val done: Int, val titles: Int, val part: Float)

/** A novel's chapters go in its book when this many wait, though more are coming; and at most so many at once, held in memory. */
private const val BIND_AT = 25; private const val BIND_MOST = 100

class Downloads(private val store: Store, private val platform: Platform, private val scope: CoroutineScope) {
    /** Every download known now: the device's, and an open private space's. */
    private var every by mutableStateOf<List<Download>>(emptyList())
    /** The private space open now, whose downloads are those shown; null outside. */
    var inSpace by mutableStateOf<String?>(null); private set
    /** Told the space's list whenever it changes, to keep it sealed in the space. */
    var keepSpace: ((List<Download>) -> Unit)? = null
    /** Those shown here: outside a private space the device's, inside it the space's own. */
    /** The files of every download, whatever its state: for what else is in the folders to be told from them. */
    fun files(): Set<String> = every.mapNotNullTo(HashSet()) { it.path }
    val all get() = every.filter { it.space == inSpace }
    private val jobs = HashMap<String, Job>()
    private val json = Json { ignoreUnknownKeys = true }
    /** Read from the device: before it, nothing is known to be here. */
    var ready = false; private set
    private var writing = false; private var dirty = false; private var written = 0L
    val running get() = all.filter { it.state == Saved2.Running }
    val open get() = all.count { it.state != Saved2.Done }
    fun of(t: Title, data: String) = all.firstOrNull { it.data == data && it.title.key == t.key }
        // One found in the folder, played before its title or its source's own episode was known: by its file.
        ?: if (data.startsWith("file://")) all.firstOrNull { it.found && (it.path ?: it.dir) + (it.inBook?.let { b -> "#$b" } ?: "") == data.removePrefix("file://") } else null

    /** Tests: these, as if read from disk. */
    internal fun seed(list: List<Download>) { every = list; ready = true }

    suspend fun start() {
        // One entry that can't be read leaves the others; the list lost, its last good copy ([keepLast]).
        val (read, how) = withContext(Dispatchers.Default) { platform.readKept(DOWNS_FILE, DOWNS_LAST, mend = ::mendList) { json.decodeFromString(ListSerializer(Download.serializer()), it) } }
        every = read.orEmpty().map { inFolder(if (it.state == Saved2.Running) it.copy(state = Saved2.Waiting) else it) }
        ready = true
        runCatching { store.music.nameYouTube() }
        // The app closed as a book was written anew: the one it had is back.
        for (p in every.filter { it.packed }.mapNotNull { it.path }.distinct()) swapMended(platform, p)
        // Their files gone (a phone wiped and its apps' data put back, files deleted in another app): they go from the list.
        val gone = withContext(Dispatchers.Default) { lost(every.filter { it.space == null }) }
        if (gone.isNotEmpty() || read != null && how != ReadAs.Well) { every = every.filter { it.id !in gone }; keep() }
        if (every.any { it.state == Saved2.Waiting }) scope.launch { delay(6000); pump() }
        // Downloaded, and not made files of yet (the app closed, or they were being read).
        else if (every.any { it.pack }) scope.launch { delay(6000); pack() }
        // Being translated as the app closed: on from where it was (pages translated are kept beside them).
        if (all.any { it.translating }) scope.launch { delay(8000); all.filter { it.translating }.forEach { translateKept(it.id) } }
        // Kept before the subtitles inside a video were looked at: looked at now, once.
        val unread = all.filter { it.state == Saved2.Done && !it.reading && it.song == null && it.inside == null && it.path != null }
        if (unread.isNotEmpty()) scope.launch { for (d in unread) { val within = videoTexts(d.path!!); change(d.id, false) { it.copy(inside = within) } } }
        // Kept before as a list of pieces: made one file, as those kept from now on are.
        val lists = all.filter { it.state == Saved2.Done && it.path?.endsWith("index.m3u8") == true }
        scope.launch {
            for (d in lists) {
                val p = platform.joinSaved(d.path!!, fileStem(d.title, d.season, d.number, d.name, d.film)) ?: continue
                val more = streamTexts(d.dir, p, d.texts); val bytes = platform.treeBytes(d.dir)
                change(d.id) { it.copy(path = p, texts = more + it.texts, bytes = bytes, total = bytes) }
            }
            settle()
        }
    }
    private fun mendList(text: String): List<Download>? = (json.parseToJsonElement(text) as? kotlinx.serialization.json.JsonArray)?.mapNotNull { runCatching { json.decodeFromJsonElement(Download.serializer(), it) }.getOrNull() }?.ifEmpty { null }
    private var lastKept: List<Download>? = null
    /** The list kept a second time, as [Store.keepLast] keeps what is saved: a private space's never in it. */
    suspend fun keepLast() {
        if (!ready) return
        val list = every.filter { it.space == null }
        if (list == lastKept) return
        withContext(Dispatchers.Default) { platform.write(DOWNS_LAST, json.encodeToString(ListSerializer(Download.serializer()), list)) }; lastKept = list
    }

    /** Looking through the folders now ([find]). */
    var finding by mutableStateOf(false); private set
    private var finder: Job? = null
    /** [quiet]: a folder was chosen, nothing asked for: only what is found is said, and Android's question isn't put. */
    fun findMine(quiet: Boolean = false) {
        // Half moved, one would be found in its old place and its new one.
        if (moving != null) { if (!quiet) store.notice = tr("Moving downloads"); return }
        if (!finding && ready) { finding = true; finder = scope.launch { try { find(quiet)?.let { store.notice = it } } catch (e: CancellationException) { throw e } catch (_: Throwable) { if (!quiet) store.notice = tr("The folder couldn't be read") } finally { finding = false } } }
    }
    /**
     * The films, episodes, chapters and songs in the folders of downloads that aren't in the list, put in it (Discord: jeckson, whose list was empty with every
     * file still there): what is in the list, whatever its state, stays as it is, and no file is moved, renamed or written. Each title
     * is the person's own where they have one of that name (its pictures, its source), else TMDB's or AniList's where one is surely it, else
     * its folder's name until they say which it is ([retitle]). What came of it, to say; null where it was [quiet] and there were none.
     */
    internal suspend fun find(quiet: Boolean = false): String? {
        var got = unlisted()
        // Nothing this app may see: the ones from before it was installed again are another's to the system, until the person lets it see them.
        if (got.isEmpty() && !quiet && platform.asksToFind) { if (!platform.mayFind()) return tr("Let Streamlah see videos, to find those from before it was installed again"); got = unlisted() }
        val sp = inSpace; var titles = 0; var unknown = 0
        val mine = (all.map { it.title } + store.own()).filter { !it.read && it.type != MUSIC && it.type != "Live" && it.source != DIRECT }.distinctBy { it.key }
        val read = (all.map { it.title } + store.own()).filter { it.read && it.source != DIRECT }.distinctBy { it.key }
        fun named(f: FoundTitle) = if (f.kind == "Manga" || f.kind == "Novels") read.firstOrNull { namesFolder(it.name, f.name) && it.type == kindOfReading(f) } else mine.filter { namesFolder(it.name, f.name) && store.books.isBook(it) == (f.kind == BOOKS) }.let { l -> l.firstOrNull { it.isFilm == f.film } ?: l.firstOrNull() }
        // The person's own first, at once; then those to ask about, one after the other.
        for (f in got.sortedBy { named(it) == null }) {
            if (f.kind == "Music") { if (listSongs(f, sp)) titles++; continue }
            val sure = named(f) ?: if (sp == null && f.kind != BOOKS && store.prefs.matchNames) withTimeoutOrNull(20_000) { store.explore.surely(f) } else null
            // The space locked, or another opened, meanwhile.
            if (inSpace != sp) return tr("The folder couldn't be read")
            if (list(sure ?: plain(f), f, sp)) { titles++; if (sure == null) unknown++ }
        }
        return if (titles == 0) tr("No other downloads were found").takeIf { !quiet } else tr("Back in Downloads: {1}", counted(titles, "title")) + if (unknown == 0) "" else ". " + tr("Hold one without a picture to say which title it is")
    }
    private fun at(path: String) = platform.pathNow(path).replace('\\', '/')
    /** What lies in the folders and isn't in the list. */
    private suspend fun unlisted(): List<FoundTitle> {
        val places = platform.places().distinctBy { it.path }; val mark = spaceMark().trim().ifEmpty { null }
        val got = places.flatMap { place ->
            val p = place.path
            val inner = places.map { at(it.path).trimEnd('/') + "/" }.filter { it != at(p).trimEnd('/') + "/" && it.startsWith(at(p).trimEnd('/') + "/") }
            val files = platform.filesUnder(p).filter { f -> inner.none { at(f.path).startsWith(it) } }
            // A folder the person chose on a computer may hold films of their own: there, only what is named as this app names it.
            withContext(Dispatchers.Default) { foundIn(p, files, mark, strict = place.shared && nameOf(p.trimEnd('/', '\\')) != "StreamLah") }
        }
        val files = every.filter { it.inBook == null }.mapNotNull { it.path }.mapTo(HashSet(), ::at)
        val bound = every.filter { it.inBook != null && it.path != null }.mapTo(HashSet()) { at(it.path!!) + "#" + it.inBook }
        // A folder of the person's own: only comics that say they were downloaded here.
        val own = places.filter { it.shared && nameOf(it.path.trimEnd('/', '\\')) != "StreamLah" }.map { at(it.path).trimEnd('/') + "/" }
        suspend fun opened(f: FoundTitle, v: FoundVideo): List<FoundVideo> = when {
            !v.packed -> listOf(v)
            f.kind == "Novels" -> boundIn(platform, v.path).orEmpty().filter { at(v.path) + "#" + it.id !in bound }.map { b -> FoundVideo(v.path, null, b.number, b.name, b.bytes, b.at, emptyList(), emptyList(), packed = true, inBook = b.id) }
            own.any { at(v.path).startsWith(it) } && platform.readingAt(v.path) { r -> runCatching { BookZip(r).read("ComicInfo.xml")?.decodeToString() }.getOrNull() }?.contains(COMIC_MARK) != true -> emptyList()
            else -> listOf(v)
        }
        // One on its way, or kept as pieces: all in its folder is its own.
        val dirs = every.filter { !it.loose && it.dir.isNotEmpty() }.map { at(it.dir).trimEnd('/') + "/" }
        return got.mapNotNull { f ->
            val new = f.videos.filter { v -> at(v.path).let { p -> p !in files && dirs.none { p.startsWith(it) } } }.flatMap { opened(f, it) }
            // Not where manga can't be read (Android 6 and 7).
            if (new.isEmpty() || f.kind == "Manga" && !platform.reads) null else FoundTitle(f.name, f.year, f.kind, f.film, new)
        }
    }
    /** A title known by its folder alone: it plays, and may be said to be another. */
    /** An audiobook found in its kind's folder, known by its folder alone: heard as one, though no source says it is ([BookPlayer.isBook]). */
    fun foundBook(t: Title) = t.source == DIRECT && t.url.startsWith("file://") && "/$BOOKS/" in t.url.replace('\\', '/') && foundOf(t)
    private fun plain(f: FoundTitle) = if (f.kind == "Manga" || f.kind == "Novels") Title(f.name, "file://" + f.videos[0].let { if (it.packed) it.dir else it.dir.substringBeforeLast('/') }, DIRECT, type = kindOfReading(f)) else Title(f.name, "file://" + f.videos[0].path, DIRECT, type = if (f.kind == "Anime") (if (f.film) "AnimeMovie" else "Anime") else if (f.film) "Movie" else if (f.kind == "Shorts") SHORTS_KIND else "TvSeries", year = f.year)
    private fun kindOfReading(f: FoundTitle) = if (f.kind == "Novels") NovelParts.KIND else MangaParts.KIND
    /** The songs of an artist's folder added to the list, each the person's own of that name where one of their lists has it (its picture, its source), else by its folders' names. Whether any was. */
    private fun listSongs(f: FoundTitle, sp: String?): Boolean {
        val m = store.music.saved; val known = m.liked + m.lists.flatMap { it.songs } + m.recent
        val nobody = fileName(tr("Music"), 80)
        val new = f.videos.map { v ->
            val s = known.firstOrNull { fileName(it.artist ?: tr("Music"), 80) == f.name && fileName(it.title, 80) == v.name } ?: Song("found/${f.name}/${nameOf(v.dir)}", v.name!!, DIRECT, f.name.takeIf { it != nobody })
            Download(fold(sp.orEmpty() + "found|" + v.path), musicFolder(s), s.title, null, null, s.key, null, s.art, state = Saved2.Done, dir = v.dir, path = v.path, bytes = v.size, total = v.size, part = 1f, at = v.at, song = s, space = sp, found = true)
        }.distinctBy { it.song!!.key }.filter { n -> every.none { it.id == n.id || it.path == n.path || it.space == sp && it.song?.key == n.song!!.key } }
        if (new.isEmpty()) return false
        every = every + new; keep()
        return true
    }
    /** [f]'s videos added to the list as [t]'s, but those of an episode it has already. Whether any was. */
    private fun list(t: Title, f: FoundTitle, sp: String?): Boolean {
        val had = every.filter { it.title.key == t.key && it.space == sp && it.state == Saved2.Done }
        // A chapter by its folder's name: two may share a number (44 and 44.5, two groups').
        val reads = f.kind == "Manga" || f.kind == "Novels"
        val new = f.videos.filter { v -> had.none { d -> if (reads) fileName(fileTag(d.title, d.season, d.number, d.name), 80) == fileName(v.name.orEmpty(), 80) else if (f.film) d.film else v.number != null && d.number == v.number && (d.season ?: 1) == (v.season ?: 1) } }.map { v ->
            val id = fold(sp.orEmpty() + "found|" + v.path + (v.inBook?.let { "#$it" } ?: ""))
            // In its title's own folder: a folder for it alone is only named, never the title's, which goes with what is taken away.
            if (v.packed) return@map Download(id, t, v.name, null, v.number, "file://" + v.path + (v.inBook?.let { "#$it" } ?: ""), state = Saved2.Done, dir = v.dir + "/.found-$id", path = v.path,
                bytes = v.size, total = v.size, part = 1f, at = v.at, space = sp, found = true, inBook = v.inBook)
            if (reads) return@map Download(id, t, v.name, null, v.number, "file://" + if (v.pages.isEmpty()) v.path else v.dir, state = Saved2.Done, dir = v.dir, path = v.path.takeIf { v.pages.isEmpty() },
                bytes = v.size, total = v.size, part = 1f, at = v.at, pages = v.pages, space = sp, found = true)
            Download(id, t, v.name, v.season, v.number, "file://" + v.path, state = Saved2.Done, dir = v.path.replace('\\', '/').substringBeforeLast('/') + "/.found-$id", path = v.path,
                quality = Regex("(?<![0-9])(\\d{3,4})p(?![a-z0-9])", RegexOption.IGNORE_CASE).find(nameOf(v.path))?.groupValues?.get(1)?.toInt() ?: 0,
                bytes = v.size, total = v.size, part = 1f, texts = v.texts, at = v.at, film = f.film, audio = v.audio, space = sp, loose = true, found = true)
        }.filter { n -> every.none { it.id == n.id || it.path == n.path && it.inBook == n.inBook } }
        if (new.isEmpty()) return false
        every = every + new; keep()
        learn(t, new.map { it.id })
        return true
    }
    /** What more is known of those found, afterwards: the subtitles inside their files, and which of [t]'s source's episodes each is, so its page marks them and goes on from them. */
    private fun learn(t: Title, ids: List<String>) {
        scope.launch {
            for (id in ids) { val d = d(id) ?: continue; if (d.inside == null && !d.reading) { val within = videoTexts(d.path ?: continue); change(id, false) { it.copy(inside = within) } } }
            keep()
            if (t.source == DIRECT || t.explored || store.source(t.source) == null) return@launch
            val x = try { withTimeoutOrNull(60_000) { store.details(t) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } ?: return@launch
            for (id in ids) {
                val d = d(id)?.takeIf { it.title.key == t.key } ?: continue
                val e = if (d.film) (x.movieData ?: x.episodes.singleOrNull()?.data)?.let { Episode(d.name, null, null, it, null, null, null) } else if (d.reading) x.episodes.firstOrNull { e -> fileName(fileTag(t, e.season, e.number, e.name), 80) == fileName(d.name.orEmpty(), 80) && every.none { it.id != id && it.space == d.space && it.title.key == t.key && it.data == e.data } }
                    ?: d.takeIf { MangaParts.numberIn(it.name)?.let { n -> n % 1 == 0.0 } == true }?.let { sameEpisode(it, x.episodes) }
                else sameEpisode(d, x.episodes)
                // Never the same as one in the list.
                if (e == null || every.any { it.id != id && it.space == d.space && it.title.key == t.key && it.data == e.data }) continue
                change(id) { it.copy(data = e.data, name = e.name ?: it.name, number = it.number ?: e.number, dub = e.dub ?: it.dub) }
            }
        }
    }
    /** Every one found under the title [key] is [t]'s: the person says so. */
    fun retitle(key: String, t: Title) {
        val mine = all.filter { it.found && it.song == null && it.title.key == key }; if (mine.isEmpty()) return
        val ids = mine.map { it.id }.toSet()
        every = every.map { d -> if (d.id !in ids) d else d.copy(title = t, data = "file://" + (d.path ?: d.dir), film = !d.reading && t.isFilm && mine.size == 1) }; keep()
        learn(t, ids.toList())
    }
    /** Whether [t]'s were found in the folder, so that which title they are may be said. */
    fun foundOf(t: Title) = all.any { it.found && it.song == null && it.title.key == t.key }

    /** Kept before as they are kept now, once: in the folder of their kind under their title's name ([tidy]), a show's episodes in one folder ([loosenKept]). */
    private suspend fun settle() {
        try { tidy() } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
        for (d in all.filter { it.state == Saved2.Done && !it.loose && it.path != null }) loosenKept(d)
    }
    /** The ids of those downloaded whose file is no longer there, where the folder they were kept in is (not those on a drive or card taken out). */
    internal fun lost(list: List<Download>): Set<String> {
        val places = platform.places().map { it.path.trimEnd('/', '\\') }
        fun reachable(dir: String): Boolean {
            val place = places.filter { dir.startsWith("$it/") || dir.startsWith("$it\\") }.maxByOrNull { it.length } ?: return false
            return place.substringBeforeLast('/').substringBeforeLast('\\').let { it.isEmpty() || platform.folderThere(it) }
        }
        return list.filter { d ->
            if (d.state != Saved2.Done) return@filter false
            val file = d.path ?: d.pages.firstOrNull() ?: return@filter false
            !platform.fileThere(file) && reachable(d.dir)
        }.map { it.id }.toSet()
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
        scope.launch { try { while (dirty) { dirty = false; val list = every.filter { it.space == null }; keepSpace?.invoke(every.filter { it.space != null && it.space == inSpace }); withContext(Dispatchers.Default) { platform.write(DOWNS_FILE, json.encodeToString(ListSerializer(Download.serializer()), list)) } } } finally { writing = false } }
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
        every = every.filter { it.space == null } + list.map { inFolder((if (it.state == Saved2.Running) it.copy(state = Saved2.Waiting) else it).copy(space = space)) }
        inSpace = space; pump()
        scope.launch { settle() }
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
        // The title's folder (Anime/One Piece [3fa2]), not its kind's, which holds the device's too.
        val top = "$base/" + dir.removePrefix("$base/").split('/').take(2).joinToString("/")
        scope.launch { runCatching { if (!platform.fileThere("$top/.nomedia")) platform.writeBytes("$top/.nomedia", ByteArray(0)) } }
    }
    /** Downloads taken away with their space: their files too. */
    fun forget(list: List<Download>) { scope.launch { for (d in list) { dropLoose(d); platform.deleteTree(d.dir) }; dropPacked(list) } }

    /** [size] 0 for the best there is; [from] names one stream and no other. */
    fun add(t: Title, episodes: List<Episode>, film: Boolean, art: String?, size: Int, from: String? = null, langs: List<String>? = null, translate: Boolean = store.prefs.downloadTranslate, larger: Boolean = store.prefs.downloadLarger, translateFrom: String? = store.prefs.downloadTranslateFrom, readIn: String? = readInFor(t), sounds: List<String>? = null) {
        val place = store.prefs.downloadPlace?.let { p -> platform.places().firstOrNull { it.path == p } } ?: platform.homePlace()
        if (place == null) { store.notice = tr("There is nowhere to keep it"); return }
        val base = place.path
        platform.mayNotify(); platform.mayKeep(place)
        // One paused is begun again as now chosen (its size, its subtitles): what it has kept goes on where it is the same file.
        val new = episodes.filter { of(t, it.data).let { d -> d == null || d.state == Saved2.Failed || d.state == Saved2.Paused } }
        val kept = every.filter { d -> d.space != inSpace || new.none { it.data == d.data && d.title.key == t.key } }
        // As they are now: an iPhone's app is given another folder with each update, and one kept before it was not seen to be in the way
        // (the next video of the same name was given its folder, and its file).
        val taken = kept.map { platform.pathNow(it.dir) }.toMutableSet()
        every = kept + new.map { e ->
            val id = fold(inSpace.orEmpty() + t.key + "|" + e.data)
            val dir = dirFor(base, t, film, id, e.season, e.number, e.name, taken)
            taken += dir
            if (place.shared) hideFromGalleries(base, dir)
            Download(id, t, e.name, e.season, e.number, e.data, e.dub, art, dir = dir, size = size, from = from, only = from != null, at = platform.now(), film = film, space = inSpace, langs = langs, translate = translate, larger = larger, translateFrom = translateFrom, readIn = readIn?.takeIf { t.read }, sounds = sounds)
        }
        keep(); pump()
        val manga = t.read
        store.notice = if (new.isEmpty()) tr("Already there") else if (new.size == 1) tr("Downloading {1}", if (film) t.name else (if (manga) null else place(new[0].season, new[0].number)) ?: new[0].name ?: t.name) else if (manga) tr("Downloading {1} chapters", new.size) else tr("Downloading {1} episodes", new.size)
    }
    /** [novel]'s [chapters] (each with its place among all of them) kept as sound, said by [by]: an audiobook beside the novel. Those already here, or on their way, stay as they are. */
    fun addSpoken(novel: Title, chapters: List<Pair<Int, Episode>>, by: SpokenBy) {
        val place = store.prefs.downloadPlace?.let { p -> platform.places().firstOrNull { it.path == p } } ?: platform.homePlace()
        if (place == null) { store.notice = tr("There is nowhere to keep it"); return }
        platform.mayNotify(); platform.mayKeep(place)
        val t = spokenOf(novel)
        val new = chapters.filter { (_, e) -> of(t, e.data).let { d -> d == null || d.state == Saved2.Failed || d.state == Saved2.Paused } }
        val kept = every.filter { d -> d.space != inSpace || new.none { it.second.data == d.data && d.title.key == t.key } }
        val taken = kept.map { platform.pathNow(it.dir) }.toMutableSet()
        // Those saved before take the novel's cover as it is now too.
        every = kept.map { d -> if (d.spoken != null && d.space == inSpace && d.title.key == t.key && t.poster != null && (d.title.poster != t.poster || d.title.posterHeaders != t.posterHeaders)) d.copy(title = d.title.copy(poster = t.poster, posterHeaders = t.posterHeaders), art = t.poster) else d } + new.map { (i, e) ->
            val id = fold(inSpace.orEmpty() + t.key + "|" + e.data)
            val name = e.name?.takeIf { it.isNotBlank() } ?: e.number?.let { tr("Chapter {1}", it) }
            val dir = dirFor(place.path, t, false, id, null, i + 1, name, taken).also { taken += it }
            if (place.shared) hideFromGalleries(place.path, dir)
            Download(id, t, name, null, i + 1, e.data, art = novel.poster, dir = dir, at = platform.now(), space = inSpace, spoken = by, inside = emptyList())
        }
        keep(); pump()
        store.notice = if (new.isEmpty()) tr("Already there") else if (new.size == 1) tr("Saving {1} as audio", new[0].second.label) else tr("Saving {1} chapters as audio", new.size)
    }
    /** The chapters of the audiobook [t] that are here, in order. */
    fun spokenParts(t: Title): List<Episode> = all.filter { it.title.key == t.key && it.state == Saved2.Done }.sortedBy { it.number ?: 0 }.map { it.episode }
    /**
     * A novel's chapter said by a voice, a paragraph or a few in each piece and several pieces asked for at once ([spokenAtOnce]):
     * the service gives each about nine times as fast as it is heard, so one after another a chapter took minutes on any connection
     * (Great_love_immortal, Discord). Each is kept in its folder as it comes, so one paused (or stopped by the app closing) goes on from
     * there; then all made one file, in their order. Without a connection it waits for one.
     */
    private suspend fun saveSpoken(d: Download, by: SpokenBy) {
        val novel = novelOf(d.title); val e = d.episode.copy(number = null)
        val raw = store.novelChapter(novel, e)
        // Read translated: said so, from the translation kept with the chapter where it is downloaded.
        val words = if (by.into == null) (if (store.swapsTerms(novel)) store.glossary(novel)?.swapped(raw) else null) ?: raw else {
            var partly = false
            readIn(novel, d.data, raw, by.into, store.source(novel.source)?.lang, store.glossary(novel)) { partly = true }?.takeIf { !partly } ?: throw SaveError(tr("This chapter couldn't be translated"), stale = true)
        }
        // The device's own voice says it: nothing is sent, and no connection waited for.
        val own = !onlineVoice(by.voice); val voice = store.voice
        if (own && (voice == null || voice.recordsAtOnce < 1 || voice.voices().let { l -> l.isNotEmpty() && l.none { it.id == by.voice } })) throw SaveError(tr("This voice isn't on this device any more"))
        val parts = withContext(Dispatchers.Default) { if (own) speechParts(words, voice!!.ownPiece) else speechParts(words) }
        if (parts.isEmpty()) throw SaveError(tr("This chapter has no words"))
        val files = parts.mapIndexed { i, p -> "${d.dir}/${(i + 1).toString().padStart(4, '0')}-${fold(by.voice + "|" + p)}.part" }
        var bytes = 0L; var here = 0
        fun came(n: Int) { here++; bytes += n; change(d.id, false) { it.copy(part = here.toFloat() / parts.size, bytes = bytes) }; tell() }
        val left = parts.indices.filter { i -> val had = if (platform.fileThere(files[i])) platform.readBytes(files[i])?.size ?: 0 else 0; if (had > 0) came(had); had == 0 }
        coroutineScope {
            val gate = PieceGate(if (own) voice!!.recordsAtOnce else spokenAtOnce(platform.lowMemory), this)
            left.map { i -> launch {
                gate.acquire()
                try { val s = if (own) sayHere(parts[i], by.voice) else say(d.id, parts[i], by.voice, gate); platform.writeBytes(files[i], s); came(s.size) } finally { gate.release() }
            } }.joinAll()
            // The places the gate took away wait for ever otherwise.
            currentCoroutineContext().cancelChildren()
        }
        val name = d.name ?: d.label
        val sound = files.map { platform.readBytes(it) ?: throw SaveError(tr("It stopped"), stale = true) }
        val cover = spokenCover(store, novel, "${d.dir}/cover.part")
        val (whole, ends) = withContext(Dispatchers.Default) { spokenFile(sound, name, d.title.name, by.name, d.number ?: 1, cover) }
        val path = "${d.dir}/" + videoName(null, fileStem(d.title, null, d.number, d.name, false), ends)
        platform.writeBytes(path, whole)
        for (f in files) platform.delete(f)
        val up = loosen(d, path, emptyList(), emptyList())
        change(d.id) { it.copy(state = Saved2.Done, path = up?.path ?: path, bytes = whole.size.toLong(), total = whole.size.toLong(), part = 1f, why = null, at = platform.now(), loose = up != null, inside = emptyList()) }
        if (d.space == inSpace) store.books.joined(d.title)
        tell(); sayDone(d, tr("{1} is downloaded", d.title.name + "  " + name))
    }
    /** One piece said by the device's own voice, which may be busy or stop (another app's reading): tried three times. */
    private suspend fun sayHere(text: String, voice: String): ByteArray {
        repeat(3) { i ->
            val v = store.voice ?: return@repeat
            try { withTimeoutOrNull(180_000) { v.record(text, voice) }?.takeIf { it.isNotEmpty() }?.let { return it } }
            catch (x: CancellationException) { throw x } catch (_: Throwable) {}
            delay(500L * (i + 1))
        }
        throw SaveError(tr("This device's voice couldn't say this chapter"))
    }
    /** How long it waits before it tries a connection again, in ms. */
    internal var triesAgain = 10_000L
    /**
     * One piece said. Nothing is sent once online voices are turned off. Told it asks too fast, fewer are asked for at once ([gate]) and
     * this one again. No answer, or one cut short, is asked for again at once; none three times over is a connection gone: waited for, as long as an hour.
     */
    private suspend fun say(id: String, text: String, voice: String, gate: PieceGate): ByteArray {
        var tries = 0
        while (true) {
            val v = store.voice?.takeIf { it.canGoOnline && store.prefs.onlineVoices } ?: throw SaveError(tr("Online voices are off"))
            try { return v.record(text, voice).also { if (d(id)?.why != null) change(id, false) { it.copy(why = null) } } }
            catch (x: CancellationException) { throw x } catch (x: Throwable) {
                // The service answered, and wouldn't.
                val fast = tooFast(x); tries++
                if (!fast && x.message?.startsWith("HTTP") == true || fast && tries > 3 || x.message == "It gave no sound" || tries > 360) throw x
                if (fast) gate.slower() else if (tries > 2) { change(id, false) { it.copy(why = tr("Waiting for a connection")) }; delay(triesAgain); continue }
                delay(minOf(triesAgain, 1000L * tries))
            }
        }
    }
    /** The folder of [t]'s kind its downloads go in ([kindFolder]): by its kind, else by its source's (an anime extension's, a source of audiobooks or of short dramas). */
    private fun kindOf(t: Title, film: Boolean): String {
        val src = store.source(t.source); val m = src?.let { store.prefs.mediaOf(it) }.orEmpty()
        val anime = src != null && (src.anime || Media.Anime in m && Media.Films !in m)
        val book = !anime && Media.Films !in m && runCatching { store.books.isBook(t) }.getOrDefault(false)
        val shorts = !anime && src != null && (src.shorts || Media.Shorts in m && Media.Films !in m)
        return kindFolder(t, film, anime, book, shorts = shorts)
    }
    /**
     * Where [t]'s episode (or film, or chapter) is downloaded in [base]: "Anime/One Piece/S01E05 Name", the folder of its kind, its title's
     * in it, and one in that for each episode while it downloads (its files go up into the title's when done: [loosen]); a film's in its
     * title's. Never in another's of [taken], nor holding one: removing that one would take this with it.
     */
    private fun dirFor(base: String, t: Title, film: Boolean, id: String, season: Int?, number: Int?, name: String?, taken: Collection<String>): String {
        val top = "$base/" + kindOf(t, film) + "/" + fileName(t.name, 80).ifEmpty { id } + spaceMark(); val tag = fileName(fileTag(t, season, number, name), 80).ifEmpty { id }
        return generateSequence(1) { it + 1 }.map { n -> (if (n == 1) top else "$top ($n)").let { if (film) it else "$it/$tag" } }.first { c -> taken.none { clash(c, it) } }
    }
    private fun clash(a: String, b: String) = a == b || a.startsWith("$b/") || b.startsWith("$a/")
    /** A song's: "Music/Artist/Song", as [dirFor] says of the rest. */
    private fun songDir(base: String, s: Song, id: String, taken: Collection<String>): String {
        val top = "$base/Music/" + fileName(s.artist ?: tr("Music"), 80).ifEmpty { id } + spaceMark(); val own = fileName(s.title, 80).ifEmpty { id }
        return generateSequence(1) { it + 1 }.map { n -> "$top/" + if (n == 1) own else "$own ($n)" }.first { c -> taken.none { clash(c, it) } }
    }
    /** Downloads on their way to another place ([moveTo]): how far, of how many titles; null while none are. */
    var moving by mutableStateOf<Moving?>(null); private set
    private var mover: Job? = null
    /** The folder a download's title is kept in, in [base]: "Anime/One Piece", a song's "Music/Artist"; one from before the folders of kinds, its own. */
    private fun unitOf(base: String, dir: String): String {
        val parts = dir.removePrefix("$base/").split('/')
        return "$base/" + parts.take(if (parts[0] in kindFolders && parts.size > 1) 2 else 1).joinToString("/")
    }
    private fun placeIn(places: List<String>, dir: String) = places.filter { dir.startsWith("$it/") }.maxByOrNull { it.length }
    /** Those shown here (this device's, or the open space's) kept in another of the places than [to]: what [moveTo] would move. */
    fun elsewhere(to: String): List<Download> {
        val places = platform.places().map { it.path.trimEnd('/', '\\') }; val dest = to.trimEnd('/', '\\')
        return all.filter { d -> d.dir.isNotEmpty() && placeIn(places, d.dir).let { it != null && it != dest } }
    }
    /**
     * Every download shown here ([elsewhere]) moved into [to], each title's folder whole, as the person chose with the place: renamed where it is
     * on the same storage, else copied and the old copy taken away once the new one is whole (a card's to the phone's). Those on their way are
     * paused while they move and go on there after. The list points at the new places as each comes (where the app and its players find them:
     * a title's page, Keep watching, Music); one that can't be moved stays where it was. Stopped, what is moved stays moved, and the one moving
     * stays where it was.
     */
    fun moveTo(to: KeepPlace) {
        if (mover?.isActive == true) return
        // Looked for as they move, one would be listed where it no longer is.
        finder?.cancel()
        mover = scope.launch {
            val held = all.filter { it.state == Saved2.Running || it.state == Saved2.Waiting }.map { it.id }.toSet()
            for (id in held) { jobs.remove(id)?.cancel(); change(id) { it.copy(state = Saved2.Paused) } }
            // Chapters being translated write beside their pages: stopped while they move, on again after (from where they were).
            val translating = turns.keys.toList(); for (id in translating) turns.remove(id)?.cancel()
            still = true; packer?.cancelAndJoin()
            var failed = 0
            try { failed = moveAll(to.path.trimEnd('/', '\\')) }
            finally {
                moving = null; still = false
                every = every.map { if (it.id in held && it.state == Saved2.Paused) it.copy(state = Saved2.Waiting) else it }; keep(); pump(); tell()
                for (id in translating) translateKept(id)
            }
            store.notice = if (failed == 0) tr("Downloads moved") else tr("Some couldn't be moved ({1})", failed)
        }
    }
    fun stopMoving() { mover?.cancel() }
    private suspend fun moveAll(to: String): Int {
        val places = platform.places().map { it.path.trimEnd('/', '\\') }
        val units = elsewhere(to).mapNotNull { d -> placeIn(places, d.dir)?.let { b -> unitOf(b, d.dir) to b } }.distinct()
        fun inUnit(d: Download, from: String) = d.dir == from || d.dir.startsWith("$from/")
        val sizes = units.map { (from, _) -> every.filter { inUnit(it, from) }.sumOf { it.bytes.coerceAtLeast(0) } }
        val total = sizes.sum().coerceAtLeast(1); var before = 0L; var failed = 0
        moving = Moving(0, units.size, 0f)
        for ((i, unit) in units.withIndex()) {
            val (from, base) = unit
            currentCoroutineContext().ensureActive()
            val rel = from.removePrefix(base)
            val dest = generateSequence(1) { it + 1 }.map { n -> if (n == 1) "$to$rel" else "$to$rel ($n)" }.first { c -> !platform.folderThere(c) && every.none { clash(it.dir, c) } }
            fun told(b: Long) { moving = Moving(i, units.size, ((before + b).toFloat() / total).coerceIn(0f, 1f)); platform.busy(tr("Moving downloads"), moving!!.part) }
            told(0)
            val ok = if (!platform.folderThere(from)) false
                else platform.moveFile(from, dest) || (platform.copyTree(from, dest, ::told) && run { platform.deleteTree(from); true })
            if (ok) {
                every = every.map { if (inUnit(it, from)) moved(it, from, dest) else it }; keep()
                // A private space's, into a place other apps see: left out of their galleries, as one downloaded there is.
                if (inSpace != null && platform.places().any { it.shared && to == it.path.trimEnd('/', '\\') } && !platform.fileThere("$dest/.nomedia")) runCatching { platform.writeBytes("$dest/.nomedia", ByteArray(0)) }
                // Its kind's folder left empty there goes too.
                from.substringBeforeLast('/').takeIf { it != base }?.let { platform.deleteIfEmpty(it) }
            } else failed++
            before += sizes[i]
        }
        moving = Moving(units.size, units.size, 1f)
        return failed
    }
    /** [d] with every file of it that was under [from] under [to]. */
    private fun moved(d: Download, from: String, to: String): Download {
        fun m(p: String) = if (p == from || p.startsWith("$from/")) to + p.removePrefix(from) else p
        return d.copy(dir = m(d.dir), path = d.path?.let(::m), audio = d.audio.map(::m), texts = d.texts.map { it.copy(path = m(it.path)) }, pages = d.pages.map(::m))
    }
    /**
     * Downloaded before they went in the folder of their kind (issue 39), once: a title's folder made by its name ("One Piece") moved
     * into its kind's ("Anime/One Piece"); one made by a number (outside the Download folder) moved to where it goes now, under its
     * title's name. Only those all done: one on its way goes on where it is, and is moved the next time the app opens. One whose new
     * place is taken already, or can't be moved, stays where it is.
     */
    private suspend fun tidy() {
        val places = platform.places().map { it.path.trimEnd('/', '\\') }
        fun placeOf(dir: String) = places.filter { dir.startsWith("$it/") }.maxByOrNull { it.length }
        // Those found stay where they were found, and hold their title's folder there.
        val here = all.filter { it.state != Saved2.Running && it.id !in jobs && !it.found }
        // By number: one at a time, each to its own new folder.
        for (d in here.filter { d -> placeOf(d.dir)?.let { d.dir == "$it/${d.id}" } == true }) {
            if (d.state != Saved2.Done || !platform.folderThere(d.dir)) continue
            val base = placeOf(d.dir)!!
            val taken = every.filter { it.id != d.id }.map { platform.pathNow(it.dir) }
            val to = if (d.song != null) songDir(base, d.song, d.id, taken) else dirFor(base, d.title, d.film, d.id, d.season, d.number, d.name, taken)
            if (platform.folderThere(to) || !platform.moveFile(d.dir, to)) continue
            change(d.id) { moved(it, d.dir, to) }
        }
        // By name, outside a folder of its kind: the title's folder, every download in it with it.
        val named = here.mapNotNull { d ->
            val base = placeOf(d.dir) ?: return@mapNotNull null
            val parts = d.dir.removePrefix("$base/").split('/')
            val seg = parts[0]
            val ours = if (d.song != null) d.song.artist?.let { seg.startsWith(fileName(it, 80)) } ?: true else seg.startsWith(fileName(d.title.name, 80).ifEmpty { d.id })
            if (seg == d.id || seg in kindFolders && parts.size > 1 || !ours) null else Triple(base, seg, d)
        }.groupBy({ it.first to it.second }, { it.third })
        for ((at, list) in named) {
            val (base, seg) = at; val from = "$base/$seg"
            // Only where every one kept in it is done and of those shown here.
            val ids = list.map { it.id }.toSet()
            if (every.filter { it.dir == from || it.dir.startsWith("$from/") }.any { it.state != Saved2.Done || it.id in jobs || it.id !in ids }) continue
            val first = list[0]
            val to = "$base/" + (if (first.song != null) "Music" else kindOf(first.title, first.film)) + "/$seg"
            if (!platform.folderThere(from) || platform.folderThere(to) || !platform.moveFile(from, to)) continue
            every = every.map { if (it.id in ids) moved(it, from, to) else it }; keep()
        }
    }
    /** What a file is named where its source gives no name: "Title S01E02 Name", or a film's title. */
    private fun fileStem(t: Title, season: Int?, number: Int?, name: String?, film: Boolean): String = if (film) t.name else listOf(t.name, fileTag(t, season, number, name)).filter { it.isNotBlank() }.joinToString(" ")
    /** An episode's part of it: "S01E02 Name"; a chapter's own name. */
    private fun fileTag(t: Title, season: Int?, number: Int?, name: String?): String {
        val own = name?.takeIf { it.isNotBlank() && it != t.name }
        if (t.read) return own ?: number?.toString().orEmpty()
        // "Episode 89" says nothing "E89" doesn't.
        val said = own?.takeIf { number == null || !Regex("(?i)(episode|ep\\.?|e)\\s*0*$number").matches(it.trim()) }
        return listOfNotNull(number?.let { n -> (if (season != null && season > 0) "S" + season.toString().padStart(2, '0') else "") + "E" + n.toString().padStart(2, '0') }, said).joinToString(" ")
    }
    private fun fold(x: String): String { var h = 1125899906842597L; for (c in x) h = 31 * h + c.code; return h.toULong().toString(36) }
    fun pause(id: String) { jobs.remove(id)?.cancel(); change(id) { if (it.state == Saved2.Done) it else it.copy(state = Saved2.Paused) }; pump() }
    /** Over mobile data after all, for now (until the app is opened again), where Only over Wi-Fi holds them. */
    var overMobile by mutableStateOf(false); private set
    /** Those running or waiting as the downloading bar was swiped away: it stays away until another begins (till the app closes). */
    var away by mutableStateOf<Set<String>>(emptySet())
    /** Songs fetched by themselves that the card has told of already ([DownloadsPill]): a ring for them after, the card again only for new ones. */
    var toldOf: Set<String> = emptySet()
    fun useMobile() { overMobile = true; for (d in all) if (d.state == Saved2.Waiting && jobs[d.id] != null) { jobs.remove(d.id)?.cancel(); change(d.id) { it.copy(why = null) } }; pump() }
    /** A failed one tried again with another stream than the one that failed it, and any before it. */
    fun another(id: String) { change(id) { d -> if (d.state != Saved2.Failed) d else d.copy(state = Saved2.Waiting, why = null, skip = (d.skip + listOfNotNull(d.from)).distinct(), from = null, only = false) }; d(id)?.let { d -> scope.launch { platform.deleteTree(d.dir); pump() } } }
    fun resume(id: String) { change(id) { if (it.state == Saved2.Done || it.state == Saved2.Running) it else it.copy(state = Saved2.Waiting, why = null) }; pump() }
    fun pauseAll() { for (d in all) if (d.state == Saved2.Running || d.state == Saved2.Waiting) { jobs.remove(d.id)?.cancel(); change(d.id) { it.copy(state = Saved2.Paused) } }; pump() }
    fun resumeAll() { every = every.map { if (it.space == inSpace && (it.state == Saved2.Paused || it.state == Saved2.Failed)) it.copy(state = Saved2.Waiting, why = null) else it }; keep(); pump() }
    /** [decline]: deleted by the person, so what came by itself isn't fetched again here; not when a song left every list ([MusicStore.tidy]). */
    /** [ask]: whether the system may ask the person about files it won't delete by itself; not where they go by themselves, over what plays. */
    fun remove(ids: Collection<String>, decline: Boolean = true, ask: Boolean = decline) {
        val gone = all.filter { it.id in ids }; val running = gone.mapNotNull { jobs.remove(it.id) } + gone.mapNotNull { turns.remove(it.id) }
        every = every.filter { it !in gone }; keep()
        // A sound kept from YouTube was only its download: gone, it leaves Played lately too (other songs still play from their source).
        gone.mapNotNull { it.song }.filter { it.source == YouTubeSound.SOURCE }.map { it.key }.toSet().takeIf { it.isNotEmpty() }?.let { store.music.forgetRecent(it) }
        // Deleted here: what came by itself (from the person's other devices, a list kept downloaded) isn't fetched again on this device.
        if (decline) store.music.deletedHere(gone.mapNotNull { it.song })
        val places = platform.places().map { it.path }.toSet()
        scope.launch {
            running.forEach { it.cancelAndJoin() }
            // A title's folder in the Download folder goes with its last episode.
            // Its kind's too, where it was the last of that kind.
            for (d in gone) {
                dropLoose(d); platform.deleteTree(d.dir)
            }
            dropPacked(gone)
            // Put there by the app before it was installed again, or by another Streamlah beside it (the test one): not deleted, and unsaid
            // where it wasn't found by itself (YUMENOVA, Discord). Android asks the person, for all of them at once.
            val left = gone.filter { it.inBook == null }.flatMap { d -> listOfNotNull(d.path) + d.audio + d.texts.map { it.path } + d.pages }.distinct().filter { platform.fileThere(it) }
            if (ask && left.isNotEmpty()) platform.askToDelete(left)
            for (d in gone) {
                var up = d.dir.substringBeforeLast('/')
                while (up !in places && places.any { p -> up.startsWith("$p/") }) { platform.deleteIfEmpty(up); up = up.substringBeforeLast('/') }
            }
            // Refused, or not a kind of file Android asks about: only a file manager takes it away.
            if (gone.any { d -> d.inBook == null && (d.path ?: d.pages.firstOrNull())?.let { platform.fileThere(it) } == true }) store.notice = tr("Out of the list. Its file is still in the folder: delete it in your file manager")
        }
        pump()
    }

    /** Sources a novel's chapter failed at, and when: asked for one chapter at a time for a while, as some sites turn away who asks quickly. */
    private val slow = HashMap<String, Long>()
    private fun slowed(d: Download) = slow[d.title.source]?.let { platform.now() - it < 300_000 } == true
    /** How much of the room one takes, in halves of a download: a novel's chapter is a page of words, so two go in the place of one, but where one at a time was chosen or memory is short. */
    private fun share(d: Download, most: Int) = if (d.novel && most > 1 && !platform.lowMemory) 1 else 2
    /** Starts as many as may run at once. */
    fun pump() {
        if (!ready) return
        val most = store.prefs.downloadsAtOnce.coerceIn(1, 4)
        while (true) {
            val going = every.filter { it.id in jobs }
            // Chapters to be said come one after the other: one is asked for in several pieces at once already.
            val saying = going.any { it.spoken != null }
            // In their order; only those of a novel's site that is asked one at a time now are passed over while one of it goes.
            val d = every.firstOrNull { it.state == Saved2.Waiting && it.id !in jobs && !(saying && it.spoken != null) && !(it.novel && slowed(it) && going.any { g -> g.novel && g.title.source == it.title.source }) } ?: break
            // One taken away or paused is still in [jobs] until it has ended: it holds its place whole.
            if (going.sumOf { share(it, most) } + (jobs.size - going.size) * 2 + share(d, most) > most * 2 || d.novel && going.count { it.novel } >= maxOf(most, NOVELS_AT_ONCE)) break
            // Known before it begins: on Android it begins inside launch, and one that failed at once held its place in the queue for good.
            if (d.why != null) change(d.id, false) { it.copy(why = null) }
            val job = scope.launch(start = CoroutineStart.LAZY) { try { run(d.id) } finally { if (jobs[d.id] === currentCoroutineContext()[Job]) jobs.remove(d.id); scope.launch { pump() } } }
            jobs[d.id] = job; job.start()
        }
        pack()
        tell()
    }
    /** Downloads (by their data, or a song's key) whose coming in a page in front says of its own (the Browser's card): not said at the foot of the screen too. */
    @kotlin.concurrent.Volatile var shownElsewhere: Set<String> = emptySet()
    /** A download done, said a moment where the person wants it said (Settings → Downloads), but where a page in front says it already. */
    private fun sayDone(d: Download, text: String) { if (store.prefs.downloadsSay && (d.song?.key ?: d.data) !in shownElsewhere) store.notice = text }
    /** The system's notification told again: a model's download began, went on or ended. */
    fun tellBusy() = tell()
    private fun tell() {
        // The system's notification: every one going, the device's and a space's; one of a space's names no title.
        val r = every.filter { it.state == Saved2.Running }
        // Between one and the next: still at it. Told that nothing goes, Android's service ended, and out of sight it may not begin again:
        // the app was put to sleep with the rest of the queue waiting (Silent Monarch, Discord). One held for Wi-Fi isn't about to begin.
        if (r.isEmpty() && ready && every.any { it.state == Saved2.Waiting && !(it.id in jobs && it.why != null) }) { platform.busyPause(null); platform.busy(tr("Downloading"), 0f); return }
        // None of these going: a model's download, where one goes ([Models.busy]), with Pause.
        if (r.isEmpty()) store.models.busy?.let { (what, part) -> platform.busyPause { store.models.pauseAll() }; platform.busy(what, part); return }
        platform.busyPause(null)
        platform.busy(if (r.isEmpty()) null else if (r.any { it.space != null }) (if (r.size == 1) tr("Downloading") else tr("{1} downloads", r.size)) else if (r.size == 1) (if (r[0].film) r[0].title.name else r[0].title.name + "  " + (if (r[0].spoken != null) r[0].label else place(r[0].season, r[0].number) ?: "")) else tr("{1} downloads", r.size), (r.sumOf { it.part.toDouble() } / r.size.coerceAtLeast(1)).toFloat())
    }
    private fun d(id: String) = every.firstOrNull { it.id == id }

    /** The languages of the subtitles inside the video file at [path] (a Matroska one's), read from its first bytes; none where it has none or isn't such a file. */
    private suspend fun videoTexts(path: String): List<String> =
        if (path.endsWith(".m3u8")) emptyList() else try { platform.fileHead(path, 4_000_000)?.let(::mkvSubtitles).orEmpty() } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }
    /** The source's name, which its subtitles say they are from. */
    private fun sourceLabel(t: Title) = store.source(t.source)?.name ?: t.source.substringAfter('/')
    /** What [d]'s files are named after: its video's name, or its title's where it is a list of pieces. */
    private fun videoStem(d: Download) = d.path?.takeIf { !it.endsWith(".m3u8") }?.let { nameOf(it).substringBeforeLast('.') } ?: fileName(fileStem(d.title, d.season, d.number, d.name, d.film)).ifEmpty { "video" }
    /** The folder [d]'s files are in: its title's, once they went up into it ([Download.loose]). */
    private fun home(d: Download) = if (d.loose) d.dir.substringBeforeLast('/') else d.dir
    /** [d]'s own files in its title's folder, taken away (its folder holds the other episodes'). */
    private suspend fun dropLoose(d: Download) { if (d.loose) for (p in listOfNotNull(d.path) + d.audio + d.texts.map { it.path }) platform.delete(p) }
    /** One downloaded before, moved up as [loosen] says where it may be. */
    private suspend fun loosenKept(d: Download) {
        val path = d.path?.takeIf { platform.fileThere(it) } ?: return
        val up = loosen(d, path, d.audio, d.texts) ?: return
        change(d.id) { it.copy(path = up.path, audio = up.audio, texts = up.texts, loose = true) }
    }
    private class Loosened(val path: String, val audio: List<String>, val texts: List<SavedText>)
    /**
     * Where others see them (the Download folder), an episode's files go up from the folder it was downloaded in into its title's, one folder
     * for the show with every episode in it, named "Title S01E02" so they come in order; that folder goes. Null where it isn't such a one,
     * or its video can't be moved; one of the rest that can't stays in it, with the folder.
     */
    private suspend fun loosen(d: Download, path: String, audio: List<String>, texts: List<SavedText>): Loosened? {
        if (d.film || d.loose || d.reading || d.song != null || path.endsWith(".m3u8") || !path.startsWith("${d.dir}/")) return null
        val top = d.dir.substringBeforeLast('/')
        val places = platform.places()
        if (places.none { top.startsWith(it.path.trimEnd('/', '\\') + "/") } || places.any { it.path.trimEnd('/', '\\') == top } || nameOf(top) in kindFolders) return null
        val ext = path.substringAfterLast('.', "").takeIf { '/' !in it && it.isNotEmpty() }?.let { ".$it" }.orEmpty()
        val stem = fileName(fileStem(d.title, d.season, d.number, d.name, false)).ifEmpty { d.id }
        // Never over another's (the same episode from a second source): "Title S01E02 (2)".
        val name = generateSequence(1) { it + 1 }.map { n -> if (n == 1) stem else "$stem ($n)" }.first { c -> !platform.fileThere("$top/$c$ext") && platform.filesIn(top).none { nameOf(it).startsWith("$c.") } }
        val to = "$top/$name$ext"
        if (!platform.moveFile(path, to)) return null
        val old = nameOf(path).substringBeforeLast('.')
        var left = false
        fun up(p: String, at: String): String? = if (p.startsWith("${d.dir}/") && !platform.fileThere(at)) at else null
        val moved = texts.map { x -> val n = nameOf(x.path); up(x.path, "$top/$name" + (if (n.startsWith("$old.")) n.removePrefix(old) else ".$n"))?.takeIf { platform.moveFile(x.path, it) }?.let { x.copy(path = it) } ?: x.also { left = true } }
        val sound = audio.mapIndexed { i, a -> up(a, "$top/$name audio" + (if (i > 0) " ${i + 1}" else "") + "." + a.substringAfterLast('.', "m4a"))?.takeIf { platform.moveFile(a, it) } ?: a.also { left = true } }
        if (left) platform.deleteIfEmpty(d.dir) else platform.deleteTree(d.dir)
        return Loosened(to, sound, moved)
    }
    /** A file for a subtitle in [lang] beside [video] that isn't there yet ("Name.0.English.srt"). */
    private fun freePath(dir: String, video: String, lang: String, kind: String?) =
        generateSequence(0) { it + 1 }.map { i -> "$dir/$video.$i.${fileName(lang, 24).ifEmpty { "text" }}" + (kind?.let { ".$it" } ?: "") }.first { !platform.fileThere(it) }
    /** [x] kept as a file in [dir] beside [video], as [of]'s server gives it; one fetched already (a service's) is a file here. Null where it couldn't be had. */
    private suspend fun keepText(dir: String, video: String, x: Subtitle, of: Stream, from: String?): SavedText? {
        val kind = x.kind ?: x.url.substringBefore('?').substringAfterLast('.').lowercase().takeIf { it in setOf("srt", "ass", "ssa", "vtt", "ttml") }
        val lang = spokenIn(x.lang) ?: x.lang
        val p = freePath(dir, video, lang, kind)
        val ok = if (x.url.startsWith("file:")) platform.readBytes(localPath(x.url))?.takeIf { it.isNotEmpty() }?.let { b -> try { platform.writeBytes(p, b); true } catch (e: CancellationException) { throw e } catch (_: Throwable) { false } } == true
            else platform.saveText(x, of, p)
        return if (ok) SavedText(lang, p, kind, from, url = x.url.takeIf { !it.startsWith("file:") }) else null
    }
    /** Which title [d] is, to look for its subtitles online; null where it isn't known. */
    private suspend fun matchOf(d: Download): Match? = matchOf(d.title, d.film)
    private suspend fun matchOf(t: Title, film: Boolean): Match? {
        store.found(t)?.let { return it }
        try { store.idsOf(t, store.known(t), film) } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
        return store.found(t)
    }
    /** Subtitles are being fetched to keep without their video ([saveTexts]). */
    var savingTexts by mutableStateOf(false); private set
    /**
     * The subtitles of [t]'s [episodes] in [langs] kept as files of the person's, without the video: the source's own, else the first online,
     * else, where [translate], translated from another of them. One file is kept where the person chooses; more go in Subtitles/<title> where
     * downloads are kept, but on an iPhone, which asks for them all at once. Those inside a video's file ([inVideo]) come only with it.
     */
    fun saveTexts(t: Title, episodes: List<Episode>, film: Boolean, langs: List<String>, translate: Boolean, translateFrom: String?, inVideo: List<String> = emptyList()): Job? {
        if (savingTexts || langs.isEmpty() || episodes.isEmpty()) return null
        val mark = spaceMark()
        val chosen = store.prefs.downloadPlace?.let { p -> platform.places().firstOrNull { it.path == p } }; val home = platform.homePlace()
        // Android's own folder for the app is one nobody can open: the one others see, where there is one.
        val place = if (chosen?.shared == true) chosen else home?.takeIf { it.shared } ?: chosen ?: home
        place?.let { platform.mayKeep(it) }
        savingTexts = true
        store.notice = tr("Getting the subtitles…")
        return store.scope.launch {
            val work = platform.dataPath("subtitles-${platform.now()}")
            try {
                if (work == null) { store.notice = tr("The file couldn't be kept"); return@launch }
                val files = ArrayList<Pair<String, ByteArray>>(); val lacking = LinkedHashSet<String>()
                for ((i, e) in episodes.withIndex()) {
                    if (episodes.size > 1) store.notice = tr("Getting the subtitles… {1} of {2}", i + 1, episodes.size)
                    val got = textsOf(t, e, film, langs, translate, translateFrom, work)
                    lacking += langs.filter { l -> got.none { it.first == l } }
                    val stem = fileName(fileStem(t, e.season, e.number, e.name, film)).ifEmpty { "video" }
                    for ((lang, kind, bytes) in got) {
                        val end = "." + languageCode(lang).lowercase() + "." + kind
                        files += generateSequence(1) { it + 1 }.map { n -> (if (n == 1) stem else "$stem ($n)") + end }.first { n -> files.none { it.first.equals(n, true) } } to bytes
                    }
                }
                if (files.isEmpty()) { store.notice = if (langs.any { it in inVideo }) tr("These subtitles are inside the video, and come only with it") else tr("No subtitles were found in those languages"); return@launch }
                fun missed() = lacking.joinToString(", ") { tr(it) }
                val asked = platform.saveFiles(files, { store.notice = tr("The file couldn't be kept") }, FilePlace("subtitles")) { store.notice = if (lacking.isEmpty()) tr("Subtitles saved") else tr("Subtitles saved. Not found: {1}", missed()) }
                if (asked) return@launch
                val dir = place?.let { it.path + "/Subtitles/" + fileName(t.name, 80).ifEmpty { "Subtitles" } + mark }
                val kept = dir != null && try { for ((n, b) in files) platform.writeBytes("$dir/$n", b); true } catch (e: CancellationException) { throw e } catch (_: Throwable) { false }
                store.notice = if (!kept) tr("The file couldn't be kept") else if (lacking.isEmpty()) tr("Subtitles saved in {1}", place!!.label + "/Subtitles") else tr("Subtitles saved in {1}. Some weren't found: {2}", place!!.label + "/Subtitles", missed())
            } catch (e: CancellationException) { throw e } catch (e: Throwable) { platform.note("subtitles alone: $e"); store.notice = tr("The file couldn't be kept") }
            finally { savingTexts = false; work?.let { w -> kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { runCatching { platform.deleteTree(w) } } } }
        }
    }
    /** What [saveTexts] keeps of one episode: each language found, its file's kind and what is in it, as its server gives it. */
    private suspend fun textsOf(t: Title, e: Episode, film: Boolean, langs: List<String>, translate: Boolean, translateFrom: String?, work: String): List<Triple<String, String, ByteArray>> {
        val out = ArrayList<Triple<String, String, ByteArray>>()
        suspend fun fetch(x: Subtitle, of: Stream): Pair<String, ByteArray>? {
            val p = "$work/text"
            platform.writeBytes(p, ByteArray(0))
            val ok = if (x.url.startsWith("file:")) null else platform.saveText(x, of, p)
            val b = (if (ok == null) platform.readBytes(localPath(x.url)) else if (ok) platform.readBytes(p) else null)?.takeIf { it.isNotEmpty() } ?: return null
            // What it is, by its words: a page that says it is gone isn't one.
            val said = x.kind?.lowercase() ?: x.url.substringBefore('?').substringAfterLast('.').lowercase()
            val form = subtitleForm(subtitleTextOf(b))
            return (if (form == "ssa") said.takeIf { it == "ssa" } ?: "ass" else form ?: said.takeIf { it == "ttml" } ?: return null) to b
        }
        val got = try { store.linksSoon(t, e.data) } catch (x: CancellationException) { throw x } catch (_: Throwable) { null }
        val own = got?.subtitles.orEmpty(); val of = got?.links?.firstOrNull()
        suspend fun ofSource(l: String): Pair<String, ByteArray>? {
            for (x in own.filter { saysLanguage(it.lang, l) }.take(3)) fetch(x, of ?: Stream("", x.url, 0, "VIDEO", x.headers, false))?.let { return it }
            return null
        }
        for (l in langs) ofSource(l)?.let { out += Triple(l, it.first, it.second) }
        fun left() = langs.filter { l -> out.none { it.first == l } }
        if (left().isNotEmpty()) try {
            matchOf(t, film)?.let { m ->
                val found = withTimeoutOrNull(40_000) { store.onlineSubtitles(m, e.season ?: 1, e.number ?: 1) }.orEmpty()
                for (l in left()) {
                    val o = found.firstOrNull { saysLanguage(it.lang, l) } ?: continue
                    val x = try { store.services.fetch(o, e.season.takeIf { !m.film }, e.number.takeIf { !m.film }) } catch (x: CancellationException) { currentCoroutineContext().ensureActive(); continue } catch (_: Throwable) { continue }
                    fetch(x, Stream("", x.url, 0, "VIDEO", x.headers, false))?.let { out += Triple(l, it.first, it.second) }
                }
            }
        } catch (x: CancellationException) { throw x } catch (_: Throwable) {}
        if (translate && left().isNotEmpty()) {
            val has = (out.map { it.first } + own.mapNotNull { spokenIn(it.lang) }).distinct()
            val base = translateBase(has, translateFrom)?.let { b -> out.firstOrNull { it.first == b }?.let { it.second to it.third } ?: ofSource(b) }
            val text = base?.second?.let(::subtitleTextOf); val form = text?.let(::subtitleForm)
            if (text != null && form != null) for (l in left()) {
                val to = translateCode(l) ?: continue
                val done = try { translateSubtitles(platform, text, to) } catch (x: CancellationException) { throw x } catch (_: Throwable) { null } ?: continue
                out += Triple(l, if (form == "ssa") "ass" else form, done.encodeToByteArray())
            }
        }
        return out.sortedBy { langs.indexOf(it.first) }
    }
    /**
     * Subtitles in [langs], which [id]'s source hadn't: the first online in each (the services with a key, the person's subtitle add-ons,
     * OpenSubtitles' own); then, where [translate], one translated from another it has.
     */
    private suspend fun fillIn(id: String, langs: List<String>, translate: Boolean) {
        val left = langs.toMutableList()
        try {
            val d = d(id) ?: return
            val m = matchOf(d)
            if (m != null) {
                val found = withTimeoutOrNull(40_000) { store.onlineSubtitles(m, d.season ?: 1, d.number ?: 1) }.orEmpty()
                for (l in langs) {
                    val o = found.firstOrNull { saysLanguage(it.lang, l) } ?: continue
                    val got = try { store.services.fetch(o, d.season.takeIf { !m.film }, d.number.takeIf { !m.film }) } catch (e: CancellationException) { throw e } catch (_: Throwable) { continue }
                    if (addText(d(id) ?: return, got, o.note?.substringBefore("  ·  "))) left -= l
                }
            }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
        if (translate) for (l in left.toList()) {
            val d = d(id) ?: return
            try { if (translateText(d, l) { p -> translating[id] = l to p }) left -= l } catch (e: CancellationException) { throw e } catch (_: Throwable) {} finally { translating.remove(id) }
        }
        if (left.isNotEmpty()) change(id) { it.copy(missing = (it.missing + left).distinct()) }
    }
    /** What is being translated for a download now, by its id: the language and how far. */
    val translating = mutableStateMapOf<String, Pair<String, Float>>()
    /** [x] (the source's, or one a search found and fetched) kept with [d], said to be [from] there; false where it couldn't be had. */
    suspend fun addText(d: Download, x: Subtitle, from: String?): Boolean {
        val t = keepText(home(d), videoStem(d), x, Stream(from.orEmpty(), x.url, 0, "VIDEO", x.headers, false), from) ?: return false
        // Taken away meanwhile: nothing to keep it with.
        if (d(d.id) == null) { platform.deleteTree(t.path); return false }
        change(d.id) { it.copy(texts = it.texts + t, missing = it.missing - t.lang) }
        return true
    }
    /** A file of the person's kept with [d] as its subtitle in [lang]; false where it couldn't be read, or isn't one. */
    suspend fun addOwnText(d: Download, x: Subtitle, lang: String): Boolean {
        val before = d(d.id)?.texts.orEmpty().map { it.path }
        if (!addText(d, x.copy(lang = lang), null)) return false
        val t = d(d.id)?.texts?.lastOrNull { it.path !in before } ?: return false
        if (platform.readBytes(t.path)?.let { subtitleForm(subtitleTextOf(it)) } == null && t.kind != "ttml") { dropText(d, t); return false }
        return true
    }
    /** One of [d]'s subtitles, and its file, taken away. */
    suspend fun dropText(d: Download, t: SavedText) {
        platform.deleteTree(t.path)
        change(d.id) { it.copy(texts = it.texts.filter { x -> x.path != t.path }) }
    }
    /** Which of [d]'s subtitles is translated from: the one chosen for it, else English, else the first not itself translated ([translateBase]). */
    fun translatedFrom(d: Download): SavedText? = d.texts.filter { it.of == null && platform.fileThere(it.path) }.let { l -> translateBase(l.map { it.lang }, d.translateFrom)?.let { b -> l.firstOrNull { it.lang == b } } }
    /**
     * The subtitle [d]'s are translated from: as [translatedFrom], or one inside its video copied out of it (where the language to
     * translate from is there, or nothing is kept apart); null where it has none.
     */
    private suspend fun baseText(d: Download): SavedText? {
        val kept = translatedFrom(d)
        val within = d.inside.orEmpty(); val path = d.path
        val all = (d.texts.filter { it.of == null }.map { it.lang } + within).distinct()
        val b = translateBase(all, d.translateFrom) ?: return kept
        if (kept?.lang == b || b !in within || path == null) return kept
        val (text, form) = platform.readingAt(path) { mkvText(it, b) } ?: return kept
        if (d(d.id) == null) return null
        val p = freePath(home(d), videoStem(d), b, form)
        platform.writeBytes(p, text.encodeToByteArray())
        val t = SavedText(b, p, form, sourceLabel(d.title), inside = true)
        change(d.id) { it.copy(texts = it.texts + t) }
        return t
    }
    /** [d]'s subtitles translated into [lang] from [translatedFrom], kept beside the others; false where there is none or it couldn't be. */
    suspend fun translateText(d: Download, lang: String, to: String? = translateCode(lang), progress: (Float) -> Unit = {}): Boolean {
        to ?: return false
        val from = baseText(d(d.id) ?: d) ?: return false
        val text = platform.readBytes(from.path)?.let(::subtitleTextOf) ?: return false
        val form = subtitleForm(text) ?: return false
        val out = translateSubtitles(platform, text, to, null, progress) ?: return false
        if (d(d.id) == null) return false
        val p = freePath(home(d), videoStem(d), lang, form)
        platform.writeBytes(p, out.encodeToByteArray())
        change(d.id) { it.copy(texts = it.texts + SavedText(lang, p, form, from.from, from.lang, translatorName(store)), missing = it.missing - lang) }
        return true
    }

    private suspend fun run(id: String) {
        // Until the connection is one it may use.
        while (store.prefs.downloadWifi && platform.metered && !overMobile && d(id)?.spoken?.let { !onlineVoice(it.voice) } != true) { change(id, false) { it.copy(why = tr("Waiting for Wi-Fi")) }; tell(); delay(10_000) }
        // Not written at once: read again, one running is one waiting, and with hundreds of chapters the whole list was written twice for each.
        change(id, false) { it.copy(state = Saved2.Running, why = null) }; tell()
        var rounds = 0; var far = d(id)?.part ?: 0f; renewed.remove(id)
        while (true) {
            val d = d(id) ?: return
            try {
                if (platform.freeBytes(d.dir.substringBeforeLast('/')) in 0 until 150_000_000) throw SaveError(tr("There is no room left"), full = true)
                save(d); return
            } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                if (d.novel) slow[d.title.source] = platform.now()
                // Links age, and connections drop: asked for anew a few times.
                // More of it came since: counted from the start, as a long one goes through many links.
                (d(id)?.part ?: 0f).let { if (it > far + .003f) { far = it; rounds = 0 } }
                if (++rounds < 4 && (e !is SaveError || e.stale)) { delay(3000L * rounds); continue }
                change(id) { it.copy(state = Saved2.Failed, why = if (e.message?.contains("resolve host") == true) tr("There is no connection") else e.message?.take(140) ?: tr("It stopped")) }
                return
            }
        }
    }
    /**
     * A chapter: its pages' pictures through its source, several at once ([pagesAtOnce]); one after another took a chapter as long as
     * all its pages' waits together (Great_love_immortal, Discord). One that fails is asked for again, with fewer at once from then on.
     */
    private suspend fun saveChapter(d: Download) {
        val pages = store.mangaPages(d.title, d.episode, online = true)
        if (pages.isEmpty()) throw SaveError(tr("This chapter has no pages"), stale = true)
        val files = arrayOfNulls<String>(pages.size); var here = 0
        coroutineScope {
            val gate = PieceGate(pagesAtOnce(store.prefs.downloadParts, platform.lowMemory), this)
            val all = pages.mapIndexed { n, p -> launch {
                var tries = 0
                while (files[n] == null) {
                    gate.acquire()
                    try { files[n] = store.mangaImage(d.title, p, d.dir, n) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Throwable) { if (++tries >= 3) throw e; gate.slower() }
                    finally { gate.release() }
                    if (files[n] == null) delay(1000L * tries)
                }
                here++; change(d.id, false) { it.copy(part = here.toFloat() / pages.size) }; tell()
            } }
            all.joinAll()
            // The places the gate took away wait for ever otherwise.
            currentCoroutineContext().cancelChildren()
        }
        val got = files.map { it!! }
        val bytes = platform.treeBytes(d.dir)
        change(d.id) { it.copy(state = Saved2.Done, pages = got, bytes = bytes, total = bytes, part = 1f, why = null, at = platform.now(), pack = packs(it)) }
        tell(); sayDone(d, tr("{1} is downloaded", (d.title.name + "  " + d.name.orEmpty()).trim()))
        if (d.readIn != null) translateKept(d.id)
    }
    /**
     * A novel's chapter: its words as a page of its own ([NOVEL_PAGE], which a browser or an e-book app opens too), its pictures in
     * files beside it, named there; a picture that can't be had stays its address, shown when there is a connection.
     */
    private suspend fun saveNovelChapter(d: Download) {
        val got = store.novelChapter(d.title, d.episode, online = true)
        if (got.none { it is Passage.Text }) throw SaveError(tr("This chapter has no words"), stale = true)
        val pictures = got.filterIsInstance<Passage.Picture>().map { it.url }.distinct()
        val files = HashMap<String, String>()
        for ((n, url) in pictures.withIndex()) {
            val end = url.substringBefore('?').substringAfterLast('.', "").lowercase().takeIf { it in setOf("jpg", "jpeg", "png", "webp", "gif", "avif") } ?: "jpg"
            val name = (n + 1).toString().padStart(4, '0') + "." + end
            try {
                val r = platform.send(url, mapOf("User-Agent" to PICTURE_AGENT), null)
                if (r.ok && r.bytes.isNotEmpty()) { platform.writeBytes("${d.dir}/$name", r.bytes); files[url] = name }
            } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
            change(d.id, false) { it.copy(part = (n + 1f) / (pictures.size + 1)) }; tell()
        }
        val path = "${d.dir}/$NOVEL_PAGE"
        platform.writeBytes(path, novelPage(d.title.name, d.label, got, files).encodeToByteArray())
        val bytes = platform.treeBytes(d.dir)
        change(d.id) { it.copy(state = Saved2.Done, path = path, bytes = bytes, total = bytes, part = 1f, why = null, at = platform.now(), pack = packs(it), inBook = null) }
        tell(); sayDone(d, tr("{1} is downloaded", (d.title.name + "  " + d.name.orEmpty()).trim()))
        if (d.readIn != null) translateKept(d.id)
    }
    /** Where a downloaded novel chapter's translation into [lang] is kept: a page beside its own. */
    private fun saidPage(d: Download, lang: String) = "${d.dir}/" + NOVEL_PAGE.removeSuffix(".html") + ".$lang.html"
    /**
     * A chapter in [into]: from its page beside the download where it was downloaded translated, else translated now. One with words of the
     * novel's glossary is asked for with them, the downloaded page shown meanwhile and kept to where that can't be (no connection).
     */
    suspend fun readIn(t: Title, data: String, raw: List<Passage>, into: String, spoken: String?, glossary: Glossary?, sofar: (List<Passage>) -> Unit = {}, google: Boolean = false, partly: () -> Unit = {}): List<Passage>? {
        val had = saidOf(t, data, into)
        if (had != null && glossary?.isIn(raw.filterIsInstance<Passage.Text>().map { it.text }) != true) return had
        if (had != null) sofar(had)
        var some = false
        val got = translateChapter(platform, t.key + "|" + data, raw, into, spoken, glossary, sofar = if (had == null) sofar else ({}), google = google) { some = true }
        if (had != null && (some || got == null)) return had
        if (some) partly()
        return got
    }
    /** A downloaded novel chapter translated into [lang], where that is kept beside it; null where it isn't. */
    suspend fun saidOf(t: Title, data: String, lang: String): List<Passage>? {
        val d = of(t, data)?.takeIf { it.state == Saved2.Done && it.novel && it.saidIn == lang } ?: return null
        val html = platform.readBytes(saidPage(d, lang))?.decodeToString()
        if (html == null) return d.inBook?.let { b -> swapping.withLock { boundChapter(platform, d.path!!, b, lang, platform::pagePath) } }
        return withContext(Dispatchers.Default) { passages(html, here = d.dir) }.takeIf { got -> got.any { it is Passage.Text } }
    }

    /** The language a chapter of [t] downloaded now is translated into: where the person wants them so ([Turning.readDownloads]) and its reader translates. */
    fun readInFor(t: Title): String? = if (t.read && store.prefs.turning.readDownloads && translatesWhenRead(t)) translateTarget(store.prefs) else null
    /** Whether [t]'s reader translates it: a manga's pages where this device reads words off pictures, a novel's chapters. */
    fun translatesWhenRead(t: Title) = if (t.type == MangaParts.KIND) store.prefs.mangaTranslate && platform.readsPictures else t.type == NovelParts.KIND && store.prefs.novelTranslate
    /** Translations under way, by download. */
    private val turns = HashMap<String, Job>()
    /** One chapter translated at a time: reading a page's words is heavy, and a translator is asked less at once. */
    private val turning = kotlinx.coroutines.sync.Mutex()
    /** A downloaded chapter of a manga or a novel translated into [lang] (its [Download.readIn] where none), as its reader would, kept beside it, so
     *  it is read translated with no connection: a manga's pages each by [translatePage] (their words read here, or online by Google Lens, as the
     *  reader does), a novel's words by [translateChapter] into a page of its own ([saidPage]). What couldn't be is counted, and asked again as it is read. */
    fun translateKept(id: String, lang: String? = null) {
        val d0 = all.firstOrNull { it.id == id }?.takeIf { it.state == Saved2.Done && it.reading } ?: return
        val to = lang ?: d0.readIn ?: return
        if (turns[id]?.isActive == true) return
        if (d0.readIn != to || d0.saidIn != null) change(id) { it.copy(readIn = to, saidIn = null, unsaid = 0, turned = 0, toTurn = 0) }
        tell()
        turns[id] = scope.launch {
            try { turning.withLock { turn(id, to) } } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                platform.note("translate download: ${e.message}")
                change(id) { it.copy(saidIn = to, unsaid = maxOf(1, it.toTurn - it.turned)) }
            } finally { turns.remove(id); tell(); pack() }
        }
    }
    private suspend fun turn(id: String, to: String) {
        val d = all.firstOrNull { it.id == id } ?: return
        val spoken = store.source(d.title.source)?.lang
        if (d.novel) {
            change(id) { it.copy(toTurn = 1, turned = 0) }; tell()
            val words = wordsOf(d) ?: throw SaveError(tr("This chapter has no words"))
            var partly = false
            val said = translateChapter(platform, d.title.key + "|" + d.data, words, to, spoken, store.glossary(d.title)) { partly = true }
            if (said != null && !partly) {
                val files = said.filterIsInstance<Passage.Picture>().filter { it.url.startsWith("file://${d.dir}/") }.associate { it.url to it.url.substringAfterLast('/') }.toMutableMap()
                // Its chapter in the book already: its pictures beside the page until that is put in too.
                if (d.inBook != null) for (p in said.filterIsInstance<Passage.Picture>().map { it.url }.distinct()) if (p.startsWith("file://") && p !in files) platform.readBytes(p.removePrefix("file://"))?.let { b ->
                    val n = (files.size + 1).toString().padStart(4, '0') + "." + p.substringAfterLast('.'); platform.writeBytes("${d.dir}/$n", b); files[p] = n }
                platform.writeBytes(saidPage(d, to), novelPage(d.title.name, d.label, said, files).encodeToByteArray())
            }
            change(id) { it.copy(saidIn = to, unsaid = if (said != null && !partly) 0 else 1, turned = 1, pack = it.pack || it.inBook != null && said != null && !partly) }
            return
        }
        // One in a file of its own: its pages out of it, where it was downloaded, and into it again with what they say.
        val pages = if (d.packed) comicPages(platform, d.path!!) { "${d.dir}/$it" }.orEmpty() else d.pages.filter { platform.fileThere(it) }
        val online = store.prefs.pagesOnline && platform.readsOnline
        // Already in that language, or in one this device can't read (and Lens isn't chosen): nothing to translate, as the reader does.
        if (sameLanguage(spoken, to)) { change(id) { it.copy(saidIn = to, toTurn = 0) }; return }
        if (!online && !platform.readsWordsIn(spoken)) { change(id) { it.copy(saidIn = to, unsaid = pages.size, toTurn = pages.size) }; return }
        change(id) { it.copy(toTurn = pages.size, turned = 0) }; tell()
        var missed = 0
        for ((n, f) in pages.withIndex()) {
            var t = translatePage(platform, f, to, spoken, online)
            // Read roughly at first (a Mac readying its careful reading): read again carefully, as the reader does.
            if (t?.rough == true) { platform.carefulReading(f, spoken); t = translatePage(platform, f, to, spoken, online) }
            if (t == null) missed++
            change(id, false) { it.copy(turned = n + 1) }; tell()
        }
        if (d.packed && pages.isNotEmpty()) packing.withLock { if (d(id) != null) { packComic(platform, pages, d.path!!, infoOf(d, pages.size), swapTo(d.path)); platform.deleteTree(d.dir) } }
        val size = if (d.packed) platform.fileSize(d.path!!) else d.bytes
        change(id) { it.copy(saidIn = to, unsaid = missed, bytes = size, total = size) }
    }
    /** A downloaded novel chapter's words and pictures, where its page is still here; null where it isn't downloaded (whole). */
    suspend fun passagesOf(t: Title, data: String): List<Passage>? {
        val d = of(t, data)?.takeIf { it.state == Saved2.Done && it.novel } ?: return null
        if (d.inBook == null) opened += d.id
        return wordsOf(d)
    }
    private suspend fun wordsOf(d: Download): List<Passage>? {
        val path = d.path ?: return null
        if (d.inBook != null) return swapping.withLock { boundChapter(platform, path, d.inBook, null, platform::pagePath) }
        val html = platform.readBytes(path)?.decodeToString() ?: return null
        return withContext(Dispatchers.Default) { passages(html, here = path.substringBeforeLast('/')) }.takeIf { got -> got.any { it is Passage.Text } }
    }
    /** Songs of Music's, each in a folder of its own, kept as their source lets them be. [quiet]: fetched by themselves, nothing said. */
    fun addSongs(songs: List<Song>, quiet: Boolean = false) {
        val place = store.prefs.downloadPlace?.let { p -> platform.places().firstOrNull { it.path == p } } ?: platform.homePlace()
        if (place == null) { if (!quiet) store.notice = tr("There is nowhere to keep it"); return }
        val able = songs.filter { it.keepable && !it.live }
        if (able.isEmpty()) { if (!quiet) store.notice = tr("Its maker doesn't let it be downloaded"); return }
        platform.mayNotify(); platform.mayKeep(place)
        val new = able.filter { s -> song(s)?.let { it.state == Saved2.Failed } ?: true }
        val kept = every.filter { d -> d.space != inSpace || new.none { it.key == d.song?.key } }
        val taken = kept.map { platform.pathNow(it.dir) }.toMutableSet()
        every = kept + new.map { s ->
            val t = musicFolder(s)
            val id = fold(inSpace.orEmpty() + "music|" + s.key)
            val dir = songDir(place.path, s, id, taken).also { taken += it }
            if (place.shared) hideFromGalleries(place.path, dir)
            Download(id, t, s.title, null, null, s.key, null, s.art, dir = dir, at = platform.now(), song = s, space = inSpace, quiet = quiet)
        }
        keep(); pump()
        if (!quiet) store.notice = if (new.isEmpty()) tr("Already there") else if (new.size == 1) tr("Downloading {1}", new[0].title) else tr("Downloading {1} songs", new.size) + if (able.size < songs.size) " " + tr("({1} can't be downloaded)", songs.size - able.size) else ""
    }
    /** The songs' downloads by the song's key: asked for each line of a list, thousands of them, so looked up and never searched for. */
    private val songsBy by derivedStateOf { HashMap<String, Download>().also { m -> for (d in all) d.song?.let { if (it.key !in m) m[it.key] = d } } }
    fun song(s: Song): Download? = songsBy[s.key]
    /** The songs downloaded whole, here. */
    val songsHere: List<Song> by derivedStateOf { store.music.asSaid(all.filter { it.state == Saved2.Done }.mapNotNull { it.song }) }
    /** A song kept here named again ([MusicStore.nameFromYouTube]): its download's name with it. */
    fun retitled(key: String, title: String, artist: String?) {
        for (d in every.filter { it.song?.key == key }) change(d.id) { it.copy(song = it.song?.copy(title = title, artist = artist), name = title) }
    }
    /** A song's file, where it is here whole. */
    fun songFile(s: Song): String? = song(s)?.takeIf { it.state == Saved2.Done }?.path?.takeIf { platform.fileThere(it) }
    private suspend fun saveSong(d: Download) {
        val s = d.song!!
        val st = store.music.sources.of(s.source)?.keep(s) ?: throw SaveError(tr("Its maker doesn't let it be downloaded"))
        val web = s.source == WebSound.SOURCE
        val path = try { saving(Stream(s.title, st.url, 0, "VIDEO", st.headers, false), d.dir, listOfNotNull(s.artist, s.title).joinToString(" - "), 0, { _, _ -> false }) { bytes, total, part -> scope.launch { if (d(d.id)?.state == Saved2.Running) { change(d.id, false) { it.copy(bytes = bytes, total = total, part = part) }; tell() } } }
        } catch (e: CancellationException) { throw e } catch (e: Throwable) {
            // A website's address that gives nothing any more (it lasted a while, or was this device's): its page, to download it again.
            if (web) throw SaveError(tr("Its link has expired. Open its page to download it again")) else throw e
        }
        val bytes = platform.treeBytes(d.dir)
        // A website's file named as its own tags name it: in the person's lists too, for every device.
        val named = if (web) WebSound.tagged(s, platform.fileHead(path, 512 * 1024)) else s
        change(d.id) { it.copy(state = Saved2.Done, path = path, bytes = bytes, total = bytes, part = 1f, why = null, at = platform.now(), song = named, name = named.title) }
        if (named != s) store.music.named(s, named)
        tell(); if (d.quiet) Unit else sayDone(d, tr("{1} is downloaded", named.title))
    }
    /** A downloaded chapter's pictures, where they are all still here. */
    suspend fun pagesOf(t: Title, data: String): List<String>? {
        val d = of(t, data)?.takeIf { it.state == Saved2.Done && it.manga } ?: return null
        // Out of its file into the app's passing pages, which are emptied by themselves.
        if (d.packed) return try { swapping.withLock { comicPages(platform, d.path!!) { platform.pagePath("cbz-${d.id}-${d.bytes}-$it") } } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        return d.pages.takeIf { it.isNotEmpty() && it.all(platform::fileThere) }?.also { opened += d.id }
    }

    /** Chapters read from where they were downloaded, since the app opened: their files may be on the screen, so they are packed the next time. */
    private val opened = HashSet<String>()
    /** Those that couldn't be packed: left as they are, tried again when the app opens next. */
    private val unpackable = HashSet<String>()
    /** One file written at a time. */
    private val packing = kotlinx.coroutines.sync.Mutex()
    /** Held as a file is put in another's place, or read. */
    private val swapping = kotlinx.coroutines.sync.Mutex()
    private var packer: Job? = null; private var more = false; private var still = false
    private fun swapTo(to: String): suspend (String) -> Boolean = { made -> swapping.withLock { swapIn(platform, made, to) } }
    /** Whether [d], downloaded now, is to be a CBZ or go in its novel's book: unless the person keeps the old way (Settings, Downloads). */
    private fun packs(d: Download) = if (d.manga) !store.prefs.turning.mangaFolders else d.novel && !store.prefs.turning.novelPages
    /** Chapters kept the old way that can be changed: not those only found in the folder, which are never touched. */
    val oldWay get() = all.filter { it.state == Saved2.Done && it.reading && !it.packed && !it.pack && !it.found && packs(it) }
    /** Those kept the old way being changed: how many are, of how many; null while none are. */
    var changing by mutableStateOf<Pair<Int, Int>?>(null); private set
    private var toChange: Set<String> = emptySet()
    /** Every chapter kept the old way made a file as new ones are: nothing is downloaded again, and what it was goes once the new file is whole. */
    fun changeOld() {
        val ids = oldWay.map { it.id }.toSet(); if (ids.isEmpty()) return
        opened -= ids; unpackable -= ids; toChange = toChange + ids; changing = 0 to toChange.size
        every = every.map { if (it.id in ids) it.copy(pack = true) else it }; keep(); pack()
    }
    private fun toldChange() {
        if (toChange.isEmpty()) return
        val left = every.count { it.id in toChange && it.pack && it.id !in unpackable }; val all = toChange.size
        if (left > 0) { changing = all - left to all; return }
        val failed = every.count { it.id in toChange && !it.packed }
        changing = null; toChange = emptySet()
        store.notice = if (failed == 0) tr("Your chapters are changed") else tr("Some couldn't be changed ({1})", failed)
    }

    /** The chapters downloaded made files ([Download.pack]), one after another, where nothing is moving. */
    private fun pack() {
        if (!ready || still || every.none { it.pack && it.id !in unpackable }) return
        if (packer?.isActive == true) { more = true; return }
        packer = scope.launch { do { more = false; packing.withLock { packAll() } } while (more) }
    }
    private fun mayPack(d: Download) = d.pack && d.state == Saved2.Done && d.id !in opened && d.id !in unpackable && !d.translating && d.id !in turns
    private suspend fun packAll() {
        while (true) { val d = every.firstOrNull { it.manga && mayPack(it) } ?: break; tried(listOf(d)) { packManga(d) } }
        while (true) {
            // A novel's all at once, as the book is written anew each time: when none of it is still coming, or many wait.
            val some = every.filter { it.novel && mayPack(it) }.groupBy { Triple(it.title.key, it.space, it.dir.substringBeforeLast('/')) }.values.firstOrNull { l ->
                l.size >= BIND_AT || every.none { it.title.key == l[0].title.key && it.space == l[0].space && (it.state == Saved2.Running || it.state == Saved2.Waiting || it.translating) } }?.take(BIND_MOST) ?: break
            tried(some) { bind(some) }
        }
        toldChange()
    }
    /** What fails leaves [some] as they were: they read as before. */
    private suspend fun tried(some: List<Download>, f: suspend () -> Unit) {
        try { f() } catch (e: CancellationException) { throw e } catch (e: Throwable) { platform.note("pack chapters: ${e.message}"); unpackable += some.map { it.id } }
        // Never the same again and again.
        if (some.any { s -> d(s.id)?.pack == true }) unpackable += some.map { it.id }
        toldChange()
    }
    private fun infoOf(d: Download, pages: Int): String {
        val x = store.known(d.title); val n = MangaParts.numberIn(d.name)?.let { if (it % 1 == 0.0) it.toInt().toString() else it.toString() } ?: d.number?.toString()
        return comicInfo(d.title.name, d.name, n, pages, store.source(d.title.source)?.lang, x?.ids?.get("web")?.takeIf { it.startsWith("http") }, x?.cast?.firstOrNull()?.name, x?.tags.orEmpty(), sourceLabel(d.title).takeIf { d.title.source != DIRECT })
    }
    private suspend fun packManga(d: Download) {
        val pages = d.pages.takeIf { it.isNotEmpty() && it.all(platform::fileThere) } ?: throw SaveError(tr("This chapter has no pages"))
        val to = generateSequence(1) { it + 1 }.map { n -> d.dir + (if (n == 1) "" else " ($n)") + ".cbz" }.first { !platform.fileThere(it) }
        packComic(platform, pages, to, infoOf(d, pages.size), swapTo(to))
        // Taken away meanwhile, or its space locked: its folder is as it was.
        if (d(d.id)?.pack != true) { platform.delete(to); return }
        val size = platform.fileSize(to)
        change(d.id) { it.copy(path = to, pages = emptyList(), bytes = size, total = size, pack = false) }
        platform.deleteTree(d.dir)
    }
    /** The book [some] (of one novel) go in: the one its others are in, else one named as it is, never another's. */
    private suspend fun bookOf(some: List<Download>): String {
        val d = some[0]; val top = d.dir.substringBeforeLast('/')
        every.firstOrNull { it.inBook != null && !it.found && it.title.key == d.title.key && it.space == d.space && it.path?.substringBeforeLast('/') == top }?.path?.takeIf { platform.fileThere(it) }?.let { return it }
        val name = fileName(d.title.name, 80).ifEmpty { d.id }
        return generateSequence(1) { it + 1 }.map { n -> "$top/$name" + (if (n == 1) "" else " ($n)") + ".epub" }.first { !platform.fileThere(it) }
    }
    private suspend fun bind(some: List<Download>) {
        val d = some[0]; val book = d.path?.takeIf { d.inBook != null } ?: bookOf(some); val x = store.known(d.title)
        val add = some.map { c ->
            val words = (if (c.inBook != null) boundChapter(platform, c.path!!, c.inBook, null, platform::pagePath) else platform.readBytes(c.path!!)?.decodeToString()?.let { passages(it, here = c.dir) }) ?: throw SaveError(tr("This chapter has no words"))
            val said = LinkedHashMap<String, List<Passage>>()
            if (c.inBook != null) for (l in boundIn(platform, c.path!!).orEmpty().firstOrNull { it.id == c.inBook }?.langs.orEmpty()) boundChapter(platform, c.path, c.inBook, l, platform::pagePath)?.let { said[l] = it }
            val stem = NOVEL_PAGE.removeSuffix(".html") + "."
            for (f in platform.filesIn(c.dir).map(::nameOf)) if (f.startsWith(stem) && f != NOVEL_PAGE && f.endsWith(".html")) platform.readBytes("${c.dir}/$f")?.let { said[f.removePrefix(stem).removeSuffix(".html")] = passages(it.decodeToString(), here = c.dir) }
            ToBind(Bound(c.inBook ?: c.id, c.label, c.number, c.at), words, said)
        }
        val listed = x?.episodes.orEmpty().withIndex().associate { it.value.data to it.index }
        val places = every.filter { it.title.key == d.title.key && it.space == d.space }.mapNotNull { c -> listed[c.data]?.let { (c.inBook ?: c.id) to it } }.toMap()
        // As its source lists them; where it isn't known, by their numbers.
        fun order(l: List<Bound>) = if (l.all { it.id in places }) l.sortedBy { places[it.id] } else l.sortedBy { MangaParts.numberIn(it.name) ?: it.number?.toDouble() ?: Double.MAX_VALUE }
        val sizes = bindBook(platform, book, "urn:streamlah:" + md5(d.title.key), d.title.name, x?.cast?.firstOrNull()?.name, x?.plot, store.source(d.title.source)?.lang, add, emptySet(), ::order,
            { d.title.poster?.takeIf { it.startsWith("http") }?.let { u -> try { withTimeoutOrNull(20_000) { platform.send(u, mapOf("User-Agent" to PICTURE_AGENT), null) }?.takeIf { it.ok && it.bytes.isNotEmpty() }?.bytes } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } } }, swapTo(book))
        val here = some.filter { d(it.id)?.pack == true }.map { it.id }.toSet()
        every = every.map { c -> if (c.id !in here) c else { val b = sizes[c.inBook ?: c.id] ?: c.bytes; c.copy(path = book, inBook = c.inBook ?: c.id, bytes = b, total = b, pack = false) } }; keep()
        for (c in some) if (c.id in here) platform.deleteTree(c.dir)
        // Taken away while they were put in: out again. A space locked meanwhile has them in their folders still, and puts them in anew.
        val gone = some.filter { it.id !in here && it.space == inSpace }
        if (gone.isNotEmpty()) unbind(book, gone.map { it.id }.toSet())
    }
    /** Chapters taken out of a book, which goes with its last. */
    private suspend fun unbind(book: String, ids: Set<String>) {
        val had = boundIn(platform, book) ?: return
        if (had.none { it.id in ids }) return
        if (had.all { it.id in ids }) { swapping.withLock { platform.delete(book) }; return }
        val f = platform.readingAt(book) { r -> runCatching { Epub(BookZip(r)).facts(nameOf(book)) }.getOrNull() } ?: return
        bindBook(platform, book, "", f.title, f.author, f.about, f.lang?.takeIf { it != "und" }, emptyList(), ids, { it }, { null }, swapTo(book))
    }
    /** The files of those of [gone] kept in one: a CBZ taken away, a chapter out of its book. */
    private suspend fun dropPacked(gone: List<Download>) {
        // One being packed now is waited for: it leaves nothing behind.
        if (gone.none { it.packed || it.pack }) return
        val some = gone.filter { it.packed }
        packing.withLock {
            for (d in some) if (d.inBook == null) platform.delete(d.path!!)
            for ((book, l) in some.filter { it.inBook != null }.groupBy { it.path!! }) try { unbind(book, l.map { it.inBook!! }.toSet()) } catch (e: CancellationException) { throw e } catch (e: Throwable) { platform.note("take out of the book: ${e.message}") }
        }
    }

    private fun parts() = downloadParts(store.prefs.downloadParts, platform.lowMemory)
    /**
     * [Platform.save], begun again where nothing has come of it for a while ([beginsWithin]): a server that takes the first
     * request and never answers it answers the next, as Pause and Resume had it. Twice at most, then as long as it takes.
     */
    private suspend fun saving(stream: Stream, dir: String, name: String, most: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit): String {
        repeat(2) {
            val heard = kotlinx.coroutines.flow.MutableStateFlow(false)
            val path = coroutineScope {
                val work = async { platform.save(stream, dir, name, most, parts(), wants) { b, t, p -> heard.value = true; told(b, t, p) } }
                val watch = launch { delay(if (stream.plain) beginsWithin else beginsWithin + RELAY_MS); if (!heard.value) work.cancel() }
                try { work.await() } catch (e: CancellationException) { currentCoroutineContext().ensureActive(); null } finally { watch.cancel() }
            }
            if (path != null) return path
        }
        return platform.save(stream, dir, name, most, parts(), wants, told)
    }
    /** How long a download's first bytes are waited for before it is asked for again, in ms (an extension's, [RELAY_MS] more: the engine is asked first). */
    internal var beginsWithin = 12_000L
    /** Why [s] sends nothing now, a little of it asked for; null where it comes. */
    private suspend fun answers(s: Stream, d: Download, most: Int): Throwable? = try {
        if (withTimeoutOrNull(20_000) { platform.pace(store.torrents.forSaving(s, d.season, d.number), most, 64_000) } != null) null else SaveError(tr("It stopped"))
    } catch (e: CancellationException) { throw e } catch (e: Throwable) { e }
    /** How far a download was when its link was last asked for anew. */
    private val renewed = HashMap<String, Float>()
    private suspend fun save(d: Download) {
        if (d.manga) return saveChapter(d)
        if (d.novel) return saveNovelChapter(d)
        if (d.song != null) return saveSong(d)
        if (d.spoken != null) return saveSpoken(d, d.spoken)
        val got = store.links(d.title, d.data)
        val size = if (d.size > 0) d.size else 0
        // A torrent's magnet through the debrid service, which hands back a link to download as any other.
        val able = got.links.filter { it.type != "DASH" && !it.drm && (if (it.torrent) store.torrents.saveable(it) else it.url.startsWith("http")) }
        if (able.isEmpty()) throw SaveError(if (got.links.isEmpty()) tr("No streams found") else if (got.links.any { it.torrent }) store.torrents.unsaveable() else tr("This source's streams can't be saved"), stale = got.links.isEmpty())
        // The one it began with, so what is there can be gone on with; then the size asked for.
        val order = if (d.only) able.filter { it.name == d.from }.ifEmpty { throw SaveError(tr("That stream isn't there any more")) } else ranked(able.filter { it.name !in d.skip }.ifEmpty { throw SaveError(tr("No other stream to try")) }, size, sound = soundsOf(store.prefs), files = if (d.larger) 1 else -1, mine = mineOf(store.prefs)).let { r -> r.filter { it.name == d.from } + r.filter { it.name != d.from } }
        var last: Throwable? = null
        // One whose server refuses its link at once (a file many have taken today, a link that is dead as it is given: HubCloud's, most of them) isn't counted: another server may be the seventh.
        var tried = 0
        for (s in order.take(20)) {
            if (tried >= 6) break
            // Another stream's pieces are of no use to this one.
            val anew = last != null || d.from != null && d.from != s.name && !d.only
            // What is there is thrown away only for one that answers: a line that is down has every server failing.
            if (anew && (d(d.id)?.part ?: 0f) > .01f) {
                val fails = answers(s, d, size)
                if (fails != null) { if (last == null) last = fails; if ((fails as? SaveError)?.stale != true) tried++; continue }
            }
            if (anew) { platform.deleteTree(d.dir); renewed.remove(d.id) }
            // Counted from nothing with its pieces gone: how far the last one's came would pass for this one's.
            change(d.id) { if (anew) it.copy(from = s.name, quality = s.quality, part = 0f, bytes = 0, total = -1) else it.copy(from = s.name, quality = s.quality) }
            try {
                // A torrent: the debrid service's link to it, asked for each time (they don't last).
                val link = store.torrents.forSaving(s, d.season, d.number)
                val langs = d.langs ?: downloadLangs(store.prefs); val sounds = d.sounds ?: downloadSounds(store.prefs)
                val stem = fileStem(d.title, d.season, d.number, d.name, d.film)
                // A picture without its sound (the sound in a file of its own) leaves a little of the way for that.
                val share = if (s.audio.isEmpty()) 1f else .85f
                fun told(before: Long, from: Float, of: Float) = { bytes: Long, total: Long, part: Float -> scope.launch { if (d(d.id)?.state == Saved2.Running) { change(d.id, false) { it.copy(bytes = before + bytes, total = if (total < 0) -1 else before + total, part = from + part * of) }; tell() } }; Unit }
                val path = saving(link, d.dir, stem, size, { type, l -> if (type == "AUDIO") wantsSound(sounds, l) else langs.any { saysLanguage(l, it) } }, told(0, 0f, share))
                // Its sound, where the picture has none of its own ([soundsKept]), each in a folder of its own, as the saver goes on from what is in one; played with
                // the picture. Without the first it would be mute; another that its server refuses is left out.
                val apart = soundsKept(s.audio, sounds); val audio = ArrayList<String>(); val audioLangs = ArrayList<String>(); var had = platform.treeBytes(d.dir)
                for ((i, a) in apart.withIndex()) {
                    val dir = "${d.dir}/audio" + if (i > 0) "/${i + 1}" else ""
                    try {
                        audio += saving(Stream(s.name, a.url, 0, "VIDEO", s.headers, false), dir, "$stem audio" + (if (i > 0) " ${i + 1}" else ""), 0, { _, _ -> false }, told(had, share + (1 - share) * i / apart.size, (1 - share) / apart.size))
                        audioLangs += a.lang; had += platform.treeBytes(dir)
                    } catch (e: SaveError) { if (i == 0 || e.full) throw e; platform.deleteTree(dir) }
                }
                // Named as the video is, so other players find them beside it.
                val video = path.substringAfterLast('/').substringBeforeLast('.').takeIf { !path.endsWith(".m3u8") } ?: fileName(stem).ifEmpty { "video" }
                val inside = if (path.endsWith(".m3u8")) emptyList() else streamTexts(d.dir, path, emptyList())
                // Those inside the video file itself, which come with it.
                val within = videoTexts(path)
                // Its subtitles: one in each language chosen, those made for this stream first. Where it has none of them, those that say no language known here ("Subtitle") may be.
                val near = forStream(got.subtitles, s)
                val mine = langs.mapNotNull { l -> if (l in within || inside.any { saysLanguage(it.lang, l) }) null else near.firstOrNull { saysLanguage(it.lang, l) } }
                    .ifEmpty { if (langs.isEmpty() || inside.isNotEmpty()) emptyList() else near.filter { x -> spokenIn(x.lang) == null }.take(2) }
                // One to translate from, where one chosen isn't here and is to be translated: kept though not chosen, where it is the source's apart.
                val here = (near.mapNotNull { spokenIn(it.lang) } + within + inside.map { it.lang }).distinct()
                val base = if (d.translate && langs.any { it !in here }) translateBase(here, d.translateFrom)?.takeIf { it !in langs && it !in within && inside.none { x -> x.lang == it } } else null
                val kept = mine + listOfNotNull(base?.let { b -> near.firstOrNull { saysLanguage(it.lang, b) } })
                val from = sourceLabel(d.title)
                val texts = inside + kept.distinctBy { it.url }.mapIndexedNotNull { i, x -> keepText(d.dir, video, x, link, from) }
                val bytes = platform.treeBytes(d.dir) + audio.indices.sumOf { i -> platform.treeBytes(audio[i].substringBeforeLast('/')) }
                val up = loosen(d, path, audio, texts)
                change(d.id) { it.copy(state = Saved2.Done, path = up?.path ?: path, bytes = bytes, total = bytes, part = 1f, texts = up?.texts ?: texts, why = null, at = platform.now(), audio = up?.audio ?: audio, audioLangs = audioLangs, inside = within, loose = up != null) }
                tell(); sayDone(d, tr("{1} is downloaded", if (d.film) d.title.name else (d.title.name + "  " + place(d.season, d.number).orEmpty()).trim()))
                // Those the source hasn't, once it can be watched: online, then translated, where chosen.
                val missing = langs.filter { l -> l !in within && texts.none { saysLanguage(it.lang, l) } }
                if (missing.isNotEmpty()) scope.launch { fillIn(d.id, missing, d.translate) }
                return
            } catch (e: CancellationException) { throw e } catch (e: Throwable) { last = e; if ((e as? SaveError)?.stale != true) tried++; if (e is SaveError && e.full) throw e; 
                // The line dropped, with some of it here: the same again. Its link aged on the way (HubCloud's storage changes its keys within the hour): a new one asked
                // for ([run]) and gone on with, not all of it thrown away for another server's; unless nothing came of the last new one: its server
                // is gone, and asked for alone it failed each time it was resumed, until it was deleted (Silent Monarch, Discord).
                val part = d(d.id)?.part ?: 0f
                if (part > .01f && (e !is SaveError || e.stale) && part > (renewed[d.id] ?: 0f) + .003f) { renewed[d.id] = part; throw e } }
        }
        throw last ?: SaveError(tr("No streams found"), stale = true)
    }

    /** What plays it from here; null where it isn't (whole). */
    fun local(t: Title, data: String): Streams? {
        val d = of(t, data)?.takeIf { it.state == Saved2.Done } ?: return null
        val path = d.path?.takeIf { platform.fileThere(it) } ?: return null
        // Its sound in a file of its own: where that is gone, the picture alone would play mute.
        if (d.audio.any { !platform.fileThere(it) }) return null
        return Streams(listOf(Stream(tr("Downloaded"), "file://$path", d.quality, if (path.endsWith(".m3u8")) "M3U8" else "VIDEO", emptyMap(), false, audio = d.audio.mapIndexed { i, a -> AudioFile(d.audioLangs.getOrElse(i) { "" }, "file://$a") })), d.texts.filter { platform.fileThere(it.path) }.map { Subtitle(it.lang, "file://${it.path}", emptyMap(), it.kind) })
    }
    /** The one whose file didn't play: its source's streams are asked for once instead ([localToPlay]). */
    private var passed: String? = null
    /** [url], which didn't play, was the download of [t]'s [data]: said, and passed over the next time it is asked for. False where it wasn't one, or has no source to go to. */
    fun passOver(t: Title, data: String, url: String?): Boolean {
        if (url?.startsWith("file:") != true || t.source == DIRECT || t.onDevice || local(t, data)?.links?.none { it.url == url } != false) return false
        passed = t.key + "|" + data; store.notice = shut()
        return true
    }
    private fun shut() = tr("This download can't be opened, so it plays from its source. Removing it and downloading it again may help.")
    /**
     * [local], where its file may be read. Android says a file is there though it won't open it (kept before the app was installed
     * again, or the leave to see videos taken back): the player failed on it and, unsaid, the other sources were searched for what is
     * on the device (YUMENOVA, Discord). The leave is asked for; without it, that is said, and its source plays it.
     */
    suspend fun localToPlay(t: Title, data: String): Streams? {
        val here = local(t, data) ?: return null
        if (passed == t.key + "|" + data) { passed = null; return null }
        val path = of(t, data)?.path ?: return here
        if (platform.fileOpens(path) || platform.asksToFind && platform.mayFind() && platform.fileOpens(path)) return here
        store.notice = shut()
        return null
    }
    /** To play one, with the others of its title after it; null where it plays here (a song, in Music's player). */
    fun play(d: Download): Screen? {
        d.song?.let { s -> val songs = all.filter { it.title.key == d.title.key && it.state == Saved2.Done }.mapNotNull { it.song }; store.music.player.play(songs, songs.indexOfFirst { it.key == s.key }.coerceAtLeast(0)); store.music.player.open = true; return null }
        val line = all.filter { it.title.key == d.title.key && it.state == Saved2.Done && it.dub == d.dub }.sortedWith(compareBy({ it.season ?: 1 }, { it.number ?: 0 }))
        val left = store.progress(d.title)?.takeIf { it.data == d.data }; val at = left?.positionMs ?: 0
        // A chapter is read, among the title's others (asked for when it opens, as from Keep watching).
        if (d.manga) return Screen.Read(d.title, line.map { it.episode }, line.indexOfFirst { it.id == d.id }.coerceAtLeast(0), at.toInt(), partial = true, startWithin = left?.within ?: 0f)
        if (d.novel) return Screen.Novel(d.title, line.map { it.episode }, line.indexOfFirst { it.id == d.id }.coerceAtLeast(0), left?.within ?: 0f, partial = true)
        return Screen.Play(d.title, if (d.film) listOf(Episode(d.title.name, null, null, d.data, null, null, null)) else line.map { it.episode }, if (d.film) 0 else line.indexOfFirst { it.id == d.id }.coerceAtLeast(0), at, d.art)
    }
    /** Watched to the end, and not wanted any more. */
    /** [data] of [t] watched to its end: taken away where the person wants it so, and the next few of [after] downloaded where it was and they want that. */
    fun watched(t: Title, data: String, after: List<Episode> = emptyList()) {
        val had = of(t, data)
        if (store.prefs.downloadsGo) had?.takeIf { it.state == Saved2.Done }?.let { remove(listOf(it.id), ask = false) }
        // Kept ahead: the next ones that aren't here yet, at the size it was asked at.
        val ahead = store.prefs.downloadsAhead
        if (ahead <= 0 || had == null || had.film || had.reading || had.song != null) return
        val next = after.take(ahead).filter { of(t, it.data) == null }
        if (next.isNotEmpty()) add(t, next, false, had.art, had.size)
    }
}

/**
 * Where a song kept is shown among Downloads (in Music): its album's or its artist's, as one title; a sound kept from a YouTube
 * video in one folder, YouTube, as Music has its playlist (each video's channel a title of its own was a page of one-song folders).
 */
fun musicFolder(s: Song): Title =
    if (s.source == YouTubeSound.SOURCE) Title("YouTube", YOUTUBE_FOLDER, s.source, s.art, type = MUSIC)
    else Title(s.album ?: s.artist ?: s.title, "music:" + (s.albumId ?: s.artistId ?: s.id), s.source, s.art, type = MUSIC)
/** The YouTube folder's address among Downloads (its key, with its source). */
const val YOUTUBE_FOLDER = "music:youtube"
/** A song kept from YouTube before there was a YouTube folder, or before it was named so: in it, its name and artist as its video's name says them. */
private fun inFolder(d: Download): Download = d.song?.takeIf { it.source == YouTubeSound.SOURCE }?.let { s ->
    val (called, by) = YouTubeSound.named(s.title, s.artist)
    if (d.title.url == YOUTUBE_FOLDER && called == s.title && by == s.artist) return d
    val named = s.copy(title = called, artist = by)
    d.copy(title = musicFolder(named), song = named, name = called)
} ?: d
