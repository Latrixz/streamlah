package com.streamlah

import androidx.compose.runtime.Immutable

/** A file in a folder of downloads: its path, its size and when it was made (ms). */
class FoundFile(val path: String, val size: Long, val at: Long)
/** A video found in a title's folder: which episode its folder or its name says it is, and what lies beside it for it. */
@Immutable class FoundVideo(val path: String, val season: Int?, val number: Int?, val name: String?, val size: Long, val at: Long, val texts: List<SavedText>, val audio: List<String>,
    /** A manga chapter's pictures, in order ([path] the first); empty for the rest. */ val pages: List<String> = emptyList(),
    /** Chapters in one file (a CBZ, a novel's EPUB): the file lies in the title's own folder; [inBook]: which of the book's it is ([Bound.id]). */ val packed: Boolean = false, val inBook: String? = null) {
    /** The folder it lies in: a chapter's or a song's own. */
    val dir get() = path.replace('\\', '/').substringBeforeLast('/')
}
/** A title's folder of videos: its [name] (and [year], where it ends in one), the folder of its [kind] it is in (null: as before there were such). */
@Immutable class FoundTitle(val name: String, val year: Int?, val kind: String?, val film: Boolean, val videos: List<FoundVideo>)

/** A private space's folder says so at its end ([Downloads.spaceMark]): "Title [3fa2]", or "Title [3fa2] (2)". */
private val spaceEnd = Regex(" (\\[[0-9a-f]{4}])( \\(\\d{1,2}\\))?$")
/** Another of the same name beside it: "Title (2)". */
private val copyEnd = Regex(" \\(\\d{1,2}\\)$")
/** An episode as [Downloads.fileTag] says it: "S01E02 Name", "E89 Episode 89", or a name alone. */
private val tagged = Regex("^(?:S(\\d{1,4}))?E(\\d{1,5})(?: (.*))?$")
private val textEnds = setOf("srt", "ass", "ssa", "vtt", "ttml")

/**
 * The films and episodes among [files], as this app puts them under [base] now and did before (Discord: jeckson, whose list was empty with
 * every file still in Download/StreamLah): "Anime/Title/Title S01E02 Name.mkv", "Title/S01E02 Name/file.mkv", "Movies/Title/file.mkv".
 * [mark]: the open private space's own ("[3fa2]"); null outside. A private space's are listed nowhere else, not even that there are any:
 * neither one so marked, nor one hidden from galleries (.nomedia). [strict]: only those named as this app names them. Manga, novels and music too ([keptIn]), and audiobooks, their parts sounds; nothing of what isn't whole.
 */
fun foundIn(base: String, files: List<FoundFile>, mark: String? = null, strict: Boolean = false): List<FoundTitle> {
    val root = base.replace('\\', '/').trimEnd('/')
    class At(val file: FoundFile, val path: String, val rest: List<String>)
    val folders = LinkedHashMap<Pair<String?, String>, MutableList<At>>()
    for (f in files) {
        val path = f.path.replace('\\', '/')
        if (!path.startsWith("$root/")) continue
        val parts = path.removePrefix("$root/").split('/')
        val kind = parts[0].takeIf { it in kindFolders && parts.size > 2 }
        val at = if (kind != null) 1 else 0
        // Not in a title's folder: not one of ours.
        if (parts.size < at + 2) continue
        folders.getOrPut(kind to parts[at]) { mutableListOf() } += At(f, path, parts.drop(at + 1))
    }
    val out = ArrayList<FoundTitle>()
    for ((where, all) in folders) {
        val (kind, folder) = where
        if (kind != null && kind !in setOf("Anime", "Shows", "Shorts", "Movies", BOOKS) + foldered) continue
        val end = spaceEnd.find(folder)
        if (end?.groupValues?.get(1) != mark) continue
        if (mark == null && all.any { it.rest.last() == ".nomedia" }) continue
        val called = (if (end != null) folder.substring(0, end.range.first) else folder.replace(copyEnd, "")).trim()
        // One made by a number, before titles named them: which title it is isn't said, nor whether a private space's.
        if (called.isEmpty() || kind == null && folder.length in 11..13 && folder.any { it.isDigit() } && folder.all { it.isDigit() || it in 'a'..'z' }) continue
        if (kind in foldered) {
            // A chapter in a file of its own (a CBZ), a novel's in one book: which are in that, and whose they are, is read after ([Downloads.unlisted]).
            val end1 = when (kind) { "Manga" -> ".cbz"; "Novels" -> ".epub"; else -> null }
            val packed = all.filter { a -> end1 != null && a.rest.size == 1 && a.file.size > 0 && a.rest[0].endsWith(end1, true) && !a.rest[0].startsWith(".") }.map { a ->
                val name = a.rest[0].substringBeforeLast('.').replace(copyEnd, "").trim()
                FoundVideo(a.file.path, null, MangaParts.numberIn(name)?.toInt(), name, a.file.size, a.file.at, emptyList(), emptyList(), packed = true) }
            val kept = keptIn(kind!!, all.filter { it.rest.size == 2 }.groupBy({ it.rest[0] }, { it.file }), strict, called)
            (if (packed.isEmpty()) kept else (kept + packed).sortedWith(compareBy({ MangaParts.numberIn(it.name) ?: Double.MAX_VALUE }, { it.name }))).takeIf { it.isNotEmpty() }?.let { out += FoundTitle(called, null, kind, false, it) }; continue
        }
        val listed = all.filter { it.rest.last() == "index.m3u8" }.map { it.path.substringBeforeLast('/') }.toSet()
        fun ext(n: String) = n.substringAfterLast('.', "").lowercase()
        // In the title's folder, or an episode's in it; a sound's own folder is its video's.
        val whole = all.filter { a -> a.rest.size <= 2 && a.file.size > 0 && (if (a.rest.last() == "index.m3u8") true else ext(a.rest.last()).let { if (kind == BOOKS) it in videoFileEnds else it != "m4a" && it != "mp3" && isVideoFile(a.rest.last()) } && a.path.substringBeforeLast('/') !in listed) && !(a.rest.size == 2 && a.rest[0] == "audio") }
        // One still on its way has its pieces beside it.
        val coming = all.filter { val n = it.rest.last(); n.endsWith(".part") || n == "plan" }.map { it.path.substringBeforeLast('/') }.toSet()
        val here = whole.filter { it.path.substringBeforeLast('/') !in coming && !(it.rest.size == 1 && kind == "Movies" && all.any { x -> x.rest.size == 2 && x.rest[0] == "audio" && x.rest[1].endsWith(".part") }) }
        if (here.isEmpty()) continue
        fun stem(a: At) = a.rest.last().substringBeforeLast('.')
        /** What the file or its folder says of the episode, after the title's own name; null where it says nothing of one. */
        fun tag(a: At): String? {
            if (a.rest.size == 2) return a.rest[0].replace(copyEnd, "").trim()
            val s = stem(a); val t = fileName(called)
            return if (s.length > t.length && s.startsWith("$t ")) s.removePrefix("$t ").replace(copyEnd, "").trim().takeIf { it.isNotEmpty() } else null
        }
        val film = here.none { it.rest.size == 2 } && kind != "Shows" && kind != "Shorts" && (kind == "Movies" || here.size == 1 && tag(here[0])?.let { tagged.matches(it) } != true)
        val ours = if (!strict) here else if (kind == null) emptyList() else here.filter { a -> if (film) stem(a) == fileName(called) else tag(a)?.let { tagged.matches(it) } == true }
        if (ours.isEmpty()) continue
        val videos = ours.map { a ->
            val dir = a.path.substringBeforeLast('/'); val s = stem(a); val list = a.rest.last() == "index.m3u8"
            val beside = all.filter { it.path.substringBeforeLast('/') == dir && it !== a }
            // Of two whose names begin alike, a file is the longer one's.
            val others = here.filter { it !== a && it.path.substringBeforeLast('/') == dir }.map { stem(it) }.filter { it.length > s.length }
            fun mine(n: String, sep: String) = if (list) !n.endsWith(".m3u8") else n.startsWith(s + sep) && others.none { n.startsWith(it + sep) }
            val texts = beside.filter { it.file.size > 0 && ext(it.rest.last()) in textEnds && mine(it.rest.last(), ".") }.sortedBy { it.path }.map { x ->
                val e = ext(x.rest.last()); val n = x.rest.last().dropLast(e.length + 1)
                val said = (if (list) Regex("\\.\\d+\\.(.+)$").find(n)?.groupValues?.get(1) ?: n else n.removePrefix(s)).trim('.').replace(Regex("^\\d+\\."), "").replace(Regex("\\.\\d+$"), "")
                SavedText(spokenIn(said) ?: said.ifEmpty { "Subtitle" }, x.file.path, e)
            }
            val sound = beside.filter { it.file.size > 0 && mine(it.rest.last(), " audio") && Regex("^ audio( \\d+)?\\.[a-z0-9]+$").matches(it.rest.last().removePrefix(s)) } +
                all.filter { it.path.startsWith("$dir/audio/") && it.file.size > 0 && ext(it.rest.last()) in videoFileEnds && here.count { h -> h.path.substringBeforeLast('/') == dir } == 1 }
            val t = if (film) null else tag(a); val m = t?.let { tagged.matchEntire(it) }
            val (season, number) = when { film -> null to null; m != null -> m.groupValues[1].toIntOrNull() to m.groupValues[2].toIntOrNull(); else -> placeOfFile((t ?: s) + ".x") }
            val name = if (film) null else if (m != null) m.groupValues[3].ifEmpty { null } else t ?: s
            FoundVideo(a.file.path, season, number, name, (if (list) beside.sumOf { it.file.size } else 0) + a.file.size + sound.sumOf { it.file.size }, a.file.at, texts, sound.map { it.file.path })
        }
        val year = Regex("[ (](19\\d\\d|20\\d\\d)\\)?$").find(called)?.takeIf { it.range.first > 0 }
        out += FoundTitle(called, year?.groupValues?.get(1)?.toInt(), kind, film, videos.sortedWith(compareBy({ it.season ?: 1 }, { it.number ?: 0 }, { it.path })))
    }
    return out
}
/** The folder of audiobooks. */
internal const val BOOKS = "Audiobooks"
/** The kinds kept a folder each: "Manga/Title/Chapter 1/0001.jpg", "Novels/Title/Chapter 1/chapter.html" (or "Manga/Title/Chapter 1.cbz", "Novels/Title/Title.epub"), "Music/Artist/Song/Artist - Song.m4a". */
internal val foldered = setOf("Manga", "Novels", "Music")
private val pictureEnds = setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "img")
/** A page as this app names it: by its number, and before that, one from an extension by a sum of its address. */
private val numbered = Regex("^\\d{4}\\.[a-z]+$"); private val summed = Regex("^[0-9a-f]{32}\\.img$")
/** The chapters or songs of a title (an artist's folder: [by]) among its [folders], by name; one with a piece still coming isn't whole (Du5ht, Discord: 109 chapters and 102 songs weren't found, only films and episodes were looked for). */
private fun keptIn(kind: String, folders: Map<String, List<FoundFile>>, strict: Boolean, by: String): List<FoundVideo> = folders.mapNotNull { (folder, all) ->
    fun n(f: FoundFile) = f.path.replace('\\', '/').substringAfterLast('/')
    fun end(f: FoundFile) = n(f).substringAfterLast('.', "").lowercase()
    if (all.any { n(it).endsWith(".part") || n(it) == "plan" }) return@mapNotNull null
    val whole = all.filter { it.size > 0 }; val name = folder.replace(copyEnd, "").trim(); val size = whole.sumOf { it.size }
    fun one(f: FoundFile, pages: List<String> = emptyList()) = FoundVideo(f.path, null, if (kind == "Music") null else MangaParts.numberIn(name)?.toInt(), name, size, f.at, emptyList(), emptyList(), pages)
    when (kind) {
        "Manga" -> {
            val pictures = whole.filter { end(it) in pictureEnds }
            if (pictures.isEmpty() || strict && pictures.any { !numbered.matches(n(it)) && !summed.matches(n(it)) }) return@mapNotNull null
            // Named by a sum, their names say no order: they came one after the other, so their times do.
            val inOrder = if (pictures.any { summed.matches(n(it)) }) pictures.sortedWith(compareBy({ if (summed.matches(n(it))) 1 else 0 }, { if (summed.matches(n(it))) it.at else 0L }, ::n))
                else pictures.sortedWith(compareBy({ n(it).takeWhile(Char::isDigit).toLongOrNull() ?: Long.MAX_VALUE }, ::n))
            one(inOrder[0], inOrder.map { it.path })
        }
        "Novels" -> whole.firstOrNull { n(it) == NOVEL_PAGE }?.let { one(it) }
        else -> whole.filter { end(it) in videoFileEnds }.singleOrNull()?.takeIf { !strict || n(it).substringBeforeLast('.') == fileName("$by - $name") }?.let { one(it) }
    }
}.sortedWith(compareBy({ if (kind == "Music") 0.0 else MangaParts.numberIn(it.name) ?: Double.MAX_VALUE }, { it.name }))

/** Whether a title called [name] has the folder [folder]: its name as it is written in one ([Downloads.dirFor]). */
fun namesFolder(name: String, folder: String) = fileName(name, 80) == folder
/** [t]'s episode [d] is, by its place in [all]: the one of its season and number, else of its number where it is the only one; null where none is surely it. */
fun sameEpisode(d: Download, all: List<Episode>): Episode? {
    val n = d.number ?: return all.filter { it.name != null && it.name == d.name }.singleOrNull()
    val same = all.filter { it.number == n && (it.dub == null || d.dub == null || it.dub == d.dub) }
    return same.filter { (it.season ?: 1) == (d.season ?: 1) }.let { l -> l.firstOrNull()?.takeIf { l.distinctBy { it.season }.size == 1 } } ?: same.singleOrNull()?.takeIf { d.season == null || it.season == null }
}
