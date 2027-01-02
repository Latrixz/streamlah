package com.streamlah

import kotlinx.serialization.Serializable

/*
 * The library's update, as Mihon's: every manga and novel saved (My list and the collections) is asked for its chapters,
 * every so many hours while the app is open ([Prefs.libraryEvery]) or by hand (Update, or the library pulled down). What
 * each had is kept on this device ([ChapterLog], library-chapters.json; a private space's only while it is open): how many
 * of them are unread shows on its poster, the chapters not there before go to Updates, and they download by themselves
 * where the person said so ([Prefs.downloadNew]). Nothing here is synced: it is what the sources said, asked again on each
 * device; what was read, which it is counted against, syncs as ever.
 */

/** A title one reads, chapter by chapter: a manga or a novel. What the library's update asks for. */
val Title.forReading get() = type == MangaParts.KIND || type == NovelParts.KIND

/** A saved title as the library's update last found it. */
@Serializable data class Shelved(
    /** Its chapters by their ids ([Episode.id]), a chapter once, in the source's order. */
    val ids: List<String> = emptyList(),
    /** When it was last asked, and when chapters it hadn't had before were last found. */
    val at: Long = 0, val newAt: Long = 0,
    /** Its source says it is finished. */
    val ended: Boolean = false,
    /** Not asked here yet, but brought from a Mihon backup, whose chapters went up to this number: those after it are new. */
    val upTo: Float? = null,
    /** When its newest chapter was put up, as its source says (ms); 0 where it says of none. */
    val latest: Long = 0,
    /** Its genres say it is for adults ([nsfwByGenre]), whatever its source is. */
    val nsfw: Boolean = false,
)

/**
 * Whether a title's genres say it is for adults: most sources hold both (MangaDex, a list calls such "mixed"), so the source
 * alone doesn't tell. Only what says so outright: Mature, Smut and Ecchi are on much that isn't.
 */
fun nsfwByGenre(genres: List<String>) = genres.any { g -> g.substringAfterLast(':').trim().lowercase() in NSFW_GENRES }
private val NSFW_GENRES = setOf("hentai", "adult", "adults only", "erotica", "porn", "pornographic", "pornography", "nsfw", "18+", "+18", "r18", "r-18", "r18+")

/** A chapter's date as a source gives it, in ms (Mihon's and Mangayomi's are, some are in seconds); none where it is 0 or isn't a number. */
fun uploadedAt(s: String?): Long? {
    val n = s?.trim()?.toDoubleOrNull()?.toLong()?.takeIf { it > 0 } ?: return null
    return if (n < 100_000_000_000L) n * 1000 else n
}

/** A chapter the library's update found that wasn't there before: of the title [key], found [at]. */
@Serializable data class NewChapter(val key: String, val id: String, val name: String? = null, val season: Int? = null, val number: Int? = null, val data: String, val at: Long) {
    val episode get() = Episode(name, season, number, data, null, null, null)
}

/** A title's new chapters found on one [day], in the order Updates has them: one line there, that opens to them where they are several. */
class NewOf(val title: Title, val day: Int, val chapters: List<NewChapter>) {
    val key get() = "$day|${title.key}"
    /** From which number to which ("47–52"), where each has one and they are of one season; null where that would say less than their names. */
    val span: String? get() {
        val n = chapters.map { it.number ?: return null }
        return if (chapters.distinctBy { it.season }.size > 1 || n.min() == n.max()) null else "${n.min()}–${n.max()}"
    }
}
/** [news] (newest first) by the day found and, in it, by title (Discord, mckXsun: a title's many chapters of one day filled Updates), each where its newest is. */
fun newByTitle(news: List<Pair<Title, NewChapter>>): List<NewOf> =
    news.groupBy { (t, n) -> localDay(n.at) to t.key }.map { (k, some) -> NewOf(some[0].first, k.first, some.map { it.second }) }

/**
 * The new chapter to go on with, of a title whose chapters are [ids] (as they are read) with [news] among them: the one after the last
 * read. Nothing left after that, the first new one that was passed over. Null where it isn't one of the new ones (one not started,
 * or left further back), whose address isn't known here: its page finds it.
 */
fun nextNew(ids: List<String>, news: List<NewChapter>, marks: Map<String, Float>): NewChapter? {
    // Found together, they are in the order they are read; those found before come after them in the log.
    fun first() = news.filter { marks[it.id] != 1f }.minByOrNull { it.at }
    val last = ids.indexOfLast { marks[it] == 1f }
    if (last < 0) return null
    val after = ids.getOrNull(last + 1) ?: return first()
    return news.firstOrNull { it.id == after }
}

/** What the library's update knows: each title by its key, the new chapters found (newest first), and when the whole library was last asked. */
@Serializable data class ChapterLog(
    val titles: Map<String, Shelved> = emptyMap(), val news: List<NewChapter> = emptyList(), val at: Long = 0,
    /** When all of one kind (a [Media]'s name) was last asked by itself, from that kind's Library. */
    val kinds: Map<String, Long> = emptyMap(),
    /** When an update last went over each title, by its key, whether or not its source answered: a shelf updated by itself is told by it. */
    val asked: Map<String, Long> = emptyMap(),
) {
    /** An update of [keys] just ended: of the whole library, of all of one [kind], or of a [shelf] alone. */
    fun updated(keys: Collection<String>, kind: Media?, shelf: Boolean, now: Long): ChapterLog {
        val l = copy(asked = asked + keys.associateWith { now })
        return if (shelf) l else if (kind != null) l.copy(kinds = kinds + (kind.name to now)) else l.copy(at = now)
    }
    /** When the library, all of one [kind], or a [shelf] (its titles' keys) was last updated: with more than it or by itself. 0 where it never was. */
    fun lastOf(kind: Media?, shelf: Collection<String>?): Long =
        maxOf(at, kind?.let { kinds[it.name] } ?: 0, shelf?.minOfOrNull { asked[it] ?: 0 } ?: 0)
    /** [t] as just found ([s]), with the chapters new in it. */
    fun with(t: Title, s: Shelved, fresh: List<Episode>): ChapterLog =
        copy(titles = titles + (t.key to s), news = if (fresh.isEmpty()) news else (fresh.map { NewChapter(t.key, it.id, it.name, it.season, it.number, it.data, s.at) } + news).take(NEWS_KEPT))
    /** What hasn't been asked in two months (a title no longer saved) goes, and new chapters older than that. */
    fun trimmed(now: Long) = copy(titles = titles.filterValues { now - it.at < KEPT_MS }, news = news.filter { now - it.at < KEPT_MS }, asked = asked.filterValues { now - it < KEPT_MS })
    companion object {
        const val NEWS_KEPT = 600
        const val KEPT_MS = 60 * 86_400_000L
    }
}

/**
 * [d] against how its title was found before ([was]): how it is now, and its chapters that weren't there. None are new the
 * first time it is asked, nor where none of the ones before are left (a source that renamed them all); but brought from a
 * Mihon backup ([Shelved.upTo]), those numbered after the last it had are, as Mihon would have found them.
 */
fun shelvedAfter(was: Shelved?, d: Details, now: Long): Pair<Shelved, List<Episode>> {
    val chapters = d.episodes.distinctBy { it.id }
    val before = was?.ids.orEmpty().toHashSet()
    val upTo = was?.upTo
    // One had before under the id it had then ([Episode.formerId]) isn't new.
    val fresh = (if (before.isEmpty()) { if (upTo == null) emptyList() else chapters.filter { (it.number ?: return@filter false) > upTo } }
        else chapters.filter { it.id !in before && it.formerId?.let { f -> f in before } != true })
        .takeIf { it.size < chapters.size }.orEmpty()
    // A date more than a day ahead is a source's mistake, which would put it above all the rest.
    val latest = chapters.mapNotNull { e -> e.date?.takeIf { it <= now + 86_400_000L } }.maxOrNull() ?: 0
    return Shelved(chapters.map { it.id }, now, if (fresh.isNotEmpty()) now else was?.newAt ?: 0, d.ended, latest = latest, nsfw = nsfwByGenre(d.tags)) to fresh
}

/** What Latest chapter goes by: when its newest chapter was put up, else, where its source dates none, when new ones were last found. */
val Shelved.latestAt get() = latest.takeIf { it > 0 } ?: newAt

/** Of [s]'s chapters, those not read to the end ([marks] by chapter id). 0 where it hasn't been asked. */
fun unreadOf(s: Shelved?, marks: Map<String, Float>): Int = s?.ids?.count { marks[it] != 1f } ?: 0

/** How often the library is updated by itself, in hours: 0 only by hand. */
val libraryEvery = listOf(0, 6, 12, 24, 48, 168)
fun everyLabel(h: Int): String = when (h) { 0 -> tr("Only by hand"); 24 -> tr("Every day"); 168 -> tr("Every week"); else -> if (h % 24 == 0) tr("Every {1} days", h / 24) else tr("Every {1} hours", h) }

/** Which new chapters download by themselves. */
enum class NewDownloads(val word: String) { Off("Off"), Reading("Of titles I'm reading"), All("Of every title"); val label get() = tr(word) }

/** The library's order where it holds what is read ([Prefs.librarySort]). */
enum class LibrarySort(val word: String) {
    Saved("Last saved"), First("First saved"), Name("Title"), Year("Year"), LastRead("Last read"), Unread("Most unread"), Latest("Latest chapter");
    val label get() = tr(word)
}

/** What the library is narrowed by, together ([narrowed]): those marked [later] are kept in [Orders.onlyToo], not in [Prefs.libraryOnly]. */
enum class LibraryOnly(val word: String, val later: Boolean = false) {
    Unread("Unread"), Downloaded("Downloaded"), Started("Started"), Bookmarked("Has bookmarks", true), Finished("Finished series", true), Tracked("On a tracker", true);
    val label get() = tr(word)
}

/** How one of them narrows it: not at all, only its titles, or all but its titles (Silent Monarch, Discord: "like Mihon"). */
enum class Narrow(val word: String) { Any("Any"), Only("Only"), Hide("Hide"); val label get() = tr(word) }

/** How [o] narrows the library. */
fun Prefs.narrowed(o: LibraryOnly) = if (o.name in orders.leftOut) Narrow.Hide else if (o in libraryOnly || o.name in orders.onlyToo) Narrow.Only else Narrow.Any

/** [o] narrowing it as [n]. */
fun Prefs.narrow(o: LibraryOnly, n: Narrow) = copy(
    libraryOnly = if (n == Narrow.Only && !o.later) libraryOnly + o else libraryOnly - o,
    orders = orders.copy(leftOut = if (n == Narrow.Hide) orders.leftOut + o.name else orders.leftOut - o.name, onlyToo = if (n == Narrow.Only && o.later) orders.onlyToo + o.name else orders.onlyToo - o.name))

/**
 * [list] (newest saved first) narrowed to [only], without what is [hide], and put in [sort]'s order. [unread] counts a title's chapters not read,
 * [downloaded] says whether any of it is kept here, [started] whether any of it was read or watched, [lastAt] when it last was,
 * [newAt] when its source last had a new chapter: when that was put up, as Mihon's Latest chapter goes, else when it was found.
 */
fun arrangeLibrary(list: List<Title>, sort: LibrarySort, only: Set<LibraryOnly>, unread: (Title) -> Int, downloaded: (Title) -> Boolean,
                   started: (Title) -> Boolean, lastAt: (Title) -> Long, newAt: (Title) -> Long, hide: Set<LibraryOnly> = emptySet(),
                   bookmarked: (Title) -> Boolean = { false }, finished: (Title) -> Boolean = { false }, tracked: (Title) -> Boolean = { false }): List<Title> {
    fun has(o: LibraryOnly, t: Title) = when (o) {
        LibraryOnly.Unread -> t.forReading && unread(t) > 0
        LibraryOnly.Downloaded -> downloaded(t)
        LibraryOnly.Started -> started(t)
        LibraryOnly.Bookmarked -> bookmarked(t)
        LibraryOnly.Finished -> finished(t)
        LibraryOnly.Tracked -> tracked(t)
    }
    val some = if (only.isEmpty() && hide.isEmpty()) list else list.filter { t -> only.all { has(it, t) } && hide.none { has(it, t) } }
    return when (sort) {
        LibrarySort.Saved -> some
        LibrarySort.First -> some.asReversed()
        LibrarySort.Name -> some.sortedBy { it.name.lowercase() }
        LibrarySort.Year -> some.sortedByDescending { it.year ?: Int.MIN_VALUE }
        LibrarySort.LastRead -> some.sortedByDescending { lastAt(it) }
        LibrarySort.Unread -> some.sortedByDescending { if (it.forReading) unread(it) else -1 }
        LibrarySort.Latest -> some.sortedByDescending { newAt(it) }
    }
}

/**
 * Of [titles], those the whole library's update asks: those in a collection that updates ([OwnList.updates]), even where one that
 * doesn't has them too (all of one ticked is asked), and those in no collection where [loose].
 */
fun updatedOf(titles: List<Title>, collections: List<OwnList>, loose: Boolean): List<Title> {
    if (loose && collections.all { it.updates }) return titles
    val on = collections.filter { it.updates }.flatMapTo(HashSet()) { c -> c.items.map { it.key } }
    val placed = collections.flatMapTo(HashSet()) { c -> c.items.map { it.key } }
    return titles.filter { it.key in on || loose && it.key !in placed }
}

/** Titles kept in the library's All and its categories: none in a collection hidden from them ([OwnList.hidden]), or whose shelf is ([OwnList.away]). */
fun outOfHidden(titles: List<Title>, collections: List<OwnList>): List<Title> {
    val hidden = collections.filter { it.hidden || it.away }.flatMap { c -> c.items.map { it.key } }.toHashSet()
    return if (hidden.isEmpty()) titles else titles.filter { it.key !in hidden }
}
