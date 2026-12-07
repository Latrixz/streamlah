package com.streamlah

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.border
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** Music's own signs. */
object MusicIcons {
    private fun of(d: String) = ImageVector.Builder("m", 24.dp, 24.dp, 24f, 24f).addPath(PathParser().parsePathString(d).toNodes(), fill = SolidColor(Color.White)).build()
    val heart = of("M12 20.6 10.6 19.3C5.6 14.8 2.3 11.8 2.3 8.1 2.3 5.1 4.6 2.8 7.6 2.8c1.7 0 3.3.8 4.4 2.1 1.1-1.3 2.7-2.1 4.4-2.1 3 0 5.3 2.3 5.3 5.3 0 3.7-3.3 6.7-8.3 11.2z")
    val heartLine = of("M16.4 2.8c-1.7 0-3.3.8-4.4 2.1-1.1-1.3-2.7-2.1-4.4-2.1-3 0-5.3 2.3-5.3 5.3 0 3.7 3.3 6.7 8.3 11.2L12 20.6l1.4-1.3c5-4.5 8.3-7.5 8.3-11.2 0-3-2.3-5.3-5.3-5.3zm-4.3 15c-4.7-4.3-7.7-7-7.7-9.7 0-1.9 1.4-3.2 3.2-3.2 1.4 0 2.8.9 3.3 2.2h2.1c.5-1.3 1.9-2.2 3.3-2.2 1.9 0 3.2 1.4 3.2 3.2 0 2.7-3 5.4-7.6 9.7z")
    val shuffle = of("M10.6 9.2 5.4 4 4 5.4l5.2 5.2zM14.5 4l2 2L4 18.6 5.4 20 18 7.5l2 2V4zm.3 9.4-1.4 1.4 3.1 3.1-2 2H20v-5.5l-2 2z")
    val repeat = of("M7 7h10v3l4-4-4-4v3H5v6h2zm10 10H7v-3l-4 4 4 4v-3h12v-6h-2z")
    val repeatOne = of("M7 7h10v3l4-4-4-4v3H5v6h2zm10 10H7v-3l-4 4 4 4v-3h12v-6h-2zm-4-2V9h-1l-2 1v1h1.5v4z")
    val dots = of("M12 8a2 2 0 1 0 0-4 2 2 0 0 0 0 4zm0 2a2 2 0 1 0 0 4 2 2 0 0 0 0-4zm0 6a2 2 0 1 0 0 4 2 2 0 0 0 0-4z")
    val queue = of("M3 6h12v2H3zm0 4h12v2H3zm0 4h8v2H3zm14-4v8.2a3 3 0 1 0 2 2.8V12h3v-2z")
    val words = of("M4 4h16v2H4zm0 4h10v2H4zm0 4h16v2H4zm0 4h10v2H4z")
    val note = of("M12 3v10.6A4 4 0 1 0 14 17V7h4V3z")
    val person = of("M12 12a4.5 4.5 0 1 0 0-9 4.5 4.5 0 0 0 0 9zm0 2c-4.4 0-8 2.3-8 5.2V21h16v-1.8c0-2.9-3.6-5.2-8-5.2z")
    val radio = of("M3.2 6.1 16.6 1l.7 1.9L8.6 6H20a1 1 0 0 1 1 1v13a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V7c0-.4.1-.7.2-.9zM7.5 18a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM14 11v2h5v-2zm0 4v2h5v-2z")
}

/** Corners of music's pictures: near square, as sleeves are. */
private val Sleeve = 6.dp

/** A picture of music, round for an artist or a station; a plain sleeve with a note where there is none. */
@Composable
fun Art(name: String, url: String?, size: Dp, round: Boolean = false, radius: Dp = Sleeve, modifier: Modifier = Modifier) {
    if (url != null) return Poster(Title(name, url, "music", url), size, size, modifier, url, if (round) size / 2 else radius)
    Box(modifier.size(size).background(if (Ink.light) Ink.line else Ink.raised, if (round) CircleShape else RoundedCornerShape(radius)), Alignment.Center) {
        Icon(if (round) MusicIcons.person else MusicIcons.note, size * .3f, Ink.mute.copy(alpha = .7f))
    }
}

/** A cover's own colour: its most vivid part, kept dark enough to read white on (light enough to read ink on, in a light room). */
@Composable
fun rememberCoverColour(art: String?): State<Color> {
    val context = coil3.compose.LocalPlatformContext.current
    var found by remember { mutableStateOf<Color?>(null) }
    LaunchedEffect(art) {
        if (art == null) { found = null; return@LaunchedEffect }
        val image = (coil3.SingletonImageLoader.get(context).execute(coil3.request.ImageRequest.Builder(context).data(art).size(24, 24).software().memoryCacheKey("colour:$art").build()) as? coil3.request.SuccessResult)?.image ?: return@LaunchedEffect
        found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { coverColour(image.asSoftwareBitmap()) }
    }
    val dark = !Ink.light
    return androidx.compose.animation.animateColorAsState(found?.let { c -> toneFor(c, dark) } ?: Ink.base, androidx.compose.animation.core.tween(600))
}

/** The hue most of the picture leans to, weighted to what is vivid and neither near black nor near white. */
internal fun coverColour(b: androidx.compose.ui.graphics.ImageBitmap): Color? {
    val px = IntArray(b.width * b.height); b.readPixels(px)
    var x = 0.0; var y = 0.0; var weight = 0.0; var sat = 0.0
    for (p in px) {
        val r = (p shr 16 and 255) / 255f; val g = (p shr 8 and 255) / 255f; val bl = (p and 255) / 255f
        val max = maxOf(r, g, bl); val min = minOf(r, g, bl); val l = (max + min) / 2; val d = max - min
        if (d < .08f || l < .08f || l > .94f) continue
        val sv = d / (1 - kotlin.math.abs(2 * l - 1)).coerceAtLeast(.01f)
        val h = when (max) { r -> ((g - bl) / d).mod(6f); g -> (bl - r) / d + 2; else -> (r - g) / d + 4 } * 60
        val w = sv * (1 - kotlin.math.abs(l - .5f))
        x += kotlin.math.cos((h * kotlin.math.PI / 180)) * w; y += kotlin.math.sin((h * kotlin.math.PI / 180)) * w; weight += w; sat += sv * w
    }
    if (weight < .5) return null
    val hue = (((kotlin.math.atan2(y, x) * 180 / kotlin.math.PI) + 360) % 360).toFloat()
    return Color.hsl(hue, (sat / weight).toFloat().coerceIn(0f, 1f), .5f)
}

/** [c] as a ground to write on. */
private fun toneFor(c: Color, dark: Boolean): Color {
    val r = c.red; val g = c.green; val b = c.blue; val max = maxOf(r, g, b); val min = minOf(r, g, b); val d = max - min
    val h = if (d == 0f) 0f else when (max) { r -> ((g - b) / d).mod(6f); g -> (b - r) / d + 2; else -> (r - g) / d + 4 } * 60
    val s = if (d == 0f) 0f else d / (1 - kotlin.math.abs(max + min - 1)).coerceAtLeast(.01f)
    return Color.hsl(h, (s * .75f).coerceIn(.18f, .62f), if (dark) .27f else .82f)
}

/** Behind a page or the player: the colour of its cover at the top, into the ground below. */
@Composable
fun Modifier.coverLight(name: String, art: String?, deep: Float = .62f): Modifier {
    val c by rememberCoverColour(art)
    return this.background(Ink.base).drawBehind { drawRect(Brush.verticalGradient(0f to c, deep to Ink.base, endY = size.height)) }
}

/** A round button that plays: the one thing on a page in the accent. */
@Composable
private fun PlayDisc(size: Dp = 56.dp, enabled: Boolean = true, playing: Boolean = false, onClick: () -> Unit) =
    Box(Modifier.pressable(size / 2) { if (enabled) onClick() }.size(size).background(if (enabled) Ink.pandan else Ink.line, CircleShape), Alignment.Center) {
        Icon(if (playing) Icons.pause else Icons.play, size * .42f, Ink.on)
    }

/** A sign that does something, with nothing behind it. */
@Composable
private fun Tap(icon: ImageVector, on: Boolean = false, size: Dp = 22.dp, tint: Color? = null, said: String? = null, onClick: () -> Unit) =
    Box(Modifier.pressable(22.dp, onClick = onClick).size(44.dp).then(if (said != null) Modifier.semantics { contentDescription = said } else Modifier), Alignment.Center) { Icon(icon, size, tint ?: if (on) Ink.pandan else Ink.ivory) }

private fun length(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "${s / 3600}:${(s / 60 % 60).toString().padStart(2, '0')}:${(s % 60).toString().padStart(2, '0')}" else "${s / 60}:${(s % 60).toString().padStart(2, '0')}" }

/** What can be done with a song: play next, queue, like, a playlist, its artist and album. */
fun songSheet(store: Store, nav: Nav, s: Song, inList: Pair<String, Int>? = null) {
    val m = store.music
    nav.sheet = Sheet(s.title, s.artist, listOfNotNull(
        tr("Play next") to { m.player.playNext(listOf(s)); store.notice = tr("Plays next") },
        tr("Add to queue") to { m.player.add(listOf(s)); store.notice = tr("Added to the queue") },
        (if (m.saved.likes(s)) tr("Remove from Liked songs") else tr("Add to Liked songs")) to { m.like(s) },
        tr("Add to a playlist") to { addToSheet(store, nav, listOf(s)) },
        if (s.keepable && store.downloads.song(s) == null) tr("Download") to { store.downloads.addSongs(listOf(s)) } else null,
        inList?.let { (id, i) -> tr("Remove from this playlist") to { m.removeFrom(id, i) } },
        s.artistId?.let { a -> tr("Go to the artist") to { nav.push(Screen.MusicOf(MusicItem(MusicKind.Artist, a, s.artist ?: s.title, s.source))) } },
        s.albumId?.let { a -> tr("Go to the album") to { nav.push(Screen.MusicOf(MusicItem(MusicKind.Album, a, s.album ?: s.title, s.source, s.artist, s.art))) } },
    ))
}

/** One of the person's playlists to put [songs] in, or a new one. */
fun addToSheet(store: Store, nav: Nav, songs: List<Song>) {
    val m = store.music
    nav.sheet = Sheet(tr("Add to a playlist"), null, listOf(tr("New playlist") to { val id = m.newList(tr("My playlist {1}", m.saved.lists.size + 1), songs); nav.push(Screen.OwnMusic(id)); store.notice = tr("Added") }) +
        m.saved.lists.map { l -> l.name to { m.addTo(l.id, songs); store.notice = tr("Added to {1}", l.name) } })
}

/** A song as a line of a list: its picture or number, name, artist, length, and what can be done with it. */
@Composable
fun SongLine(s: Song, number: Int?, modifier: Modifier = Modifier, onMore: () -> Unit, onClick: () -> Unit) {
    val type = LocalType.current; val store = LocalStore.current
    val now = store.music.player.now?.key == s.key
    Row(modifier.fillMaxWidth().pressable(8.dp, onLong = onMore, onClick = onClick).padding(vertical = 5.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        if (number != null) Box(Modifier.width(24.dp), Alignment.Center) { if (now) Icon(MusicIcons.note, 15.dp, Ink.pandan) else Txt("$number", type.small.copy(textAlign = TextAlign.Center, color = Ink.mute.copy(alpha = .8f))) }
        else Art(s.title, s.art, 46.dp, round = s.live, radius = 4.dp)
        Column(Modifier.weight(1f)) {
            Txt(s.title, type.label.copy(color = if (now) Ink.pandan else Ink.ivory))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (store.music.saved.likes(s)) Icon(MusicIcons.heart, 12.dp, Ink.pandan)
                if (store.downloads.song(s)?.state == Saved2.Done) Icon(Icons.download, 12.dp, Ink.pandan)
                Txt(listOfNotNull(s.artist, s.album.takeIf { number == null }).joinToString(" · ").ifEmpty { if (s.live) tr("Live") else "" }, type.small)
            }
        }
        if (s.ms > 0) Txt(length(s.ms), type.small.copy(color = Ink.mute.copy(alpha = .8f)))
        Box(Modifier.pressable(18.dp, onClick = onMore).size(36.dp), Alignment.Center) { Icon(MusicIcons.dots, 18.dp, Ink.mute) }
    }
}

/** A card of a row: a song, album, artist, playlist, genre or station. */
@Composable
private fun MusicCard(name: String, sub: String?, art: String?, w: Dp, round: Boolean, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val type = LocalType.current
    val center = if (round) TextAlign.Center else TextAlign.Start
    Column(Modifier.width(w).pressable(10.dp, onLong = onLong, onClick = onClick), horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start) {
        Art(name, art, w, round)
        Txt(name, type.label.copy(textAlign = center), Modifier.padding(top = 10.dp), maxLines = 1)
        if (sub != null) Txt(sub, type.small.copy(textAlign = center, color = Ink.mute))
    }
}

/** Deep, quiet colours for genres, one each by its name. */
private val tileColours = listOf(0xFF3B2A5C, 0xFF1F4E5F, 0xFF5C2E2E, 0xFF2E4A2E, 0xFF4A3B1F, 0xFF1F2E5C, 0xFF5C1F4A, 0xFF2E5C55, 0xFF4F4F2A, 0xFF3D2B47, 0xFF294236, 0xFF55361F).map { Color(it) }

/** A genre or kind of radio: a flat tile in its own colour, its name at the top. */
@Composable
private fun GenreTile(name: String, i: Int, onClick: () -> Unit) {
    val wide = LocalWide.current
    Box(Modifier.width(if (wide) 176.dp else 148.dp).height(if (wide) 100.dp else 86.dp).pressable(8.dp, onClick = onClick).background(tileColours[(name.hashCode() and 0x7fffffff) % tileColours.size], RoundedCornerShape(8.dp)).padding(14.dp)) {
        Txt(name, LocalType.current.label.copy(color = Color.White, fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), maxLines = 2)
    }
}

/** What was played lately, as tiles two (or four) to a line: one touch plays it. */
@Composable
private fun QuickPicks(songs: List<Song>, edge: Dp) {
    val p = LocalStore.current.music.player; val type = LocalType.current
    val across = if (LocalWide.current) 4 else 2
    Column(Modifier.padding(horizontal = edge).padding(top = 4.dp, bottom = 26.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (line in songs.take(across * 2).chunked(across)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            for (s in line) {
                val now = p.now?.key == s.key
                Row(Modifier.weight(1f).height(56.dp).pressable(6.dp) { p.play(songs, songs.indexOf(s)) }.background(if (Ink.light) Ink.line else Ink.raised, RoundedCornerShape(6.dp)), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Art(s.title, s.art, 56.dp, radius = 6.dp)
                    Txt(s.title, type.label.copy(fontSize = 13.sp, color = if (now) Ink.pandan else Ink.ivory), Modifier.weight(1f).padding(end = 8.dp), maxLines = 2)
                }
            }
            repeat(across - line.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/** A row of Music's home. */
@Composable
fun MusicRow(shelf: MusicShelf, edge: Dp, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current
    val w = if (LocalWide.current) 168.dp else 136.dp
    // Artists and stations in circles a little smaller than albums, as faces are.
    val roundW = if (LocalWide.current) 136.dp else 112.dp
    Column(Modifier.padding(top = 6.dp, bottom = 28.dp)) {
        Txt(shelf.name, type.row.copy(fontSize = 19.sp), Modifier.padding(start = edge, end = edge, bottom = 12.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (shelf.tracks.isNotEmpty()) itemsIndexed(shelf.tracks, key = { i, s -> "$i" + s.key }) { i, s ->
                MusicCard(s.title, s.artist, s.art, if (s.live) roundW else w, s.live, { songSheet(store, nav, s) }) { store.music.player.play(shelf.tracks, i) }
            }
            itemsIndexed(shelf.items, key = { _, it -> it.key }) { i, it ->
                if (it.kind == MusicKind.Genre || it.kind == MusicKind.Stations && it.art == null) GenreTile(it.name, i) { nav.push(Screen.MusicOf(it)) }
                else MusicCard(it.name, it.sub ?: it.kind.label, it.art, if (it.kind == MusicKind.Artist) roundW else w, it.kind == MusicKind.Artist) { nav.push(Screen.MusicOf(it)) }
            }
        }
    }
}

/** The Music tab: its sources, a search across them, and the person's own music. */
@Composable
fun MusicScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val m = store.music
    val edge = if (LocalWide.current) 28.dp else 20.dp
    val scope = rememberCoroutineScope()
    var sources by remember { mutableStateOf<List<MusicSource>>(emptyList()) }
    LaunchedEffect(store.saved.servers) { sources = m.sources.all() }
    LaunchedEffect(m.shown) { m.home() }
    val list = rememberLazyListState()
    LazyColumn(Modifier.fillMaxSize().ground(), list, contentPadding = PaddingValues(bottom = 190.dp)) {
        item {
            Row(Modifier.fillMaxWidth().clearOfTop().padding(start = edge, end = edge, top = 28.dp, bottom = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Txt(tr("Music"), type.hero.copy(fontSize = 34.sp, lineHeight = 38.sp), Modifier.weight(1f))
                if (m.player.now != null) Tap(MusicIcons.note, on = true) { m.player.open = true }
            }
        }
        item {
            Field(m.query, tr("Songs, artists, albums, radio"), Modifier.padding(horizontal = edge).fillMaxWidth(), icon = Icons.search, onClear = { m.query.edit { replace(0, length, "") }; m.clearSearch() }) { scope.launch { m.search() } }
        }
        val searched = m.found
        if (m.searching) item { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { Busy() } }
        else if (searched != null) found(searched, edge, nav, store)
        else {
            item {
                // The sources as words, the one shown in full ink and underlined in the accent.
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = edge).padding(top = 18.dp, bottom = 18.dp), Arrangement.spacedBy(22.dp)) {
                    SourceTab(tr("Your music"), m.shown == MusicStore.LIBRARY) { m.shown = MusicStore.LIBRARY }
                    for (s in sources) SourceTab(s.name, m.shown == s.id) { m.shown = s.id }
                }
            }
            val recent = m.saved.recent
            if (m.shown == MusicStore.LIBRARY) yours(edge, nav, store)
            else {
                if (recent.isNotEmpty()) item(key = "recent") { QuickPicks(recent, edge) }
                val rows = m.rows[m.shown]; val error = m.errors[m.shown]
                if (rows == null && error == null) item { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { Busy() } }
                if (error != null) item {
                    Column(Modifier.padding(horizontal = edge, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Txt(error, type.body, maxLines = 4); Button(tr("Try again")) { scope.launch { m.home(again = true) } }
                    }
                }
                rows?.forEach { r -> item(key = m.shown + r.name) { MusicRow(r, edge, nav) } }
            }
        }
    }
}

private fun LazyListScope.heading(text: String, edge: Dp) = item(key = "h:$text") { Txt(text, LocalType.current.row.copy(fontSize = 19.sp), Modifier.padding(start = edge, end = edge, top = 24.dp, bottom = 8.dp)) }

/** One of Music's sources, as a word to touch. */
@Composable
private fun SourceTab(name: String, on: Boolean, onClick: () -> Unit) {
    Column(Modifier.pressable(6.dp, onClick = onClick).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Txt(name, LocalType.current.label.copy(fontSize = 15.sp, color = if (on) Ink.ivory else Ink.mute))
        Box(Modifier.padding(top = 6.dp).width(18.dp).height(3.dp).background(if (on) Ink.pandan else Color.Transparent, RoundedCornerShape(2.dp)))
    }
}

/** A search's answers, by kind. */
private fun LazyListScope.found(f: MusicFound, edge: Dp, nav: Nav, store: Store) {
    if (f.empty) { item { Txt(tr("Nothing found"), LocalType.current.body, Modifier.padding(edge)) }; return }
    if (f.tracks.isNotEmpty()) {
        heading(tr("Songs"), edge)
        itemsIndexed(f.tracks.take(12), key = { i, s -> "fs$i" + s.key }) { i, s -> SongLine(s, null, Modifier.padding(horizontal = edge), { songSheet(store, nav, s) }) { store.music.player.play(f.tracks, i) } }
    }
    if (f.artists.isNotEmpty()) item(key = "fa") { Spacer(Modifier.height(16.dp)); MusicRow(MusicShelf(tr("Artists"), items = f.artists), edge, nav) }
    if (f.albums.isNotEmpty()) item(key = "fal") { MusicRow(MusicShelf(tr("Albums"), items = f.albums), edge, nav) }
    if (f.playlists.isNotEmpty()) item(key = "fp") { MusicRow(MusicShelf(tr("Playlists"), items = f.playlists), edge, nav) }
    if (f.stations.isNotEmpty()) {
        heading(tr("Radio"), edge)
        itemsIndexed(f.stations.take(15), key = { i, s -> "fr$i" + s.key }) { i, s -> SongLine(s, null, Modifier.padding(horizontal = edge), { songSheet(store, nav, s) }) { store.music.player.play(listOf(s), 0) } }
    }
}

/** The person's own music: liked songs, playlists, artists, albums saved, played lately. */
private fun LazyListScope.yours(edge: Dp, nav: Nav, store: Store) {
    val m = store.music; val saved = m.saved
    item(key = "liked") {
        Row(Modifier.padding(horizontal = edge, vertical = 6.dp).fillMaxWidth().pressable(8.dp) { nav.push(Screen.OwnMusic(LIKED)) }, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).background(Ink.pandan, RoundedCornerShape(Sleeve)), Alignment.Center) { Icon(MusicIcons.heart, 24.dp, Ink.on) }
            Column(Modifier.weight(1f)) { Txt(tr("Liked songs"), LocalType.current.label); Txt(counted(saved.liked.size, "track"), LocalType.current.small) }
        }
    }
    heading(tr("Your playlists"), edge)
    item(key = "new list") {
        val name = rememberTextFieldState()
        Row(Modifier.padding(horizontal = edge).fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Field(name, tr("New playlist"), Modifier.weight(1f), icon = Icons.plus) { if (name.text.isNotBlank()) { m.newList(name.text.toString()); name.edit { replace(0, length, "") } } }
            Button(tr("Make"), look = Look.Plain) { m.newList(name.text.toString().ifBlank { tr("My playlist {1}", saved.lists.size + 1) }); name.edit { replace(0, length, "") } }
        }
    }
    itemsIndexed(saved.lists, key = { _, l -> "pl" + l.id }) { _, l ->
        Row(Modifier.padding(horizontal = edge, vertical = 4.dp).fillMaxWidth().pressable(10.dp) { nav.push(Screen.OwnMusic(l.id)) }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Art(l.name, l.songs.firstOrNull { it.art != null }?.art, 52.dp)
            Column(Modifier.weight(1f)) { Txt(l.name, LocalType.current.label); Txt(counted(l.songs.size, "track"), LocalType.current.small) }
        }
    }
    if (saved.following.isNotEmpty()) item(key = "artists") { Spacer(Modifier.height(18.dp)); MusicRow(MusicShelf(tr("Artists you follow"), items = saved.following), edge, nav) }
    if (saved.kept.isNotEmpty()) item(key = "kept") { Spacer(Modifier.height(18.dp)); MusicRow(MusicShelf(tr("Albums and playlists you saved"), items = saved.kept), edge, nav) }
    val kept = store.downloads.all.filter { it.state == Saved2.Done }.mapNotNull { it.song }
    if (kept.isNotEmpty()) {
        heading(tr("Downloaded"), edge)
        itemsIndexed(kept, key = { i, s -> "d$i" + s.key }) { i, s -> SongLine(s, null, Modifier.padding(horizontal = edge), { songSheet(store, nav, s) }) { m.player.play(kept, i) } }
    }
    if (saved.recent.isNotEmpty()) {
        heading(tr("Played lately"), edge)
        itemsIndexed(saved.recent, key = { i, s -> "r$i" + s.key }) { i, s -> SongLine(s, null, Modifier.padding(horizontal = edge), { songSheet(store, nav, s) }) { m.player.play(saved.recent, i) } }
    }
}

/** Liked songs, as a playlist of the person's own. */
const val LIKED = "liked"

/**
 * The top of an album's, artist's or playlist's page: its cover, and beside it on a computer (below it on a phone) what
 * it is, its name, a line about it and its own actions, with the play button at the end of them.
 */
@Composable
private fun PageHead(cover: @Composable (Dp) -> Unit, kind: String, name: String, sub: String, about: String?, edge: Dp, play: () -> Unit, canPlay: Boolean, editing: (@Composable () -> Unit)? = null, actions: @Composable RowScope.() -> Unit) {
    val type = LocalType.current; val wide = LocalWide.current
    val words = @Composable { big: Boolean ->
        Txt(kind, type.small.copy(color = Ink.ivory.copy(alpha = .75f)))
        if (editing != null) Box(Modifier.padding(top = 6.dp)) { editing() }
        else Txt(name, type.hero.copy(fontSize = if (big) 44.sp else 28.sp, lineHeight = if (big) 48.sp else 32.sp), Modifier.padding(top = 4.dp), maxLines = 3)
        if (sub.isNotEmpty()) Txt(sub, type.small.copy(color = Ink.ivory.copy(alpha = .75f)), Modifier.padding(top = 6.dp), maxLines = 2)
        about?.takeIf { it.isNotBlank() }?.let { Txt(it, type.body, Modifier.padding(top = 10.dp).widthIn(max = 620.dp), maxLines = 3) }
    }
    val bar = @Composable {
        Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            actions(); Spacer(Modifier.weight(1f)); PlayDisc(enabled = canPlay, onClick = play)
        }
    }
    Column(Modifier.fillMaxWidth().clearOfTop().padding(start = edge, end = edge, top = 64.dp)) {
        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.Bottom) {
            cover(220.dp)
            Column(Modifier.weight(1f)) { words(true) }
        } else {
            Box(Modifier.fillMaxWidth(), Alignment.Center) { cover(232.dp) }
            Column(Modifier.padding(top = 22.dp)) { words(false) }
        }
        bar()
    }
}

/** An album, artist, playlist, genre or list of stations: its picture, play and shuffle, and its songs. */
@Composable
fun MusicPageScreen(screen: Screen.MusicOf, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val m = store.music
    val item = screen.item; val edge = if (LocalWide.current) 28.dp else 20.dp
    val scope = rememberCoroutineScope()
    LaunchedEffect(item.key) {
        if (screen.page != null) return@LaunchedEffect
        screen.error = null
        try { screen.page = m.source(item.source).page(item) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { screen.error = e.message ?: tr("The source failed") }
    }
    val page = screen.page; val shown = page?.item ?: item
    val songs = page?.tracks.orEmpty()
    val artist = item.kind == MusicKind.Artist
    val list = rememberLazyListState()
    Box(Modifier.fillMaxSize().coverLight(shown.name, shown.art ?: page?.banner, .5f)) {
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = 190.dp)) {
            item {
                val kind = item.kind
                val cover: @Composable (Dp) -> Unit = { size ->
                    if (kind == MusicKind.Genre || kind == MusicKind.Stations) Box(Modifier.size(size).background(tileColours[(item.name.hashCode() and 0x7fffffff) % tileColours.size], RoundedCornerShape(Sleeve)), Alignment.Center) { Icon(if (kind == MusicKind.Stations) MusicIcons.radio else MusicIcons.note, size * .3f, Color.White.copy(alpha = .8f)) }
                    else Art(shown.name, page?.banner?.takeIf { !artist } ?: shown.art, size, round = artist)
                }
                val on = m.saved.follows(shown.copy(kind = kind))
                PageHead(cover, kind.label, shown.name, listOfNotNull(shown.sub, page?.year?.toString(), counted(songs.size, "track").takeIf { page != null && !artist }).joinToString(" · "), page?.about, edge,
                    play = { m.player.play(songs, 0, from = shown) }, canPlay = songs.isNotEmpty()) {
                    if (artist) Box(Modifier.pressable(18.dp) { m.follow(shown.copy(kind = kind, id = item.id)) }.border(1.dp, Ink.ivory.copy(alpha = if (on) .25f else .6f), RoundedCornerShape(18.dp)).height(34.dp).padding(horizontal = 16.dp), Alignment.Center) { Txt(if (on) tr("Following") else tr("Follow"), type.small.copy(color = Ink.ivory)) }
                    else if (kind != MusicKind.Genre && kind != MusicKind.Stations) Tap(if (on) MusicIcons.heart else MusicIcons.heartLine, on) { m.follow(shown.copy(kind = kind, id = item.id)) }
                    if (songs.any { it.keepable }) Tap(Icons.download) { store.downloads.addSongs(songs) }
                    if (songs.isNotEmpty()) Tap(MusicIcons.queue) { m.player.add(songs); store.notice = tr("Added to the queue") }
                    if (kind != MusicKind.Stations && songs.size > 1) Tap(MusicIcons.shuffle) { m.player.play(songs, 0, shuffle = true, from = shown) }
                }
            }
            if (page == null && screen.error == null) item { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { Busy() } }
            screen.error?.let { e -> item { Column(Modifier.padding(edge), verticalArrangement = Arrangement.spacedBy(12.dp)) { Txt(e, type.body, maxLines = 4); Button(tr("Try again")) { screen.page = null; screen.error = null; scope.launch { try { screen.page = m.source(item.source).page(item) } catch (x: Throwable) { screen.error = x.message } } } } } }
            if (artist && songs.isNotEmpty()) heading(tr("Popular"), edge)
            val numbered = item.kind == MusicKind.Album
            itemsIndexed(if (artist && !screen.all) songs.take(5) else songs, key = { i, s -> "s$i" + s.key }) { i, s -> SongLine(s, if (numbered) i + 1 else null, Modifier.padding(horizontal = edge), { songSheet(store, nav, s) }) { m.player.play(songs, i, from = shown) } }
            if (artist && songs.size > 5) item { Txt(if (screen.all) tr("Show less") else tr("Show all"), type.label.copy(color = Ink.mute), Modifier.padding(horizontal = edge, vertical = 10.dp).pressable(10.dp) { screen.all = !screen.all }.padding(8.dp)) }
            if (page != null && page.albums.isNotEmpty()) item { Box(Modifier.padding(top = 16.dp)) { MusicRow(MusicShelf(tr("Albums"), items = page.albums), edge, nav) } }
            if (page != null && page.playlists.isNotEmpty()) item { MusicRow(MusicShelf(tr("Playlists"), items = page.playlists), edge, nav) }
        }
        BackBar(nav, list)
    }
}

/** One of the person's own playlists, or Liked songs. */
@Composable
fun OwnMusicScreen(screen: Screen.OwnMusic, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val m = store.music
    val edge = if (LocalWide.current) 28.dp else 20.dp
    val liked = screen.id == LIKED
    val own = m.saved.lists.firstOrNull { it.id == screen.id }
    if (!liked && own == null) { LaunchedEffect(Unit) { nav.pop() }; return }
    val name = if (liked) tr("Liked songs") else own!!.name
    val songs = if (liked) m.saved.liked else own!!.songs
    val list = rememberLazyListState()
    val renaming = rememberTextFieldState(name)
    var editing by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().coverLight(name, songs.firstOrNull { it.art != null }?.art, .5f)) {
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = 190.dp)) {
            item {
                val cover: @Composable (Dp) -> Unit = { size ->
                    if (liked) Box(Modifier.size(size).background(Ink.pandan, RoundedCornerShape(Sleeve)), Alignment.Center) { Icon(MusicIcons.heart, size * .32f, Ink.on) }
                    else Art(name, songs.firstOrNull { it.art != null }?.art, size)
                }
                PageHead(cover, if (liked) tr("Liked songs") else tr("Playlist"), name, counted(songs.size, "track"), null, edge, play = { m.player.play(songs, 0) }, canPlay = songs.isNotEmpty(),
                    editing = if (editing) ({ Field(renaming, tr("Name"), Modifier.widthIn(max = 420.dp).fillMaxWidth(), androidx.compose.ui.text.input.ImeAction.Done) { m.rename(screen.id, renaming.text.toString()); editing = false } }) else null) {
                    if (songs.any { it.keepable }) Tap(Icons.download) { store.downloads.addSongs(songs) }
                    if (songs.size > 1) Tap(MusicIcons.shuffle) { m.player.play(songs, 0, shuffle = true) }
                    if (!liked) Tap(Icons.edit, editing) { if (editing) m.rename(screen.id, renaming.text.toString()); editing = !editing }
                    if (!liked) Tap(Icons.bin) { nav.sheet = Sheet(tr("Delete {1}?", name), null, listOf(tr("Keep it") to {}, tr("Delete") to { m.deleteList(screen.id); nav.pop() })) }
                }
            }
            if (songs.isEmpty()) item { Txt(if (liked) tr("Songs you like show here. Hold a song, or press its heart, to like it.") else tr("Hold a song anywhere in Music and add it to this playlist."), type.body.copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth().padding(edge), maxLines = 4) }
            itemsIndexed(songs, key = { i, s -> "$i" + s.key }) { i, s -> SongLine(s, null, Modifier.padding(horizontal = edge), { songSheet(store, nav, s, if (liked) null else screen.id to i) }) { m.player.play(songs, i) } }
        }
        BackBar(nav, list)
    }
}

/** Above the tabs while music plays: what it is, play and pause, the next; a touch opens Now Playing. */
@Composable
fun MiniPlayer(modifier: Modifier = Modifier) {
    val store = LocalStore.current; val p = store.music.player; val type = LocalType.current
    val s = p.now ?: return
    val shape = RoundedCornerShape(10.dp)
    Box(modifier.widthIn(max = 640.dp).fillMaxWidth().pressable(10.dp) { p.open = true }.clip(shape).background(rememberCoverColour(s.art).value.let { if (it == Ink.base) Ink.raised else it })) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Art(s.title, s.art, 42.dp, round = s.live, radius = 4.dp)
            Column(Modifier.weight(1f)) {
                Txt(s.title, type.label)
                Txt(s.artist ?: if (s.live) tr("Live") else "", type.small.copy(color = Ink.ivory.copy(alpha = .7f)))
            }
            val liked = store.music.saved.likes(s)
            if (!s.live) Tap(if (liked) MusicIcons.heart else MusicIcons.heartLine, liked, 20.dp) { store.music.like(s) }
            Box(Modifier.pressable(20.dp) { p.toggle() }.size(44.dp), Alignment.Center) { if (p.buffering && p.playing) Busy(Modifier.width(30.dp)) else Icon(if (p.playing) Icons.pause else Icons.play, 24.dp) }
        }
        // How far in, a hairline along its foot from edge to edge.
        val part = if (s.live || p.durationMs <= 0) 0f else (p.positionMs.toFloat() / p.durationMs).coerceIn(0f, 1f)
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(2.dp).background(Ink.ivory.copy(alpha = .15f))) { Box(Modifier.fillMaxWidth(part).fillMaxHeight().background(Ink.ivory)) }
    }
}

/** Where in the song, to drag along. */
@Composable
private fun SeekBar(position: Long, duration: Long, live: Boolean, onSeek: (Long) -> Unit) {
    val type = LocalType.current
    var dragging by remember { mutableStateOf<Float?>(null) }
    val part = dragging ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    // Time goes to the right, whatever is read, as in the player.
    CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) { Column(Modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(28.dp).pointerInput(live, duration) {
            if (live || duration <= 0) return@pointerInput
            detectTapGestures { o -> onSeek((o.x / size.width * duration).toLong()) }
        }.pointerInput(live, duration) {
            if (live || duration <= 0) return@pointerInput
            detectDragGestures(onDragStart = { o -> dragging = (o.x / size.width).coerceIn(0f, 1f) }, onDragEnd = { dragging?.let { onSeek((it * duration).toLong()) }; dragging = null }, onDragCancel = { dragging = null }) { c, _ -> dragging = (c.position.x / size.width).coerceIn(0f, 1f) }
        }) {
            val y = size.height / 2; val h = (if (dragging != null) 5 else 3).dp.toPx()
            drawRoundRect(Ink.ivory.copy(alpha = .2f), Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h / 2))
            if (!live) {
                drawRoundRect(Ink.ivory, Offset(0f, y - h / 2), Size(size.width * part, h), CornerRadius(h / 2))
                drawCircle(Ink.ivory, if (dragging != null) 8.dp.toPx() else 5.dp.toPx(), Offset(size.width * part, y))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Txt(if (live) tr("Live") else length(dragging?.let { (it * duration).toLong() } ?: position), type.small.copy(color = if (live) Ink.pandan else Ink.ivory.copy(alpha = .6f), fontSize = 11.sp), Modifier.weight(1f))
            if (!live && duration > 0) Txt(length(duration), type.small.copy(color = Ink.ivory.copy(alpha = .6f), fontSize = 11.sp))
        }
    } }
}

/** What Now Playing shows below the picture, or in its place on a phone. */
enum class NowPart { Cover, Queue, Lyrics }

/** The whole screen of what plays: its picture, where it is, the buttons, the queue and its words. */
@Composable
fun NowPlayingScreen(modifier: Modifier = Modifier) {
    val store = LocalStore.current; val p = store.music.player; val type = LocalType.current; val m = store.music
    val s = p.now ?: run { LaunchedEffect(Unit) { p.open = false }; return }
    val wide = LocalWide.current
    var part by remember { mutableStateOf(NowPart.Cover) }
    store.platform.BackHandler(true) { if (part != NowPart.Cover && !wide) part = NowPart.Cover else p.open = false }
    val nav = remember { NavHolder.nav }
    Box(modifier.fillMaxSize().coverLight(s.title, s.art, .95f)) {
        Column(Modifier.fillMaxSize().clearOfTop().navigationBarsPadding().padding(horizontal = if (wide) 40.dp else 22.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Tap(Icons.down, size = 26.dp) { p.open = false }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Txt(p.queue.from?.let { tr("Playing from {1}", it.kind.label) } ?: tr("Now playing"), type.small.copy(textAlign = TextAlign.Center, color = Ink.ivory.copy(alpha = .7f)))
                    p.queue.from?.let { Txt(it.name, type.label.copy(textAlign = TextAlign.Center)) }
                }
                Tap(MusicIcons.dots) { nav?.let { n -> songSheet(store, n, s) } }
            }
            val controls: @Composable ColumnScope.() -> Unit = {
                Row(Modifier.fillMaxWidth().padding(top = 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Txt(s.title, type.title.copy(fontSize = 24.sp, lineHeight = 28.sp), maxLines = 2)
                        Txt(s.artist ?: "", type.body.copy(color = Ink.ivory.copy(alpha = .7f), fontSize = 16.sp), Modifier.then(if (s.artistId != null) Modifier.pressable(8.dp) { p.open = false; nav?.push(Screen.MusicOf(MusicItem(MusicKind.Artist, s.artistId, s.artist ?: s.title, s.source))) } else Modifier))
                    }
                    val liked = m.saved.likes(s)
                    Tap(if (liked) MusicIcons.heart else MusicIcons.heartLine, liked, 26.dp) { m.like(s) }
                }
                Box(Modifier.padding(top = 12.dp)) { SeekBar(p.positionMs, p.durationMs, s.live) { p.seek(it) } }
                // Its buttons lie left to right, whatever is read, as the player's do.
                CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) { Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Tap(MusicIcons.shuffle, p.queue.shuffled) { p.shuffle() }
                    Tap(Icons.previous, size = 30.dp) { p.previous() }
                    // In ink, not the accent: the accent marks what is switched on.
                    Box(Modifier.pressable(34.dp) { p.toggle() }.size(68.dp).background(Ink.ivory, CircleShape), Alignment.Center) {
                        if (p.buffering && p.playing) Busy(Modifier.width(38.dp)) else Icon(if (p.playing) Icons.pause else Icons.play, 30.dp, Ink.base)
                    }
                    Tap(Icons.next, size = 30.dp) { p.next() }
                    Tap(if (p.queue.repeat == Repeat.One) MusicIcons.repeatOne else MusicIcons.repeat, p.queue.repeat != Repeat.Off) { p.repeat() }
                } }
                // The words at one side, the queue at the other.
                Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp), Arrangement.SpaceBetween) {
                    Tap(MusicIcons.words, part == NowPart.Lyrics, 20.dp, said = tr("Words")) { part = if (part == NowPart.Lyrics) NowPart.Cover else NowPart.Lyrics }
                    Tap(MusicIcons.queue, part == NowPart.Queue || wide && part != NowPart.Lyrics, 20.dp, said = tr("Queue")) { part = if (part == NowPart.Queue) NowPart.Cover else NowPart.Queue }
                }
            }
            if (wide) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(40.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
                    BoxWithConstraints(Modifier.weight(1f, fill = false).fillMaxWidth(), contentAlignment = Alignment.Center) { val size = minOf(maxWidth, maxHeight, 460.dp); Art(s.title, s.art, size, round = s.live, radius = 10.dp) }
                    controls()
                }
                Box(Modifier.weight(1f).fillMaxHeight().padding(bottom = 16.dp)) { if (part == NowPart.Lyrics) LyricsPart(s) else QueuePart(nav) }
            } else Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                    when (part) {
                        NowPart.Cover -> BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Art(s.title, s.art, minOf(maxWidth, maxHeight), round = s.live, radius = 10.dp) }
                        NowPart.Queue -> QueuePart(nav)
                        NowPart.Lyrics -> LyricsPart(s)
                    }
                }
                controls()
            }
        }
    }
}

/** Where Now Playing finds the app's Nav (it lies over every page). */
object NavHolder { var nav: Nav? = null }

/** What plays now and what comes next: a touch plays it, held it moves or goes. */
@Composable
private fun QueuePart(nav: Nav?) {
    val store = LocalStore.current; val p = store.music.player; val type = LocalType.current
    val q = p.queue
    val list = rememberLazyListState(initialFirstVisibleItemIndex = q.at.coerceAtLeast(0))
    LazyColumn(Modifier.fillMaxSize(), list) {
        item { Txt(tr("Queue"), type.row.copy(fontSize = 19.sp), Modifier.padding(vertical = 10.dp)) }
        itemsIndexed(q.songs, key = { i, s -> "q$i" + s.key }) { i, s ->
            Box(Modifier.background(if (i == q.at) Ink.ivory.copy(alpha = .08f) else Color.Transparent, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp)) {
                SongLine(s, null, Modifier, {
                    nav?.sheet = Sheet(s.title, s.artist, listOfNotNull(
                        tr("Play it") to { p.playAt(i) },
                        if (i > 0) tr("Move up") to { p.move(i, i - 1) } else null,
                        if (i < q.songs.size - 1) tr("Move down") to { p.move(i, i + 1) } else null,
                        if (i != q.at && i != q.at + 1) tr("Play next") to { p.move(i, if (i < q.at) q.at else q.at + 1) } else null,
                        tr("Take out of the queue") to { p.remove(i) },
                    ))
                }) { p.playAt(i) }
            }
        }
    }
}

/** The song's words. */
@Composable
private fun LyricsPart(s: Song) = LyricsView(s)
