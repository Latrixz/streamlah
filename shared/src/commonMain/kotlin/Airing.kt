package com.streamlah

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/**
 * When a show's episodes come out, for the Library's planner (This week) and, later, Home: AniList's for an anime (its day
 * and hour), TMDB's for the rest (its day alone: TMDB says no hour). Asked once a day for each title and kept on the
 * device (airing-months.json; airing.json before the calendar, of two weeks alone): what is fetched isn't the person's, so it neither syncs nor backs up.
 */
const val DAY_MS = 86_400_000L
const val AIRING_FILE = "airing-months.json"

/** One episode out, or to come. [timed]: [at] is the moment (ms); else it is the day itself, [at] its midnight in UTC. */
@Serializable @Immutable data class Aired(val episode: Int, val season: Int? = null, val at: Long, val timed: Boolean = false) {
    /** Its day here, as days since 1970: a timed one by this device's clock, a dated one as its date. */
    val day: Long get() = if (timed) (at + zoneOffsetMs(at)).floorDiv(DAY_MS) else at.floorDiv(DAY_MS)
    /** Out by [now]: a dated one from the start of its day. */
    fun out(now: Long) = if (timed) at <= now else day <= (now + zoneOffsetMs(now)).floorDiv(DAY_MS)
}

/**
 * What was found of a title's episodes around the day it was asked ([checked]): none where nothing is known. [season] and
 * [number], the last episode its source had then: what a show nobody dates is told by ([listedAiring]).
 */
@Serializable data class AiringOf(val checked: Long, val eps: List<Aired> = emptyList(), val season: Int? = null, val number: Int? = null)

/** Of [titles], those not asked in 20 hours, the longest ago first: a big library is asked a few at a time, and its end must come too. */
fun airingDue(titles: List<Title>, airing: Map<String, AiringOf>, now: Long): List<Title> =
    titles.distinctBy { it.key }.filter { now - (airing[it.key]?.checked ?: 0) > 20 * 3_600_000L }.sortedBy { airing[it.key]?.checked ?: 0 }

/** The last of [episodes], by season and number. */
fun lastListed(episodes: List<Episode>): Pair<Int, Int>? = episodes.mapNotNull { e -> e.number?.let { (e.season ?: 1) to it } }.maxWithOrNull(compareBy({ it.first }, { it.second }))

/**
 * A show neither AniList nor TMDB has dates for, by its source's own [episodes]: one further than it had when last asked ([was])
 * came out now, as far as anyone can tell. The first time only what it has is noted. What was known to be out stays known.
 */
fun listedAiring(was: AiringOf?, episodes: List<Episode>, now: Long): AiringOf {
    val out = was?.eps.orEmpty().filter { it.episode != FILM_DAY && it.out(now) && now - it.at < AIR_BACK * DAY_MS }
    val had = was?.number?.let { (was.season ?: 1) to it }
    val last = lastListed(episodes) ?: return AiringOf(now, out, was?.season, was?.number)
    val further = had != null && (last.first > had.first || last.first == had.first && last.second > had.second)
    if (had != null && !further) return AiringOf(now, out, had.first, had.second)
    val told = had == null || out.any { it.episode == last.second && (it.season ?: last.first) == last.first }
    return AiringOf(now, if (told) out else out + Aired(last.second, last.first, now, timed = true), last.first, last.second)
}

/** How far back and ahead a title's days are asked for: last month whole and the two after this one, as the calendar goes (Calendar.kt). */
const val AIR_BACK = 62L
const val AIR_AHEAD = 93L

/** A film's day in the calendar: it is no episode. */
const val FILM_DAY = 0

/** A film out about now or still to come, by the year on it: its day is asked for the calendar. */
fun filmNear(t: Title, today: Long) = t.isFilm && !t.read && t.type != "Live" && t.type != "Music" && t.type != "Torrent" && (t.year ?: 0) >= today((today - AIR_BACK) * DAY_MS)[0]

/** Days since 1970 of "2026-12-15". */
fun dateDay(date: String?): Long? {
    val p = date?.trim()?.take(10)?.split('-')?.mapNotNull { it.toIntOrNull() } ?: return null
    if (p.size != 3 || p[1] !in 1..12 || p[2] !in 1..31) return null
    return epochDay(p[0], p[1], p[2]).toLong()
}

private fun JsonObject.airInt(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
private fun JsonObject.airLong(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
private fun JsonObject.airText(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.airAll(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

/** A TMDB season's episodes ([o], /tv/{id}/season/{n}) dated [from] to [to] (days since 1970). */
fun tmdbSeasonAiring(o: JsonObject, from: Long, to: Long): List<Aired> = o.airAll("episodes").mapNotNull { e ->
    val d = dateDay(e.airText("air_date"))?.takeIf { it in from..to } ?: return@mapNotNull null
    Aired(e.airInt("episode_number") ?: return@mapNotNull null, e.airInt("season_number") ?: o.airInt("season_number"), d * DAY_MS)
}

/** The seasons of a TMDB show ([o], /tv/{id}) that hold its next and last episodes: where [from] to [to] can be. */
fun tmdbAiringSeasons(o: JsonObject): List<Int> =
    listOfNotNull((o["next_episode_to_air"] as? JsonObject)?.airInt("season_number"), (o["last_episode_to_air"] as? JsonObject)?.airInt("season_number")).distinct()

/** AniList's airing times ([o], its data: Page.airingSchedules): the moment each episode comes out. */
fun aniScheduleAiring(o: JsonObject): List<Aired> = (o["Page"] as? JsonObject)?.airAll("airingSchedules").orEmpty().mapNotNull { e ->
    Aired(e.airInt("episode") ?: return@mapNotNull null, null, (e.airLong("airingAt") ?: return@mapNotNull null) * 1000, timed = true)
}

/** Whether [t] is a show that could have episodes coming: not a film, a book, a channel or a song. */
fun airs(t: Title) = !t.isFilm && !t.read && t.type != "Live" && t.type != "Music" && t.type != "Torrent"

/** A title's episode out on a day, or episodes [aired] to [until] where two or more come out the same day. */
@Immutable data class DueEpisode(val title: Title, val aired: Aired, val until: Int? = null)

/** The days [from] to [to] (since 1970) and each one's episodes of [titles], as [airing] knows them. */
fun week(titles: List<Title>, airing: Map<String, AiringOf>, from: Long, to: Long): List<Pair<Long, List<DueEpisode>>> {
    // Two of a show the same day (a K-drama's pair, a season all at once) are one line: its first, saying to which.
    val all = titles.distinctBy { it.key }.flatMap { t -> airing[t.key]?.eps.orEmpty().filter { it.day in from..to }.groupBy { it.day }.values.map { same ->
        val e = same.sortedWith(compareBy({ it.season ?: 0 }, { it.episode })); DueEpisode(t, e.first(), e.last().episode.takeIf { e.size > 1 }) } }
    val byDay = all.groupBy { it.aired.day }
    return (from..to).map { d -> d to byDay[d].orEmpty().sortedWith(compareBy({ !it.aired.timed }, { it.aired.at }, { it.aired.episode })) }
}

/** The day of the week of a day since 1970: 0 Monday to 6 Sunday. */
fun weekday(day: Long) = (day + 3).mod(7L).toInt()
