package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/*
 * The top of an album's, artist's or playlist's page, and what goes with it: the cover, Play and Shuffle, and what else can be done
 * with it all, each with its word. On a phone the cover fills the top and melts into the page; on a wide screen it is beside the
 * words; on a television the head stays at one side ([MusicSides]) while the songs move at the other.
 */

/** Something to do with a whole album or playlist: its sign, and its word under it (a phone) or beside it. */
internal class HeadDo(val text: String, val icon: ImageVector, val lit: Boolean = false, val run: () -> Unit)

/** How long songs last together: "2 h 16 min"; null where one of them doesn't say. */
internal fun lasting(songs: List<Song>): String? {
    if (songs.isEmpty() || songs.any { it.ms <= 0 }) return null
    val m = ((songs.sumOf { it.ms } + 30_000) / 60_000).coerceAtLeast(1)
    return if (m >= 60) tr("{1} h {2} min", m / 60, m % 60) else tr("{1} min", m)
}

/** Whether it plays with no internet: downloaded, or the person's own file here. */
fun Store.playsOffline(s: Song) = downloads.song(s)?.state == Saved2.Done || ownSongs.holds(s)

/** The mark of a song that plays with no internet. */
@Composable
internal fun OfflineMark(size: Dp = 14.dp) = Box(Modifier.size(size).background(Ink.pandan, CircleShape).semantics { contentDescription = tr("Plays offline") }, Alignment.Center) { Icon(MusicIcons.offline, size * .7f, Ink.on) }

/** The covers of the first four albums in [songs], for a playlist's picture; one where there are fewer. */
internal fun coversOf(songs: List<Song>): List<String> {
    val four = LinkedHashSet<String>()
    for (s in songs) { s.art?.let { four += it }; if (four.size == 4) break }
    return if (four.size == 4) four.toList() else four.take(1)
}

/** A playlist's picture: four of its covers, or its first. */
@Composable
internal fun Covers(name: String, songs: List<Song>, size: Dp, radius: Dp = 12.dp) {
    val art = remember(songs) { coversOf(songs) }
    if (art.size < 4) return Art(name, art.firstOrNull(), size, radius = radius)
    Column(Modifier.size(size).clip(RoundedCornerShape(radius))) { for (two in art.chunked(2)) Row { for (a in two) Art(name, a, size / 2, radius = 0.dp) } }
}

/** Whether [art] is too small a picture to fill a phone's top (it would be a blur); null until it is known. */
@Composable
private fun smallPicture(art: String?): Boolean? {
    val context = coil3.compose.LocalPlatformContext.current
    return produceState<Boolean?>(if (art == null) true else null, art) {
        if (art == null) { value = true; return@produceState }
        // At most this large, never made larger: a smaller one comes as it is.
        val got = (coil3.SingletonImageLoader.get(context).execute(coil3.request.ImageRequest.Builder(context).data(art).size(420, 420).precision(coil3.size.Precision.INEXACT).build()) as? coil3.request.SuccessResult)?.image
        value = got != null && minOf(got.width, got.height) < 260
    }.value
}

/** What a head says and does. */
@Immutable
internal class HeadSaid(
    val kind: String, val name: String, val sub: String, val about: String? = null,
    /** How many of its songs play with no internet, of how many. */ val offline: Int = 0, val of: Int = 0,
    /** The one picture that may fill a phone's top; else [covers], or its cover as a square. */ val art: String? = null, val covers: List<String> = emptyList(), val fills: Boolean = true,
)

/** Under a head's name: how many of its songs play with no internet. */
@Composable
private fun OfflineLine(h: HeadSaid, modifier: Modifier = Modifier) {
    if (h.offline <= 0) return
    Row(modifier, Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        OfflineMark(); Txt(if (h.offline == h.of) tr("Plays offline") else if (h.offline == 1) tr("1 plays offline") else tr("{1} play offline", h.offline), LocalType.current.small.copy(color = Ink.ivory, fontWeight = FontWeight.SemiBold))
    }
}

/** The page's name in words, which the bar takes over once it has gone up ([NameBar]). */
@Composable
private fun HeadName(h: HeadSaid, bar: NameBar?, size: Int, align: TextAlign, editing: (@Composable () -> Unit)?) {
    LaunchedEffect(bar) { bar?.named(2, null) }
    if (editing != null) editing() else Box(bar?.ofName ?: Modifier) {
        // A long name is smaller, so it is read whole.
        val at = if (h.name.length > 26) size * 3 / 4 else size
        Txt(h.name, LocalType.current.hero.copy(fontSize = at.sp, lineHeight = (at * 1.1f).sp, textAlign = align), Modifier.then(if (align == TextAlign.Center) Modifier.fillMaxWidth() else Modifier), maxLines = 3)
    }
}

/** One of a phone's row of things to do: its sign over its word, as wide as the others. */
@Composable
internal fun RowScope.UnderWord(d: HeadDo) = Column(Modifier.weight(1f).pressable(14.dp, onClick = d.run).padding(horizontal = 3.dp, vertical = 9.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
    val ink = if (d.lit) Ink.pandan else Ink.ivory
    Icon(d.icon, 21.dp, ink)
    Txt(d.text, LocalType.current.small.copy(color = ink, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center), maxLines = 3)
}

/** Play and Shuffle side by side, as wide as each other. */
@Composable
private fun PlayShuffle(play: () -> Unit, shuffle: (() -> Unit)?, enabled: Boolean, first: FocusRequester, modifier: Modifier = Modifier) = Row(modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
    Button(tr("Play"), Icons.play, Look.Primary, Modifier.weight(1f).focusRequester(first), enabled, onClick = play)
    shuffle?.let { Button(tr("Shuffle"), MusicIcons.shuffle, Look.Plain, Modifier.weight(1f), enabled, onClick = it) }
}

/** The head of a page. [first]: Play, for the focus. [square]: its cover drawn as a square of that size. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MusicHead(
    h: HeadSaid, edge: Dp, play: () -> Unit, shuffle: (() -> Unit)?, dos: List<HeadDo>, first: FocusRequester, bar: NameBar? = null, inPane: Boolean = false, side: Boolean = false,
    editing: (@Composable () -> Unit)? = null, canPlay: Boolean = true, square: @Composable (Dp) -> Unit,
) {
    val type = LocalType.current; val faint = type.small.copy(color = Ink.ivory.copy(alpha = .75f))
    // A television's: at one side of the songs, all of it in sight at once.
    if (side) return Column(Modifier.fillMaxWidth()) {
        square(168.dp)
        Spacer(Modifier.height(16.dp)); HeadName(h, null, 28, TextAlign.Start, editing)
        h.sub.ifEmpty { h.kind }.takeIf { it.isNotEmpty() }?.let { Txt(it, faint, Modifier.padding(top = 6.dp), maxLines = 2) }
        OfflineLine(h, Modifier.padding(top = 6.dp))
        PlayShuffle(play, shuffle, canPlay, first, Modifier.padding(top = 16.dp, bottom = 10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { for (d in dos) WordPill(d) }
        h.about?.takeIf { it.isNotBlank() }?.let { Txt(it, type.body.copy(color = Ink.mute), Modifier.padding(top = 14.dp), maxLines = 3) }
    }
    if (LocalWide.current) return Row(Modifier.fillMaxWidth().then(if (inPane) Modifier.padding(top = 18.dp) else Modifier.clearOfTop().padding(top = 64.dp)).padding(horizontal = edge).padding(bottom = 14.dp), Arrangement.spacedBy(30.dp), Alignment.Bottom) {
        square(if (inPane) 208.dp else 240.dp)
        Column(Modifier.weight(1f)) {
            if (h.kind.isNotEmpty()) Txt(h.kind, faint.copy(fontWeight = FontWeight.SemiBold))
            Spacer(Modifier.height(4.dp)); HeadName(h, bar, if (inPane) 46 else 56, TextAlign.Start, editing)
            if (h.sub.isNotEmpty()) Txt(h.sub, faint, Modifier.padding(top = 8.dp), maxLines = 2)
            OfflineLine(h, Modifier.padding(top = 7.dp))
            h.about?.takeIf { it.isNotBlank() }?.let { Txt(it, type.body, Modifier.padding(top = 10.dp).widthIn(max = 620.dp), maxLines = 3) }
            FlowRow(Modifier.padding(top = 18.dp), Arrangement.spacedBy(9.dp), Arrangement.spacedBy(9.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Button(tr("Play"), Icons.play, Look.Primary, Modifier.focusRequester(first), canPlay, onClick = play)
                shuffle?.let { Button(tr("Shuffle"), MusicIcons.shuffle, Look.Plain, Modifier, canPlay, onClick = it) }
                for (d in dos) WordPill(d)
            }
        }
    }
    // A phone: the cover from edge to edge, melting into the page; one too small for that, a playlist's sign, or a face as itself.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val tall = minOf(maxWidth, 430.dp); val width = maxWidth
        // Null while its picture's size isn't known: nothing is drawn as a square only to become the whole top.
        val fills = if (!h.fills || width > 520.dp) false else if (h.covers.size == 4) true else smallPicture(h.art)?.not()
        Box(Modifier.fillMaxWidth().height(tall)) {
            if (fills == true) Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                drawContent(); drawRect(Brush.verticalGradient(0f to Color.Black, .42f to Color.Black, .74f to Color.Black.copy(alpha = .3f), 1f to Color.Transparent), blendMode = BlendMode.DstIn)
            }) {
                if (h.covers.size == 4) Column { for (two in h.covers.chunked(2)) Row { for (a in two) Art(h.name, a, width / 2, radius = 0.dp) } }
                else Art(h.name, h.art, width, radius = 0.dp)
            } else if (fills == false) Box(Modifier.fillMaxSize().clearOfTop().padding(top = 44.dp, bottom = 56.dp), Alignment.Center) { square(minOf(232.dp, tall - 140.dp)) }
        }
        Column(Modifier.fillMaxWidth().padding(top = tall - 64.dp).padding(horizontal = edge), horizontalAlignment = Alignment.CenterHorizontally) {
            HeadName(h, bar, 36, TextAlign.Center, editing)
            val line = listOf(h.kind.takeIf { h.sub.isEmpty() }.orEmpty(), h.sub).filter { it.isNotEmpty() }.joinToString(" · ")
            if (line.isNotEmpty()) Txt(line, faint.copy(textAlign = TextAlign.Center), Modifier.padding(top = 6.dp), maxLines = 2)
            OfflineLine(h, Modifier.padding(top = 7.dp))
            PlayShuffle(play, shuffle, canPlay, first, Modifier.padding(top = 18.dp))
            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp)) { for (d in dos) UnderWord(d) }
            h.about?.takeIf { it.isNotBlank() }?.let { Txt(it, type.body.copy(textAlign = TextAlign.Center), Modifier.padding(top = 4.dp, bottom = 8.dp), maxLines = 3) }
        }
    }
}

/** Something to do, as a pill of its sign and its word: a wide screen's. */
@Composable
internal fun WordPill(d: HeadDo) = HeadPill(d.icon, d.text, d.lit, d.run)

/** Over a wide screen's songs: what each column is. */
@Composable
internal fun SongColumns(edge: Dp, album: Boolean) {
    val t = LocalType.current.small.copy(color = Ink.mute, fontSize = 12.sp)
    Column(Modifier.padding(horizontal = edge).padding(top = 6.dp, bottom = 4.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 7.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Txt("#", t.copy(textAlign = TextAlign.Center), Modifier.width(24.dp))
            // As wide as in the songs' lines: their picture, what the mouse shows, their length and ⋮.
            Txt(tr("Title"), t, Modifier.weight(1f)); if (album) { Spacer(Modifier.width(42.dp)); Txt(tr("Album"), t, Modifier.weight(.6f)) }
            if (LocalStore.current.platform.hasWindow) Spacer(Modifier.width(72.dp))
            Txt(tr("Length"), t.copy(textAlign = TextAlign.End), Modifier.width(56.dp)); Spacer(Modifier.width(36.dp))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.line))
    }
}

/** A television's page: its head at one side, where it stays, and its songs at the other. */
@Composable
internal fun MusicSides(head: @Composable () -> Unit, songs: @Composable (Modifier) -> Unit) = Row(Modifier.fillMaxSize().padding(start = 40.dp, top = 26.dp), Arrangement.spacedBy(28.dp)) {
    Box(Modifier.width(320.dp).fillMaxHeight()) { val s = rememberScrollState(); Box(Modifier.verticalScroll(s).padding(4.dp).padding(bottom = 90.dp)) { head() } }
    songs(Modifier.weight(1f).fillMaxHeight())
}

/**
 * A playlist's songs put in the person's own order: dragged by the handle, or held and dragged anywhere; a remote's OK lifts one, Up and
 * Down take it along, OK puts it down. Kept as each is let go; Done or Back goes back to the playlist. [at]: the song to begin with.
 */
@Composable
internal fun ArrangeSongs(id: String, name: String, songs: List<Song>, at: Int?, edge: Dp, inPane: Boolean, done: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    // As they were when this opened: the same song twice is two of them.
    val was = remember { songs }; var order by remember { mutableStateOf(was.indices.map { "$it" }) }
    val grid = rememberLazyGridState(initialFirstVisibleItemIndex = (at ?: 0).let { (it - 2).coerceAtLeast(0) })
    // Not from edge to edge of a wide screen: the one held is drawn larger, and its handle is near its name.
    Box(Modifier.fillMaxSize().then(if (inPane) Modifier else Modifier.clearOfTop()), Alignment.TopCenter) { BoxWithConstraints(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
        val a = rememberGridArranging(grid, 1, maxWidth - edge * 2, 0.dp, 0.dp, { order }) { got -> if (got != order) { order = got; store.music.arrange(id, got.map { was[it.toInt()] }) } }
        store.platform.BackHandler(true) { a.done(); done() }
        // Let go, it is kept, whether Done is pressed or not; a remote's, once it has stood a moment.
        LaunchedEffect(a.order, a.dragging) { if (a.moving != null && !a.dragging) { delay(400); if (a.order != order) { order = a.order; store.music.arrange(id, a.order.map { was[it.toInt()] }) } } }
        LaunchedEffect(Unit) { at?.let { a.hold("$it") } }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 14.dp, bottom = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Txt(name, type.title.copy(fontSize = 22.sp, lineHeight = 26.sp), Modifier.weight(1f), maxLines = 2)
                Button(tr("Done"), look = Look.Primary) { a.done(); done() }
            }
            Txt(if (store.platform.isTv) tr("Press OK on a song, move it with Up and Down, and press OK again") else tr("Drag a song to its place"), type.body.copy(color = Ink.mute), Modifier.padding(horizontal = edge).padding(bottom = 8.dp), maxLines = 2)
            LazyVerticalGrid(GridCells.Fixed(1), Modifier.weight(1f).fillMaxWidth(), grid, contentPadding = PaddingValues(start = edge, end = edge, top = 8.dp, bottom = 190.dp)) {
                itemsIndexed(a.shown(order) { it }, key = { _, k -> k }) { _, k ->
                    val s = was[k.toInt()]; val me = a.moving == k
                    Box(arranged(a, k, order)) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).pressable(14.dp) { if (me) a.done() else { a.done(); a.hold(k) } }
                            .then(if (me) Modifier.background(Ink.panel, RoundedCornerShape(14.dp)).border(1.5.dp, Ink.pandan, RoundedCornerShape(14.dp)) else Modifier).padding(horizontal = 8.dp, vertical = 7.dp),
                            Arrangement.spacedBy(13.dp), Alignment.CenterVertically) {
                            Art(s.title, s.art, 44.dp, radius = 8.dp)
                            Column(Modifier.weight(1f)) { Txt(s.title, type.label); s.artist?.let { Txt(it, type.small) } }
                            // By its handle it is taken at once.
                            Box(Modifier.pointerInput(k) {
                                detectDragGestures({ a.hold(k); a.dragStart(k) }, { a.dragEnd() }, { a.dragEnd() }) { ch, by -> ch.consume(); a.dragAt += by; a.follow(); if (!a.pushing && a.edge() != 0f) a.pushing = true }
                            }.size(44.dp), Alignment.Center) { Icon(MusicIcons.grip, 20.dp, if (me) Ink.pandan else Ink.mute) }
                        }
                        ArrangeArrows(a, k)
                    }
                }
            }
        }
    } }
}
