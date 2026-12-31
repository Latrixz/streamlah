package com.streamlah

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/*
 * Where a title stands on the person's trackers, changed by hand on its page (asked for on Telegram: an episode more or less could
 * only be told on the tracker's own site, and one tracker had what another missed): its list, how many episodes or chapters,
 * and a score, on every tracker ticked at once.
 */

/** The panel is of [title] ([d]: its page's details), opened from [tracker]'s card or line; [page]: its page there. */
class TrackingOf(val title: Title, val d: Details, val tracker: Tracker, val page: String? = null)

/**
 * A title's episodes in the order of its story, by season and number, for trackers that keep each by itself (Trakt, Simkl's shows).
 * Empty where they can't be told: what is read, episodes without numbers, or a later season listed alone without saying so.
 */
internal fun orderOf(t: Title, d: Details): List<Pair<Int, Int>> {
    if (t.read) return emptyList()
    val first = d.episodes.firstOrNull { it.season != 0 } ?: return emptyList()
    val all = queue(d.episodes, first)
    if (all.any { it.number == null } || all.any { it.season == null } && (seasonInName(t.name) ?: 1) > 1) return emptyList()
    return all.map { (it.season ?: 1) to it.number!! }.distinct()
}

/**
 * How many of [order] are watched as [x] (Trakt's or Simkl's) has it; null where the two don't count alike: its next episode must be the
 * one after as many as it says were watched, so that a season skipped, or numbered otherwise there, marks nothing wrong.
 */
internal fun seenIn(order: List<Pair<Int, Int>>, x: Listed): Int? {
    val seen = x.seen?.takeIf { it > 0 } ?: return null
    if (seen > order.size) return null
    if (x.season != null) return seen.takeIf { x.number != null && order.getOrNull(seen) == x.season to x.number }
    if (order.size == seen) return seen
    val one = order.all { it.first == order[0].first } && order[0].second == 1
    return seen.takeIf { if (x.number != null) one && x.number == seen + 1 || x.total == order.size else one && (x.total == null || x.total == seen) }
}

/** The episodes of [d] among the first [n] of [order] that [marks] doesn't have as watched. */
internal fun unmarked(d: Details, order: List<Pair<Int, Int>>, n: Int, marks: Map<String, Float>): List<Episode> {
    val done = order.take(n).toSet()
    return d.episodes.filter { e -> marks[e.id] != 1f && e.number != null && ((e.season ?: 1) to e.number) in done }
}

/** [x]'s page on [t]; null where its address can't be told from its number. */
private fun pageOf(t: Tracker, x: Listed): String? {
    val id = x.ref?.substringBefore('|')?.substringAfter(':') ?: return null; val kind = if (x.manga) "manga" else "anime"
    return when (t) { Tracker.AniList -> "https://anilist.co/$kind/$id"; Tracker.Mal -> "https://myanimelist.net/$kind/$id"; Tracker.Trakt -> "https://trakt.tv/shows/$id"
        Tracker.Simkl -> "https://simkl.com/${if (x.title.animeKind) "anime" else "tv"}/$id"; else -> null }
}

/** What [e], set on the tracker the panel was opened from, is on another: Completed there only where that is all it has, as one's season may be another's whole show. */
internal fun Edit.on(t: Tracker, x: Listed): Edit {
    val apart = t == Tracker.Trakt || t == Tracker.Simkl && !x.title.animeKind
    val all = if (x.total != null) at == null || at >= x.total else !apart
    return if (shelf == OnList.Completed && !all) Edit(OnList.Watching, at, score) else this
}

/** [e] on each of [to], at once; said when all have answered, and what is watched by it marked here too. */
internal fun Store.sendTracking(v: TrackingOf, e: Edit, to: List<OnTracker>) = scope.launch {
    val order = orderOf(v.title, v.d)
    val sent = coroutineScope { to.map { f -> async { val x = f.x!!; val main = f.tracker == v.tracker
        f.tracker to trackers.lists.edit(f.tracker, if (f.on) x else x.copy(seen = null, rating = null), f.on, if (main) e else e.on(f.tracker, x), order, main) } }.awaitAll() }
    val went = sent.filter { it.second }.map { it.first.label }
    notice = (sent.filter { !it.second }.map { tr("{1} couldn't change it. Try again later.", it.first.label) } + listOfNotNull(went.takeIf { it.isNotEmpty() }?.let { tr("Saved on {1}", it.joinToString(", ")) })).joinToString("  ·  ")
    val at = e.at?.takeIf { it > 0 && went.isNotEmpty() } ?: return@launch
    // Its count is of the one season its entry is; a show's, of all of them.
    val x = to.firstOrNull { it.tracker == v.tracker }?.x
    val apart = v.tracker == Tracker.Trakt || v.tracker == Tracker.Simkl && x?.title?.animeKind == false
    val late = if (apart) unmarked(v.d, order, at, marks(v.title)) else behindTracker(v.d.episodes, marks(v.title), at, v.title.read)
    if (late.isNotEmpty()) setWatched(v.title, late, true, tell = false)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BoxScope.TrackingPanel(v: TrackingOf, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val t = v.title
    fun close() { if (nav.tracking === v) { nav.tracking = null; nav.closedSheet++ } }
    val first = remember { FocusRequester() }
    val found = remember { mutableStateMapOf<Tracker, OnTracker>().apply { for ((k, x) in store.savedWhere(t).tracked) if (x.ref != null) put(k, OnTracker(k, x, true)) } }
    val signedIn = store.trackers.shown.keys.filter { it != Tracker.Tmdb && takes(it, t) != TrackerTakes.No }.sortedBy { it.ordinal }
    LaunchedEffect(Unit) {
        first.take()
        // Those that say where one title stands are asked now; Trakt's and Simkl's lists were read minutes ago.
        store.findOnTrackers(t, signedIn.filter { it !in found || it.reads }) { f -> if (f.x != null || f.tracker !in found) found[f.tracker] = f }
    }
    val rows = signedIn.filter { it in found && found[it]?.x != null || takes(it, t) == TrackerTakes.Sure }
    val x = found[v.tracker]?.x
    val ticked = remember { mutableStateMapOf<Tracker, Boolean>() }
    fun on(k: Tracker) = found[k]?.x?.ref != null && (ticked[k] ?: (k == v.tracker || found[k]?.on == true))
    // What was set here; until then, as the tracker it was opened from has it.
    var shelf by remember { mutableStateOf<OnList?>(null) }; var at by remember { mutableStateOf<Int?>(null) }; var score by remember { mutableStateOf<Int?>(null) }
    val total = x?.total; val seen = at ?: x?.seen ?: 0; val list = shelf ?: x?.shelf ?: OnList.Watching; val given = score ?: x?.rating ?: 0
    fun count(n: Int) {
        val to = n.coerceIn(0, total ?: 99_999); at = to
        shelf = if (total != null && to == total) OnList.Completed else if (list == OnList.Completed || list == OnList.Planning && to > 0) OnList.Watching else list
    }
    fun choose(s: OnList) { shelf = s; if (s == OnList.Completed && total != null) at = total }
    // Each list one of those ticked can put it on, and the one it is on.
    val lists = OnList.entries.filter { s -> s == list || rows.any { k -> on(k) && found[k]?.let { f -> f.x?.let { s in (if (f.on) movesOn(k, it) + it.shelf else addsOn(k, it.ref ?: return@let false)) } } == true } }
    val to = rows.filter(::on).mapNotNull { found[it] }
    Panel(::close, slide, nav.tracking === v) {
        MenuHead(tr("Tracking"), t.name, null, Modifier.padding(horizontal = 24.dp), posterArt(t))
        Column(Modifier.weight(1f, fill = false).scrolls().padding(horizontal = 24.dp, vertical = 6.dp), Arrangement.spacedBy(10.dp)) {
            FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { for (s in lists) Chip(s.label(t.read), s == list) { choose(s) } }
            Dial(if (t.read) tr("Chapters read") else tr("Episodes watched"), if (total != null) tr("{1} of {2}", seen, total) else "$seen", modifier = Modifier.focusRequester(first), less = { count(seen - 1) },
                at = total?.let { seen.toFloat() / it }, slide = total?.let { n -> { f -> count((f * n).roundToInt()) } },
                typed = DialTyping("$seen") { w -> w.trim().mapNotNull { it.digitToIntOrNull() }.joinToString("").toIntOrNull()?.let(::count) }) { count(seen + 1) }
            // How a score is told to MangaBaka isn't known.
            if (rows.any { it != Tracker.MangaBaka }) Dial(tr("Your score"), if (given == 0) tr("Not rated") else "$given", less = { score = maxOf(0, given - 1) }, at = given / 10f, slide = { f -> score = (f * 10).roundToInt() }) { score = minOf(10, given + 1) }
            if (rows.size > 1) {
                Txt(tr("On your trackers"), type.small.copy(fontWeight = FontWeight.Bold), Modifier.padding(top = 6.dp))
                MenuCard(rows.map { k ->
                    val f = found[k]; val y = f?.x
                    val note = when { f == null -> tr("Looking for it"); f.failed -> tr("{1} didn't answer", k.label); y == null -> tr("Couldn't find it there"); !f.on -> tr("Not on your list")
                        else -> listOfNotNull(y.shelf.label(y.manga), y.seen?.let { n -> if (y.total != null) tr("{1} of {2}", n, y.total) else if (y.manga) tr("Chapter {1}", n) else tr("Episode {1}", n) }?.takeIf { y.seen > 0 }).joinToString("  ·  ") }
                    MenuRow(k.label, note = note, tick = on(k), waiting = f == null, art = { TrackerLogo(k, 24.dp) }) { if (y?.ref != null) ticked[k] = !on(k) }
                })
            }
            val page = v.page ?: x?.let { pageOf(v.tracker, it) }
            val more = listOfNotNull(page?.let { MenuRow(tr("View on {1}", v.tracker.label), Icons.forward) { close(); nav.open(store, v.tracker.label, it) } },
                x?.takeIf { it.ref != null && found[v.tracker]?.on == true }?.let { y -> MenuRow(tr("Remove from {1}", v.tracker.label), Icons.bin, danger = true) { close(); nav.offTracker(store, v.tracker, y) } })
            for (r in more) MenuCard(listOf(r))
        }
        Button(tr("Save"), null, Look.Primary, Modifier.padding(horizontal = 24.dp).fillMaxWidth(), enabled = to.isNotEmpty()) {
            if (to.isNotEmpty()) { store.sendTracking(v, Edit(list, if (at != null || x?.seen != null) seen else null, score), to); close() }
        }
    }
}
