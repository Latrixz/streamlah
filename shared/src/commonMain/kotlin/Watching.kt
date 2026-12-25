package com.streamlah

const val FINISHED = 0.9f
const val CHECK_EVERY_MS = 6L * 60 * 60 * 1000
private const val MONTH_MS = 30L * 24 * 60 * 60 * 1000

/** The same for an episode's every dub and server: watched is watched. */
val Episode.id get() = if (number != null) "${season ?: 1}:$number" else chapterAddress(data)?.let { "u${it.hashCode()}" } ?: "d${data.hashCode()}"

/**
 * What [Episode.id] was before a chapter of a Mihon extension's was known by its address: where it still is under that
 * (a mark, what the library's update had), it is the same chapter. Null where the id didn't change.
 */
val Episode.formerId get() = if (number == null && chapterAddress(data) != null) "d${data.hashCode()}" else null

/**
 * A Mihon (or Aniyomi) extension's chapter, as the host gives it (`{"url":…,"name":…,"number":…,"scanlator":…,"date":…}`):
 * its address, as written there. One without a whole number (44.5) is known by it, as Mihon knows its chapters: the rest
 * of what its source says of it (a date as "3 weeks ago", a memo) can change from one asking to the next, and such a
 * chapter came back new and unread at every update (Discord: Dusht, Updates full of them though read in Komikku).
 */
internal fun chapterAddress(data: String): String? {
    if (!data.startsWith("{\"url\":\"") || !data.contains(",\"scanlator\":")) return null
    var i = 8
    while (i < data.length) {
        when (data[i]) { '\\' -> i += 2; '"' -> return data.substring(8, i); else -> i++ }
    }
    return null
}

/** "S2 E13", "E13" for a show without seasons, or nothing. */
/** The way to a title's page, said by what is on it: its episodes, its chapters, or (a film, or what it is isn't known) its details. */
fun detailsWord(t: Title) = when {
    t.read -> tr("Chapters and details")
    t.type in setOf("TvSeries", "Anime", "OVA", "AsianDrama", "Cartoon") -> tr("Episodes and details")
    else -> tr("Details")
}

fun place(season: Int?, number: Int?): String? = number?.let { if (season != null && season > 0) "S$season E$it" else "E$it" }

fun finished(positionMs: Long, durationMs: Long) = durationMs > 0 && positionMs.toFloat() / durationMs >= FINISHED

/**
 * [e]'s track in the order it plays, whichever way round the source lists it. Season 0 is the extras (Cinemeta's specials, which
 * the add-ons have no streams for): not in the story's track, so Play begins at S1 E1 and the finale has no special after it;
 * an extra's own track has them after the story.
 */
fun queue(all: List<Episode>, e: Episode): List<Episode> {
    val dubbed = all.filter { it.dub == e.dub }
    val track = if (e.season == 0) dubbed else dubbed.filter { it.season != 0 }.ifEmpty { dubbed }
    return if (track.all { it.number != null }) track.sortedWith(compareBy({ (it.season ?: 1).let { s -> if (s == 0) Int.MAX_VALUE else s } }, { it.number })) else track
}

/**
 * [e], opened by itself (Keep watching, a friend's moment), among its title's episodes: by its data, else its season and number,
 * else a name only one of them has (a source whose links change and whose episodes have no numbers). Null where none is it.
 */
fun placeOf(all: List<Episode>, e: Episode): Episode? =
    all.firstOrNull { it.data == e.data }
        ?: e.number?.let { n -> all.filter { it.number == n && (it.season ?: 1) == (e.season ?: 1) }.let { same -> same.firstOrNull { it.dub == e.dub } ?: same.firstOrNull() } }
        ?: e.name?.takeIf { it.isNotBlank() }?.let { n -> all.singleOrNull { it.name == n } }

private fun locate(all: List<Episode>, p: Progress) =
    all.firstOrNull { it.data == p.data } ?: p.number?.let { n -> all.firstOrNull { (it.season ?: 1) == (p.season ?: 1) && it.number == n } }

/**
 * Where Keep watching stands after [p] was watched: on the same episode, on the next one, caught up with a show that goes on,
 * or (null) done with. Without [d] a finished episode waits for the next look.
 */
fun settle(p: Progress, d: Details?): Progress? {
    val done = finished(p.positionMs, p.durationMs)
    val plain = p.copy(caughtUp = false, newEpisode = false)
    if (!done || d == null) return plain
    if (d.episodes.isEmpty()) return null
    val at = locate(d.episodes, p) ?: return plain
    val line = queue(d.episodes, at)
    val next = line.getOrNull(line.indexOf(at) + 1)
    return when {
        next != null -> onto(p, next, d)
        d.ended -> null
        else -> plain.copy(caughtUp = true, statusKnown = d.status != null)
    }
}

private fun onto(p: Progress, e: Episode, d: Details) = p.copy(
    data = e.data, episode = e.name, season = e.season, number = e.number, positionMs = 0, durationMs = 0,
    art = e.poster ?: d.background ?: p.art, caughtUp = false, newEpisode = false, within = 0f,
)

/** A caught-up show asked again: its next episode with the mark, gone when it has ended, or as it was. */
fun recheck(p: Progress, d: Details, seen: Set<String>, now: Long): Progress? {
    val at = locate(d.episodes, p) ?: return p.copy(checkedAt = now)
    val line = queue(d.episodes, at)
    val next = line.drop(line.indexOf(at) + 1).firstOrNull { it.id !in seen }
    return when {
        next != null -> onto(p, next, d).copy(newEpisode = true, at = now, checkedAt = now)
        d.ended -> null
        else -> p.copy(checkedAt = now, statusKnown = d.status != null, caughtUp = true)
    }
}

/**
 * The same title played from two sources is one card, the newest (Discord "Duplication in continue watching": two Fool Nights):
 * its name, its year (within one, where both say it), whether it is read and whether it is a film all alike. It goes on from the
 * one it was last played from, at that one's own place, so a source cut otherwise never starts at another's time.
 */
fun twins(a: Title, b: Title) = a.key == b.key || (a.read == b.read && film(a) == film(b) && sameTitle(a, b.name, b.year))
private fun film(t: Title) = t.type == "Movie" || t.type == "AnimeMovie"
fun <K> oncePerTitle(newestFirst: List<Progress>, /** Kept apart where it differs: a title's category, each with its own Keep watching. */ apart: (Progress) -> K): List<Progress> {
    val kept = ArrayList<Progress>(newestFirst.size)
    for (p in newestFirst) { val a = apart(p); if (kept.none { twins(it.title, p.title) && apart(it) == a }) kept += p }
    return kept
}

/** A caught-up show whose source never says whether it goes on leaves the row after a month. */
fun shows(p: Progress, now: Long) = !p.caughtUp || p.statusKnown || now - p.at < MONTH_MS

fun due(p: Progress, now: Long) = (p.caughtUp || finished(p.positionMs, p.durationMs)) && now - p.checkedAt >= CHECK_EVERY_MS
