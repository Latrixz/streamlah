package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/*
 * A title put on a tracker's list by hand, from Save to, before any of it is played (asked for on Telegram: a title that is on
 * none could only be saved here). It is found there by its numbers, or by its exact name and year for anime and manga:
 * never a guess, as what is found is written to someone's list. What it is moved to once there is TrackerMoves.kt's.
 */

/**
 * A title as [tracker] has it: [x] with its number there ([Listed.ref]), its list the person's own where it is [on] one.
 * Not found there: [x] is null; [failed]: it didn't answer.
 */
class OnTracker(val tracker: Tracker, val x: Listed?, val on: Boolean = false, val failed: Boolean = false)

/** Whether [t] is one a tracker takes: [Sure] says so whether it is found or not, [Maybe] only once it is. */
enum class TrackerTakes { Sure, Maybe, No }

private val played = setOf("Movie", "TvSeries", "AsianDrama", "Cartoon", "Anime", "OVA", "AnimeMovie", "Documentary")
internal val Title.animeKind get() = source == ANILIST || type == "Anime" || type == "OVA" || type == "AnimeMovie"

/** Which titles go on [k]'s lists: manga and novels on MangaBaka, anime and manga on AniList and MyAnimeList (a source's plain series may be an anime), what is watched on the others. */
fun takes(k: Tracker, t: Title): TrackerTakes {
    val anime = k == Tracker.AniList || k == Tracker.Mal
    return when {
        t.trailer || t.source == DIRECT -> TrackerTakes.No
        k == Tracker.MangaBaka -> if (t.toldRead) TrackerTakes.Sure else TrackerTakes.No
        t.type == MangaParts.KIND -> if (anime) TrackerTakes.Sure else TrackerTakes.No
        t.type != null && t.type !in played -> TrackerTakes.No
        anime -> if (t.animeKind) TrackerTakes.Sure else if (t.type == "AsianDrama") TrackerTakes.No else TrackerTakes.Maybe
        else -> if (t.type == null) TrackerTakes.Maybe else TrackerTakes.Sure
    }
}

/** The lists a title on none of [t]'s can be put on, the likeliest first. [ref]: its number there. */
fun addsOn(t: Tracker, ref: String): List<OnList> = when (t) {
    Tracker.Simkl -> if (ref.startsWith("movies:")) listOf(OnList.Planning, OnList.Completed, OnList.Dropped) else addAll
    Tracker.AniList, Tracker.Mal, Tracker.MangaBaka -> addAll
    Tracker.Trakt -> listOf(OnList.Planning, OnList.Completed)
    Tracker.Tmdb -> listOf(OnList.Planning)
}
private val addAll = listOf(OnList.Planning, OnList.Watching, OnList.Paused, OnList.Completed, OnList.Dropped)

/** Finds [t] on each of [on], each told as it is found, or not. */
suspend fun Store.findOnTrackers(t: Title, on: Collection<Tracker>, each: (OnTracker) -> Unit) {
    if (on.isEmpty()) return
    try { lookOnTrackers(t, on, each) } catch (e: CancellationException) { throw e } catch (_: Throwable) { for (k in on) each(OnTracker(k, null, failed = true)) }
}
private suspend fun Store.lookOnTrackers(t: Title, on: Collection<Tracker>, each: (OnTracker) -> Unit) {
    val d = known(t)
    if (t.read) return trackers.find(t, readAs(t), on, false, each)
    val film = t.isFilm || t.type == null && d != null && d.movieData != null
    val year = t.year ?: d?.title?.year
    val ids = HashMap(d?.ids.orEmpty())
    when (t.source) { TMDB -> ids["tmdb"] = t.url.substringAfter('/'); ANILIST -> ids["anilist"] = t.url }
    suspend fun quietly(f: suspend () -> Unit) = try { f() } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
    if (t.explored) { if ("imdb" !in ids) ids["tmdb"]?.let { n -> quietly { explore.imdbOf(n, film)?.let { ids["imdb"] = it } } } }
    else quietly { ids += idsOf(t, d, film) }
    // An anime known by its anime number alone: Trakt, Simkl and TMDB have it by its IMDb one. A later season's name isn't the show's.
    if ("imdb" !in ids && "tmdb" !in ids && on.any { it != Tracker.AniList && it != Tracker.Mal } && (seasonInName(t.name) ?: 1) == 1) quietly { namedImdb(t, year, film)?.let { ids["imdb"] = it } }
    trackers.find(t, Watch(t.name, film, t.animeKind, year, null, null, ids), on, d?.tags.orEmpty().any { it.trim().lowercase() in setOf("anime", "animes") }, each)
}

/** What was chosen for a title on a tracker in Save to, sent at Done: put on [to], moved there where it is [on] a list, or off it ([to] null). */
class Goes(val tracker: Tracker, val x: Listed, val on: Boolean, val to: OnList?)

/** [all] sent, and said once they have answered: what went, or what couldn't. */
fun Store.sendToTrackers(all: List<Goes>) {
    val went = ArrayList<String>(); val not = ArrayList<String>()
    for (g in all) {
        val done = { ok: Boolean ->
            if (!ok) not += tr("{1} couldn't change it. Try again later.", g.tracker.label)
            else went += if (g.to == null) tr("Removed from {1}", g.tracker.label) else if (g.on) tr("Moved to {1} on {2}", g.to.label(g.x.manga), g.tracker.label) else tr("Added to {1} on {2}", g.to.label(g.x.manga), g.tracker.label)
            if (went.size + not.size == all.size) notice = (not + went).joinToString("  ·  ")
        }
        if (g.on) trackers.lists.change(g.tracker, g.x, g.to, done) else trackers.lists.add(g.tracker, g.x, g.to ?: continue, done)
    }
}

/**
 * A tracker in Save to: the list the title is on there with Change, or Add where it is on none. Pressed, the lists it can go to
 * open beneath, and the one chosen ([goes]) waits for Done, as a collection's tick does. [found] null: still looked for.
 */
@Composable
fun TrackerRow(t: Tracker, found: OnTracker?, goes: Goes?, open: Boolean, modifier: Modifier = Modifier, onOpen: (Boolean) -> Unit, choose: (Goes?) -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(14.dp); val scope = rememberCoroutineScope()
    val head = remember { FocusRequester() }; val first = remember { FocusRequester() }; val seen = remember { BringIntoViewRequester() }
    val x = found?.x; val can = x?.ref != null
    val line = when {
        goes != null && goes.to != null -> tr("Goes to {1}", goes.to.label(goes.x.manga))
        goes != null -> listOfNotNull(tr("Comes off your list"), lostWithIt(t, goes.x)).joinToString("  ·  ")
        found == null -> tr("Looking for it")
        found.failed -> tr("{1} didn't answer", t.label)
        x == null -> tr("Couldn't find it there")
        open -> tr("Choose a list")
        found.on -> x.shelf.label(x.manga)
        else -> tr("Not on your list")
    }
    fun pick(g: Goes?) { choose(g); onOpen(false); scope.launch { head.take() } }
    Column(modifier.fillMaxWidth().bringIntoViewRequester(seen).background(if (goes != null) Ink.pandan.copy(alpha = .14f) else Ink.line, shape).then(if (goes != null) Modifier.border(1.dp, Ink.pandan.copy(alpha = .45f), shape) else Modifier)) {
        Row(Modifier.fillMaxWidth().then(if (can) Modifier.focusRequester(head).pressable(14.dp) { if (goes != null) pick(null) else onOpen(!open) } else Modifier).padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            TrackerLogo(t, 20.dp)
            Column(Modifier.weight(1f)) { Txt(t.label, type.label, maxLines = 1); Txt(line, if (goes != null) type.small.copy(color = Ink.pandan) else type.small, Modifier.padding(top = 2.dp), 3) }
            if (can) Txt(if (goes != null) tr("Undo") else if (open) tr("Close") else if (found.on) tr("Change") else tr("Add"), type.small.copy(color = Ink.pandan, fontWeight = FontWeight.Bold), maxLines = 1)
        }
        if (open && goes == null && x?.ref != null) {
            LaunchedEffect(Unit) { first.take(); seen.bringIntoView() }
            val to = if (found.on) movesOn(t, x) else addsOn(t, x.ref)
            FlowRow(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                to.forEachIndexed { i, s -> Chip(s.label(x.manga), false, if (i == 0) Modifier.focusRequester(first) else Modifier) { pick(Goes(t, x, found.on, s)) } }
                if (found.on) Row((if (to.isEmpty()) Modifier.focusRequester(first) else Modifier).pressable(18.dp) { pick(Goes(t, x, true, null)) }.background(Ink.raised, RoundedCornerShape(18.dp)).heightIn(min = 36.dp).padding(horizontal = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                    Txt(tr("Remove from {1}", t.label), type.small.copy(color = Ink.chili))
                }
            }
        }
    }
}
