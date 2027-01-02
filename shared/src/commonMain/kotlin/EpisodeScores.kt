package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import kotlin.math.roundToInt

/** One episode as IMDb has it: its score and how many gave one, what it is about, the year it came out. */
@Immutable class ImdbEpisode(val score: Double?, val votes: Int, val plot: String?, val year: Int?)

/** An episode's score out of 10, and the service it is from: IMDb's, else TMDB's. */
@Immutable data class EpisodeScore(val score: Double, val by: Rater)

/** Fewer votes than these say little: IMDb's not shown below [IMDB_FEW] (TMDB's then), TMDB's below [TMDB_FEW]. */
private const val IMDB_FEW = 10
private const val TMDB_FEW = 5

/** Each show's episodes on IMDb, by its IMDb id, then by season and number; kept while the app runs. */
private val imdbEpisodes = mutableStateMapOf<String, Map<Pair<Int, Int>, ImdbEpisode>>()
/**
 * Which show on IMDb a title is, the season its unnumbered episodes are there (none where that isn't sure), and those its source
 * counts otherwise ([renumbered]).
 */
private class OnImdb(val imdb: String, val unnumbered: Int?, val moved: Map<Pair<Int, Int>, Pair<Int, Int>> = emptyMap())
private val onImdb = mutableStateMapOf<String, OnImdb>()
private val imdbAsking = Mutex()
private val lax = Json { ignoreUnknownKeys = true; isLenient = true }

/**
 * Finds [t]'s episodes' scores and what they are about on IMDb, all of them in one go (250 to a question), by the IMDb id it goes
 * by ([Store.idsOf], as its scores and pictures do). Where its source gives no seasons and IMDb has several, the season is the one
 * its name says, else the one that began the year it did; else none, rather than another season's. Never a failure.
 */
suspend fun Store.findEpisodeScores(t: Title, d: Details?, episodes: List<Episode>) {
    if (t.type == "Live" || t.read || t.source == DIRECT || t.source == LIVE || t.key in onImdb || episodes.count { it.number != null } < 2) return
    try {
        val imdb = (d?.ids?.get("imdb") ?: idsOf(t, d, false)["imdb"])?.takeIf { Regex("^tt\\d+$").matches(it) } ?: return
        val all = imdbEpisodes[imdb] ?: imdbAsking.withLock { imdbEpisodes[imdb] ?: askImdb(imdb)?.also { imdbEpisodes[imdb] = it } } ?: return
        val seasons = all.keys.map { it.first }.filter { it > 0 }.distinct().sorted()
        val unnumbered = seasonInName(t.name)?.takeIf { it in seasons } ?: when {
            seasons.size <= 1 -> seasons.firstOrNull() ?: 1
            else -> (t.year ?: d?.title?.year)?.let { y -> seasons.filter { s -> all.entries.filter { it.key.first == s }.minByOrNull { it.key.second }?.value?.year == y }.singleOrNull() }
        }
        onImdb[t.key] = OnImdb(imdb, unnumbered, renumbered(all.keys, episodes.filter { (it.season ?: 0) > 0 || unnumbered != null }, unnumbered ?: 1))
    } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
}

/** All of a show's episodes on IMDb (at most 2,000); null where it couldn't be asked. */
private suspend fun Store.askImdb(imdb: String): Map<Pair<Int, Int>, ImdbEpisode>? = withContext(Dispatchers.Default) {
    val out = HashMap<Pair<Int, Int>, ImdbEpisode>()
    var after: String? = null
    repeat(8) {
        val from = after?.let { ", after: \"$it\"" } ?: ""
        val q = buildJsonObject { put("query", "{ title(id: \"$imdb\") { episodes { episodes(first: 250$from) { pageInfo { hasNextPage endCursor } edges { node { series { displayableEpisodeNumber { displayableSeason { text } episodeNumber { text } } } ratingsSummary { aggregateRating voteCount } plot { plotText { plainText } } releaseYear { year } } } } } } }") }.toString()
        val a = withTimeoutOrNull(15_000) { platform.send("https://caching.graphql.imdb.com/", mapOf("Content-Type" to "application/json", "x-imdb-client-name" to "imdb-web-next-localized"), q) }
        if (a == null || !a.ok) return@withContext out.takeIf { it.isNotEmpty() }
        val page = (lax.parseToJsonElement(a.text) as? JsonObject)?.obj("data")?.obj("title")?.obj("episodes")?.obj("episodes") ?: return@withContext out.takeIf { it.isNotEmpty() }
        for (edge in page["edges"] as? JsonArray ?: JsonArray(emptyList())) {
            val n = (edge as? JsonObject)?.obj("node") ?: continue
            val at = n.obj("series")?.obj("displayableEpisodeNumber")
            val season = at?.obj("displayableSeason")?.str("text")?.toIntOrNull() ?: continue
            val number = at.obj("episodeNumber")?.str("text")?.toIntOrNull() ?: continue
            val r = n.obj("ratingsSummary")
            out[season to number] = ImdbEpisode(r?.num("aggregateRating")?.takeIf { it > 0 }, r?.num("voteCount")?.toInt() ?: 0,
                n.obj("plot")?.obj("plotText")?.str("plainText")?.trim()?.ifEmpty { null }, n.obj("releaseYear")?.num("year")?.toInt())
        }
        val info = page.obj("pageInfo")
        if ((info?.get("hasNextPage") as? JsonPrimitive)?.booleanOrNull != true) return@withContext out
        after = info.str("endCursor")?.takeIf { Regex("[A-Za-z0-9+/=_-]+").matches(it) } ?: return@withContext out
    }
    out
}
private fun JsonObject.obj(k: String) = this[k] as? JsonObject
private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull

/** An episode's number as pictures and scores go by it: the one its name says ("Episode 29.1" none), else its source's. */
private fun lookNumber(e: Episode): Int? = numberInName(e.name)?.let { return it.toIntOrNull() } ?: e.number

/**
 * Where a source counts a long show's seasons otherwise than [there] does (AIOMetadata's anime, by TVDB's seasons), each of
 * [episodes] that [there] has under another season and number, by its own (from [unnumbered] where it has none):
 * - a season [there] numbers on from the one before (TMDB's Naruto Shippuden: its season 2 is 33 to 53, the source's 1 to 21):
 *   the nth of it;
 * - a season [there] hasn't, where it is all one season (IMDb's Naruto Shippuden, 500; TMDB's and IMDb's Dragon Ball, 153, six
 *   seasons here): counted on through the source's seasons before it.
 * Seasons that line up, and extras (season 0), aren't in it.
 */
internal fun renumbered(there: Set<Pair<Int, Int>>, episodes: List<Episode>, unnumbered: Int): Map<Pair<Int, Int>, Pair<Int, Int>> {
    val mine = episodes.mapNotNull { e -> lookNumber(e)?.let { n -> (e.season?.takeIf { it > 0 } ?: unnumbered) to n } }.filter { it.first > 0 && it.second > 0 }
        .groupBy({ it.first }, { it.second }).mapValues { it.value.distinct().sorted() }.entries.sortedBy { it.key }.associate { it.key to it.value }
    val theirs = there.filter { it.first > 0 && it.second > 0 }.groupBy({ it.first }, { it.second }).mapValues { it.value.sorted() }
    if (mine.size < 2 || theirs.isEmpty()) return emptyMap()
    val out = HashMap<Pair<Int, Int>, Pair<Int, Int>>()
    var before = 0
    for ((s, ns) in mine) {
        val season = theirs[s]
        when {
            season != null && season.first() > 1 && ns.first() == 1 -> for (n in ns) season.getOrNull(n - 1)?.let { out[s to n] = s to it }
            season == null && theirs.size == 1 -> { val one = theirs.keys.first(); for (n in ns) (one to before + n).takeIf { it in there }?.let { out[s to n] = it } }
        }
        before += ns.last()
    }
    return out
}

/** [e] of [t] on IMDb, where its show and season there are known. */
private fun imdbOf(t: Title, e: Episode): ImdbEpisode? {
    val w = onImdb[t.key] ?: return null
    val n = numberInName(e.name)?.let { it.toIntOrNull() ?: return null } ?: e.number ?: return null
    val s = e.season?.takeIf { it > 0 } ?: w.unnumbered ?: return null
    return imdbEpisodes[w.imdb]?.get(w.moved[s to n] ?: (s to n))
}

/** [e]'s score: IMDb's where enough gave one, else TMDB's (with its pictures, [Store.findLooks]). */
fun Store.episodeScore(t: Title, e: Episode): EpisodeScore? {
    imdbOf(t, e)?.let { f -> if (f.score != null && f.votes >= IMDB_FEW) return EpisodeScore(f.score, Rater.Imdb) }
    looks(t)?.of(e)?.let { l -> if (l.vote != null && l.votes >= TMDB_FEW) return EpisodeScore(l.vote, Rater.Tmdb) }
    return null
}

/** What [e] is about: its source's words, else TMDB's or Kitsu's, else IMDb's. */
fun Store.episodePlot(t: Title, e: Episode): String? =
    (e.plot ?: looks(t)?.of(e)?.plot)?.let(::plainPlot)?.takeIf { it.isNotBlank() } ?: imdbOf(t, e)?.plot

/** The mean of [episodes]' scores, where at least half of them (and two) have one. */
fun Store.averageScore(t: Title, episodes: List<Episode>): Double? {
    val got = episodes.mapNotNull { episodeScore(t, it)?.score }
    return if (got.size < 2 || got.size * 2 < episodes.size) null else got.average()
}

/** A score as it is shown: one place after the point, 10 whole. */
fun shownScore(s: Double): String { val x = (s * 10).roundToInt().coerceIn(0, 100); return if (x == 100) "10" else "${x / 10}.${x % 10}" }

/** A score's colour, from red (below 7) through amber and yellow to green (9.5 and above): the season map's cells. */
fun scoreHue(s: Double) = Color(when { s >= 9.5 -> 0xFF1FAE6B; s >= 9.0 -> 0xFF5FD39A; s >= 8.5 -> 0xFFB9E86A; s >= 8.0 -> 0xFFFFD166; s >= 7.0 -> 0xFFFFB14A; else -> 0xFFFF6A4D })
/** A score's colour as words on the page: the best brighter on a dark ground, all of them darker on a light one. */
fun scoreInk(s: Double) = if (Ink.light) Color(when { s >= 9.5 -> 0xFF0F7A45; s >= 9.0 -> 0xFF1E8A5F; s >= 8.5 -> 0xFF557A00; s >= 8.0 -> 0xFF8A6A00; s >= 7.0 -> 0xFFA85F00; else -> 0xFFC0392B })
    else if (s >= 9.5) Color(0xFF3FF09A) else scoreHue(s)

/** An episode's score: its service's mark, then the score in its colour. */
@Composable
fun EpisodeScoreTag(s: EpisodeScore, modifier: Modifier = Modifier, size: Dp = 15.dp, /** Over a picture, whatever the theme. */ dark: Boolean = false) {
    val type = LocalType.current
    Row(modifier.semantics(mergeDescendants = true) { contentDescription = "${s.by.label} ${shownScore(s.score)}" }, Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
        RaterMark(Score(s.by, shownScore(s.score)), size)
        Txt(shownScore(s.score), type.small.copy(color = if (!dark) scoreInk(s.score) else if (s.score >= 9.5) Color(0xFF3FF09A) else scoreHue(s.score), fontWeight = FontWeight.Bold, fontSize = if (size > 15.dp) 15.sp else type.small.fontSize))
    }
}

/** What an episode is about, [lines] at most: blurred where spoilers are hidden and it isn't seen yet (left out where graphics are light). */
@Composable
fun EpisodePlot(text: String, hidden: Boolean, lines: Int, modifier: Modifier = Modifier) {
    val store = LocalStore.current
    if (hidden && store.light) return
    Txt(text, LocalType.current.small.copy(color = Ink.mute, fontSize = 11.5.sp, lineHeight = 15.5.sp), modifier.then(if (hidden) Modifier.blur(5.dp) else Modifier), lines)
}

/**
 * When an episode or chapter was put up and what it is about, under its name: the date on a line of its own, else beside a
 * short line that is no spoiler (a chapter's group: "Yesterday · Asura").
 */
@Composable
fun EpisodeLines(put: String?, plot: String?, hidden: Boolean, lines: Int, modifier: Modifier = Modifier) {
    if (put == null) { plot?.let { EpisodePlot(it, hidden, lines, modifier) }; return }
    if (plot == null || !hidden && '\n' !in plot && plot.length <= 40) EpisodePlot(listOfNotNull(put, plot).joinToString(" · "), false, 1, modifier)
    else Column(modifier, Arrangement.spacedBy(2.dp)) { EpisodePlot(put, false, 1); EpisodePlot(plot, hidden, lines) }
}

/** The day [e] came or comes out, since 1970: as its source says, else TMDB's or Kitsu's ([look]); null where none says, and of what is read. */
private fun Store.dayOut(of: Title, e: Episode, look: EpisodeLook?): Int? = e.date?.let(::localDay) ?: if (of.read) null else (look?.aired ?: looks(of)?.of(e)?.aired)?.toInt()
/** That day as its line says it: Yesterday, Tomorrow, "14 Jan 2027". */
fun Store.outLine(of: Title, e: Episode, look: EpisodeLook?): String? = dayOut(of, e, look)?.let { putUpDay(it, localDay(platform.now())) }
/**
 * Whether [e] is still to come: no play sign on it and no download beside it. Pressed it still opens and held it still has all
 * its choices, as a source can have one before the day TMDB says.
 */
fun Store.ahead(of: Title, e: Episode, look: EpisodeLook?): Boolean =
    !of.read && (e.date?.let { it > platform.now() } ?: dayOut(of, e, look)?.let { it > localDay(platform.now()) } ?: false)

/** When [at] was put up, as a chapter's line says it: Today, Yesterday, 3 days ago within a week, else "14 Dec 2026". */
fun putUp(at: Long, now: Long): String = putUpDay(localDay(at), localDay(now))
/** The same of a [day] since 1970 (TMDB's, which says no hour). */
fun putUpDay(day: Int, today: Int): String {
    return when (val d = day - today) { 0 -> tr("Today"); -1 -> tr("Yesterday"); 1 -> tr("Tomorrow"); in -6..-2 -> tr("{1} days ago", -d); else -> dayText(day) }
}

/**
 * All of a show's seasons at once, each episode a cell in its score's colour: seasons down, episodes along (a season of more
 * than [WIDE] on lines of its own). The one pointed at, focused or under the mouse is said beneath it: its name, score and what
 * it is about. A cell pressed opens that episode's choices ([open]); [here], the one this person is on, is ringed.
 */
@Composable
fun SeasonMap(t: Title, episodes: List<Episode>, here: Episode?, watched: (Episode) -> Boolean, modifier: Modifier = Modifier, open: (Episode) -> Unit) {
    val store = LocalStore.current
    val type = LocalType.current
    val seasoned = episodes.any { it.season != null }
    // Its lines: a season each, a long one in pieces; without seasons, a piece of WIDE each, said by its first number.
    val rows = remember(episodes) {
        if (seasoned) episodes.groupBy { it.season }.entries.sortedBy { it.key ?: Int.MAX_VALUE }.flatMap { (s, eps) -> eps.chunked(WIDE).mapIndexed { i, part -> (if (i == 0) s?.let { "S$it" } ?: "–" else "") to part } }
        else episodes.chunked(WIDE).map { part -> (shownNumber(part[0]) ?: "") to part }
    }
    val columns = rows.maxOfOrNull { it.second.size } ?: 0
    val header = seasoned && episodes.groupBy { it.season }.values.all { it.size <= WIDE }
    var shown by remember(episodes) { mutableStateOf(here ?: episodes.firstOrNull { store.episodeScore(t, it) != null }) }
    val cell = if (store.platform.isTv) 38.dp else 32.dp
    val gap = 4.dp
    Column(modifier) {
        Row(Modifier.horizontalScroll(rememberScrollState()).focusGroup()) {
            Column(Modifier.padding(4.dp), Arrangement.spacedBy(gap)) {
                if (header) Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    Spacer(Modifier.width(34.dp))
                    for (i in 1..columns) Box(Modifier.width(cell), Alignment.Center) { Txt("$i", type.small.copy(color = Ink.mute, fontSize = 11.sp)) }
                }
                for ((label, part) in rows) Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(34.dp), Alignment.CenterStart) { Txt(label, type.small.copy(color = Ink.mute, fontWeight = FontWeight.Bold, fontSize = 12.sp)) }
                    for (e in part) {
                        val s = store.episodeScore(t, e)
                        val ring = e.data == here?.data
                        Box(Modifier.size(cell, 28.dp)
                            .pressable(7.dp, ring = Ink.ivory, onFocus = { shown = e }) { shown = e; open(e) }
                            .pointerInput(e.data) { awaitPointerEventScope { while (true) { if (awaitPointerEvent().type == PointerEventType.Enter) shown = e } } }
                            .background(s?.let { scoreHue(it.score) } ?: Ink.raised, RoundedCornerShape(7.dp))
                            .clip(RoundedCornerShape(7.dp)).kindMarks(episodeKind(t, e), s != null)
                            .then(if (ring) Modifier.border(2.dp, Ink.pandan, RoundedCornerShape(7.dp)) else Modifier)
                            .semantics { contentDescription = listOfNotNull(e.full(), s?.let { "${it.by.label} ${shownScore(it.score)}" }, episodeKind(t, e)?.label).joinToString(", ") },
                            Alignment.Center) {
                            Txt(s?.let { shownScore(it.score) } ?: "·", type.small.copy(color = if (s != null) Color(0xFF0B0C0F) else Ink.mute, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp))
                        }
                    }
                }
            }
        }
        // Its key: lower to higher.
        Row(Modifier.padding(start = 4.dp, top = 10.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            Txt("6", type.small.copy(color = Ink.mute, fontSize = 11.sp))
            for (v in listOf(6.0, 7.0, 8.0, 8.5, 9.0, 9.5)) Box(Modifier.size(20.dp, 9.dp).background(scoreHue(v), RoundedCornerShape(3.dp)))
            Txt("10", type.small.copy(color = Ink.mute, fontSize = 11.sp))
        }
        // An anime's filler, mixed and recaps, where it has any: a line of their own, as long languages need the room.
        val kinds = EpisodeKind.entries.filter { k -> episodes.any { episodeKind(t, it) == k } }
        if (kinds.isNotEmpty()) Row(Modifier.padding(start = 4.dp, top = 8.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            for (k in kinds) {
                Box(Modifier.size(18.dp, 13.dp).background(Ink.raised, RoundedCornerShape(3.dp)).clip(RoundedCornerShape(3.dp)).kindMarks(k, false))
                Txt(k.label, type.small.copy(color = Ink.mute, fontSize = 11.sp), Modifier.padding(end = 8.dp))
            }
        }
        shown?.let { e ->
            val hidden = store.prefs.spoilers && !watched(e) && e.data != here?.data
            Column(Modifier.padding(start = 4.dp, top = 12.dp).widthIn(max = 620.dp), Arrangement.spacedBy(3.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Txt(if (hidden) place(e.season, e.number) ?: e.label else e.full(), type.label, Modifier.weight(1f, fill = false))
                    store.episodeScore(t, e)?.let { EpisodeScoreTag(it) }
                    episodeKind(t, e)?.let { EpisodeKindPill(it) }
                }
                store.episodePlot(t, e)?.let { EpisodePlot(it, hidden, 3) }
            }
        }
    }
}
/** The most cells on one line of [SeasonMap]. */
private const val WIDE = 25

/** For trying: [t]'s show on IMDb is [imdb], its episodes there [eps]. */
internal fun putEpisodeScores(t: Title, imdb: String, eps: Map<Pair<Int, Int>, ImdbEpisode>, unnumbered: Int? = 1) { imdbEpisodes[imdb] = eps; onImdb[t.key] = OnImdb(imdb, unnumbered) }
