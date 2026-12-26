package com.streamlah

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit

/**
 * A shelf of the library as text: written out (to copy into a message, or keep as a .txt or a .csv), and read back in
 * from such a file or another app's list (Letterboxd's, IMDb's, a plain list of names), as anandver asked on Discord.
 */

/** What a title is in a list written out: films and shows apart, as asked. */
enum class ListKind(val word: String, val csv: String) {
    Films("Films", "Film"), Shows("Shows", "Show"), Manga("Manga", "Manga"), Novels("Novels", "Novel"), Other("Other", "Other");
    val label get() = tr(word)
}

private val filmTypes = setOf("Movie", "AnimeMovie", "Documentary")
private val showTypes = setOf("TvSeries", "Anime", "OVA", "AsianDrama", "Cartoon", "Live")

fun listKind(t: Title): ListKind = when {
    t.type == NovelParts.KIND -> ListKind.Novels
    t.type == MangaParts.KIND -> ListKind.Manga
    t.type in filmTypes -> ListKind.Films
    t.type in showTypes -> ListKind.Shows
    else -> ListKind.Other
}

/** "Name (2010)". */
private fun named(t: Title) = if (t.year != null) "${t.name} (${t.year})" else t.name

/** [titles] as a list to read or paste: [name] and how many, then each kind under its heading, one "- Name (year)" a line. */
fun listAsText(name: String, titles: List<Title>): String = buildString {
    append(name).append('\n').append(counted(titles.size, "title")).append('\n')
    for ((k, some) in titles.groupBy(::listKind).entries.sortedBy { it.key.ordinal }) {
        append('\n').append(k.label).append(" (").append(some.size).append(")\n")
        some.forEach { append("- ").append(named(it)).append('\n') }
    }
}

/** [titles] as a spreadsheet: Title, Year, Kind, then what brings each back here as it was (its type, source, link and poster). */
fun listAsCsv(titles: List<Title>): String = buildString {
    append("Title,Year,Kind,Type,Source,Link,Poster\r\n")
    for (t in titles.sortedBy { listKind(it).ordinal }) append(listOf(t.name, t.year?.toString().orEmpty(), listKind(t).csv, t.type.orEmpty(), t.source, t.url, t.poster.orEmpty()).joinToString(",", transform = ::cell)).append("\r\n")
}

private fun cell(s: String) = if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' } || s != s.trim()) "\"" + s.replace("\"", "\"\"") + "\"" else s

/** One title read from a list: its name, and its year, whether it is a film or a show (or [reads] as manga or a novel), and where it came from where the list says. */
data class ListLine(val name: String, val year: Int? = null, val film: Boolean? = null, val type: String? = null, val source: String? = null, val link: String? = null, val poster: String? = null, val reads: Media? = null) {
    /** As it was, where the list brought its source and link. */
    fun title(): Title? = if (source.isNullOrBlank() || link.isNullOrBlank()) null else Title(name, link, source, poster?.ifBlank { null }, type = type?.ifBlank { null }, year = year)
}

/** The titles in [text]: a spreadsheet with a Title or Name column (StreamLah's, Letterboxd's, IMDb's), or a list of names, one a line. */
fun readTitleList(text: String): List<ListLine> {
    val body = text.removePrefix("﻿")
    val rows = csvRows(body)
    val head = rows.firstOrNull()?.map { it.trim().lowercase() }.orEmpty()
    val nameAt = head.indexOfFirst { it == "title" || it == "name" }
    if (rows.size > 1 && head.size > 1 && nameAt >= 0) {
        fun at(vararg n: String) = n.firstNotNullOfOrNull { w -> head.indexOf(w).takeIf { it >= 0 } } ?: -1
        val year = at("year"); val kind = at("kind", "title type", "type"); val type = at("type"); val source = at("source"); val link = at("link"); val poster = at("poster")
        return rows.drop(1).mapNotNull { r ->
            fun get(i: Int) = r.getOrNull(i)?.trim()?.ifEmpty { null }
            val name = get(nameAt) ?: return@mapNotNull null
            ListLine(name, get(year)?.take(4)?.toIntOrNull(), filmOrShow(get(kind)), get(type).takeIf { source >= 0 }, get(source), get(link), get(poster), readingOf(get(kind)) ?: readingOfType(get(type)))
        }.distinctBy { listOf(it.name.lowercase(), it.year, it.source, it.link) }
    }
    // A list of names: a heading of ours (no mark before it, "Films (3)") says what those under it are.
    val lines = body.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val marked = lines.count { mark.containsMatchIn(it) }
    var film: Boolean? = null
    var reads: Media? = null
    val out = mutableListOf<ListLine>()
    for (line in lines) {
        val isMarked = mark.containsMatchIn(line)
        if (marked > 0 && !isMarked) { val h = line.replace(countAfter, ""); film = filmOrShow(h); reads = readingOf(h); continue }
        val bare = line.replace(mark, "").trim()
        val y = yearAfter.find(bare)
        val name = (if (y != null) bare.substring(0, y.range.first) else bare).trim()
        if (name.isNotEmpty()) out += ListLine(name, y?.groupValues?.get(1)?.toIntOrNull(), film, reads = reads)
    }
    return out.distinctBy { it.name.lowercase() to it.year }
}

private val mark = Regex("^(?:[-*•·–]|\\d{1,4}[.)])\\s+")
private val yearAfter = Regex("\\s*\\((\\d{4})\\)\\s*$")
private val countAfter = Regex("\\s*\\(\\d+\\)\\s*$")

/** Whether a kind (ours, IMDb's "TV Series", a heading in this language) says a film (true) or a show (false). */
private fun filmOrShow(s: String?): Boolean? {
    val w = s?.trim()?.lowercase() ?: return null
    if (w.isEmpty()) return null
    if (w == ListKind.Films.label.lowercase() || w in setOf("film", "films", "movie", "movies", "tv movie", "video", "short")) return true
    if (w == ListKind.Shows.label.lowercase() || w in setOf("show", "shows", "series", "tv series", "tv mini series", "tv", "tvseries", "tv show", "tv shows")) return false
    return null
}

/** Whether a kind or a heading (ours, in English or this language) says manga or novels: those are looked for in the sources of that kind. */
private fun readingOf(s: String?): Media? {
    val w = s?.trim()?.lowercase() ?: return null
    if (w.isEmpty()) return null
    if (w == ListKind.Manga.label.lowercase() || w in setOf("manga", "manhwa", "manhua", "comics", "webtoons", "webtoon")) return Media.Manga
    if (w == ListKind.Novels.label.lowercase() || w in setOf("novel", "novels", "light novels", "web novels")) return Media.Novels
    return null
}
private fun readingOfType(type: String?) = when (type) { MangaParts.KIND -> Media.Manga; NovelParts.KIND -> Media.Novels; else -> null }

/** Rows of a CSV, quoted cells (with commas, quotes and lines in them) as they were. */
private fun csvRows(s: String): List<List<String>> {
    val rows = mutableListOf<List<String>>(); var row = mutableListOf<String>(); val cell = StringBuilder()
    var quoted = false; var i = 0
    while (i < s.length) {
        val c = s[i]
        if (quoted) {
            if (c == '"') { if (s.getOrNull(i + 1) == '"') { cell.append('"'); i++ } else quoted = false } else cell.append(c)
        } else when (c) {
            '"' -> quoted = true
            ',' -> { row += cell.toString(); cell.clear() }
            '\r' -> {}
            '\n' -> { row += cell.toString(); cell.clear(); rows += row; row = mutableListOf() }
            else -> cell.append(c)
        }
        i++
    }
    if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString(); rows += row }
    return rows.filter { r -> r.any { it.isNotBlank() } }
}

/**
 * [w] as a title here: as it was where its source is here (or it is TMDB's or AniList's), else found on TMDB by its name and year.
 * Manga and novels ([reads], the shelf it goes to, else what the list says) are looked for by name in the sources of that kind
 * installed here: a list of manga imported into Novels finds their novels (Discord, Dusht: export the manga, import them as novels).
 */
suspend fun Store.findListed(w: ListLine, reads: Media? = null): Title? {
    val kind = reads ?: w.reads
    w.title()?.let { t -> if ((kind == null || readingOfType(t.type) == kind) && (t.source == TMDB || t.source == ANILIST || source(t.source) != null)) return t }
    if (kind != null) return findToRead(w.name, kind)
    if (!explore.hasKey) return null
    for (show in w.film?.let { listOf(!it) } ?: listOf(false, true)) {
        val hit = runCatching { explore.lookUp(w.name, w.year, show) }.getOrNull() ?: continue
        return Title(hit.name, (if (show) "tv/" else "movie/") + hit.tmdb, TMDB, hit.poster, null, if (show) "TvSeries" else "Movie", hit.year, hit.score)
    }
    return null
}

/** The sources installed here of [kind] (manga or novels), as Search has them. */
fun Store.sourcesToRead(kind: Media) = sources.filter { kind in prefs.mediaOf(it) }

/** A title of [kind] named [name] ([sameName]) in the sources of that kind, asked one after another until one has it; null where none does. */
suspend fun Store.findToRead(name: String, kind: Media): Title? {
    for (s in sourcesToRead(kind)) {
        val hits = runCatching { kotlinx.coroutines.withTimeoutOrNull(40_000) { search(s, name)?.items } }.getOrNull().orEmpty()
        hits.firstOrNull { sameName(it.name, name) }?.let { return it }
    }
    return null
}

/** [wanted] put in My list, or collection [id] ([Store.addTitles]), each found as [findListed] does: the titles found, and the names of those not. */
suspend fun Store.takeList(id: String?, wanted: List<ListLine>, reads: Media? = null): Pair<List<Title>, List<String>> {
    val gate = kotlinx.coroutines.sync.Semaphore(4)
    val got = coroutineScope { wanted.map { w -> async { gate.withPermit { w to findListed(w, reads) } } }.awaitAll() }
    val found = got.mapNotNull { it.second }
    if (found.isNotEmpty()) addTitles(id, found)
    return found to got.filter { it.second == null }.map { it.first.name }
}

/** The titles in [text] put in My list or collection [id] ([takeList]), manga or novels where [reads] says (Manga's or Novels' shelf); what came of it said as it ends. */
fun Store.importList(id: String?, text: String, reads: Media? = null) {
    val wanted = readTitleList(text)
    if (wanted.isEmpty()) { notice = tr("No titles were found in that file"); return }
    val reading = wanted.mapNotNull { reads ?: it.reads }.toSet()
    when (reading.firstOrNull { sourcesToRead(it).isEmpty() }) {
        Media.Novels -> { notice = tr("Install a source of novels first"); return }
        Media.Manga -> { notice = tr("Install a source of manga first"); return }
        else -> {}
    }
    notice = tr("Importing…")
    scope.launch {
        val (found, missed) = takeList(id, wanted, reads)
        notice = when {
            missed.isEmpty() -> tr("Added {1}", counted(found.size, "title"))
            !explore.hasKey && found.isEmpty() && reading.isEmpty() -> tr("Titles are found by name on TMDB. Add a TMDB key in Settings first")
            else -> tr("Added {1}. Not found: {2}", counted(found.size, "title"), missed.take(6).joinToString(", ") + if (missed.size > 6) " +" + (missed.size - 6) else "")
        }
    }
}

/** A shelf's own: copied as text, kept as a text file or a spreadsheet, or a list imported into it ([id], null for My list). */
fun exportSheet(store: Store, nav: Nav, name: String, titles: List<Title>, id: String?, reads: Media? = null) {
    val file = name.filter { it.isLetterOrDigit() || it == ' ' || it == '-' }.trim().replace(' ', '-').ifEmpty { "Streamlah" } + "-" + store.platform.todayAt()
    fun keep(ext: String, text: String) { if (!store.platform.saveFile("$file.$ext", text) { store.notice = tr("List saved") }) store.notice = tr("This device has nothing to choose a file with") }
    val out = if (titles.isEmpty()) emptyList() else listOf(
        if (store.platform.isTv) null else Doing(tr("Copy as text"), Icons.copy) { store.notice = if (store.platform.copy(listAsText(name, titles))) tr("Copied") else tr("It couldn't be copied") },
        Doing(tr("Save as a text file"), Icons.paper) { keep("txt", listAsText(name, titles)) },
        Doing(tr("Save as a spreadsheet (CSV)"), Icons.grid) { keep("csv", listAsCsv(titles)) },
    )
    val about = when (reads) {
        Media.Novels -> tr("Names imported here are looked for in your novel sources. A list of your manga finds their novels")
        Media.Manga -> tr("Names imported here are looked for in your manga sources")
        else -> tr("Films and shows apart. A spreadsheet brings each title back here as it was")
    }
    nav.sheet = menuOf(name, counted(titles.size, "title"), out + Doing(tr("Import a list"), Icons.plus, 2, note = about) {
        store.pickText { store.importList(id, it, reads) }
    }, art = titlesArt(titles))
}
