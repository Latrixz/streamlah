package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * The series [t], a film, is in ([FilmSeries]): its collection, then the universes it is in, by TMDB's id of it (its own, or the one its
 * name was matched to), and the film's id there. None for a show, anime, manga, a novel, live TV or a link; never a failure.
 */
suspend fun Store.seriesOf(t: Title, d: Details): Pair<String?, List<FilmSeries>> {
    // Search told which film it is: a site in another language may have it as a show of one episode, by a name TMDB doesn't know.
    if (d.episodes.size < 2) foundFilm(t)?.let { id -> return try { id to explore.seriesOfFilm(id, null) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null to emptyList() } }
    if (t.read || t.type == "Live" || t.source == DIRECT || t.source == LIVE || t.source == ANILIST || d.episodes.isNotEmpty() || !(t.isFilm || d.movieData != null)) return null to emptyList()
    if (t.explored && !t.url.startsWith("movie/")) return null to emptyList()
    return try {
        val ids = if (t.explored) d.ids else idsOf(t, d, true)
        val tmdb = ids["tmdb"]; val imdb = ids["imdb"]?.takeIf { it.startsWith("tt") }
        tmdb to explore.seriesOfFilm(tmdb, imdb)
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { null to emptyList() }
}

/** Where [t] is among [films], 1 the first: by TMDB's id, else by its name and year; 0 where it isn't there. */
fun placeIn(films: List<Title>, tmdbId: String?, t: Title): Int {
    partOf(films, tmdbId).takeIf { it > 0 }?.let { return it }
    // Without the year a source puts after its name: "Fast Five (2011)".
    val name = plainName(t.name.replace(Regex("\\s*[(\\[](19|20)\\d\\d[)\\]]\\s*$"), ""))
    return films.indexOfFirst { plainName(it.name) == name && (it.year == null || t.year == null || abs(it.year - t.year) <= 1) } + 1
}

/** A series' film watched: marked or seen to its end as itself (Explore's), or as a source's film of its name and year in Completed. */
fun Store.seenFilm(f: Title, done: List<Done>): Boolean = filmWatched(f) || plainName(f.name).let { n ->
    done.any { c -> c.episodes == 0 && plainName(c.title.name) == n && (c.title.year == null || f.year == null || abs(c.title.year - f.year) <= 1) }
}

/** The series of the film on a page, each with its films (collections with two at least), as they come; empty while asked, and for what is in none. */
@Composable
fun rememberSeries(t: Title, d: Details?): Pair<String?, List<SeriesFilms>> {
    val store = LocalStore.current
    val got by produceState<Pair<String?, List<SeriesFilms>>>(null to emptyList(), d) {
        if (d == null || !store.explore.hasKey) return@produceState
        val (id, all) = store.seriesOf(t, d)
        val out = ArrayList<SeriesFilms>()
        for (s in all) {
            val f = try { store.explore.seriesFilms(s) } catch (e: CancellationException) { throw e } catch (_: Throwable) { continue }
            if (f.films.size >= 2) { out += f; value = id to out.toList() }
        }
    }
    return got
}

/** Under a film's scores: "Part 5 of 10 · The Fast and the Furious Collection", each of its series a line, pressed to open it. */
@Composable
fun SeriesLines(t: Title, at: Pair<String?, List<SeriesFilms>>, nav: Nav, modifier: Modifier = Modifier) {
    val (id, all) = at
    if (all.isEmpty()) return
    val type = LocalType.current
    FlowRow(modifier, Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        for (s in all) {
            val n = placeIn(s.films, id, t)
            val said = if (n > 0) tr("Part {1} of {2} · {3}", n, s.films.size, s.series.name) else s.series.name
            Row(Modifier.semantics { contentDescription = said }.pressable(14.dp) { nav.push(Screen.SeriesOf(s.series)) }.background(Ink.ivory.copy(alpha = .08f), RoundedCornerShape(14.dp)).padding(start = 10.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
                Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Icon(Icons.film, 14.dp, Ink.ivory.copy(alpha = .85f))
                Txt(said, type.small.copy(color = Ink.ivory, fontWeight = FontWeight.SemiBold), Modifier.weight(1f, fill = false))
                Icon(Icons.forward, 12.dp, Ink.mute)
            }
        }
    }
}

/** The first of a film's series as a row, before More like this: its films in order, each with its part and a tick where watched. */
@Composable
fun SeriesRow(at: Pair<String?, List<SeriesFilms>>, edge: Dp, nav: Nav) {
    val s = at.second.firstOrNull() ?: return
    val store = LocalStore.current
    val done = store.completed()
    val part = remember(s) { s.films.withIndex().associate { (i, f) -> f.key to i + 1 } }
    TitleRow(s.series.name, s.films, cardWidth(), edge, {}, badge = { f -> part[f.key]?.let { tr("Part {1}", it) } }, done = { store.seenFilm(it, done) }, onAll = { nav.push(Screen.SeriesOf(s.series)) }) { nav.push(Screen.DetailsOf(it)) }
}

/** A series' own page: its films in the order they came out, how many are watched, the next to watch, and all of them into My list. */
@Composable
fun SeriesScreen(s: Screen.SeriesOf, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        if (s.films != null) return@LaunchedEffect
        s.failed = null
        try { s.films = store.explore.seriesFilms(s.series) } catch (e: CancellationException) { throw e } catch (e: Throwable) { s.failed = e.message ?: tr("Nothing found") }
    }
    val got = s.films; val films = got?.films.orEmpty(); val series = got?.series ?: s.series
    val done = store.completed()
    val seen = films.map { store.seenFilm(it, done) }
    val watched = seen.count { it }
    val next = seen.indexOfFirst { !it }
    val edge = if (wide) 56.dp else 20.dp
    val first = remember { FocusRequester() }; val back = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(got != null) { if (got != null && (s.opened == null || !back.take())) first.take() }
    val picture = rememberAmbient(films.firstOrNull(), wide, series.backdrop ?: series.poster)
    val grid = rememberLazyGridState()
    fun open(f: Title) { s.opened = f.key; nav.push(Screen.DetailsOf(f)) }
    Box(Modifier.fillMaxSize().ground().ambient(picture)) {
        BoxWithConstraints(Modifier.fillMaxSize().clearOfTop().padding(top = 28.dp)) {
            val (cols, w) = filling(maxWidth - edge * 2, cardWidth(), 14.dp, if (wide) 1 else 3)
            Margins(14.dp, 70.dp) { LazyVerticalGrid(
                GridCells.Fixed(cols), Modifier.fillMaxSize().scrollBar(grid), grid, PaddingValues(edge, 0.dp, edge, 60.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                item(key = " head", span = { GridItemSpan(maxLineSpan) }, contentType = "head") {
                    Column(Modifier.widthIn(max = 720.dp).padding(bottom = 6.dp)) {
                        PageName(series.name, nav)
                        if (films.isNotEmpty()) {
                            Txt(listOfNotNull(counted(films.size, "film"), yearsOf(films)).joinToString("  ·  "), type.small, Modifier.padding(top = 8.dp))
                            Box(Modifier.padding(top = 12.dp).widthIn(max = 420.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Ink.line)) {
                                Box(Modifier.fillMaxWidth(watched / films.size.toFloat()).fillMaxHeight().background(Ink.pandan))
                            }
                            Txt(tr("{1} of {2} watched", watched, films.size), type.small, Modifier.padding(top = 6.dp))
                            FlowRow(Modifier.padding(top = 18.dp), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(10.dp)) {
                                Button(if (next < 0) tr("Watch again") else tr("Watch part {1}", next + 1), Icons.play, Look.Primary, Modifier.focusRequester(first)) { open(films[next.coerceAtLeast(0)]) }
                                val left = films.filter { !store.isSaved(it) }
                                if (left.isEmpty()) Button(tr("All in My list"), Icons.check) {
                                    nav.sheet = Sheet(tr("Take them all out of My list?"), counted(films.size, "film"), listOf(tr("Take them out") to { films.forEach { if (store.isSaved(it)) store.toggleSaved(it) } }, tr("Keep them") to {}))
                                } else Button(tr("Add all to My list"), Icons.plus) { left.reversed().forEach { store.toggleSaved(it) } }
                            }
                        }
                        s.failed?.let { Column(Modifier.padding(top = 14.dp)) { Said(it, false); Spacer(Modifier.height(10.dp)); Button(tr("Try again"), modifier = Modifier.focusRequester(first)) { attempt++ } } }
                    }
                }
                items(films.size, key = { films[it].url }, contentType = { "film" }) { i ->
                    val f = films[i]
                    PosterCard(f, w, if (s.opened == f.key) Modifier.focusRequester(back) else Modifier, badge = tr("Part {1}", i + 1), done = seen[i]) { open(f) }
                }
                if (got == null && s.failed == null) items(if (wide) 7 else 6, contentType = { "bone" }) { Bone(Modifier.size(w, w * 1.5f), 10.dp) }
            } }
        }
    }
}

/** The film series [query] names, as they are found with their films: those of two films at least, each a card atop the results. */
@Stable
class SeriesSought(val query: String) {
    var found by mutableStateOf<List<SeriesFilms>>(emptyList()); private set
    /** The names of those found, once: when all have answered, or after 3 seconds (TMDB slow). What waits for them doesn't change again. */
    var names by mutableStateOf<List<String>?>(null); private set
    suspend fun look(x: Explore) = coroutineScope {
        val late = launch { delay(3_000); tell() }
        val named = try { x.seriesNamed(query) } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }
        val got = arrayOfNulls<SeriesFilms>(named.size)
        named.mapIndexed { i, s -> launch {
            got[i] = try { x.seriesFilms(s) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            found = got.filter { it != null && it.films.size > 1 }.filterNotNull()
        } }.joinAll()
        late.cancel(); tell()
    }
    private fun tell() { if (names == null) names = found.map { it.series.name } }
}

/** [query]'s, kept while it is the last asked for: come back to, Search has them at once. Null for none to look for. */
@Composable
fun rememberSeries(query: String?): SeriesSought? {
    val x = LocalStore.current.explore
    val s = remember(query) { query?.let { q -> x.seriesLast?.takeIf { it.query == q } ?: SeriesSought(q).also { x.seriesLast = it } } }
    LaunchedEffect(s) { if (s != null && s.found.isEmpty()) s.look(x) }
    return s
}

/** Atop what a search found: the film series its words name ("marvel", "fast and furious"), each a card that opens it. */
@Composable
fun SeriesFound(sought: SeriesSought?, edge: Dp, nav: Nav) {
    if (sought == null || sought.found.isEmpty()) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = edge, end = edge, bottom = 18.dp), Arrangement.spacedBy(12.dp)) {
        for (f in sought.found) key(f.series.id) { SeriesCard(f, nav) }
    }
}

@Composable
private fun SeriesCard(f: SeriesFilms, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current
    val done = store.completed()
    val watched = f.films.count { store.seenFilm(it, done) }
    val line = listOfNotNull(counted(f.films.size, "film"), yearsOf(f.films), if (watched > 0) tr("{1} watched", watched) else null).joinToString("  ·  ")
    Row(Modifier.semantics { contentDescription = f.series.name }.pressable(18.dp) { nav.push(Screen.SeriesOf(f.series)) }.width(330.dp).background(Ink.raised, RoundedCornerShape(18.dp)).padding(12.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        // Three of its posters, fanned.
        Box(Modifier.size(84.dp, 92.dp)) {
            val three = f.films.take(3).reversed()
            three.forEachIndexed { i, film -> Poster(film, 54.dp, 81.dp, Modifier.offset(x = (14 * i).dp, y = (8 - 4 * i).dp), radius = 8.dp) }
        }
        Column(Modifier.weight(1f)) {
            Txt(tr("Film series"), type.small.copy(color = Ink.pandan, fontWeight = FontWeight.Bold))
            Txt(f.series.name, type.label, Modifier.padding(top = 3.dp), 2)
            Txt(line, type.small, Modifier.padding(top = 3.dp), 2)
        }
        Icon(Icons.forward, 16.dp, Ink.mute)
    }
}
