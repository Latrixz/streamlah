package com.streamlah

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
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
    /** A pushpin, lit once pinned: drawn here in Hugeicons' way. */
    private const val PIN = "M8.5 3H15.5M9.5 3V8.6C9.5 9.4 9.2 10.1 8.6 10.6L6.9 12.1C6.3 12.6 6 13.3 6 14V14.5H18V14C18 13.3 17.7 12.6 17.1 12.1L15.4 10.6C14.8 10.1 14.5 9.4 14.5 8.6V3"
    val pinLine = Icons.huge(PIN, "M12 14.5V21"); val pinned = Icons.huge(PIN, "M12 14.5V21", solid = true)
    val repeatOne = Icons.huge("M16.3884 3L17.3913 3.97574C17.8393 4.41165 18.0633 4.62961 17.9844 4.81481C17.9056 5 17.5888 5 16.9552 5H9.19422C5.22096 5 2 8.13401 2 12C2 13.4872 2.47668 14.8662 3.2895 16", "M7.61156 21L6.60875 20.0243C6.16074 19.5883 5.93673 19.3704 6.01557 19.1852C6.09441 19 6.4112 19 7.04478 19H14.8058C18.779 19 22 15.866 22 12C22 10.5128 21.5233 9.13383 20.7105 8", "M13 15L13 9.31633C13 9.05613 12.7178 8.90761 12.52 9.06373L11 10.2636") // RepeatOne01
    val dots = Icons.huge("M11.9967 12.5V12M11.9967 6.5V6M11.9967 18.5V18M12.9967 12.5C12.9967 11.9477 12.549 11.5 11.9967 11.5C11.4444 11.5 10.9967 11.9477 10.9967 12.5C10.9967 13.0523 11.4444 13.5 11.9967 13.5C12.549 13.5 12.9967 13.0523 12.9967 12.5ZM12.9967 6.5C12.9967 5.94772 12.549 5.5 11.9967 5.5C11.4444 5.5 10.9967 5.94772 10.9967 6.5C10.9967 7.05228 11.4444 7.5 11.9967 7.5C12.549 7.5 12.9967 7.05228 12.9967 6.5ZM12.9967 18.5C12.9967 17.9477 12.549 17.5 11.9967 17.5C11.4444 17.5 10.9967 17.9477 10.9967 18.5C10.9967 19.0523 11.4444 19.5 11.9967 19.5C12.549 19.5 12.9967 19.0523 12.9967 18.5Z") // MoreVertical
    val queue = Icons.huge("M2 3L20 3", "M2 10L15 10", "M2 17L9 17", "M18.25 19C18.25 20.6569 16.8509 22 15.125 22C13.3991 22 12 20.6569 12 19C12 17.3431 13.3991 16 15.125 16C16.8509 16 18.25 17.3431 18.25 19ZM18.25 19V10C18.6667 10.6 19 13.12 22 13.6") // Playlist03
    val chart = Icons.huge("M5 20V13", "M12 20V4", "M19 20V9")
    val undo = Icons.huge("M8 4L3.5 8.5L8 13", "M4 8.5H14.5A5.75 5.75 0 0 1 14.5 20H9")
    /** All of a page put in a playlist: the queue's lines, with a plus. */
    val queuePlus = Icons.huge("M2 3L20 3", "M2 10L15 10", "M2 17L9 17", "M17 13V21M13 17H21")
    /** Put in the person's own order; the handle a song is dragged by; plays with no internet. */
    val sort = Icons.huge("M7 20V4M7 4L3.5 7.5M7 4L10.5 7.5", "M17 4V20M17 20L13.5 16.5M17 20L20.5 16.5")
    val grip = Icons.huge("M4 7H20", "M4 12H20", "M4 17H20")
    val offline = Icons.huge("M12 4.5V19M12 19L5.5 12.5M12 19L18.5 12.5")
    val disc = Icons.huge("M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0z", "M9.5 12a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0z")
    val home = Icons.huge("M3 10.5L12 3L21 10.5V19.5C21 20.3 20.3 21 19.5 21H4.5C3.7 21 3 20.3 3 19.5Z", "M9.5 21V14.5H14.5V21")
    /** A large T and a small one: how large letters are. */
    val size = Icons.huge("M3 7V5H15V7", "M9 5V19", "M7 19H11", "M14 13V11.5H21V13", "M17.5 11.5V19", "M16 19H19")
    val words = Icons.huge("M3 3H21", "M3 9H11", "M3 15H21", "M3 21H11") // TextAlignLeft
    val note = Icons.huge("M3 18.5a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0 -7 0z", "M15 16a3 3 0 1 0 6 0a3 3 0 1 0 -6 0z", "M10 18.5L10 7C10 6.07655 10 5.61483 10.2635 5.32794C10.5269 5.04106 11.0175 4.9992 11.9986 4.91549C16.022 4.57222 18.909 3.26005 20.3553 2.40978C20.6508 2.236 20.7986 2.14912 20.8993 2.20672C21 2.26432 21 2.4315 21 2.76587V16", "M10 10C15.8667 10 19.7778 7.66667 21 7") // MusicNote03
    val person = Icons.huge("M20 21.0001C19.713 17.269 16.7289 14.3151 12.995 14.0662L12 13.9999C11.6446 14.0096 11.3134 14.0225 11.0008 14.0378C7.3 14.2192 4.28417 17.3057 4 21.0001", "M8 6.99988a4 4 0 1 0 8 0a4 4 0 1 0 -8 0z") // User
    val radio = Icons.huge("M2 13C2 9.70017 2 8.05025 2.87868 7.02513C3.75736 6 5.17157 6 8 6H16C18.8284 6 20.2426 6 21.1213 7.02513C22 8.05025 22 9.70017 22 13C22 16.2998 22 17.9497 21.1213 18.9749C20.2426 20 18.8284 20 16 20H8C5.17157 20 3.75736 20 2.87868 18.9749C2 17.9497 2 16.2998 2 13Z", "M6 20V22M18 20V22", "M5 6L19 2", "M9 11H6", "M12 13a3 3 0 1 0 6 0a3 3 0 1 0 -6 0z", "M7.125 15H7M7.25 15C7.25 15.1381 7.13807 15.25 7 15.25C6.86193 15.25 6.75 15.1381 6.75 15C6.75 14.8619 6.86193 14.75 7 14.75C7.13807 14.75 7.25 14.8619 7.25 15Z") // Radio02
}

/** Corners of music's pictures: near square, as sleeves are. */
private val Sleeve = 6.dp

/** A picture of music, round for an artist or a station; a plain sleeve with a note where there is none. */
@Composable
fun Art(name: String, url: String?, size: Dp, round: Boolean = false, radius: Dp = Sleeve, modifier: Modifier = Modifier, /** Where it has no picture. */ sign: ImageVector = if (round) MusicIcons.person else MusicIcons.note) {
    if (url != null) return Poster(Title(name, url, "music", url), size, size, modifier, url, if (round) size / 2 else radius)
    Box(modifier.size(size).background(blankGround, if (round) CircleShape else RoundedCornerShape(radius)), Alignment.Center) {
        Icon(sign, size * .3f, Ink.mute.copy(alpha = .7f))
    }
}

/** A cover's own colour: its most vivid part, kept dark enough to read white on (light enough to read ink on, in a light room). */
@Composable
fun rememberCoverColour(art: String?): State<Color> {
    // A television's and a weak device's pages are plain: no cover read for its colour, nothing fading behind the page.
    if (LocalStore.current.light) return rememberUpdatedState(Ink.base)
    val context = coil3.compose.LocalPlatformContext.current
    var found by remember { mutableStateOf<Color?>(null) }
    LaunchedEffect(art) {
        if (art == null) { found = null; return@LaunchedEffect }
        val image = (coil3.SingletonImageLoader.get(context).execute(coil3.request.ImageRequest.Builder(context).poster(Title("", art, "music", art)).size(24, 24).software().memoryCacheKey("colour:$art").build()) as? coil3.request.SuccessResult)?.image ?: return@LaunchedEffect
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
    if (LocalStore.current.light) return this.ground()
    val c by rememberCoverColour(art)
    return this.background(Ink.base).drawBehind { drawRect(Brush.verticalGradient(0f to c, deep to Ink.base, endY = size.height)) }
}

/** A round button that plays: the one thing on a page in the accent. */
@Composable
internal fun PlayDisc(size: Dp = 56.dp, enabled: Boolean = true, playing: Boolean = false, onClick: () -> Unit) =
    Box(Modifier.pressable(size / 2) { if (enabled) onClick() }.size(size).background(if (enabled) Ink.pandan else Ink.line, CircleShape), Alignment.Center) {
        Icon(if (playing) Icons.pause else Icons.play, size * .42f, Ink.on)
    }

/** A sign that does something, with nothing behind it. */
@Composable
internal fun Tap(icon: ImageVector, on: Boolean = false, size: Dp = 22.dp, tint: Color? = null, said: String? = null, /** What of it is pressed: smaller where only a mouse is. */ box: Dp = 44.dp, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Box(modifier.pressable(box / 2, onClick = onClick).size(box).then(if (said != null) Modifier.semantics { contentDescription = said } else Modifier), Alignment.Center) { Icon(icon, size, tint ?: if (on) nowLit else nowInk) }

internal fun length(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "${s / 3600}:${(s / 60 % 60).toString().padStart(2, '0')}:${(s % 60).toString().padStart(2, '0')}" else "${s / 60}:${(s % 60).toString().padStart(2, '0')}" }

/** What can be done with a song: play next, queue, like, a playlist, its artist and album. */
fun songSheet(store: Store, nav: Nav, s: Song, inList: Pair<String, Int>? = null, recent: Boolean = false, /** From the player of a phone, whose own buttons are few: the sleep timer and Find lyrics are here ([find]). */ find: (() -> Unit)? = null, /** What is under the song's lines, how large they are and when they come, once it has some. */ options: (() -> Unit)? = null, /** The sleep timer: from a player whose own buttons don't have it. */ sleep: Boolean = find != null, /** The whole player: how it looks is chosen from it. */ look: (() -> Unit)? = null, /** Found at several sources: how many, and what shows them. */ places: Pair<Int, () -> Unit>? = null) {
    val m = store.music
    // From the whole screen of what plays: it gives way to the page gone to.
    fun go(to: Screen) { m.player.open = false; nav.push(to) }
    nav.sheet = menuOf(s.title, s.artist, listOf(
        Doing(tr("Play next"), Icons.next) { m.player.playNext(listOf(s)); store.notice = tr("Plays next") },
        Doing(tr("Add to queue"), MusicIcons.queue) { m.player.add(listOf(s)); store.notice = tr("Added to the queue") },
        Doing(if (m.saved.likes(s)) tr("Remove from Liked songs") else tr("Add to Liked songs"), if (m.saved.likes(s)) MusicIcons.heart else MusicIcons.heartLine, 2) { m.like(s) },
        Doing(tr("Add to a playlist"), Icons.plus, 2) { addToSheet(store, nav, listOf(s)) },
        places?.let { (n, show) -> Doing(tr("Play from"), MusicIcons.note, 1, value = counted(n, "source"), run = show) },
        if (find != null) Doing(if (m.together.active) tr("Listening together") else tr("Listen together"), Icons.people, 1) { nav.together = true } else null,
        if (!s.live && !m.together.active) Doing(tr("Start radio"), MusicIcons.radio, 1, tr("Songs like this one follow it")) { m.radio.start(s) } else null,
        if (sleep) Doing(tr("Sleep timer"), BookIcons.moon, 1, value = m.player.let { p -> p.sleepAt?.let { at -> tr("{1} min", ((at - store.platform.now() + 59_999) / 60_000).coerceAtLeast(1)) } ?: tr("End of the song").takeIf { p.holdAfter } }) { sleepSheet(store, nav) } else null,
        if (find != null && !s.live) m.lyrics.now(s).let { w -> if (w != null && options != null) Doing(tr("Lyrics options"), MusicIcons.words, 1, value = tongueOf(w)?.let { tr(it) }, run = options) else Doing(if (w != null) tr("Change lyrics") else tr("Find lyrics"), Icons.search, 1, value = w?.let(::tongueOf)?.let { tr(it) }, run = find) } else null,
        if (look != null && !s.live) Doing(tr("Player's look"), Icons.palette, 1, value = m.tones.own?.name ?: m.tones.style.scene.label, run = look) else null,
        if (s.keepable && store.downloads.song(s) == null) Doing(tr("Download"), Icons.download, 2) { m.downloadAll(listOf(s)) } else null,
        if (!store.ownSongs.isHere(s)) Doing(tr("Get it on this device"), Icons.download, 2) { store.ownSongs.getAll(listOf(s)) } else null,
        if (store.ownSongs.isFound(s)) Doing(tr("Remove from Streamlah"), Icons.bin, danger = true) {
            nav.sheet = Sheet(tr("Remove {1} from Streamlah?", s.title), tr("Its file stays on this device. The song won't be added again, unless you put it back in Find my music"), listOf(tr("Keep it") to {}, tr("Remove") to { store.ownSongs.remove(listOf(s.id)) }))
        } else null,
        // A website's song: its page, to download it there again where its link no longer works.
        s.page?.let { page -> Doing(tr("Open its page"), Icons.globe, 3) { go(Screen.Site(page)) } },
        inList?.takeIf { m.shared.mayArrange(it.first) }?.let { (id, i) -> Doing(tr("Arrange"), MusicIcons.sort, 2) { m.arranging = id to i } },
        inList?.takeIf { m.shared.mayRemove(it.first, s) }?.let { (id, i) -> Doing(tr("Remove from this playlist"), Icons.bin, danger = true) { m.removeFrom(id, i) } },
        if (recent) Doing(tr("Remove from Played lately"), Icons.close, danger = true) { m.forgetRecent(setOf(s.key)) } else null,
        if (store.detailsOf(s)) Doing(tr("Edit details"), Icons.edit, 3, tr("Its name, artist, album and cover")) { go(Screen.EditSong(s)) } else null,
        if (m.artistOf(s) != null || s.artistId != null) Doing(tr("Go to the artist"), MusicIcons.person, 3) { m.openArtist(nav, s) } else null,
        s.albumId?.let { a -> Doing(tr("Go to the album"), MusicIcons.note, 3) { go(Screen.MusicOf(MusicItem(MusicKind.Album, a, s.album ?: s.title, s.source, s.artist, s.art))) } },
    ), main = true) { Art(s.title, s.art, 56.dp, round = s.live, radius = 10.dp) }
}

/** One of the person's playlists to put [songs] in, or a new one: a whole album's ([name], its cover) takes its name. */
fun addToSheet(store: Store, nav: Nav, songs: List<Song>, name: String? = null, art: String? = songs.firstOrNull { it.art != null }?.art, /** What [songs] are, where not only how many. */ said: String? = null) {
    val m = store.music; val lists = m.saved.lists
    nav.sheet = Sheet(tr("Add to a playlist"), null, listOf(tr("New playlist") to { val id = m.newList(name ?: tr("My playlist {1}", m.saved.lists.size + 1), songs); m.player.open = false; nav.push(Screen.OwnMusic(id)); store.notice = tr("Added") }) +
        lists.map { l -> l.name to {
            // Said as it is: a song already in it isn't put in twice.
            if (songs.all { s -> m.saved.lists.firstOrNull { it.id == l.id }?.songs.orEmpty().any { it.key == s.key } }) store.notice = tr("Already there") else { m.addTo(l.id, songs); store.notice = tr("Added to {1}", l.name) } } },
        marks = { i -> if (i == 0) SheetMark(Icons.plus, Hue.slate, 1) else lists[i - 1].let { l -> SheetMark(MusicIcons.note, Hue.slate, 2, art = { Covers(l.name, l.songs, 42.dp, 8.dp) }) } },
        head = SheetHead(tr("Add to a playlist"), name ?: songs.singleOrNull()?.title ?: counted(songs.size, "song"), if (name != null) said ?: counted(songs.size, "song") else songs.singleOrNull()?.artist,
            notes = (if (name != null) mapOf(0 to tr("Named {1}", name)) else emptyMap()) + lists.withIndex().associate { (i, l) ->
                // Those of many it has already aren't put in twice.
                val had = if (songs.size > 1) l.songs.mapTo(HashSet()) { it.key }.let { k -> songs.count { it.key in k } } else 0
                i + 1 to listOfNotNull(counted(l.songs.size, "song"), tr("{1} of these in it already", had).takeIf { had > 0 }).joinToString(" · ") }) { Art(name ?: songs.firstOrNull()?.title.orEmpty(), art, 56.dp, radius = 10.dp) })
}

/** A song as a line of a list: its picture or number, name, artist, length, and what can be done with it. */
/** How often an artist's song was [plays]ed, where that is known; [column]: the others say it, so its place is kept in a table; [words]: as "412M plays" there, no heading over it saying so. */
@Immutable internal data class PlayedLine(val plays: Long?, val column: Boolean, val words: Boolean = false)

@Composable
internal fun SongLine(s: Song, number: Int?, modifier: Modifier = Modifier, onMore: () -> Unit, /** Its place in a list shown as a table (wide): the number before its picture, its album in a column. */ index: Int? = null, /** Where it is from is said beside its artist: this device, or its source. */ where: Boolean = false, /** In columns with a computer's mouse: put it in a playlist. */ onAdd: (() -> Unit)? = null, /** It plays, from another source than this line's. */ lit: Boolean = false, /** Before its length. */ end: (@Composable () -> Unit)? = null, /** One of an artist's own, by how much it is played. */ ranked: PlayedLine? = null, /** Held; else as the dots. */ onHold: () -> Unit = onMore, onClick: () -> Unit) {
    val type = LocalType.current; val store = LocalStore.current
    val now = lit || store.music.player.now?.key == s.key
    // Its download's state alone: how far others have come doesn't draw this line again.
    val down by remember(s.key) { derivedStateOf { store.downloads.song(s)?.let { it.state to it.why } } }
    val columns = LocalWide.current && (index != null || number != null) && !store.platform.isTv
    val over = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }; val hovered by over.collectIsHoveredAsState()
    Row(modifier.fillMaxWidth().then(if (columns) Modifier.hoverable(over) else Modifier).pressable(8.dp, onLong = onHold, onClick = onClick).padding(vertical = 5.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        (number ?: index)?.let { n -> Box(Modifier.width(24.dp), Alignment.Center) { if (now) Icon(MusicIcons.note, 15.dp, Ink.pandan) else Txt("$n", type.small.copy(textAlign = TextAlign.Center, color = Ink.mute.copy(alpha = .8f))) } }
        if (number == null) Art(s.title, s.art, if (index != null) 42.dp else 46.dp, round = s.live, radius = 4.dp)
        Column(Modifier.weight(1f)) {
            Txt(s.title, type.label.copy(color = if (now) Ink.pandan else Ink.ivory))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (store.music.saved.likes(s)) Icon(MusicIcons.heart, 12.dp, Ink.pandan)
                if (down?.first == Saved2.Done || store.ownSongs.holds(s)) OfflineMark(13.dp)
                // On another device of the person's: played, it comes from there; how far it is.
                if (!store.ownSongs.isHere(s)) store.nearby.fetching[s.id]?.let { Txt("${(it * 100).toInt()}%", type.small.copy(color = Ink.pandan)) } ?: Icon(Icons.elsewhere, 12.dp, Ink.mute)
                if (ranked != null && !columns) Txt(listOfNotNull(ranked.plays?.let(::playsSaid), s.album).joinToString(" · ").ifEmpty { s.artist ?: "" }, type.small)
                else Txt(listOfNotNull(s.artist, if (where) placeOf(store, s) else s.album.takeIf { number == null && index == null }).joinToString(" · ").ifEmpty { if (s.live) tr("Live") else "" }, type.small)
            }
            // One kept from the Browser (here or on another device), coming here, or whose link no longer gives it.
            down?.takeIf { fromBrowser(s) && it.first != Saved2.Done }?.let { (state, why) ->
                val failed = state == Saved2.Failed
                Txt(if (failed) why ?: tr("It stopped") else tr("Downloading here"), type.small.copy(color = if (failed) Ink.chili else Ink.pandan), maxLines = 2)
            }
        }
        if (index != null && (ranked == null || columns)) Txt(s.album ?: "", type.small.copy(color = Ink.mute), Modifier.weight(.6f))
        // Under the mouse: like it, or put it in a playlist. Their place is kept, so nothing moves.
        if (columns && store.platform.hasWindow) Row(Modifier.width(72.dp)) { if (hovered) {
            val liked = store.music.saved.likes(s)
            Tap(if (liked) MusicIcons.heart else MusicIcons.heartLine, liked, 18.dp, said = if (liked) tr("Remove from Liked songs") else tr("Add to Liked songs")) { store.music.like(s) }
            onAdd?.let { Tap(Icons.plus, size = 18.dp, said = tr("Add to a playlist"), onClick = it) }
        } }
        end?.invoke()
        if (columns && ranked?.column == true) Txt(ranked.plays?.let { if (ranked.words) playsSaid(it) else shortCount(it) } ?: "", type.small.copy(color = Ink.mute, textAlign = TextAlign.End), Modifier.width(if (ranked.words) 130.dp else PLAYS_WIDTH), maxLines = 1)
        if (columns || s.ms > 0 && (ranked == null || LocalWide.current)) Txt(if (s.ms > 0) length(s.ms) else "", type.small.copy(color = Ink.mute.copy(alpha = .8f), textAlign = TextAlign.End), if (columns) Modifier.width(56.dp) else Modifier)
        Box(Modifier.pressable(18.dp, onClick = onMore).size(36.dp), Alignment.Center) { Icon(MusicIcons.dots, 18.dp, Ink.mute) }
    }
}

/** Where a song is from: this device, or its source by its name; null where that isn't known, or it is on another device (its sign says so). */
internal fun placeOf(store: Store, s: Song): String? = if (s.source == OWN_SONGS) tr("On device").takeIf { store.ownSongs.isHere(s) } else store.music.names[s.source]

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
private fun QuickPicks(songs: List<Song>, edge: Dp, below: Dp = 26.dp) {
    val p = LocalStore.current.music.player; val type = LocalType.current
    val across = if (LocalWide.current) 4 else 2
    Column(Modifier.padding(horizontal = edge).padding(top = 4.dp, bottom = below), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
fun MusicRow(shelf: MusicShelf, edge: Dp, nav: Nav, /** What each is, under its name where nothing else is said of it. */ kinds: Boolean = true) {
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
            itemsIndexed(shelf.items, key = { i, it -> "c$i" + it.key }) { i, it ->
                if (it.kind == MusicKind.Genre || it.kind == MusicKind.Stations && it.art == null) GenreTile(it.name, i) { nav.push(Screen.MusicOf(it)) }
                else MusicCard(it.name, it.sub ?: it.kind.label.takeIf { kinds }, it.art, if (it.kind == MusicKind.Artist) roundW else w, it.kind == MusicKind.Artist) { nav.push(Screen.MusicOf(it)) }
            }
        }
    }
}

/** The Music tab: where it plays from ([SourceButton]), a search across every source, and the person's own music. A wide screen has the side bar ([MusicRail]). */
@Composable
fun MusicScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val m = store.music
    val wide = LocalWide.current
    val edge = if (store.platform.isTv) 40.dp else if (wide) 28.dp else 20.dp
    val scope = rememberCoroutineScope()
    var sources by remember { mutableStateOf<List<MusicSource>>(emptyList()) }
    LaunchedEffect(store.servers, m.saved.sources) { sources = m.listed() }
    LaunchedEffect(Unit) { m.settle() }
    LaunchedEffect(m.shown) { m.home() }
    LaunchedEffect(Unit) { store.ownSongs.seen() }
    LaunchedEffect(Unit) { m.yours.keep() }
    // Read here, not in the lists: what comes while one is laid out would change it under way.
    val answers = m.search.answers; val once = m.search.once; val all = m.yours.all
    // A television has its pages one after another, not beside a bar.
    val rail = hasRail(); val tv = store.platform.isTv
    val list = rememberLazyListState()
    // On a wide screen, a list the side bar opened: shown beside it, until it is gone (a playlist deleted elsewhere).
    val pane = m.pane?.takeIf { rail }?.let { id -> ownList(id)?.let { id to it } }
    val new = pane?.let { rememberNew(it.first) }.orEmpty()
    LaunchedEffect(m.pane, m.shown) { if (list.firstVisibleItemIndex > 0) list.scrollToItem(0) }
    val search: @Composable (Dp) -> Unit = { edge ->
        Field(m.query, tr("Songs, artists, albums, radio"), Modifier.padding(horizontal = edge).fillMaxWidth(), icon = Icons.search, onClear = { m.query.edit { replace(0, length, "") }; m.clearSearch() }) { scope.launch { m.search() } }
    }
    val paneFirst = remember { FocusRequester() }
    val tab = tabOf(m.pane).takeIf { rail }; val find = remember(tab) { androidx.compose.foundation.text.input.TextFieldState() }
    val yours = if (tab != null) rememberYours(tab, find.text.toString()) else null
    val body: LazyListScope.(Across) -> Unit = { fit ->
        if (answers != null) { if (store.prefs.orders.rowsSearch || m.search.only != null) answered(m.search, answers, edge, nav, store, two = wide) else foundOnce(m.search, answers, once, edge, nav, store, two = wide) }
        else if (tab != null) yoursPane(tab, yours, find, edge, fit, nav, store)
        else if (pane != null) ownListPage(pane.first, pane.second, edge, nav, store, inPane = true, first = paneFirst, new = new)
        else if (m.shown == MusicStore.LIBRARY) yoursFront(all, edge, nav, store, wide, rail)
        else {
            val recent = m.saved.recent
            if (recent.isNotEmpty() && m.shown != RadioBrowser.ID) item(key = "recent") { QuickPicks(recent, edge) }
            val stations = m.saved.liked.filter { it.live }
            if (m.shown == RadioBrowser.ID && stations.isNotEmpty()) item(key = "stations") { Spacer(Modifier.height(14.dp)); MusicRow(MusicShelf(tr("Stations you like"), stations, round = true), edge, nav) }
            val rows = m.rows[m.shown]; val error = m.errors[m.shown]
            if (rows == null && error == null) item { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { Busy() } }
            if (error != null) item {
                Column(Modifier.padding(horizontal = edge, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Txt(error, type.body, maxLines = 4); Button(tr("Try again")) { scope.launch { m.home(again = true) } }
                }
            }
            if (m.old[m.shown] == true) item(key = "old") { FromLastTime(sources.firstOrNull { it.id == m.shown }?.name ?: tr("The source"), m.asking, Modifier.padding(horizontal = edge).padding(top = 10.dp, bottom = 6.dp)) { scope.launch { m.home(again = true) } } }
            // A source with no page of its own (SoundCloud's): what it is for is said, rather than nothing.
            if (rows != null && rows.isEmpty()) item { Txt(tr("This source has no front page. Search for its songs instead."), type.body, Modifier.padding(horizontal = edge, vertical = 20.dp), 4) }
            // YouTube Music gives two rows of one name (two "New Year's Eve"): told apart by which of them it is, as two of one key close the app.
            val times = HashMap<String, Int>()
            rows?.forEach { r -> val n = times[r.name] ?: 0; times[r.name] = n + 1; item(key = m.shown + "|$n|" + r.name) { MusicRow(r, edge, nav) } }
        }
    }
    if (rail) {
        Row(Modifier.fillMaxSize().ground()) {
            MusicRail(sources, nav, Modifier.width(MUSIC_SIDE).fillMaxHeight())
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().then(if (pane != null) Modifier.coverLight(pane.second.name, pane.second.art, .5f) else Modifier)) {
                val fit = tilesIn(maxWidth, edge); val moving = m.arranging
                if (pane != null && moving?.first == pane.first && answers == null) ArrangeSongs(pane.first, pane.second.name, pane.second.songs, moving.second, edge, inPane = true) { m.arranging = null }
                else if (m.pane == STATS_PANE && answers == null && statsHere(store)) StatsPage(nav, pane = true)
                else LazyColumn(Modifier.fillMaxSize().scrollBar(list), list, contentPadding = PaddingValues(bottom = 190.dp)) {
                    if (tab == null || answers != null) item { Box(Modifier.clearOfTop().padding(top = 22.dp, bottom = 6.dp)) { search(edge) } } else item { Spacer(Modifier.clearOfTop()) }
                    body(fit)
                }
            }
        }
        return
    }
    val (pulls, pullMark) = rememberPull(m.asking) { scope.launch { m.home(again = true) } }
    BoxWithConstraints(Modifier.fillMaxSize().ground().then(if (m.shown != MusicStore.LIBRARY && answers == null) pulls else Modifier)) { val fit = tilesIn(maxWidth, edge); LazyColumn(Modifier.fillMaxSize().scrollBar(list), list, contentPadding = PaddingValues(bottom = 190.dp)) {
        item {
            Row(Modifier.fillMaxWidth().clearOfTop().padding(start = edge, end = edge, top = 28.dp, bottom = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Txt(tr("Music"), type.hero.copy(fontSize = 34.sp, lineHeight = 38.sp), if (tv) Modifier else Modifier.weight(1f), maxLines = 1)
                // A television's search and sources in one line with its name, all a press apart.
                if (tv) { Box(Modifier.weight(1f)) { search(0.dp) }; SourceButton(sources, nav, Modifier.widthIn(max = 260.dp)); if (statsHere(store)) Button(tr("Statistics"), MusicIcons.chart) { openStats(nav, store) }; if (m.player.now != null) Tap(MusicIcons.note, on = true) { m.player.open = true } }
                else { if (statsHere(store)) Tap(MusicIcons.chart, said = tr("Statistics"), tint = Ink.ivory) { openStats(nav, store) }; SourceButton(sources, nav, Modifier.widthIn(max = 230.dp)) }
            }
        }
        // Streamlah TV: the category, as at Home's top; the way back to films from here too.
        if (Lite.on && store.prefs.orders.homeKinds) store.prefs.mediaPill().let { kinds -> if (kinds.size > 1) item(key = "kinds") {
            Box(Modifier.fillMaxWidth().padding(horizontal = edge), Alignment.CenterEnd) { SlidingChoice(kinds.map { it.label }, kinds.indexOf(store.prefs.mediaNow).coerceAtLeast(0), height = 40.dp, ground = Ink.raised.compositeOver(Ink.base)) { i -> store.useMedia(kinds[i]) } }
        } }
        if (!tv) item { search(edge) }
        if (answers == null && m.shown != MusicStore.LIBRARY) item(key = "under") { Spacer(Modifier.height(14.dp)) }
        body(fit)
    }; pullMark() }
}

internal fun LazyListScope.heading(text: String, edge: Dp) = item(key = "h:$text") { Txt(text, LocalType.current.row.copy(fontSize = 19.sp), Modifier.padding(start = edge, end = edge, top = 24.dp, bottom = 8.dp)) }

/** A heading with something to do at its end ("See all"). */
@Composable
internal fun HeadingWith(text: String, edge: Dp, more: String, onMore: () -> Unit) =
    Row(Modifier.fillMaxWidth().padding(start = edge, end = (edge - 8.dp).coerceAtLeast(0.dp), top = 24.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(text, LocalType.current.row.copy(fontSize = 19.sp), Modifier.weight(1f))
        Txt(more, LocalType.current.small.copy(color = Ink.mute), Modifier.pressable(10.dp, onClick = onMore).padding(horizontal = 8.dp, vertical = 6.dp))
    }

/** The last song played, large, to play on from (its cover's colour behind it). */
@Composable
internal fun PickUp(songs: List<Song>, edge: Dp, modifier: Modifier = Modifier) {
    val p = LocalStore.current.music.player; val type = LocalType.current
    val s = songs.firstOrNull() ?: return
    val tint = rememberCoverColour(s.art).value.let { if (it == Ink.base) Ink.raised else it }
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
internal fun Tile(name: String, sub: String?, w: Dp, round: Boolean = false, onLong: (() -> Unit)? = null, cover: @Composable (Dp) -> Unit, onClick: () -> Unit) {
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
internal fun ListCover(id: String?, size: Dp, radius: Dp = 12.dp) {
    val shape = RoundedCornerShape(radius)
    when (id) {
        LIKED -> Box(Modifier.size(size).background(Brush.linearGradient(listOf(Ink.pandan, androidx.compose.ui.graphics.lerp(Ink.pandan, Color.Black, .45f))), shape), Alignment.Center) { Icon(MusicIcons.heart, size * .3f, Ink.on) }
        MUSIC_RECENT, DOWNLOADED, ON_DEVICE -> Box(Modifier.size(size).background(if (Ink.light) Ink.line else Ink.raised, shape), Alignment.Center) { Icon(if (id == MUSIC_RECENT) Icons.clock else if (id == ON_DEVICE) Icons.folder else Icons.download, size * .32f, Ink.pandan) }
        // A playlist to make.
        else -> Box(Modifier.size(size).border(1.5.dp, Ink.mute.copy(alpha = .45f), shape), Alignment.Center) { Icon(Icons.plus, size * .26f, Ink.mute) }
    }
}

/** How many squares are across a page, and how wide each is. */
@Immutable internal class Across(val across: Int, val width: Dp)
private val TileGap = 16.dp
/** As many across as fit in [width] (two on a phone). */
internal fun tilesIn(width: Dp, edge: Dp): Across {
    val room = width - edge * 2
    val across = maxOf(2, ((room + TileGap) / (150.dp + TileGap)).toInt())
    return Across(across, (room - TileGap * (across - 1)) / across)
}
/** A grid of squares, each line of it an item of the page: hundreds of albums are drawn as they come into sight. */
internal fun LazyListScope.grid(key: String, count: Int, edge: Dp, fit: Across, cell: @Composable (Int, Dp) -> Unit) = items((count + fit.across - 1) / fit.across, key = { "$key $it" }, contentType = { "tiles" }) { line ->
    Row(Modifier.padding(horizontal = edge).padding(bottom = 18.dp), Arrangement.spacedBy(TileGap)) { for (i in line * fit.across until minOf(count, (line + 1) * fit.across)) cell(i, fit.width) }
}

/** Above a source's page kept from last time, as it can't be reached now: said, with the way to ask it again. */
@Composable
private fun FromLastTime(name: String, asking: Boolean, modifier: Modifier = Modifier, again: () -> Unit) {
    val type = LocalType.current
    Row(modifier.fillMaxWidth().background(if (Ink.light) Ink.line else Ink.raised, RoundedCornerShape(16.dp)).padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Txt(tr("{1} can't be reached", name), type.label, maxLines = 2); Txt(tr("This is how it was last time"), type.small, maxLines = 2) }
        if (asking) Busy(Modifier.width(40.dp)) else HeadPill(Icons.refresh, tr("Try again"), onClick = again)
    }
}

/** Liked songs, the playlists, the albums and playlists of sources that were saved, and a new one, as squares. */
internal fun LazyListScope.playlistTiles(key: String, edge: Dp, fit: Across, nav: Nav, store: Store, wide: Boolean) {
    val m = store.music; val lists = m.saved.listsShown; val kept = m.saved.kept; val pinned = m.saved.pinned
    grid(key, lists.size + kept.size + 2, edge, fit) { i, w ->
        when (i) {
            0 -> Tile(tr("Liked songs"), counted(m.saved.liked.size, "track"), w, cover = { ListCover(LIKED, it) }) { if (wide) m.pane = LIKED else nav.push(Screen.OwnMusic(LIKED)) }
            lists.size + kept.size + 1 -> Tile(tr("New playlist"), null, w, cover = { ListCover(null, it) }) { nav.naming = Naming(playlist = true) }
            in lists.size + 1..lists.size + kept.size -> kept[i - lists.size - 1].let { a -> Tile(a.name, listOfNotNull(a.kind.label, a.sub).joinToString(" · "), w, cover = { Art(a.name, a.art, it, radius = 12.dp) }) { nav.push(Screen.MusicOf(a)) } }
            else -> lists[i - 1].let { l -> Tile(l.name, listSaid(store, l), w, cover = { Box { Covers(l.name, l.songs, it); if (l.id in pinned) PinMark(Modifier.align(Alignment.TopEnd)); m.shared.of(l.id)?.let { x -> SharedFaces(x, 24.dp, Modifier.align(Alignment.BottomStart).padding(8.dp)) } } }) { if (wide) m.pane = l.id else nav.push(Screen.OwnMusic(l.id)) } }
        }
    }
}

/** Songs as one line of covers; held, what can be done with one. [recent]: Played lately's, which can be taken out of it. */
@Composable
internal fun RecentRow(songs: List<Song>, edge: Dp, nav: Nav, recent: Boolean) {
    val store = LocalStore.current; val m = store.music; val w = if (LocalWide.current) 150.dp else 112.dp
    LazyRow(contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        itemsIndexed(songs.take(20), key = { i, s -> "pr$i" + s.key }) { i, s ->
            Tile(s.title, s.artist, w, onLong = { songSheet(store, nav, s, recent = recent) }, cover = { Art(s.title, s.art, it, radius = 12.dp) }) { m.player.play(songs, i) }
        }
    }
}

/** How wide Music's side list is. */
internal val MUSIC_SIDE = 250.dp

/** On a wide screen, beside Music: the person's own lists, the artists they follow, and the sources, each a line to open. */
@Composable
private fun MusicRail(sources: List<MusicSource>, nav: Nav, modifier: Modifier) {
    val store = LocalStore.current; val m = store.music; val type = LocalType.current; val saved = m.saved
    val kept = downloadedSongs(store).size
    fun open(pane: String?, shown: String? = null) {
        m.pane = pane; if (shown != null) m.shown = shown
        if (m.search.answers != null) { m.query.edit { replace(0, length, "") }; m.clearSearch() }
    }
    val own = m.pane
    // Lazily: a person with hundreds of playlists and artists has as many lines here.
    val list = rememberLazyListState()
    LazyColumn(modifier.background(Color.Black.copy(alpha = if (Ink.light) .04f else .22f)).scrollBar(list), list, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 22.dp, bottom = 120.dp)) {
        item(key = "top") { Row(Modifier.clearOfTop().padding(start = 10.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(tr("Music"), type.hero.copy(fontSize = 28.sp, lineHeight = 32.sp), Modifier.weight(1f))
            Tap(Icons.people, on = m.together.active, said = tr("Listen together")) { nav.together = true }
            if (m.player.now != null) Tap(MusicIcons.note, on = true) { m.player.open = true }
        } }
        item(key = "yours") { RailLine(tr("Your music"), own == null && m.shown == MusicStore.LIBRARY, icon = MusicIcons.home) { open(null, MusicStore.LIBRARY) } }
        for (t in listOf(YoursTab.Songs, YoursTab.Albums, YoursTab.Artists)) item(key = TAB_PANE + t.name) { RailLine(t.label, own == TAB_PANE + t.name, icon = iconOf(t)) { open(TAB_PANE + t.name) } }
        if (kept > 0) item(key = DOWNLOADED) { RailLine(tr("Downloaded"), own == DOWNLOADED, count = kept, icon = Icons.download) { open(DOWNLOADED) } }
        if (store.ownSongs.songs.isNotEmpty()) item(key = ON_DEVICE) { RailLine(tr("On device"), own == ON_DEVICE, count = store.ownSongs.songs.size, icon = Icons.folder) { open(ON_DEVICE) } }
        items(store.ownSongs.elsewhere, key = { "of " + it.device }) { x -> RailLine(tr("On {1}", store.nearby.nameOf(x.device)), own == OF_DEVICE + x.device, count = x.songs.size, icon = Icons.phone) { open(OF_DEVICE + x.device) } }
        if (saved.recent.isNotEmpty()) item(key = MUSIC_RECENT) { RailLine(tr("Played lately"), own == MUSIC_RECENT, icon = Icons.clock) { open(MUSIC_RECENT) } }
        item(key = LIKED) { RailLine(tr("Liked songs"), own == LIKED, count = saved.liked.size, cover = { ListCover(LIKED, 28.dp, 6.dp) }) { open(LIKED) } }
        if (statsHere(store)) item(key = STATS_PANE) { RailLine(tr("Statistics"), own == STATS_PANE, icon = MusicIcons.chart) { open(STATS_PANE) } }
        item(key = "h lists") { RailHead(tr("Playlists")) { Box(Modifier.pressable(14.dp) { nav.naming = Naming(playlist = true) }.size(28.dp).semantics { contentDescription = tr("New playlist") }, Alignment.Center) { Icon(Icons.plus, 16.dp, Ink.pandan) } } }
        itemsIndexed(saved.listsShown, key = { i, l -> "l$i " + l.id }) { _, l -> RailLine(l.name, own == l.id, count = l.songs.size, faces = m.shared.of(l.id), new = m.shared.fresh(l.id).size, cover = { if (store.light) Art(l.name, l.songs.firstOrNull { it.art != null }?.art, 28.dp, radius = 6.dp) else Covers(l.name, l.songs, 28.dp, 6.dp) }) { open(l.id) } }
        itemsIndexed(saved.kept, key = { i, a -> "k$i " + a.key }) { _, a -> RailLine(a.name, false, cover = { Art(a.name, a.art, 28.dp, radius = 6.dp) }) { nav.push(Screen.MusicOf(a)) } }
        // With all of them hidden too: the way to have one back.
        if (sources.isNotEmpty() || saved.sources.hidden.isNotEmpty()) {
            item(key = "h sources") { RailHead(tr("Sources")) { Box(Modifier.pressable(14.dp) { openSources(nav, edit = true) }.size(28.dp).semantics { contentDescription = tr("Your sources") }, Alignment.Center) { Icon(Icons.options, 15.dp, Ink.pandan) } } }
            items(sources, key = { "s " + it.id }) { s -> RailLine(s.name, own == null && m.shown == s.id, icon = signOf(s.id)) { open(null, s.id) } }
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
private fun RailLine(name: String, on: Boolean, count: Int? = null, icon: ImageVector? = null, /** Shared: who is in it. */ faces: SharedList? = null, /** Songs others put in since it was last looked at, in place of how many it holds. */ new: Int = 0, cover: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val type = LocalType.current
    Row(Modifier.fillMaxWidth().pressable(9.dp, onClick = onClick).background(if (on) Ink.pandan.copy(alpha = .14f) else Color.Transparent, RoundedCornerShape(9.dp)).padding(horizontal = 10.dp, vertical = 7.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Box(Modifier.size(28.dp), Alignment.Center) { if (cover != null) cover() else if (icon != null) Icon(icon, 17.dp, if (on) Ink.pandan else Ink.mute) }
        Txt(name, type.label.copy(fontSize = 14.sp, color = if (on) Ink.pandan else Ink.ivory), Modifier.weight(1f))
        faces?.let { SharedFaces(it, 18.dp, most = 2) }
        if (new > 0) Txt(tr("{1} new", new), type.small.copy(color = Ink.pandan, fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold))
        else if (count != null && count > 0) Txt("$count", type.small.copy(color = Ink.mute, fontSize = 11.sp))
    }
}

/** Liked songs, as a playlist of the person's own. */
const val LIKED = "liked"
/** Played lately, as a list of the person's own. */
const val MUSIC_RECENT = "recent"
/** The songs downloaded, as a list of the person's own. */
const val DOWNLOADED = "downloaded"

/** The artists of what was played lately, a page of their own. */
const val ARTISTS_LATELY = "recent artists"

/** Whether a list's id is a playlist's the person made, and not one of the app's own. */
private fun isPlaylist(id: String) = id != LIKED && id != ARTISTS_LATELY && id != MUSIC_RECENT && id != DOWNLOADED && id != ON_DEVICE && !id.startsWith(OF_DEVICE) && !ofGroup(id)
/** An album's or artist's songs that are the person's ([YourSongs]). */
private fun ofGroup(id: String) = id.startsWith(OF_ALBUM) || id.startsWith(OF_ARTIST)

/** The songs downloaded whole, here. */
fun downloadedSongs(store: Store) = store.downloads.songsHere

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
        ON_DEVICE -> of(tr("On device"), "", store.ownSongs.songs)
        else -> if (id.startsWith(OF_ALBUM) || id.startsWith(OF_ARTIST)) m.yours.all?.group(id)?.let { g -> MusicListShown(g.name, if (id.startsWith(OF_ALBUM)) tr("Album") else tr("Artist"), g.songs, g.art) } else if (id.startsWith(OF_DEVICE)) store.ownSongs.elsewhere.firstOrNull { it.device == id.removePrefix(OF_DEVICE) }?.let { of(tr("On {1}", store.nearby.nameOf(it.device)), "", it.songs) } else m.saved.lists.firstOrNull { it.id == id }?.let { of(it.name, tr("Playlist"), it.songs) }
    }
}

/** An album, artist, playlist, genre or list of stations: its picture, what can be done with it all, and its songs. */
@Composable
fun MusicPageScreen(screen: Screen.MusicOf, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val m = store.music; val wide = LocalWide.current; val tv = store.platform.isTv
    val item = screen.item; val edge = if (wide) 28.dp else 20.dp
    val scope = rememberCoroutineScope()
    LaunchedEffect(item.key) { if (!screen.asked) m.open(screen) }
    val page = screen.page; val shown = page?.item ?: item
    val songs = remember(page) { page?.tracks.orEmpty() }
    val kind = item.kind; val artist = kind == MusicKind.Artist; val tile = kind == MusicKind.Genre || kind == MusicKind.Stations
    val list = rememberLazyListState(); val first = remember { FocusRequester() }
    val bar = remember(list, shown.name) { NameBar(shown.name, list) }
    val on = m.saved.follows(shown.copy(kind = kind))
    val save = { m.follow(shown.copy(kind = kind, id = item.id)); if (!artist && !on) store.notice = tr("Saved to Your music") }
    LaunchedEffect(page != null, page?.tracks?.isNotEmpty()) { if (artist && page != null) m.artists.look(screen) }
    val more = screen.more.takeIf { artist }; val queue = remember(songs, more) { artistQueue(songs, more) }
    val play = { m.player.play(queue, 0, from = shown) }
    val offline by remember(songs) { derivedStateOf { songs.count(store::playsOffline) } }
    val getting = downloadDo(songs, nav)
    val head = @Composable {
        val sub = remember(page, Lang.code) { listOfNotNull(shown.sub, page?.year?.toString(), counted(songs.size, "song").takeIf { page != null && !artist && kind != MusicKind.Stations }, lasting(songs).takeIf { !artist && !tile }).joinToString(" · ") }
        MusicHead(HeadSaid(kind.label, shown.name, sub, page?.about, if (artist) 0 else offline, songs.size, page?.banner?.takeIf { !artist } ?: shown.art, fills = !tile), edge, play,
            if (kind != MusicKind.Stations && queue.size > 1) ({ m.player.play(queue, 0, shuffle = true, from = shown) }) else null,
            listOfNotNull(
                if (artist) HeadDo(if (on) tr("Following") else tr("Follow"), if (on) Icons.check else Icons.plus, on, save) else if (!tile) HeadDo(if (on) tr("Saved") else tr("Save"), if (on) MusicIcons.heart else MusicIcons.heartLine, on, save) else null,
                if (!artist && kind != MusicKind.Stations && songs.isNotEmpty()) HeadDo(tr("Add to a playlist"), Icons.plus) { addToSheet(store, nav, songs, shown.name, shown.art ?: page?.banner) } else null,
                getting,
                if (songs.isNotEmpty() && kind != MusicKind.Stations) HeadDo(tr("Add to queue"), MusicIcons.queue) { m.player.add(songs); store.notice = tr("Added to the queue") } else null,
                // The popular ones its source sends, those not among the five shown too; Follow has the plus.
                if (artist && songs.size > 1) HeadDo(tr("Add all to a playlist"), MusicIcons.queuePlus) { addToSheet(store, nav, songs, shown.name, shown.art ?: page?.banner, tr("{1} popular songs", songs.size)) } else null,
            ), first, bar, side = tv, canPlay = songs.isNotEmpty()) { size ->
            if (tile) Box(Modifier.size(size).background(tileColours[(item.name.hashCode() and 0x7fffffff) % tileColours.size], RoundedCornerShape(14.dp)), Alignment.Center) { Icon(if (kind == MusicKind.Stations) MusicIcons.radio else MusicIcons.note, size * .3f, Color.White.copy(alpha = .8f)) }
            else Art(shown.name, page?.banner?.takeIf { !artist } ?: shown.art, size, round = artist, radius = 14.dp)
        }
    }
    val rest: LazyListScope.() -> Unit = {
        if (page == null && screen.error == null) item { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { Busy() } }
        screen.error?.let { e -> item { Column(Modifier.padding(edge), verticalArrangement = Arrangement.spacedBy(12.dp)) { Txt(e, type.body, maxLines = 4); Button(tr("Try again")) { scope.launch { m.open(screen) } } } } }
        if (screen.old) item(key = "old") { var asking by remember { mutableStateOf(false) }; FromLastTime(m.names[item.source] ?: tr("The source"), asking, Modifier.padding(horizontal = edge, vertical = 8.dp)) { scope.launch { asking = true; try { m.open(screen) } finally { asking = false } } } }
        if (artist && songs.isNotEmpty()) heading(tr("Popular"), edge)
        val numbered = kind == MusicKind.Album
        if (wide && !tv && !artist && kind != MusicKind.Stations && songs.isNotEmpty()) item(key = "columns") { SongColumns(edge, album = !numbered) }
        itemsIndexed(if (artist) songs.take(5) else songs, key = { i, s -> "s$i" + s.key }, contentType = { _, _ -> "song" }) { i, s -> SongLine(s, if (numbered) i + 1 else null, Modifier.padding(horizontal = edge), { songSheet(store, nav, s) }, index = if (artist || wide && !tv && !numbered && kind != MusicKind.Stations) i + 1 else null, ranked = if (artist) PlayedLine(more?.plays?.get(s.key), more?.plays?.isNotEmpty() == true, words = true) else null, onAdd = { addToSheet(store, nav, listOf(s)) }) { m.player.play(songs, i, from = shown) } }
        if (artist && queue.size > 5) item(key = "all songs") { Box(Modifier.fillMaxWidth().padding(horizontal = edge, vertical = 12.dp), if (wide) Alignment.CenterStart else Alignment.Center) { HeadPill(MusicIcons.queue, tr("See all songs")) { nav.push(Screen.ArtistSongs(screen)) } } }
        if (page != null && page.albums.isNotEmpty()) item { Box(Modifier.padding(top = 16.dp)) { MusicRow(MusicShelf(tr("Albums"), items = page.albums), edge, nav) } }
        if (page != null && page.playlists.isNotEmpty()) item { MusicRow(MusicShelf(tr("Playlists"), items = page.playlists), edge, nav) }
        if (more != null && more.alike.isNotEmpty()) item(key = "alike") { Box(if (page?.albums.isNullOrEmpty() && page?.playlists.isNullOrEmpty()) Modifier.padding(top = 16.dp) else Modifier) { MusicRow(MusicShelf(tr("Fans also like"), items = more.alike), edge, nav, kinds = false) } }
    }
    LaunchedEffect(songs.isNotEmpty()) { if (tv && songs.isNotEmpty() && !screen.begun) { screen.begun = true; first.take() } }
    Box(Modifier.fillMaxSize().coverLight(shown.name, shown.art ?: page?.banner, .5f)) { MusicPageBody(nav, list, bar, first, play.takeIf { songs.isNotEmpty() }, head, rest = rest) }
}

/** A page of songs under its head, its name and Play kept in the bar once the head has gone up; on a television the head stays beside them. */
@Composable
private fun BoxScope.MusicPageBody(nav: Nav, list: androidx.compose.foundation.lazy.LazyListState, bar: NameBar, first: FocusRequester, play: (() -> Unit)?, head: @Composable () -> Unit, /** The head over the songs on a television too: a playlist's, whose covers are along its top. */ over: Boolean = false, rest: LazyListScope.() -> Unit) {
    if (LocalStore.current.platform.isTv && !over) return MusicSides(head) { m -> LazyColumn(m.scrollBar(list), list, contentPadding = PaddingValues(top = 10.dp, bottom = 190.dp, end = 20.dp), content = rest) }
    LazyColumn(Modifier.fillMaxSize().underBar(bar).scrollBar(list), list, contentPadding = PaddingValues(bottom = 190.dp)) { item(key = "head") { head() }; rest() }
    if (!LocalStore.current.platform.isTv) BackBar(nav, list, bar, start = first) { m -> if (play != null) BarArrives(bar.shown, m) { PlayDisc(40.dp, onClick = play) } }
}

/** One of the person's own lists, as a page of its own: a playlist, Liked songs, Played lately or Downloaded. */
@Composable
fun OwnMusicScreen(screen: Screen.OwnMusic, nav: Nav) {
    if (screen.id == ARTISTS_LATELY) return ArtistsLately(nav)
    val store = LocalStore.current; val m = store.music; val tv = store.platform.isTv; val edge = if (tv && (isPlaylist(screen.id) || screen.id == LIKED)) 40.dp else if (LocalWide.current) 28.dp else 20.dp
    LaunchedEffect(Unit) { if (ofGroup(screen.id)) m.yours.keep() }
    // Its songs are still being gathered: not gone.
    if (ofGroup(screen.id) && m.yours.all == null) return Box(Modifier.fillMaxSize().ground(), Alignment.Center) { Busy() }
    val shown = ownList(screen.id)
    if (shown == null) { LaunchedEffect(Unit) { nav.leave(screen) }; return }
    LaunchedEffect(Unit) { m.listed() }
    val moving = m.arranging
    if (moving?.first == screen.id) return Box(Modifier.fillMaxSize().ground()) { ArrangeSongs(screen.id, shown.name, shown.songs, moving.second, edge, inPane = false) { m.arranging = null } }
    val new = rememberNew(screen.id)
    val list = rememberLazyListState(); val first = remember { FocusRequester() }
    val bar = remember(list, shown.name) { NameBar(shown.name, list) }
    LaunchedEffect(shown.songs.isNotEmpty()) { if (tv && shown.songs.isNotEmpty() && !screen.begun) { screen.begun = true; first.take() } }
    Box(Modifier.fillMaxSize().coverLight(shown.name, shown.art, .5f)) {
        MusicPageBody(nav, list, bar, first, ({ m.player.play(shown.songs, 0) }).takeIf { shown.songs.isNotEmpty() }, { OwnHead(screen.id, shown, edge, nav, false, first, bar) }, over = isPlaylist(screen.id) || screen.id == LIKED) { ownSongLines(screen.id, shown, edge, nav, store, inPane = false, new = new) }
    }
}

/** A list's head and songs beside the side bar, its songs as a table. */
private fun LazyListScope.ownListPage(id: String, shown: MusicListShown, edge: Dp, nav: Nav, store: Store, inPane: Boolean, first: FocusRequester, new: Set<String>) {
    item(key = "head $id") { OwnHead(id, shown, edge, nav, inPane, first, null) }
    ownSongLines(id, shown, edge, nav, store, inPane, new)
}
private fun LazyListScope.ownSongLines(id: String, shown: MusicListShown, edge: Dp, nav: Nav, store: Store, inPane: Boolean, /** Songs others put in a shared one, by key, marked. */ new: Set<String>) {
    val m = store.music; val songs = shown.songs
    val group = if (id.startsWith(OF_ARTIST)) m.yours.all?.let { g -> g.group(id)?.let(g::albumsBy) }.orEmpty() else emptyList()
    if (group.isNotEmpty()) { heading(tr("Albums"), edge); item(key = "by them") { LazyRow(contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(14.dp)) { itemsIndexed(group, key = { _, g -> g.id }) { _, g -> GroupTile(g, if (LocalWide.current) 150.dp else 124.dp, nav) } } }; heading(tr("Songs"), edge) }
    if (songs.isEmpty() && (id == LIKED || id.startsWith("pl"))) item { Txt(if (id == LIKED) tr("Songs you like show here. Hold a song, or press its heart, to like it.") else tr("Press Add songs, or hold a song anywhere in Music and add it to this playlist."), LocalType.current.body.copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth().padding(edge), maxLines = 4) }
    val own = isPlaylist(id)
    if (songs.isNotEmpty()) item(key = "columns $id") { if (LocalWide.current && !store.platform.isTv) SongColumns(edge, album = true) }
    val shared = m.shared.of(id); if (shared != null) item(key = "lacking $id") { LackingCard(shared, Modifier.padding(horizontal = edge).padding(top = 10.dp, bottom = 6.dp)) }
    itemsIndexed(songs, key = { i, s -> "$id $i" + s.key }, contentType = { _, _ -> "song" }) { i, s ->
        SongLine(s, null, Modifier.padding(horizontal = edge), { songSheet(store, nav, s, if (own) id to i else null, recent = id == MUSIC_RECENT) }, index = if (inPane || LocalWide.current && !store.platform.isTv) i + 1 else null, where = id != ON_DEVICE && !id.startsWith(OF_DEVICE), onAdd = { addToSheet(store, nav, listOf(s)) }, end = shared?.let { l -> { AddedBy(l, s, s.key in new) } }) { m.player.play(songs, i) }
    }
}

/** A pill of a page's head: its sign and its words, outlined. */
@Composable
internal fun HeadPill(icon: ImageVector, words: String, lit: Boolean = false, /** Behind it, where it lies over pictures. */ ground: Color = Color.Transparent, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(18.dp)
    Row(modifier.pressable(18.dp, onClick = onClick).background(ground, shape).border(1.dp, nowInk.copy(alpha = .35f), shape).height(36.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        Icon(icon, 16.dp, if (lit) nowLit else nowInk)
        Txt(words, type.label.copy(fontSize = 13.sp, color = if (lit) nowLit else nowInk), maxLines = 1)
    }
}

/**
 * Download all of [songs], for a head: those here counted while the rest come, and pressed it stops them; Downloaded once all are here. For
 * one of the person's own lists ([keep]: a playlist's id, or Liked songs), asked once whether what is put in it later downloads too, on
 * every device. Null where none of them can be.
 */
@Composable
private fun downloadDo(songs: List<Song>, nav: Nav, keep: String? = null): HeadDo? {
    val store = LocalStore.current; val m = store.music
    val able = remember(songs) { songs.filter { it.keepable && !it.live } }
    if (able.isEmpty()) return null
    // How many are here, and coming: told when one of them changes, not at every piece that comes.
    val (here, going) = remember(able) { derivedStateOf { var a = 0; var b = 0; for (s in able) when (store.downloads.song(s)?.state) { Saved2.Done -> a++; Saved2.Running, Saved2.Waiting, Saved2.Paused -> b++; else -> {} }; a to b } }.value
    return when {
        going > 0 -> HeadDo(tr("{1} of {2} · Stop", here, able.size), Icons.download, lit = true) { store.downloads.remove(able.mapNotNull { s -> store.downloads.song(s)?.takeIf { it.state != Saved2.Done }?.id }) }
        here == able.size -> HeadDo(tr("Downloaded"), Icons.check, lit = true) {}
        else -> HeadDo(if (here > 0) tr("Download {1} more", able.size - here) else tr("Download"), Icons.download) {
            m.downloadAll(able)
            if (keep != null && !m.keptDownloaded(keep)) nav.sheet = Sheet(tr("Keep it downloaded?"), tr("A song put in it later downloads too, on each of your devices"),
                listOf(tr("Only now") to {}, tr("Keep it downloaded") to { m.keepDownloaded(keep, true) }))
        }
    }
}

/** A list's head: its cover, name and count, and what can be done with it all. */
@Composable
private fun OwnHead(id: String, shown: MusicListShown, edge: Dp, nav: Nav, inPane: Boolean, first: FocusRequester, bar: NameBar?) {
    val store = LocalStore.current; val m = store.music; val songs = shown.songs
    val own = isPlaylist(id); val keeps = own || id == LIKED
    val shared = if (own) m.shared.of(id) else null; val mayArrange = own && m.shared.mayArrange(id)
    val renaming = rememberTextFieldState(shown.name)
    var editing by remember(id) { mutableStateOf(false) }
    fun gone() { if (inPane) m.pane = null else nav.pop() }
    val offline by remember(songs) { derivedStateOf { songs.count(store::playsOffline) } }
    val year = if (id.startsWith(OF_ALBUM)) m.yours.all?.group(id)?.year else null
    val sub = remember(songs, year, Lang.code, shared?.people) { listOfNotNull(year?.toString(), counted(songs.size, "song"), lasting(songs), shared?.let { tr("{1} people", it.here.size) }?.takeIf { shared.here.size > 1 }).joinToString(" · ") }
    val cover: @Composable (Dp) -> Unit = { size -> if (keeps && (own || shown.art != null)) { if (store.light || id == LIKED) Art(shown.name, shown.art, size, radius = 14.dp) else Covers(shown.name, songs, size, 14.dp) } else if (ofGroup(id)) Art(shown.name, shown.art, size, round = id.startsWith(OF_ARTIST), radius = 14.dp) else ListCover(if (id.startsWith(OF_DEVICE)) ON_DEVICE else id, size, 14.dp) }
    // A playlist's covers at a slant over its top; one of them where they are few, or graphics are light.
    val wall = remember(songs, store.light) { if (keeps && !store.light) wallOf(songs) else emptyList() }
    fun more() {
        nav.sheet = menuOf(shown.name, sub, listOfNotNull(
            Doing(tr("Play"), Icons.play) { m.player.play(songs, 0) }.takeIf { songs.isNotEmpty() },
            Doing(tr("Play next"), Icons.next) { m.player.playNext(songs); store.notice = tr("Plays next") }.takeIf { songs.isNotEmpty() },
            Doing(tr("Add to queue"), MusicIcons.queue) { m.player.add(songs); store.notice = tr("Added to the queue") }.takeIf { songs.isNotEmpty() },
            Doing(tr("Keep it downloaded"), Icons.download, 2, note = tr("A song put in it later downloads too, on each of your devices"), value = if (m.keptDownloaded(id)) tr("On") else tr("Off")) { m.keepDownloaded(id, !m.keptDownloaded(id)) },
            if (shared != null && mayArrange && songs.size > 1) Doing(tr("Arrange"), MusicIcons.sort, 2) { m.arranging = id to null } else null,
            if (own && store.space == null) Doing(if (shared != null) tr("People") else tr("Fill it with friends"), MusicIcons.person, 2, note = if (shared == null) tr("They add songs to it too") else null) { nav.peopleOf = id } else null,
            if (keeps && store.space == null && songs.isNotEmpty()) Doing(tr("Send a copy"), Icons.share, 2, note = tr("By link, to anyone: they have it as it is now")) { shareCopy(store, nav, shown.name, songs) } else null,
            if (mayArrange) Doing(tr("Rename"), Icons.edit, 2) { renaming.edit { replace(0, length, shown.name) }; editing = true } else null,
            if (shared != null) Doing(if (shared.owner == m.shared.me) tr("Stop sharing") else tr("Leave the playlist"), Icons.close, danger = true) { leaveSheet(store, nav, shared, ::gone) }
            else if (own) Doing(tr("Delete"), Icons.bin, danger = true) { nav.sheet = Sheet(tr("Delete {1}?", shown.name), null, listOf(tr("Keep it") to {}, tr("Delete") to { m.deleteList(id); gone() })) } else null,
        ), main = songs.isNotEmpty()) { cover(56.dp) }
    }
    val missing = if (id == DOWNLOADED) m.missing() else emptyList()
    val getting = if (id != DOWNLOADED && id != MUSIC_RECENT) downloadDo(songs, nav, keep = id.takeIf { it == LIKED || it.startsWith("pl") }) else null
    // Another device's: those not here yet, fetched over the person's own Wi-Fi.
    val fetch = if (id.startsWith(OF_DEVICE)) store.ownSongs.let { o ->
        val rest = remember(songs, o.sorted) { songs.filter { !o.isHere(it) } }
        o.getting?.let { (i, n) -> HeadDo(tr("{1} of {2} · Stop", i, n), Icons.download, lit = true) { o.stopGetting() } }
            ?: if (rest.isNotEmpty()) HeadDo(tr("Get all {1}", rest.size), Icons.download) { o.getAll(rest) } else HeadDo(tr("All on this device"), Icons.check, lit = true) {}
    } else null
    val group = if (ofGroup(id)) m.yours.all?.group(id) else null
    val dos = listOfNotNull(
        if (own) HeadDo(tr("Add songs"), Icons.plus) { nav.push(Screen.AddSongs(id)) } else null,
        if (group != null) HeadDo(tr("Add to a playlist"), Icons.plus) { addToSheet(store, nav, songs, shown.name, shown.art) } else null,
        // Its faces say it is shared: who is in it, a press away. On a phone Arrange is then in More.
        if (shared != null) HeadDo(tr("People"), MusicIcons.person, lit = true) { nav.peopleOf = id } else null,
        if (mayArrange && songs.size > 1 && (shared == null || LocalWide.current)) HeadDo(tr("Arrange"), MusicIcons.sort) { m.arranging = id to null } else null,
        getting, fetch,
        // Downloaded: what the person's other devices have of theirs (kept from the Browser there, in a list kept downloaded) and this one doesn't.
        if (missing.isNotEmpty()) HeadDo(tr("Get the rest ({1})", missing.size), Icons.download) { m.downloadAll(missing) } else null,
        if (id == ON_DEVICE) HeadDo(tr("Manage"), Icons.options) { nav.push(Screen.FoundMusic()) } else null,
        // Add songs, Arrange, Download and More are a phone's width: a playlist's queue is in More.
        if (songs.isNotEmpty() && (!own || LocalWide.current)) HeadDo(tr("Add to queue"), MusicIcons.queue) { m.player.add(songs); store.notice = tr("Added to the queue") } else null,
        // All there is by them at the source, not the person's alone.
        group?.let { g -> g.item ?: songs.firstOrNull { it.artistId != null && id.startsWith(OF_ARTIST) }?.let { s -> MusicItem(MusicKind.Artist, s.artistId!!, g.name, s.source, art = g.art) } ?: songs.firstOrNull { it.albumId != null && id.startsWith(OF_ALBUM) }?.let { s -> MusicItem(MusicKind.Album, s.albumId!!, g.name, s.source, g.by, g.art) } }
            ?.let { i -> HeadDo(if (i.kind == MusicKind.Artist) tr("Go to the artist") else tr("Go to the album"), if (i.kind == MusicKind.Artist) MusicIcons.person else MusicIcons.disc) { nav.push(Screen.MusicOf(i)) } },
        if (id == MUSIC_RECENT) HeadDo(tr("Clear history"), Icons.bin) { nav.sheet = Sheet(tr("Clear Played lately?"), null, listOf(tr("Keep it") to {}, tr("Clear history") to { m.clearRecent(); gone() })) } else null,
        if (keeps) HeadDo(tr("More"), MusicIcons.dots) { more() } else null,
    )
    MusicHead(HeadSaid(shown.kind, shown.name, sub, null, offline, songs.size, if (group != null || keeps) shown.art else null, fills = (keeps || group != null) && shown.art != null, wall = wall, left = keeps), edge, { m.player.play(songs, 0) },
        if (songs.size > 1) ({ m.player.play(songs, 0, shuffle = true) }) else null, dos, first, bar, inPane, side = !keeps && !inPane && store.platform.isTv, pin = if (own) id in m.saved.pinned else null, onPin = { m.pin(id) },
        editing = if (editing) ({ Field(renaming, tr("Name"), Modifier.widthIn(max = 420.dp).fillMaxWidth(), androidx.compose.ui.text.input.ImeAction.Done) { m.rename(id, renaming.text.toString()); editing = false } }) else null,
        canPlay = songs.isNotEmpty(), square = cover)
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
    // On a computer (a book's), as its bar for music.
    val cover = if (store.platform.hasWindow) barColour(s.art) else rememberCoverColour(s.art).value.let { if (it == Ink.base) Ink.raised else it }
    val drop = remember { Animatable(0f) }; val scope = rememberCoroutineScope()
    var tall by remember { mutableFloatStateOf(1f) }
    val gone = with(LocalDensity.current) { 160.dp.toPx() }
    // With a remote or a keyboard its name and each button take the focus by themselves; with a finger the whole of it opens.
    val keys = store.platform.keys; val nav = LocalNav.current; val focus = androidx.compose.ui.platform.LocalFocusManager.current
    fun away() = scope.launch { if (MusicFocus.inside && nav != null) MusicFocus.arrow(focus, androidx.compose.ui.focus.FocusDirection.Up, nav); drop.animateTo(tall + gone, tween(220)); p.stop() }
    Box(modifier.widthIn(max = 640.dp).fillMaxWidth().testTag("small player").then(if (keys) Modifier.musicFocus() else Modifier)
        .onSizeChanged { tall = it.height.toFloat().coerceAtLeast(1f) }
        .graphicsLayer { translationY = drop.value; alpha = (1f - drop.value / (tall + gone)).coerceIn(0f, 1f) }
        .pointerInput(Unit) {
            detectVerticalDragGestures(
                onDragEnd = { if (drop.value > tall / 3) away() else scope.launch { drop.animateTo(0f, spring()) } },
                onDragCancel = { scope.launch { drop.animateTo(0f, spring()) } },
            ) { change, dy -> change.consume(); scope.launch { drop.snapTo((drop.value + dy).coerceAtLeast(0f)) } }
        }
        .then(if (keys) Modifier else Modifier.pressable(round) { p.open = true }).clip(shape).then(if (behind != null) Modifier.then(LiquidGlass(behind, shape, barGlass(cover.takeIf { it != Ink.raised }))) else Modifier.background(cover))) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Row(Modifier.weight(1f).then(if (keys) Modifier.pressable(10.dp) { p.open = true } else Modifier), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Art(s.title, s.art, 42.dp, round = s.live, radius = if (behind != null) 10.dp else 4.dp)
                Column(Modifier.weight(1f)) { NowSaid(s) }
            }
            Box(Modifier.focusRequester(MusicFocus.play).pressable(20.dp) { p.toggle() }.size(44.dp).semantics { contentDescription = if (p.playing) tr("Pause") else tr("Play") }, Alignment.Center) { if (p.buffering && p.playing) Busy(Modifier.width(30.dp)) else Icon(if (p.playing) Icons.pause else Icons.play, 24.dp) }
            if (s.source != Books.SOURCE && p.queue.songs.size > 1) Tap(Icons.next, size = 22.dp, said = tr("Next song")) { p.next() }
            Tap(Icons.close, size = 18.dp, said = tr("Stop")) { away() }
        }
        // How far in, a hairline along its foot from edge to edge.
        val at = playhead(p); val ink = Ink.ivory
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(2.dp).drawBehind {
            // Read as it is drawn: the small player isn't made again as the song goes on.
            val w = size.width * (if (s.live || p.durationMs <= 0) 0f else (at.value.toFloat() / p.durationMs).coerceIn(0f, 1f))
            drawRect(ink.copy(alpha = .15f)); drawRect(ink, Offset(if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width - w else 0f, 0f), Size(w, size.height))
        })
    }
}

/** Where the song is, for what shows it: each second on a television or a weak device, where each change draws the screen again. */
@Composable
internal fun playhead(p: MusicPlayer): State<Long> { val light = LocalStore.current.light; return remember(p, light) { derivedStateOf { if (light) p.positionMs / 1000 * 1000 else p.positionMs } } }

/** [SeekBar] of what plays, alone made again as it goes on. */
@Composable
internal fun PlayingBar(p: MusicPlayer, live: Boolean, both: Boolean = false, /** Where a finger has it elsewhere (the ring round a cover), and that it is shown there, not here. */ held: Float? = null, elsewhere: Boolean = false) = SeekBar(playhead(p).value, p.durationMs, live, p.sound?.said(both), held, elsewhere) { p.seek(it) }

/** Where in the song, to drag along; with a remote or keys, Left and Right go ten seconds. [mid]: said between the times (what the sound is). */
@Composable
internal fun SeekBar(position: Long, duration: Long, live: Boolean, mid: String? = null, held: Float? = null, elsewhere: Boolean = false, onSeek: (Long) -> Unit) {
    val type = LocalType.current; val thick = LocalNow.current?.thick == true; val inkNow = nowInk; val litNow = nowLit; val square = LocalNow.current?.square == true
    var lit by remember { mutableStateOf(false) }; val at by rememberUpdatedState(position); val long by rememberUpdatedState(duration)
    var moving by remember { mutableStateOf<Float?>(null) }; val dragging = moving ?: held
    val part = dragging ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    // Time goes to the right, whatever is read, as in the player.
    CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) { Column(Modifier.fillMaxWidth()) {
        // Its place is kept: nothing under it moves as the pages are turned.
        if (elsewhere) Spacer(Modifier.height(28.dp)) else Canvas(Modifier.fillMaxWidth().height(28.dp).then(if (live) Modifier else Modifier.onFocusChanged { lit = it.isFocused }.onKeyEvent { e ->
            val by = when (e.key) { Key.DirectionLeft -> -10_000L; Key.DirectionRight -> 10_000L; else -> return@onKeyEvent false }
            if (e.type == KeyEventType.KeyDown && long > 0) onSeek((at + by).coerceIn(0, long))
            true
        }.focusable().semantics { contentDescription = tr("Where the song is") }).pointerInput(live, duration) {
            if (live || duration <= 0) return@pointerInput
            detectTapGestures { o -> onSeek((o.x / size.width * duration).toLong()) }
        }.pointerInput(live, duration) {
            if (live || duration <= 0) return@pointerInput
            detectDragGestures(onDragStart = { o -> moving = (o.x / size.width).coerceIn(0f, 1f) }, onDragEnd = { moving?.let { onSeek((it * duration).toLong()) }; moving = null }, onDragCancel = { moving = null }) { c, _ -> moving = (c.position.x / size.width).coerceIn(0f, 1f) }
        }) {
            val y = size.height / 2; val h = ((if (dragging != null || lit) 5 else 3) + if (thick) 2 else 0).dp.toPx(); val ink = if (lit) litNow else inkNow
            drawRoundRect(inkNow.copy(alpha = .2f), Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(if (square) 0f else h / 2))
            if (!live) {
                drawRoundRect(ink, Offset(0f, y - h / 2), Size(size.width * part, h), CornerRadius(if (square) 0f else h / 2))
                val r = (if (dragging != null || lit) 8 else 5).dp.toPx(); if (square) drawRect(ink, Offset(size.width * part - r, y - r), Size(r * 2, r * 2)) else drawCircle(ink, r, Offset(size.width * part, y))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Txt(if (live) tr("Live") else length(dragging?.let { (it * duration).toLong() } ?: position), type.small.copy(color = if (live) litNow else inkNow.copy(alpha = .6f), fontSize = 11.sp), Modifier.weight(1f))
            mid?.takeIf { !live }?.let { Txt(it, type.small.copy(color = inkNow.copy(alpha = .6f), fontSize = 11.sp)) }
            Txt(if (!live && duration > 0) length(duration) else "", type.small.copy(color = inkNow.copy(alpha = .6f), fontSize = 11.sp, textAlign = TextAlign.End), Modifier.weight(1f))
        }
    } }
}
