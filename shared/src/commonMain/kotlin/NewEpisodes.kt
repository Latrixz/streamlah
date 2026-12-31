package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Home's new episodes: what is out of the person's shows (My list, collections, trackers) and what is due this week, as the
 * planner's dates have them (Airing.kt). Nothing runs in the background: when the app opens the dates are asked (once a day
 * for each show) and what came out since this device last said so is said, once.
 */

/** A show of the person's, and where it is kept: a collection's name, My list, or a tracker. */
@Immutable data class Theirs(val title: Title, val from: String)

/** An episode out or due ([aired], to [until] where two or more come the same day) of [title], kept in [from]. */
@Immutable data class Fresh(val title: Title, val aired: Aired, val until: Int? = null, val from: String = "") {
    /** As the planner names it: E10, S2 E4, E21–22. */
    val which get() = place(aired.season?.takeIf { it > 1 }, aired.episode).orEmpty() + (until?.let { "–$it" } ?: "")
    /** Said once on each device: this episode of this title. */
    val key get() = "${title.key}|${aired.season ?: 1}|${aired.episode}"
}

/** Today, since 1970, where the person is. */
fun dayNow(now: Long) = (now + zoneOffsetMs(now)).floorDiv(DAY_MS)

private fun fresh(theirs: List<Theirs>, airing: Map<String, AiringOf>, from: Long, to: Long): List<Fresh> {
    val where = theirs.associate { it.title.key to it.from }
    return week(theirs.map { it.title }, airing, from, to).flatMap { it.second }.map { Fresh(it.title, it.aired, it.until, where[it.title.key].orEmpty()) }
}

/** Out in the last 7 days, today's included, the latest first; a show once (its latest), and none of [skip] (Keep watching's, by key). */
fun justOut(theirs: List<Theirs>, airing: Map<String, AiringOf>, now: Long, skip: Set<String> = emptySet()): List<Fresh> {
    val today = dayNow(now)
    return fresh(theirs, airing, today - 6, today).filter { it.aired.out(now) && it.title.key !in skip }
        .sortedByDescending { it.aired.at }.distinctBy { it.title.key }
}

/** Due from now to six days on, the soonest first; a show once (its next). */
fun comingUp(theirs: List<Theirs>, airing: Map<String, AiringOf>, now: Long): List<Fresh> {
    val today = dayNow(now)
    return fresh(theirs, airing, today, today + 6).filter { !it.aired.out(now) }.sortedBy { it.aired.at }.distinctBy { it.title.key }
}

/** Out today ([justOut]'s that came out today). */
fun outToday(theirs: List<Theirs>, airing: Map<String, AiringOf>, now: Long): List<Fresh> = justOut(theirs, airing, now).filter { it.aired.day == dayNow(now) }

/**
 * Keep watching with what has an episode out today first, and the tag each of those wears (New · E10): one caught up, marked
 * as having a new one, or on that very episode.
 */
fun <T> freshFirst(watching: List<Pair<Progress, T>>, airing: Map<String, AiringOf>, now: Long): Pair<List<Pair<Progress, T>>, Map<String, String>> {
    val today = dayNow(now)
    val tags = HashMap<String, String>()
    for ((p, _) in watching) {
        val e = airing[p.title.key]?.eps.orEmpty().filter { it.day == today && it.out(now) }.maxByOrNull { it.at } ?: continue
        val on = p.number == e.episode && (p.season ?: 1) == (e.season ?: 1)
        if (p.caughtUp || p.newEpisode || on) tags[p.title.key] = tr("New · {1}", Fresh(p.title, e).which)
    }
    if (tags.isEmpty()) return watching to tags
    val (first, rest) = watching.partition { it.first.title.key in tags }
    return first + rest to tags
}

/** A day as a card says it: Today, Yesterday, Tomorrow, else Mon to Sun. */
fun dayName(day: Long, today: Long) = when (day - today) { 0L -> tr("Today"); -1L -> tr("Yesterday"); 1L -> tr("Tomorrow"); else -> dayWord(day) }

/** A day as a date says it, so last Friday and next Friday aren't the same word: Today, Tomorrow, else Fri 18. */
fun dayDate(day: Long, thisDay: Long) = when (day - thisDay) { 0L -> tr("Today"); 1L -> tr("Tomorrow"); else -> tr("{1} {2}", dayWord(day), today(day * DAY_MS)[2]) }

/** Just out: the card's mark (New · E1–8), and under it when it came out and where the show is kept (Out Fri 11 · Korean dramas). */
fun Fresh.outBadge() = tr("New · {1}", which)
fun Fresh.outLine(now: Long): String {
    val today = dayNow(now)
    val whenOut = when (aired.day - today) { 0L -> tr("Out today"); -1L -> tr("Out yesterday"); else -> tr("Out {1}", dayDate(aired.day, today)) }
    return listOf(whenOut, from).filter { it.isNotEmpty() }.joinToString(" · ")
}
/** Coming: the card's mark, the day it is due (Fri 18, Today 21:00), and under it which episode and where the show is kept. */
fun Fresh.dueBadge(now: Long): String {
    val today = dayNow(now)
    val at = aired.at + zoneOffsetMs(aired.at); val mins = at.mod(DAY_MS) / 60_000L
    val day = dayDate(aired.day, today)
    return if (aired.timed) tr("{1} {2}", day, dayTime(mins)) else day
}
fun Fresh.dueLine() = listOf(episodesWord(), from).filter { it.isNotEmpty() }.joinToString(" · ")
/** Episode 10, Episodes 9–15, said in full where there is room under a card. */
fun Fresh.episodesWord(): String {
    val s = aired.season?.takeIf { it > 1 }
    val e = if (until != null) tr("Episodes {1}–{2}", aired.episode, until) else tr("Episode {1}", aired.episode)
    return if (s != null) tr("Season {1}", s) + " · " + e else e
}

/** The person's shows, a show once: what is in a collection says which, then My list's, then what the trackers list, then what is watched
 * ([watchedLately]); not manga, nor what Explore can't open, nor (unless [hidden]) what they hid from the calendar. */
fun Store.theirs(hidden: Boolean = false, watched: List<Title> = watchedLately()): List<Theirs> {
    val out = ArrayList<Theirs>()
    val names = HashSet<String>()
    fun add(t: Title, from: String) { if (airs(t) && t.source != TRACKED && opensHere(t) && names.add(plainName(t.name)) && (hidden || !offCalendar(t))) out += Theirs(t, from) }
    for (c in saved.collections) for (t in c.items) add(t, c.label)
    for (t in saved.library) add(t, tr("My list"))
    for ((tracker, l) in trackers.lists.all) for (t in withTracked(emptyList(), listOf(l))) add(t, tracker.label)
    for (t in watched) add(t, tr("Keep watching"))
    return out
}

/** [theirs] of Home's category ([media]). */
fun Store.theirsIn(all: List<Theirs>, media: Media) = all.filter { prefs.mediaOfTitleAlways(it.title, source(it.title.source)) == media }

/** What this device has said already, and when it last looked: kept on the device alone, as what was said here wasn't said on the others. */
private val toldJson = Json { ignoreUnknownKeys = true }
@Serializable private class SaidNew(val at: Long = 0, val keys: List<String> = emptyList())

/** New episodes since this device last said so: looked for once as the app opens, said once Home is quiet ([NewSince]). */
class Arrivals(private val store: Store) {
    /** To say: what came out since last time and wasn't said. */
    var since by mutableStateOf<List<Fresh>>(emptyList()); internal set
    /** Home's "See them": a number that goes up, for Home to go down to Just out for you. */
    var seeing by mutableIntStateOf(0)
    internal var looked = false
    private var told = SaidNew()

    /**
     * Once the app has opened: each show's dates asked (those not asked today, the ones being watched first), then what came out
     * since this device last looked. The first time nothing is said: everything out is taken as known.
     */
    suspend fun look() {
        if (looked) return
        looked = true
        // Off the main thread: every saved show, named plainly, a TV's remote waited on it.
        val all = withContext(Dispatchers.Default) { store.theirs() }
        // Keep watching's first, as theirs is what Home shows first; a few at a time, three times at most.
        val watching = store.saved.history.map { it.title.key }.toHashSet()
        val order = all.sortedBy { if (it.title.key in watching) 0 else 1 }.map { it.title }
        for (i in 0 until 3) {
            if (i > 0) delay(20_000)
            val more = try { store.refreshAiring(order) } catch (e: CancellationException) { throw e } catch (_: Throwable) { false }
            if (!more) break
        }
        val text = withContext(Dispatchers.Default) { store.platform.read(FILE) }
        told = text?.takeIf { it.isNotEmpty() }?.let { runCatching { toldJson.decodeFromString(SaidNew.serializer(), it) }.getOrNull() } ?: SaidNew()
        val now = store.platform.now()
        val out = justOut(all, store.airing, now)
        if (text.isNullOrEmpty()) { keep(SaidNew(now, out.map { it.key })); return }
        val said = told.keys.toHashSet()
        val new = out.filter { it.aired.at > told.at - DAY_MS && it.key !in said }
        if (new.isEmpty()) keep(SaidNew(now, told.keys)) else since = new
    }

    /** Said, or put away: not said again here. */
    fun said() {
        val now = store.platform.now()
        keep(SaidNew(now, (told.keys + since.map { it.key }).distinct().takeLast(300)))
        since = emptyList()
    }

    private fun keep(t: SaidNew) { told = t; val text = toldJson.encodeToString(SaidNew.serializer(), t); store.scope.launch(Dispatchers.Default) { runCatching { store.platform.write(FILE, text) } } }

    private companion object { const val FILE = "told-new.json" }
}

/** Out today: the small mark over the banner's name, for a slide of the person's own. */
@Composable
fun BannerTag(text: String, modifier: Modifier = Modifier) {
    val type = LocalType.current
    Row(modifier.background(Color.Black.copy(alpha = .55f), RoundedCornerShape(12.dp)).padding(horizontal = 11.dp, vertical = 5.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).background(Ink.pandan, RoundedCornerShape(4.dp)))
        Txt(text.uppercase(), type.small.copy(color = Ink.pandan, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = .8.sp), maxLines = 1)
    }
}

/**
 * "New since you were last here: 3 episodes", the shows' names, and See them: over the bar a while as the app opens, taking no
 * focus and blocking nothing. It waits for the update's notice and a support note, and for a sheet to close.
 */
@Composable
fun NewSince(store: Store, nav: Nav, quiet: Boolean, modifier: Modifier) {
    val a = store.arrivals
    val all = a.since
    if (all.isEmpty() || !quiet) return
    val type = LocalType.current
    LaunchedEffect(all) { delay(9000); a.said() }
    Row(modifier.padding(start = 16.dp, end = 16.dp, bottom = 96.dp).widthIn(max = 480.dp).fillMaxWidth().swipeAway(all) { a.said() }.background(Color(0xF71E2027), RoundedCornerShape(20.dp)).border(1.dp, Color.White.copy(alpha = .16f), RoundedCornerShape(20.dp)).padding(10.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).background(Ink.pandan, RoundedCornerShape(12.dp)), Alignment.Center) { Txt(all.size.toString(), type.label.copy(color = Ink.on, fontWeight = FontWeight.Black)) }
        Column(Modifier.weight(1f)) {
            Txt(tr("New since you were last here: {1}", counted(all.size, "episode")), type.label.copy(color = Color(0xFFF5F1E8)), maxLines = 4)
            Txt(all.map { it.title.name }.distinct().joinToString(", "), type.small.copy(color = Color(0xFFA4A59F)), maxLines = 1)
        }
        Box(Modifier.pressable(18.dp) { a.said(); nav.stack.clear(); nav.tab = Tab.Home; a.seeing++ }.background(Ink.pandan, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 9.dp)) {
            Txt(tr("See them"), type.label.copy(color = Ink.on), maxLines = 1)
        }
        Box(Modifier.pressable(16.dp) { a.said() }.size(32.dp), Alignment.Center) { Icon(Icons.close, 16.dp, Color(0xFFA4A59F)) }
    }
}
