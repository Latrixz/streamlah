package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A video found in the Browser, offered in a card (the boards browser-download-flow.html, browser-download-choice.html): found (Play,
 * Download, put away), then, a YouTube video's, one list of what to download, its sizes and Audio only (into Music), and one Download;
 * what was downloaded of it before said on its line. [VideoOffer] holds its step.
 */
enum class OfferStep { Found, Sizes }

/** [VideoOffer.chosen] where Audio only is chosen. */
const val AUDIO_ONLY = -1

/** The design's success and warning (tokens.json): done, and failed. */
private val Good get() = Ink.good
private val Warn get() = Ink.warn

/** The card's state, one for each video offered: its step, the sizes found for it and how large each is, its sound's, the room left. */
@Stable class VideoOffer {
    var step by mutableStateOf(OfferStep.Found)
    /** Its heights, the best first; null until its streams are found. */
    var heights by mutableStateOf<List<Int>?>(null)
    val bytes = mutableStateMapOf<Int, Long>()
    /** Which of [heights] is chosen, or [AUDIO_ONLY]. */
    var chosen by mutableIntStateOf(0)
    /** How large its sound alone is (a YouTube video's), -1 where not known yet. */
    var sound by mutableLongStateOf(-1L)
    var free by mutableLongStateOf(-1L)
    /** Its streams, once asked for (the sizes and the sound are worked out from them). */
    var links: List<Stream>? = null
}

/** A download begun in the Browser, once it is in (or has failed): said a while in the corner, with a way to it. */
class Landed(val name: String, val music: Boolean, val why: String?, /** A website's song ([WebSound]): in Music's Browser playlist, offered to another too. */ val song: Song? = null)

/** What the card does: play it, Download pressed, the list's Download (a size, or Audio only), put away. */
class OfferDoes(val play: () -> Unit, val download: () -> Unit, val begin: () -> Unit, val away: () -> Unit)

/** Hosts of services that keep their videos locked to their own player, so neither Download nor Play in Streamlah can work: VdoCipher's course videos (DRM); flixcloud's
 *  (reanime.cz's player), whose pieces are encrypted with a key only its own player works out, which StreamLah doesn't undo. */
private val LOCKED_HOSTS = listOf("vdocipher.com", "flixcloud.cc")

/** [video] is one of [LOCKED_HOSTS]'s: said as protected in the card, not offered to download or play. */
fun lockedVideo(video: String): Boolean = hostIn(video)?.lowercase()?.let { h -> LOCKED_HOSTS.any { h == it || h.endsWith(".$it") } } == true

@Composable
internal fun OfferCard(o: VideoOffer, name: String, poster: String?, tags: List<Pair<String, Boolean>>, keptVideo: Boolean, keptMusic: Boolean, tv: Boolean, does: OfferDoes, modifier: Modifier,
    /** A website's audio file, not a video: a song, played in Music's player, downloaded into Music. */ song: Boolean = false,
    /** Its sound can be had alone (a YouTube video's): Audio only first in the list; chosen at once on a music site ([musicFirst]). */ sound: Boolean = false, musicFirst: Boolean = false,
    /** The sizes of it downloaded before. */ keptHeights: Set<Int> = emptySet(),
    /** Under DRM ([lockedVideo]): said so, with only Stay here. */ locked: Boolean = false) {
    val type = LocalType.current
    val first = remember(o) { FocusRequester() }
    if (tv) LaunchedEffect(o, o.step) { first.take() }
    Column(modifier.overPage(RoundedCornerShape(22.dp)).padding(14.dp).focusGroup(), Arrangement.spacedBy(10.dp)) {
        when (o.step) {
            OfferStep.Found -> {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(64.dp, 40.dp).background(Brush.linearGradient(listOf(Color(0xFF40205F), Color(0xFFD04A6A))), RoundedCornerShape(10.dp)), Alignment.Center) {
                        poster?.let { Poster(Title(name, "", ""), 64.dp, 40.dp, url = it, radius = 10.dp) {} }
                        Box(Modifier.size(24.dp).background(Color.Black.copy(alpha = .45f), RoundedCornerShape(12.dp)), Alignment.Center) { Icon(Icons.play, 12.dp, Color.White) }
                    }
                    Column(Modifier.weight(1f)) {
                        Txt(if (song) tr("Song found") else tr("Video found"), type.label)
                        Txt(name, type.small, maxLines = 1)
                    }
                }
                if (tags.isNotEmpty() || keptVideo || keptMusic) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    for ((t, lit) in tags) OfferTag(t, lit)
                    // Downloaded before: offered again all the same, for the other kind or again.
                    val before = when { keptVideo && keptMusic -> tr("Downloaded before as a video and as music"); keptVideo -> tr("Downloaded before as a video"); keptMusic -> tr("Downloaded before as music"); else -> null }
                    before?.let { Icon(Icons.check, 12.dp, Good); Txt(it, type.small.copy(color = Good), maxLines = 1) }
                }
                if (locked) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Txt(tr("This video is protected and can't be downloaded"), type.small.copy(color = Warn), Modifier.weight(1f), 3)
                    OfferKey(Icons.close, tr("Stay here"), Modifier.focusRequester(first)) { does.away() }
                }
                else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(if (song) tr("Play in Music") else tr("Play in Streamlah"), Icons.play, Look.Primary, Modifier.weight(1f).focusRequester(first)) { does.play() }
                    OfferKey(Icons.download, tr("Download")) { does.download() }
                    OfferKey(Icons.close, tr("Stay here")) { does.away() }
                }
            }
            OfferStep.Sizes -> {
                StepHead(tr("Download"), o.free) { o.step = OfferStep.Found }
                val hs = o.heights
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val audio = @Composable { m: Modifier -> ChoiceLine(o.chosen == AUDIO_ONLY, tr("Audio only"), tr("Into Music"), o.sound.takeIf { it > 0 }?.let { sizeText(it) }, keptMusic, m) { o.chosen = AUDIO_ONLY } }
                    // Audio only first, always: known at once, it stays put while the sizes are asked for and come in under it.
                    if (sound) audio(Modifier.focusRequester(first))
                    if (hs == null) Txt(tr("Asking for its streams"), type.small, Modifier.padding(4.dp))
                    else if (hs.isEmpty() && !sound) Txt(tr("No streams to download"), type.small, Modifier.padding(4.dp))
                    else hs.forEachIndexed { i, h ->
                        ChoiceLine(i == o.chosen, "${h}p", null, o.bytes[h]?.takeIf { it > 0 }?.let { sizeText(it) }, h in keptHeights,
                            if (i == 0 && !sound) Modifier.focusRequester(first) else Modifier) { o.chosen = i }
                    }
                }
                val b = if (o.chosen == AUDIO_ONLY) o.sound.takeIf { it > 0 } else o.bytes[hs?.getOrNull(o.chosen)]?.takeIf { it > 0 }
                val ready = o.chosen == AUDIO_ONLY || hs?.getOrNull(o.chosen) != null
                if (ready) Button(listOfNotNull(tr("Download"), b?.let { sizeText(it) }).joinToString("  ·  "), Icons.download, Look.Primary, Modifier.fillMaxWidth()) { does.begin() }
            }
        }
    }
}

@Composable
private fun StepHead(what: String, free: Long, back: () -> Unit) {
    val type = LocalType.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.clip(RoundedCornerShape(12.dp)).pressable(12.dp, onClick = back).padding(horizontal = 4.dp, vertical = 4.dp).semantics { contentDescription = tr("Back") }, Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Icon(Icons.back, 12.dp, Ink.mute); Txt(what, type.small.copy(fontWeight = FontWeight.Bold), maxLines = 1)
        }
        Spacer(Modifier.weight(1f))
        if (free >= 0) Txt(tr("{1} free", sizeText(free)), type.small, maxLines = 1)
    }
}

/** A line of the list: its round mark (filled where chosen), what it is, a note ("Into Music"), Downloaded where it was before, how large. */
@Composable
private fun ChoiceLine(on: Boolean, title: String, note: String?, size: String?, kept: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val type = LocalType.current
    val shape = RoundedCornerShape(12.dp)
    Row(modifier.fillMaxWidth().heightIn(min = 42.dp).clip(shape).pressable(12.dp, onClick = onClick).underMouse(if (on) Ink.pandan.copy(alpha = .08f) else Color.White.copy(alpha = .05f), shape)
        .border(1.5.dp, if (on) Ink.pandan else Color.Transparent, shape).padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Box(Modifier.size(18.dp).border(if (on) 5.dp else 2.dp, if (on) Ink.pandan else Color.White.copy(alpha = .3f), RoundedCornerShape(9.dp)))
        Row(Modifier.weight(1f), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Txt(title, type.label.copy(fontSize = 14.sp), maxLines = 1)
            note?.let { Txt(it, type.small, Modifier.weight(1f, false), 1) }
            if (kept) Txt(tr("Downloaded"), type.small.copy(color = Good, fontWeight = FontWeight.Bold, fontSize = 11.sp), Modifier.background(Good.copy(alpha = .14f), RoundedCornerShape(10.dp)).padding(horizontal = 7.dp, vertical = 2.dp), 1)
        }
        Txt(size ?: "…", type.small, maxLines = 1)
    }
}

@Composable
private fun OfferKey(icon: androidx.compose.ui.graphics.vector.ImageVector, said: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Box(modifier.pressable(20.dp, onClick = onClick).size(40.dp).background(Ink.raised, RoundedCornerShape(20.dp)).semantics { contentDescription = said }, Alignment.Center) { Icon(icon, 18.dp) }

@Composable
private fun OfferTag(text: String, lit: Boolean) {
    val type = LocalType.current
    Txt(text, type.small.copy(color = if (lit) Ink.pandan else Ink.mute, fontWeight = FontWeight.Bold), Modifier.background(if (lit) Ink.pandan.copy(alpha = .14f) else Ink.line, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
}

/** Downloads, always in the Browser's bar: while something downloads, its ring how far all of it is and its badge how many. */
@Composable
internal fun DownloadsKey(store: Store, open: Boolean, modifier: Modifier = Modifier, here: Boolean = false, onClick: () -> Unit) {
    val going = store.downloads.all.filter { it.state == Saved2.Running || it.state == Saved2.Waiting }
    val part = if (going.isEmpty()) 0f else (going.sumOf { it.part.toDouble() } / going.size).toFloat().coerceIn(0f, 1f)
    val type = LocalType.current
    Box(modifier.size(40.dp)) {
        Box(Modifier.matchParentSize().pressable(20.dp, onClick = onClick).background(if (open) Color.White.copy(alpha = .14f) else Ink.raised, RoundedCornerShape(20.dp))
            .semantics { contentDescription = if (going.isEmpty()) (if (here) tr("This page has a video to download") else tr("Downloads")) else if (going.size == 1) tr("Downloading {1}", going[0].title.name) else tr("{1} downloads", going.size) }, Alignment.Center) {
            if (going.isEmpty()) Icon(Icons.download, 16.dp, if (open || here) Ink.pandan else Ink.ivory)
            else Box(Modifier.size(30.dp).downloadRing(going.firstOrNull { it.state == Saved2.Running }?.state ?: Saved2.Waiting, part, 2.5.dp), Alignment.Center) { Icon(Icons.download, 14.dp, Ink.pandan) }
        }
        // The page has a video to download (its offer put away): a dot, and the key brings the offer back.
        if (going.isEmpty() && here) Box(Modifier.align(Alignment.TopEnd).offset(x = 1.dp, y = (-1).dp).size(11.dp).background(Ink.pandan, RoundedCornerShape(6.dp)).border(2.dp, Color.Black, RoundedCornerShape(6.dp)))
        if (going.isNotEmpty()) Box(Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-3).dp).heightIn(min = 17.dp).widthIn(min = 17.dp).background(Ink.pandan, RoundedCornerShape(9.dp)).border(2.dp, Color.Black, RoundedCornerShape(9.dp)).padding(horizontal = 4.dp), Alignment.Center) {
            Txt("${going.size}", type.small.copy(color = Ink.base, fontWeight = FontWeight.Bold, fontSize = 10.sp), maxLines = 1)
        }
    }
}

/** The key's drawer: each that is downloading (how far and how fast, paused or let go on again) and what came in lately; all of them in Downloads. */
@Composable
internal fun DownloadsDrawer(store: Store, nav: Nav, modifier: Modifier, left: () -> Unit = {}) {
    val type = LocalType.current
    val going = store.downloads.all.filter { it.state == Saved2.Running || it.state == Saved2.Waiting || (it.state == Saved2.Paused || it.state == Saved2.Done) && it.at > 0 && store.platform.now() - it.at < 6 * 3_600_000 }
        // What came in, the latest first: only a few are shown, and the one just pressed is the one looked for.
        .sortedWith(compareBy({ if (it.state == Saved2.Running) 0 else if (it.state == Saved2.Waiting) 1 else if (it.state == Saved2.Paused) 2 else 3 }, { if (it.state == Saved2.Done) -it.at else 0L }))
    Column(modifier.overPage(RoundedCornerShape(22.dp)).padding(14.dp).focusGroup(), Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt(tr("Downloads"), type.label, Modifier.weight(1f), 1)
            Txt(tr("See what is downloaded"), type.small.copy(color = Ink.pandan, fontWeight = FontWeight.Bold), Modifier.clip(RoundedCornerShape(10.dp)).pressable(10.dp) { left(); nav.toDownloads() }.padding(4.dp), 1)
        }
        if (going.isEmpty()) Txt(tr("Nothing is downloading"), type.small, maxLines = 2)
        // A finished one opens where it went: a film plays, a show's episodes open in Library's Downloads, a song in Music's YouTube.
        for (d in going.take(4)) Row((if (d.state == Saved2.Done) Modifier.clip(RoundedCornerShape(12.dp)).pressable(12.dp) { left(); openDownloaded(store, nav, d) }.underMouse(Color.Transparent, RoundedCornerShape(12.dp)).padding(4.dp) else Modifier),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            val music = d.song != null
            Box(Modifier.size(if (music) 34.dp else 52.dp, 34.dp).clip(RoundedCornerShape(8.dp)).background(Brush.linearGradient(if (music) listOf(Color(0xFF7A3B12), Color(0xFFF0B54A)) else listOf(Color(0xFF40205F), Color(0xFFD04A6A)))), Alignment.Center) {
                (d.art ?: d.title.poster)?.let { Poster(d.title, if (music) 34.dp else 52.dp, 34.dp, url = it, radius = 8.dp) {} } ?: Icon(if (music) Icons.sound else Icons.film, 14.dp, Color.White)
            }
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Txt(d.song?.title ?: d.title.name, type.small.copy(color = Ink.ivory, fontWeight = FontWeight.Bold), maxLines = 1)
                val line = when (d.state) {
                    Saved2.Paused -> tr("Paused")
                    Saved2.Done -> tr("Downloaded")
                    Saved2.Waiting -> d.why ?: tr("Waiting")
                    else -> listOfNotNull("${(d.part * 100).toInt()}%", paceText(store.downloads, d)).joinToString("  ·  ")
                }
                Txt(line, type.small, maxLines = 1)
                Box(Modifier.fillMaxWidth().height(3.dp).background(Ink.ivory.copy(alpha = .1f), RoundedCornerShape(2.dp))) {
                    Box(Modifier.fillMaxWidth(d.part.coerceIn(0f, 1f)).fillMaxHeight().background(Ink.pandan, RoundedCornerShape(2.dp)))
                }
            }
            val paused = d.state == Saved2.Paused
            if (d.state != Saved2.Done) OfferKey(if (paused) Icons.play else Icons.pause, tr(if (paused) "Resume" else "Pause")) { if (paused) store.downloads.resume(d.id) else store.downloads.pause(d.id) }
            else Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (music) Icons.musicNote else Icons.play, 12.dp, Ink.pandan)
                Txt(if (music || !d.film) tr("Open") else tr("Play"), type.small.copy(color = Ink.pandan, fontWeight = FontWeight.Bold), maxLines = 1)
            }
        }
    }
}

/** Where a finished download is: a film played, a show's episodes on their page in Library's Downloads, a song in Music's YouTube. Over the Browser, which is there again with Back. */
internal fun openDownloaded(store: Store, nav: Nav, d: Download) {
    if (d.song != null) { nav.push(Screen.OwnMusic(YOUTUBE_LIST)); return }
    if (d.film) store.downloads.play(d)?.let { nav.push(it); return }
    nav.push(Screen.Downloaded(d.title))
}

/** A download begun here, in: where it went and a way to it; or why it failed. */
@Composable
internal fun LandedLine(l: Landed, open: () -> Unit, close: () -> Unit, modifier: Modifier, /** A website's song: put in a playlist of the person's. */ add: (() -> Unit)? = null) {
    val type = LocalType.current
    Row(modifier.overPage(RoundedCornerShape(20.dp)).padding(horizontal = 12.dp, vertical = 10.dp).focusGroup(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).background((if (l.why == null) Good else Warn).copy(alpha = .16f), RoundedCornerShape(15.dp)), Alignment.Center) { Icon(if (l.why == null) Icons.check else Icons.info, 14.dp, if (l.why == null) Good else Warn) }
        Column(Modifier.weight(1f)) {
            Txt(if (l.why == null) tr("Downloaded") else l.name, type.label, maxLines = 1)
            Txt(l.why ?: if (l.song != null) tr("In Music, in the playlist {1}", tr("Browser")) else if (l.music) tr("In Music, in the playlist {1}", "YouTube") else tr("In Library, in Downloads"), type.small, maxLines = 2)
        }
        if (l.why == null && l.song != null && add != null) Button(tr("Add to a playlist"), null, Look.Primary) { add() }
        else if (l.why == null) Button(if (l.music) tr("Open it in Music") else tr("Watch"), null, Look.Primary) { open() }
        OfferKey(Icons.close, tr("Close")) { close() }
    }
}

/** The glass of what is laid over a page: darker than the bar's, as a page's own words and pictures are beneath it, not the app's. */
@Composable
internal fun Modifier.overPage(shape: androidx.compose.ui.graphics.Shape) = if (Ink.glass && !Ink.light) thickPane(shape) else background(Ink.base.copy(alpha = .6f), shape).glassy(shape)

/** Its ground, lit under the mouse: lighter, and edged in the accent, so that it shows on the card's glass. */
@Composable
internal fun Modifier.underMouse(ground: Color, shape: androidx.compose.ui.graphics.Shape): Modifier {
    val seen = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val on by seen.collectIsHoveredAsState()
    return hoverable(seen).background(if (on) Ink.pandan.copy(alpha = .16f) else ground, shape).border(1.5.dp, if (on) Ink.pandan.copy(alpha = .7f) else Color.Transparent, shape)
}
