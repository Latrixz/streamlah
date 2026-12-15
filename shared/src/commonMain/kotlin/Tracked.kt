package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** What a tracker would know a title's page as: a manga by its name, an anime by its numbers or its name; null for the rest (a film, a novel, a show). */
internal suspend fun standingOf(store: Store, t: Title, d: Details): Watch? {
    if (d.episodes.isEmpty()) return null
    if (t.type == MangaParts.KIND) return Watch(t.name, false, false, null, null, null, emptyMap(), manga = true)
    if (t.read || t.type == "AnimeMovie" || t.type == "Live") return null
    val anime = t.type == "Anime" || t.type == "OVA"
    val ids = store.idsOf(t, d, false)
    if (!anime && "mal" !in ids && "anilist" !in ids) return null
    return Watch(t.name, false, true, t.year ?: d.title.year, null, null, ids)
}

/**
 * The episodes or chapters a tracker says are done ([at] of them) and that aren't marked here yet. An anime's numbers only
 * where it has one season, as the tracker's entry is one season's. A chapter's number is its name's where it has none
 * (a source that gives none), and a half one (98.5) below [at] is done too, as Mihon has them.
 */
internal fun behindTracker(episodes: List<Episode>, marks: Map<String, Float>, at: Int, manga: Boolean): List<Episode> {
    if (at <= 0 || (!manga && episodes.any { (it.season ?: 1) != 1 })) return emptyList()
    return episodes.filter { e ->
        marks[e.id] != 1f && if (manga) (e.number?.toDouble() ?: MangaParts.numberIn(e.name))?.let { it > 0 && it <= at } == true else e.number?.let { it in 1..at } == true
    }
}

/**
 * Where a manga or an anime stands on AniList and MyAnimeList, on its page: the list it is on and how far, as each says.
 * Chapters or episodes they count as done are marked here too (never unmarked), as other readers do on a title's page.
 */
@Composable
fun TrackedBand(nav: Nav, start: Title, d: Details?, modifier: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    val on = store.trackers.shown.keys.any { it == Tracker.AniList || it == Tracker.Mal }
    var shown by remember(start.key) { mutableStateOf<List<Standing>>(emptyList()) }
    LaunchedEffect(start.key, d != null, on) {
        if (d == null || !on) { shown = emptyList(); return@LaunchedEffect }
        val w = standingOf(store, start, d) ?: return@LaunchedEffect
        val all = store.trackers.standing(w)
        shown = all
        val best = all.maxByOrNull { it.at } ?: return@LaunchedEffect
        val late = behindTracker(d.episodes, store.marks(start), best.at, w.manga)
        if (late.isEmpty()) return@LaunchedEffect
        store.setWatched(start, late, true)
        store.notice = if (w.manga) tr("Read up to chapter {1}, as {2} has it", best.at, best.tracker.label) else tr("Watched up to episode {1}, as {2} has it", best.at, best.tracker.label)
    }
    if (shown.isEmpty()) return
    val manga = start.type == MangaParts.KIND
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        Txt(tr("Tracking"), type.label.copy(fontSize = type.label.fontSize * 1.15f), Modifier.padding(top = 6.dp))
        for (s in shown) TrackedCard(s, manga, start) { s.page?.let { nav.open(store, s.tracker.label, it) } }
    }
}

/** One tracker's card: its own cover and name for the title, the list it is on, and how far along, as a bar. */
@Composable
fun TrackedCard(s: Standing, manga: Boolean, t: Title, open: () -> Unit) {
    val type = LocalType.current
    val shape = RoundedCornerShape(18.dp)
    Row(Modifier.fillMaxWidth().pressable(18.dp, onClick = open).background(Ink.raised, shape).border(1.dp, Ink.line, shape).padding(10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Poster(t.copy(name = s.name ?: t.name), 56.dp, 80.dp, url = s.cover ?: t.poster, radius = 10.dp)
        Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                TrackerLogo(s.tracker, 18.dp)
                Txt(s.tracker.label, type.small, Modifier.weight(1f), 1)
                Txt(s.shelf.label(manga), type.small.copy(color = Ink.pandan), Modifier.background(Ink.pandan.copy(alpha = .14f), RoundedCornerShape(10.dp)).padding(horizontal = 9.dp, vertical = 3.dp), 1)
            }
            Txt(s.name ?: t.name, type.label, maxLines = 1)
            val far = when {
                s.at <= 0 -> if (manga) tr("No chapters read yet") else tr("No episodes watched yet")
                s.total != null -> if (manga) tr("Chapter {1} of {2}", s.at, s.total) else tr("Episode {1} of {2}", s.at, s.total)
                else -> if (manga) tr("Chapter {1}", s.at) else tr("Episode {1}", s.at)
            }
            val part = s.total?.takeIf { it > 0 }?.let { minOf(1f, s.at.toFloat() / it) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(far, type.small, Modifier.weight(1f), 1)
                if (part != null && s.at > 0) Txt(tr("{1}%", (part * 100).toInt()), type.small.copy(color = Ink.pandan), maxLines = 1)
            }
            // How far, as a bar; a title still coming out has no end to measure by.
            if (part != null) Box(Modifier.fillMaxWidth().height(4.dp).background(Ink.line, RoundedCornerShape(2.dp))) {
                if (part > 0f) Box(Modifier.fillMaxWidth(part).fillMaxHeight().background(Ink.pandan, RoundedCornerShape(2.dp)))
            }
        }
    }
}
