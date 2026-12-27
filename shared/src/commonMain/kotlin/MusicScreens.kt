package com.streamlah

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** Music's own signs. */
object MusicIcons {
    val heart = Icons.huge("M2 8.69444C2 13.0348 7.58942 17.858 10.4107 19.9677C11.3601 20.6776 12.6399 20.6776 13.5893 19.9677C16.4106 17.858 22 13.0348 22 8.69444C22 5.82563 19.8947 3.5 17 3.5C15.5 3.5 14 4 12 6C10 4 8.5 3.5 7 3.5C4.10526 3.5 2 5.82563 2 8.69444Z", solid = true) // Favourite
    val heartLine = Icons.huge("M2 8.69444C2 13.0348 7.58942 17.858 10.4107 19.9677C11.3601 20.6776 12.6399 20.6776 13.5893 19.9677C16.4106 17.858 22 13.0348 22 8.69444C22 5.82563 19.8947 3.5 17 3.5C15.5 3.5 14 4 12 6C10 4 8.5 3.5 7 3.5C4.10526 3.5 2 5.82563 2 8.69444Z") // Favourite
    val shuffle = Icons.huge("M19.5576 4L20.4551 4.97574C20.8561 5.41165 21.0566 5.62961 20.9861 5.81481C20.9155 6 20.632 6 20.0649 6C18.7956 6 17.2771 5.79493 16.1111 6.4733C15.3903 6.89272 14.8883 7.62517 14.0392 9M3 18H4.58082C6.50873 18 7.47269 18 8.2862 17.5267C9.00708 17.1073 9.50904 16.3748 10.3582 15", "M19.5576 20L20.4551 19.0243C20.8561 18.5883 21.0566 18.3704 20.9861 18.1852C20.9155 18 20.632 18 20.0649 18C18.7956 18 17.2771 18.2051 16.1111 17.5267C15.2976 17.0534 14.7629 16.1815 13.6935 14.4376L10.7038 9.5624C9.63441 7.81853 9.0997 6.9466 8.2862 6.4733C7.47269 6 6.50873 6 4.58082 6H3") // Shuffle
    val repeat = Icons.huge("M16.3884 3L17.3913 3.97574C17.8393 4.41165 18.0633 4.62961 17.9844 4.81481C17.9056 5 17.5888 5 16.9552 5H9.19422C5.22096 5 2 8.13401 2 12C2 13.4872 2.47668 14.8662 3.2895 16", "M7.61156 21L6.60875 20.0243C6.16074 19.5883 5.93673 19.3704 6.01557 19.1852C6.09441 19 6.4112 19 7.04478 19H14.8058C18.779 19 22 15.866 22 12C22 10.5128 21.5233 9.13383 20.7105 8") // Repeat
    val repeatOne = Icons.huge("M16.3884 3L17.3913 3.97574C17.8393 4.41165 18.0633 4.62961 17.9844 4.81481C17.9056 5 17.5888 5 16.9552 5H9.19422C5.22096 5 2 8.13401 2 12C2 13.4872 2.47668 14.8662 3.2895 16", "M7.61156 21L6.60875 20.0243C6.16074 19.5883 5.93673 19.3704 6.01557 19.1852C6.09441 19 6.4112 19 7.04478 19H14.8058C18.779 19 22 15.866 22 12C22 10.5128 21.5233 9.13383 20.7105 8", "M13 15L13 9.31633C13 9.05613 12.7178 8.90761 12.52 9.06373L11 10.2636") // RepeatOne01
    val dots = Icons.huge("M11.9967 12.5V12M11.9967 6.5V6M11.9967 18.5V18M12.9967 12.5C12.9967 11.9477 12.549 11.5 11.9967 11.5C11.4444 11.5 10.9967 11.9477 10.9967 12.5C10.9967 13.0523 11.4444 13.5 11.9967 13.5C12.549 13.5 12.9967 13.0523 12.9967 12.5ZM12.9967 6.5C12.9967 5.94772 12.549 5.5 11.9967 5.5C11.4444 5.5 10.9967 5.94772 10.9967 6.5C10.9967 7.05228 11.4444 7.5 11.9967 7.5C12.549 7.5 12.9967 7.05228 12.9967 6.5ZM12.9967 18.5C12.9967 17.9477 12.549 17.5 11.9967 17.5C11.4444 17.5 10.9967 17.9477 10.9967 18.5C10.9967 19.0523 11.4444 19.5 11.9967 19.5C12.549 19.5 12.9967 19.0523 12.9967 18.5Z") // MoreVertical
    val queue = Icons.huge("M2 3L20 3", "M2 10L15 10", "M2 17L9 17", "M18.25 19C18.25 20.6569 16.8509 22 15.125 22C13.3991 22 12 20.6569 12 19C12 17.3431 13.3991 16 15.125 16C16.8509 16 18.25 17.3431 18.25 19ZM18.25 19V10C18.6667 10.6 19 13.12 22 13.6") // Playlist03
    val words = Icons.huge("M3 3H21", "M3 9H11", "M3 15H21", "M3 21H11") // TextAlignLeft
    val note = Icons.huge("M3 18.5a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0 -7 0z", "M15 16a3 3 0 1 0 6 0a3 3 0 1 0 -6 0z", "M10 18.5L10 7C10 6.07655 10 5.61483 10.2635 5.32794C10.5269 5.04106 11.0175 4.9992 11.9986 4.91549C16.022 4.57222 18.909 3.26005 20.3553 2.40978C20.6508 2.236 20.7986 2.14912 20.8993 2.20672C21 2.26432 21 2.4315 21 2.76587V16", "M10 10C15.8667 10 19.7778 7.66667 21 7") // MusicNote03
    val person = Icons.huge("M20 21.0001C19.713 17.269 16.7289 14.3151 12.995 14.0662L12 13.9999C11.6446 14.0096 11.3134 14.0225 11.0008 14.0378C7.3 14.2192 4.28417 17.3057 4 21.0001", "M8 6.99988a4 4 0 1 0 8 0a4 4 0 1 0 -8 0z") // User
    val radio = Icons.huge("M2 13C2 9.70017 2 8.05025 2.87868 7.02513C3.75736 6 5.17157 6 8 6H16C18.8284 6 20.2426 6 21.1213 7.02513C22 8.05025 22 9.70017 22 13C22 16.2998 22 17.9497 21.1213 18.9749C20.2426 20 18.8284 20 16 20H8C5.17157 20 3.75736 20 2.87868 18.9749C2 17.9497 2 16.2998 2 13Z", "M6 20V22M18 20V22", "M5 6L19 2", "M9 11H6", "M12 13a3 3 0 1 0 6 0a3 3 0 1 0 -6 0z", "M7.125 15H7M7.25 15C7.25 15.1381 7.13807 15.25 7 15.25C6.86193 15.25 6.75 15.1381 6.75 15C6.75 14.8619 6.86193 14.75 7 14.75C7.13807 14.75 7.25 14.8619 7.25 15Z") // Radio02
}

/** Corners of music's pictures: near square, as sleeves are. */
private val Sleeve = 6.dp

/** A picture of music, round for an artist or a station; a plain sleeve with a note where there is none. */
@Composable
fun Art(name: String, url: String?, size: Dp, round: Boolean = false, radius: Dp = Sleeve, modifier: Modifier = Modifier) {
    if (url != null) return Poster(Title(name, url, "music", url), size, size, modifier, url, if (round) size / 2 else radius)
    Box(modifier.size(size).background(blankGround, if (round) CircleShape else RoundedCornerShape(radius)), Alignment.Center) {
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
internal fun Tap(icon: ImageVector, on: Boolean = false, size: Dp = 22.dp, tint: Color? = null, said: String? = null, onClick: () -> Unit) =
    Box(Modifier.pressable(22.dp, onClick = onClick).size(44.dp).then(if (said != null) Modifier.semantics { contentDescription = said } else Modifier), Alignment.Center) { Icon(icon, size, tint ?: if (on) Ink.pandan else Ink.ivory) }

internal fun length(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "${s / 3600}:${(s / 60 % 60).toString().padStart(2, '0')}:${(s % 60).toString().padStart(2, '0')}" else "${s / 60}:${(s % 60).toString().padStart(2, '0')}" }

/** What can be done with a song: play next, queue, like, a playlist, its artist and album. */
fun songSheet(store: Store, nav: Nav, s: Song, inList: Pair<String, Int>? = null, recent: Boolean = false) {
    val m = store.music
    nav.sheet = menuOf(s.title, s.artist, listOf(
        Doing(tr("Play next"), Icons.next) { m.player.playNext(listOf(s)); store.notice = tr("Plays next") },
        Doing(tr("Add to queue"), MusicIcons.queue) { m.player.add(listOf(s)); store.notice = tr("Added to the queue") },
        Doing(if (m.saved.likes(s)) tr("Remove from Liked songs") else tr("Add to Liked songs"), if (m.saved.likes(s)) MusicIcons.heart else MusicIcons.heartLine, 2) { m.like(s) },
        Doing(tr("Add to a playlist"), Icons.plus, 2) { addToSheet(store, nav, listOf(s)) },
        if (s.keepable && store.downloads.song(s) == null) Doing(tr("Download"), Icons.download, 2) { m.downloadAll(listOf(s)) } else null,
        // A website's song: its page, to download it there again where its link no longer works.
        s.page?.let { page -> Doing(tr("Open its page"), Icons.globe, 3) { nav.push(Screen.Site(page)) } },
        inList?.let { (id, i) -> Doing(tr("Remove from this playlist"), Icons.bin, danger = true) { m.removeFrom(id, i) } },
        if (recent) Doing(tr("Remove from Played lately"), Icons.close, danger = true) { m.forgetRecent(setOf(s.key)) } else null,
        s.artistId?.let { a -> Doing(tr("Go to the artist"), MusicIcons.person, 3) { nav.push(Screen.MusicOf(MusicItem(MusicKind.Artist, a, s.artist ?: s.title, s.source))) } },
        s.albumId?.let { a -> Doing(tr("Go to the album"), MusicIcons.note, 3) { nav.push(Screen.MusicOf(MusicItem(MusicKind.Album, a, s.album ?: s.title, s.source, s.artist, s.art))) } },
    )) { Art(s.title, s.art, 56.dp, round = s.live, radius = 10.dp) }
}

/** One of the person's playlists to put [songs] in, or a new one. */
fun addToSheet(store: Store, nav: Nav, songs: List<Song>) {
    val m = store.music
    nav.sheet = Sheet(tr("Add to a playlist"), null, listOf(tr("New playlist") to { val id = m.newList(tr("My playlist {1}", m.saved.lists.size + 1), songs); nav.push(Screen.OwnMusic(id)); store.notice = tr("Added") }) +
        m.saved.lists.map { l -> l.name to { m.addTo(l.id, songs); store.notice = tr("Added to {1}", l.name) } },
        marks = { SheetMark(if (it == 0) Icons.plus else MusicIcons.note, Hue.slate, if (it == 0) 1 else 2) },
        head = SheetHead(tr("Add to a playlist"), songs.singleOrNull()?.title ?: counted(songs.size, "song"), songs.singleOrNull()?.artist) { songs.firstOrNull()?.let { Art(it.title, it.art, 56.dp, radius = 10.dp) } })
}

/** A song as a line of a list: its picture or number, name, artist, length, and what can be done with it. */
@Composable
fun SongLine(s: Song, number: Int?, modifier: Modifier = Modifier, onMore: () -> Unit, /** Its place in a list shown as a table (wide): the number before its picture, its album in a column. */ index: Int? = null, onClick: () -> Unit) {
    val type = LocalType.current; val store = LocalStore.current
    val now = store.music.player.now?.key == s.key
    Row(modifier.fillMaxWidth().pressable(8.dp, onLong = onMore, onClick = onClick).padding(vertical = 5.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        (number ?: index)?.let { n -> Box(Modifier.width(24.dp), Alignment.Center) { if (now) Icon(MusicIcons.note, 15.dp, Ink.pandan) else Txt("$n", type.small.copy(textAlign = TextAlign.Center, color = Ink.mute.copy(alpha = .8f))) } }
        if (number == null) Art(s.title, s.art, if (index != null) 42.dp else 46.dp, round = s.live, radius = 4.dp)
        Column(Modifier.weight(1f)) {
            Txt(s.title, type.label.copy(color = if (now) Ink.pandan else Ink.ivory))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (store.music.saved.likes(s)) Icon(MusicIcons.heart, 12.dp, Ink.pandan)
                if (store.downloads.song(s)?.state == Saved2.Done) Icon(Icons.download, 12.dp, Ink.pandan)
                Txt(listOfNotNull(s.artist, s.album.takeIf { number == null && index == null }).joinToString(" · ").ifEmpty { if (s.live) tr("Live") else "" }, type.small)
            }
            // One kept from the Browser (here or on another device), coming here, or whose link no longer gives it.
            store.downloads.song(s)?.takeIf { fromBrowser(s) && it.state != Saved2.Done }?.let { d ->
                val failed = d.state == Saved2.Failed
                Txt(if (failed) d.why ?: tr("It stopped") else tr("Downloading here"), type.small.copy(color = if (failed) Ink.chili else Ink.pandan), maxLines = 2)
            }
        }
        if (index != null) Txt(s.album ?: "", type.small.copy(color = Ink.mute), Modifier.weight(.6f))
        if (s.ms > 0) Txt(length(s.ms), type.small.copy(color = Ink.mute.copy(alpha = .8f)))
        Box(Modifier.pressable(18.dp, onClick = onMore).size(36.dp), Alignment.Center) { Icon(MusicIcons.dots, 18.dp, Ink.mute) }
    }
}

/** The words under a cover answer a touch or a click as it does, though only the cover is lit (a remote's focus, the mouse). */
private fun Modifier.wordsPress(onLong: (() -> Unit)?, onClick: () -> Unit) = pointerInput(onClick, onLong) { detectTapGestures(onLongPress = onLong?.let { { _ -> it() } }, onTap = { onClick() }) }

/** A card of a row: a song, album, artist, playlist, genre or station. */
@Composable
fun MusicCard(name: String, sub: String?, art: String?, w: Dp, round: Boolean, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val type = LocalType.current
    val center = if (round) TextAlign.Center else TextAlign.Start
    Column(Modifier.width(w).wordsPress(onLong, onClick), horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start) {
        val lift = rememberCardLift()
        Box(Modifier.pressable(if (round) w / 2 else Sleeve, picture = lift, onLong = onLong, onClick = onClick)) { Box(Modifier.lifted(lift, if (round) w / 2 else Sleeve)) { Art(name, art, w, round) } }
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

/** The Music tab: its sources, a search across them, and the person's own music. A wide screen has the side bar ([MusicRail]). */
@Composable
fun MusicScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val m = store.music
    val wide = LocalWide.current
    val edge = if (wide) 28.dp else 20.dp
    val scope = rememberCoroutineScope()
    var sources by remember { mutableStateOf<List<MusicSource>>(emptyList()) }
    LaunchedEffect(store.saved.servers) { sources = m.sources.all() }
    LaunchedEffect(m.shown) { m.home() }
    val list = rememberLazyListState()
    // On a wide screen, a list the side bar opened: shown beside it, until it is gone (a playlist deleted elsewhere).
    val pane = m.pane?.takeIf { wide }?.let { id -> ownList(id)?.let { id to it } }
    LaunchedEffect(m.pane, m.shown) { if (list.firstVisibleItemIndex > 0) list.scrollToItem(0) }
    val search: @Composable () -> Unit = {
        Field(m.query, tr("Songs, artists, albums, radio"), Modifier.padding(horizontal = edge).fillMaxWidth(), icon = Icons.search, onClear = { m.query.edit { replace(0, length, "") }; m.clearSearch() }) { scope.launch { m.search() } }
    }
    val body: LazyListScope.() -> Unit = {
        val searched = m.found
        if (m.searching) item { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { Busy() } }
        else if (searched != null) found(searched, edge, nav, store)
        else if (pane != null) ownListPage(pane.first, pane.second, edge, nav, store, inPane = true)
        else if (m.shown == MusicStore.LIBRARY) { if (wide) yoursWide(edge, nav, store) else yours(edge, nav, store) }
        else {
            val recent = m.saved.recent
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
    if (wide) {
        Row(Modifier.fillMaxSize().ground()) {
            MusicRail(sources, nav, Modifier.width(250.dp).fillMaxHeight())
            Box(Modifier.weight(1f).fillMaxHeight().then(if (pane != null) Modifier.coverLight(pane.second.name, pane.second.art, .5f) else Modifier)) {
                LazyColumn(Modifier.fillMaxSize().scrollBar(list), list, contentPadding = PaddingValues(bottom = 190.dp)) {
                    item { Box(Modifier.clearOfTop().padding(top = 22.dp, bottom = 6.dp)) { search() } }
                    body()
                }
            }
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize().ground().scrollBar(list), list, contentPadding = PaddingValues(bottom = 190.dp)) {
        item {
            Row(Modifier.fillMaxWidth().clearOfTop().padding(start = edge, end = edge, top = 28.dp, bottom = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Txt(tr("Music"), type.hero.copy(fontSize = 34.sp, lineHeight = 38.sp), Modifier.weight(1f))
                if (m.player.now != null) Tap(MusicIcons.note, on = true) { m.player.open = true }
            }
        }
        item { search() }
        if (m.found == null && !m.searching) item {
            // The person's own music and the sources, in one sliding pill.
            val chosen = if (m.shown == MusicStore.LIBRARY) 0 else sources.indexOfFirst { it.id == m.shown }.let { if (it < 0) -1 else it + 1 }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = edge).padding(top = 16.dp, bottom = 6.dp)) {
                SlidingChoice(listOf(tr("Your music")) + sources.map { it.name }, chosen) { i -> m.shown = if (i == 0) MusicStore.LIBRARY else sources[i - 1].id }
            }
        }
        body()
    }
}

private fun LazyListScope.heading(text: String, edge: Dp) = item(key = "h:$text") { Txt(text, LocalType.current.row.copy(fontSize = 19.sp), Modifier.padding(start = edge, end = edge, top = 24.dp, bottom = 8.dp)) }

/** A heading with something to do at its end ("See all"). */
@Composable
private fun HeadingWith(text: String, edge: Dp, more: String, onMore: () -> Unit) =
    Row(Modifier.fillMaxWidth().padding(start = edge, end = edge - 8.dp, top = 24.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(text, LocalType.current.row.copy(fontSize = 19.sp), Modifier.weight(1f))
        Txt(more, LocalType.current.small.copy(color = Ink.mute), Modifier.pressable(10.dp, onClick = onMore).padding(horizontal = 8.dp, vertical = 6.dp))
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

/** The last song played, large, to play on from (its cover's colour behind it). */
@Composable
private fun PickUp(songs: List<Song>, edge: Dp, modifier: Modifier = Modifier) {
    val p = LocalStore.current.music.player; val type = LocalType.current
    val s = songs.firstOrNull() ?: return
    val tint by rememberCoverColour(s.art)
    val now = p.now?.key == s.key
    val shape = RoundedCornerShape(18.dp)
    Row(modifier.padding(horizontal = edge).fillMaxWidth().pressable(18.dp) { if (now) p.open = true else p.play(songs, 0) }
        .background(Brush.horizontalGradient(listOf(tint, tint.copy(alpha = .35f))), shape).border(1.dp, Ink.ivory.copy(alpha = .1f), shape).padding(14.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Art(s.title, s.art, 72.dp, radius = 10.dp)
        Column(Modifier.weight(1f)) {
            Txt(tr("Pick up where you left off"), type.small.copy(color = Ink.ivory.copy(alpha = .75f)))
            Txt(s.title, type.label.copy(fontSize = 17.sp, color = Ink.ivory), Modifier.padding(top = 3.dp))
            s.artist?.let { Txt(it, type.small.copy(color = Ink.ivory.copy(alpha = .75f))) }
        }
        PlayDisc(48.dp, playing = now && p.playing) { if (now) p.toggle() else p.play(songs, 0) }
    }
}

/** A square of a grid: its cover, its name and a line under it. */
@Composable
private fun Tile(name: String, sub: String?, w: Dp, round: Boolean = false, onLong: (() -> Unit)? = null, cover: @Composable (Dp) -> Unit, onClick: () -> Unit) {
    val type = LocalType.current
    Column(Modifier.width(w).wordsPress(onLong, onClick), horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start) {
        val lift = rememberCardLift()
        Box(Modifier.pressable(if (round) w / 2 else 12.dp, picture = lift, onLong = onLong, onClick = onClick)) { Box(Modifier.lifted(lift, if (round) w / 2 else 12.dp)) { cover(w) } }
        Txt(name, type.label.copy(textAlign = if (round) TextAlign.Center else TextAlign.Start), Modifier.padding(top = 8.dp), maxLines = 1)
        Txt(sub ?: "", type.small.copy(color = Ink.mute, textAlign = if (round) TextAlign.Center else TextAlign.Start))
    }
}

/** Covers of one of the person's lists that has no picture of its own: Liked songs, Played lately, Downloaded, a new playlist. */
@Composable
private fun ListCover(id: String?, size: Dp, radius: Dp = 12.dp) {
    val shape = RoundedCornerShape(radius)
    when (id) {
        LIKED -> Box(Modifier.size(size).background(Brush.linearGradient(listOf(Ink.pandan, androidx.compose.ui.graphics.lerp(Ink.pandan, Color.Black, .45f))), shape), Alignment.Center) { Icon(MusicIcons.heart, size * .3f, Ink.on) }
        MUSIC_RECENT, DOWNLOADED -> Box(Modifier.size(size).background(if (Ink.light) Ink.line else Ink.raised, shape), Alignment.Center) { Icon(if (id == MUSIC_RECENT) Icons.clock else Icons.download, size * .32f, Ink.pandan) }
        // A playlist to make.
        else -> Box(Modifier.size(size).border(1.5.dp, Ink.mute.copy(alpha = .45f), shape), Alignment.Center) { Icon(Icons.plus, size * .26f, Ink.mute) }
    }
}

/** A grid of squares as many across as fit (two on a phone), the lines of it as one item of the page. */
private fun LazyListScope.grid(key: String, count: Int, edge: Dp, cell: @Composable (Int, Dp) -> Unit) = item(key = key) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = edge)) {
        val gap = 16.dp
        val across = maxOf(2, ((maxWidth + gap) / (150.dp + gap)).toInt())
        val w = (maxWidth - gap * (across - 1)) / across
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            for (line in (0 until count).chunked(across)) Row(horizontalArrangement = Arrangement.spacedBy(gap)) { for (i in line) cell(i, w) }
        }
    }
}

/** Liked songs, the playlists, and a new one, as squares. */
private fun LazyListScope.playlistTiles(key: String, edge: Dp, nav: Nav, store: Store, wide: Boolean) {
    val m = store.music; val lists = m.saved.lists
    grid(key, lists.size + 2, edge) { i, w ->
        when (i) {
            0 -> Tile(tr("Liked songs"), counted(m.saved.liked.size, "track"), w, cover = { ListCover(LIKED, it) }) { if (wide) m.pane = LIKED else nav.push(Screen.OwnMusic(LIKED)) }
            lists.size + 1 -> Tile(tr("New playlist"), null, w, cover = { ListCover(null, it) }) { nav.naming = Naming(playlist = true) }
            else -> lists[i - 1].let { l -> Tile(l.name, counted(l.songs.size, "track"), w, cover = { Art(l.name, l.songs.firstOrNull { it.art != null }?.art, it, radius = 12.dp) }) { if (wide) m.pane = l.id else nav.push(Screen.OwnMusic(l.id)) } }
        }
    }
}

/** Played lately, as one line of covers; held, what can be done with one. */
@Composable
private fun RecentRow(edge: Dp, nav: Nav) {
    val store = LocalStore.current; val m = store.music; val recent = m.saved.recent
    val w = 112.dp
    LazyRow(contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        itemsIndexed(recent.take(15), key = { i, s -> "pr$i" + s.key }) { i, s ->
            Tile(s.title, s.artist, w, onLong = { songSheet(store, nav, s, recent = true) }, cover = { Art(s.title, s.art, it, radius = 12.dp) }) { m.player.play(recent, i) }
        }
    }
}

/**
 * The person's own music on a phone: the last song to pick up, Played lately as a line of covers, then their playlists,
 * downloads, artists followed and albums saved, one at a time in a sliding pill.
 */
private fun LazyListScope.yours(edge: Dp, nav: Nav, store: Store) {
    val m = store.music; val saved = m.saved
    val kept = downloadedSongs(store)
    if (saved.recent.isNotEmpty()) {
        item(key = "pick up") { PickUp(saved.recent, edge, Modifier.padding(top = 14.dp)) }
        item(key = "recent h") { HeadingWith(tr("Played lately"), edge, tr("See all")) { nav.push(Screen.OwnMusic(MUSIC_RECENT)) } }
        item(key = "recent") { RecentRow(edge, nav) }
    }
    // The shelves there is something on, Playlists always.
    val shelves = listOfNotNull(0, 1.takeIf { kept.isNotEmpty() }, 2.takeIf { saved.following.isNotEmpty() }, 3.takeIf { saved.kept.isNotEmpty() })
    val shelf = m.shelf.takeIf { it in shelves } ?: 0
    item(key = "shelves") {
        val names = listOf(tr("Playlists"), tr("Downloaded"), tr("Artists"), tr("Saved"))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = edge).padding(top = 26.dp, bottom = 16.dp)) {
            SlidingChoice(shelves.map { names[it] }, shelves.indexOf(shelf)) { m.shelf = shelves[it] }
        }
    }
    when (shelf) {
        1 -> itemsIndexed(kept, key = { i, s -> "d$i" + s.key }) { i, s -> SongLine(s, null, Modifier.padding(horizontal = edge), { songSheet(store, nav, s) }) { m.player.play(kept, i) } }
        2 -> grid("artists", saved.following.size, edge) { i, w -> saved.following[i].let { a -> Tile(a.name, null, w, round = true, cover = { Art(a.name, a.art, it, round = true) }) { nav.push(Screen.MusicOf(a)) } } }
        3 -> grid("saved", saved.kept.size, edge) { i, w -> saved.kept[i].let { a -> Tile(a.name, a.sub ?: a.kind.label, w, cover = { Art(a.name, a.art, it, radius = 12.dp) }) { nav.push(Screen.MusicOf(a)) } } }
        else -> playlistTiles("lists", edge, nav, store, wide = false)
    }
}

/** The person's own music beside the side bar: the last song to pick up, Played lately, the playlists, artists and albums. */
private fun LazyListScope.yoursWide(edge: Dp, nav: Nav, store: Store) {
    val m = store.music; val saved = m.saved
    if (saved.recent.isNotEmpty()) {
        item(key = "pick up") { PickUp(saved.recent, edge, Modifier.padding(top = 14.dp).widthIn(max = 760.dp)) }
        item(key = "recent h") { HeadingWith(tr("Played lately"), edge, tr("See all")) { m.pane = MUSIC_RECENT } }
        item(key = "recent") { QuickPicks(saved.recent, edge) }
    }
    heading(tr("Playlists"), edge)
    playlistTiles("lists", edge, nav, store, wide = true)
    if (saved.following.isNotEmpty()) item(key = "artists") { Spacer(Modifier.height(18.dp)); MusicRow(MusicShelf(tr("Artists you follow"), items = saved.following), edge, nav) }
    if (saved.kept.isNotEmpty()) item(key = "kept") { MusicRow(MusicShelf(tr("Albums and playlists you saved"), items = saved.kept), edge, nav) }
}

/** On a wide screen, beside Music: the person's own lists, the artists they follow, and the sources, each a line to open. */
@Composable
private fun MusicRail(sources: List<MusicSource>, nav: Nav, modifier: Modifier) {
    val store = LocalStore.current; val m = store.music; val type = LocalType.current; val saved = m.saved
    val kept = downloadedSongs(store).size
    fun open(pane: String?, shown: String? = null) {
        m.pane = pane; if (shown != null) m.shown = shown
        if (m.found != null) { m.query.edit { replace(0, length, "") }; m.clearSearch() }
    }
    val own = m.pane
    Column(modifier.background(Color.Black.copy(alpha = if (Ink.light) .04f else .22f)).verticalScroll(rememberScrollState()).clearOfTop().padding(horizontal = 12.dp, vertical = 22.dp)) {
        Row(Modifier.padding(start = 10.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(tr("Music"), type.hero.copy(fontSize = 28.sp, lineHeight = 32.sp), Modifier.weight(1f))
            if (m.player.now != null) Tap(MusicIcons.note, on = true) { m.player.open = true }
        }
        RailLine(tr("Your music"), own == null && m.shown == MusicStore.LIBRARY, icon = MusicIcons.note) { open(null, MusicStore.LIBRARY) }
        if (kept > 0) RailLine(tr("Downloaded"), own == DOWNLOADED, count = kept, icon = Icons.download) { open(DOWNLOADED) }
        if (saved.recent.isNotEmpty()) RailLine(tr("Played lately"), own == MUSIC_RECENT, icon = Icons.clock) { open(MUSIC_RECENT) }
        RailLine(tr("Liked songs"), own == LIKED, count = saved.liked.size, cover = { ListCover(LIKED, 28.dp, 6.dp) }) { open(LIKED) }
        RailHead(tr("Playlists")) { Box(Modifier.pressable(14.dp) { nav.naming = Naming(playlist = true) }.size(28.dp).semantics { contentDescription = tr("New playlist") }, Alignment.Center) { Icon(Icons.plus, 16.dp, Ink.pandan) } }
        for (l in saved.lists) RailLine(l.name, own == l.id, count = l.songs.size, cover = { Art(l.name, l.songs.firstOrNull { it.art != null }?.art, 28.dp, radius = 6.dp) }) { open(l.id) }
        if (saved.following.isNotEmpty()) {
            RailHead(tr("Artists"))
            for (a in saved.following) RailLine(a.name, false, cover = { Art(a.name, a.art, 28.dp, round = true) }) { nav.push(Screen.MusicOf(a)) }
        }
        if (sources.isNotEmpty()) {
            RailHead(tr("Sources"))
            for (s in sources) RailLine(s.name, own == null && m.shown == s.id, icon = MusicIcons.radio.takeIf { s is RadioBrowser } ?: MusicIcons.note) { open(null, s.id) }
        }
    }
}

/** A heading of the side bar, with something to do at its end. */
@Composable
private fun RailHead(text: String, end: @Composable () -> Unit = {}) =
    Row(Modifier.fillMaxWidth().padding(start = 10.dp, top = 18.dp, bottom = 4.dp).heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(text, LocalType.current.small.copy(color = Ink.mute, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), Modifier.weight(1f)); end()
    }

/** A line of the side bar: its sign or picture, its name, how many it holds; lit in the accent when it is what is shown. */
@Composable
private fun RailLine(name: String, on: Boolean, count: Int? = null, icon: ImageVector? = null, cover: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val type = LocalType.current
    Row(Modifier.fillMaxWidth().pressable(9.dp, onClick = onClick).background(if (on) Ink.pandan.copy(alpha = .14f) else Color.Transparent, RoundedCornerShape(9.dp)).padding(horizontal = 10.dp, vertical = 7.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Box(Modifier.size(28.dp), Alignment.Center) { if (cover != null) cover() else if (icon != null) Icon(icon, 17.dp, if (on) Ink.pandan else Ink.mute) }
        Txt(name, type.label.copy(fontSize = 14.sp, color = if (on) Ink.pandan else Ink.ivory), Modifier.weight(1f))
        if (count != null && count > 0) Txt("$count", type.small.copy(color = Ink.mute, fontSize = 11.sp))
    }
}

/** Liked songs, as a playlist of the person's own. */
const val LIKED = "liked"
/** Played lately, as a list of the person's own. */
const val MUSIC_RECENT = "recent"
/** The songs downloaded, as a list of the person's own. */
const val DOWNLOADED = "downloaded"

/** The songs downloaded whole, here. */
fun downloadedSongs(store: Store) = store.downloads.all.filter { it.state == Saved2.Done }.mapNotNull { it.song }

/** One of the person's lists as it is shown: its name, what it is, its songs, its picture. */
@Immutable class MusicListShown(val name: String, val kind: String, val songs: List<Song>, val art: String?)

/** The person's list of [id]: a playlist, [LIKED], [MUSIC_RECENT] or [DOWNLOADED]; null where a playlist is gone. */
@Composable
fun ownList(id: String): MusicListShown? {
    val store = LocalStore.current; val m = store.music
    fun of(name: String, kind: String, songs: List<Song>) = MusicListShown(name, kind, songs, songs.firstOrNull { it.art != null }?.art)
    return when (id) {
        LIKED -> of(tr("Liked songs"), "", m.saved.liked)
        MUSIC_RECENT -> of(tr("Played lately"), "", m.saved.recent)
        DOWNLOADED -> of(tr("Downloaded"), "", downloadedSongs(store))
        else -> m.saved.lists.firstOrNull { it.id == id }?.let { of(it.name, tr("Playlist"), it.songs) }
    }
}

/**
 * The top of an album's, artist's or playlist's page: its cover, and beside it on a computer (below it on a phone) what
 * it is, its name, a line about it and its own actions, with the play button at the end of them.
 */
@Composable
private fun PageHead(cover: @Composable (Dp) -> Unit, kind: String, name: String, sub: String, about: String?, edge: Dp, play: () -> Unit, canPlay: Boolean, editing: (@Composable () -> Unit)? = null, top: Dp = 64.dp, actions: @Composable RowScope.() -> Unit) {
    val type = LocalType.current; val wide = LocalWide.current
    val words = @Composable { big: Boolean ->
        if (kind.isNotEmpty()) Txt(kind, type.small.copy(color = Ink.ivory.copy(alpha = .75f)))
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
    Column(Modifier.fillMaxWidth().then(if (top >= 64.dp) Modifier.clearOfTop() else Modifier).padding(start = edge, end = edge, top = top)) {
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
    val beneath = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().coverLight(shown.name, shown.art ?: page?.banner, .5f)) {
        LazyColumn(Modifier.focusRequester(beneath).fillMaxSize().scrollBar(list), list, contentPadding = PaddingValues(bottom = 190.dp)) {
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
                    DownloadAll(songs, nav)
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
        BackBar(nav, list, page = beneath)
    }
}

/** One of the person's own lists, as a page of its own: a playlist, Liked songs, Played lately or Downloaded. */
@Composable
fun OwnMusicScreen(screen: Screen.OwnMusic, nav: Nav) {
    val store = LocalStore.current; val edge = if (LocalWide.current) 28.dp else 20.dp
    val shown = ownList(screen.id)
    if (shown == null) { LaunchedEffect(Unit) { nav.leave(screen) }; return }
    val list = rememberLazyListState()
    val beneath = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().coverLight(shown.name, shown.art, .5f)) {
        LazyColumn(Modifier.focusRequester(beneath).fillMaxSize().scrollBar(list), list, contentPadding = PaddingValues(bottom = 190.dp)) { ownListPage(screen.id, shown, edge, nav, store, inPane = false) }
        BackBar(nav, list, page = beneath)
    }
}

/** A list's head and songs: on a page of its own, or beside the side bar ([inPane]) with its songs as a table. */
private fun LazyListScope.ownListPage(id: String, shown: MusicListShown, edge: Dp, nav: Nav, store: Store, inPane: Boolean) {
    val m = store.music; val songs = shown.songs
    item(key = "head $id") { OwnHead(id, shown, edge, nav, inPane) }
    if (songs.isEmpty() && (id == LIKED || id.startsWith("pl"))) item { Txt(if (id == LIKED) tr("Songs you like show here. Hold a song, or press its heart, to like it.") else tr("Hold a song anywhere in Music and add it to this playlist."), LocalType.current.body.copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth().padding(edge), maxLines = 4) }
    val own = id != LIKED && id != MUSIC_RECENT && id != DOWNLOADED
    itemsIndexed(songs, key = { i, s -> "$id $i" + s.key }) { i, s ->
        SongLine(s, null, Modifier.padding(horizontal = edge), { songSheet(store, nav, s, if (own) id to i else null, recent = id == MUSIC_RECENT) }, index = if (inPane) i + 1 else null) { m.player.play(songs, i) }
    }
}

/** A pill of a page's head: its sign and its words, outlined. */
@Composable
private fun Pill(icon: ImageVector, words: String, lit: Boolean = false, onClick: () -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(18.dp)
    Row(Modifier.pressable(18.dp, onClick = onClick).border(1.dp, Ink.ivory.copy(alpha = .35f), shape).height(36.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        Icon(icon, 16.dp, if (lit) Ink.pandan else Ink.ivory)
        Txt(words, type.label.copy(fontSize = 13.sp, color = if (lit) Ink.pandan else Ink.ivory), maxLines = 1)
    }
}

/**
 * Download all of [songs]: those here counted while the rest come, Stop stopping them; Downloaded once all are here. For one of the
 * person's own lists ([keep]: a playlist's id, or Liked songs), asked once whether what is put in it later downloads too, on every device.
 */
@Composable
private fun DownloadAll(songs: List<Song>, nav: Nav, keep: String? = null) {
    val store = LocalStore.current; val m = store.music
    val able = songs.filter { it.keepable && !it.live }
    if (able.isEmpty()) return
    val states = able.map { store.downloads.song(it)?.state }
    val here = states.count { it == Saved2.Done }
    val going = states.count { it == Saved2.Running || it == Saved2.Waiting || it == Saved2.Paused }
    when {
        going > 0 -> Pill(Icons.download, tr("{1} of {2} · Stop", here, able.size), lit = true) { store.downloads.remove(able.mapNotNull { s -> store.downloads.song(s)?.takeIf { it.state != Saved2.Done }?.id }) }
        here == able.size -> Pill(Icons.check, tr("Downloaded"), lit = true) {}
        else -> Pill(Icons.download, tr("Download all")) {
            m.downloadAll(able)
            if (keep != null && !m.keptDownloaded(keep)) nav.sheet = Sheet(tr("Keep it downloaded?"), tr("A song put in it later downloads too, on each of your devices"),
                listOf(tr("Only now") to {}, tr("Keep it downloaded") to { m.keepDownloaded(keep, true) }))
        }
    }
}

/** A list's head: its cover, name and count, and what can be done with it all. */
@Composable
private fun OwnHead(id: String, shown: MusicListShown, edge: Dp, nav: Nav, inPane: Boolean) {
    val store = LocalStore.current; val m = store.music; val songs = shown.songs
    val own = id != LIKED && id != MUSIC_RECENT && id != DOWNLOADED
    val renaming = rememberTextFieldState(shown.name)
    var editing by remember(id) { mutableStateOf(false) }
    fun gone() { if (inPane) m.pane = null else nav.pop() }
    val cover: @Composable (Dp) -> Unit = { size -> if (own) Art(shown.name, shown.art, size) else ListCover(id, size, Sleeve) }
    PageHead(cover, shown.kind, shown.name, counted(songs.size, "track"), null, edge, play = { m.player.play(songs, 0) }, canPlay = songs.isNotEmpty(), top = if (inPane) 18.dp else 64.dp,
        editing = if (editing) ({ Field(renaming, tr("Name"), Modifier.widthIn(max = 420.dp).fillMaxWidth(), androidx.compose.ui.text.input.ImeAction.Done) { m.rename(id, renaming.text.toString()); editing = false } }) else null) {
        if (id != DOWNLOADED) DownloadAll(songs, nav, keep = id.takeIf { it == LIKED || it.startsWith("pl") })
        // Downloaded: what the person's other devices have of theirs (kept from the Browser there, in a list kept downloaded) and this one doesn't.
        if (id == DOWNLOADED) m.missing().takeIf { it.isNotEmpty() }?.let { rest -> Pill(Icons.download, tr("Get the rest ({1})", rest.size)) { m.downloadAll(rest) } }
        if (songs.size > 1) Tap(MusicIcons.shuffle) { m.player.play(songs, 0, shuffle = true) }
        if (own) Tap(Icons.edit, editing) { if (editing) m.rename(id, renaming.text.toString()); editing = !editing }
        if (own) Tap(Icons.bin) { nav.sheet = Sheet(tr("Delete {1}?", shown.name), null, listOf(tr("Keep it") to {}, tr("Delete") to { m.deleteList(id); gone() })) }
        if (id == MUSIC_RECENT) Tap(Icons.bin, said = tr("Clear history")) { nav.sheet = Sheet(tr("Clear Played lately?"), null, listOf(tr("Keep it") to {}, tr("Clear history") to { m.clearRecent(); gone() })) }
    }
}
/**
 * Above the tabs while music plays: what it is, play and pause, a cross that stops it and puts it away; a touch opens Now
 * Playing. Drawn down, it follows the finger: let go past a third of itself and it slides off and stops, short of that back.
 */
@Composable
fun MiniPlayer(modifier: Modifier = Modifier) {
    val store = LocalStore.current; val p = store.music.player; val type = LocalType.current
    val s = p.now ?: return
    // Over a page kept for it, glass in the cover's colour; else that colour, solid.
    val behind = LocalBehind.current; val round = if (behind != null) 20.dp else 10.dp
    val shape = RoundedCornerShape(round)
    val cover = rememberCoverColour(s.art).value.let { if (it == Ink.base) Ink.raised else it }
    val drop = remember { Animatable(0f) }; val scope = rememberCoroutineScope()
    var tall by remember { mutableFloatStateOf(1f) }
    val gone = with(LocalDensity.current) { 160.dp.toPx() }
    fun away() = scope.launch { drop.animateTo(tall + gone, tween(220)); p.stop() }
    Box(modifier.widthIn(max = 640.dp).fillMaxWidth()
        .onSizeChanged { tall = it.height.toFloat().coerceAtLeast(1f) }
        .graphicsLayer { translationY = drop.value; alpha = (1f - drop.value / (tall + gone)).coerceIn(0f, 1f) }
        .pointerInput(Unit) {
            detectVerticalDragGestures(
                onDragEnd = { if (drop.value > tall / 3) away() else scope.launch { drop.animateTo(0f, spring()) } },
                onDragCancel = { scope.launch { drop.animateTo(0f, spring()) } },
            ) { change, dy -> change.consume(); scope.launch { drop.snapTo((drop.value + dy).coerceAtLeast(0f)) } }
        }
        .pressable(round) { p.open = true }.clip(shape).then(if (behind != null) Modifier.then(LiquidGlass(behind, shape, barGlass(cover.takeIf { it != Ink.raised }))) else Modifier.background(cover))) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Art(s.title, s.art, 42.dp, round = s.live, radius = if (behind != null) 10.dp else 4.dp)
            Column(Modifier.weight(1f)) {
                Txt(s.title, type.label)
                Txt(s.artist ?: if (s.live) tr("Live") else "", type.small.copy(color = Ink.ivory.copy(alpha = .7f)))
            }
            val liked = store.music.saved.likes(s)
            if (!s.live && s.source != Books.SOURCE) Tap(if (liked) MusicIcons.heart else MusicIcons.heartLine, liked, 20.dp) { store.music.like(s) }
            Box(Modifier.pressable(20.dp) { p.toggle() }.size(44.dp), Alignment.Center) { if (p.buffering && p.playing) Busy(Modifier.width(30.dp)) else Icon(if (p.playing) Icons.pause else Icons.play, 24.dp) }
            Tap(Icons.close, size = 18.dp, said = tr("Stop")) { away() }
        }
        // How far in, a hairline along its foot from edge to edge.
        val part = if (s.live || p.durationMs <= 0) 0f else (p.positionMs.toFloat() / p.durationMs).coerceIn(0f, 1f)
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(2.dp).background(Ink.ivory.copy(alpha = .15f))) { Box(Modifier.fillMaxWidth(part).fillMaxHeight().background(Ink.ivory)) }
    }
}

/** Where in the song, to drag along. */
@Composable
internal fun SeekBar(position: Long, duration: Long, live: Boolean, onSeek: (Long) -> Unit) {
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
    // An audiobook's part: the book's own player.
    if (s.source == Books.SOURCE) return BookPlayingScreen(modifier)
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
    LazyColumn(Modifier.fillMaxSize().scrollBar(list), list) {
        item { Txt(tr("Queue"), type.row.copy(fontSize = 19.sp), Modifier.padding(vertical = 10.dp)) }
        itemsIndexed(q.songs, key = { i, s -> "q$i" + s.key }) { i, s ->
            Box(Modifier.background(if (i == q.at) Ink.ivory.copy(alpha = .08f) else Color.Transparent, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp)) {
                SongLine(s, null, Modifier, {
                    nav?.sheet = menuOf(s.title, s.artist, listOf(
                        Doing(tr("Play it"), Icons.play) { p.playAt(i) },
                        if (i > 0) Doing(tr("Move up"), Icons.up) { p.move(i, i - 1) } else null,
                        if (i < q.songs.size - 1) Doing(tr("Move down"), Icons.down) { p.move(i, i + 1) } else null,
                        if (i != q.at && i != q.at + 1) Doing(tr("Play next"), Icons.next) { p.move(i, if (i < q.at) q.at else q.at + 1) } else null,
                        Doing(tr("Take out of the queue"), Icons.close, danger = true) { p.remove(i) },
                    ), main = true) { Art(s.title, s.art, 56.dp, round = s.live, radius = 10.dp) }
                }) { p.playAt(i) }
            }
        }
    }
}

/** The song's words. */
@Composable
private fun LyricsPart(s: Song) = LyricsView(s)
