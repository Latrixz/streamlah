package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * YouTube's own player, shown in StreamLah as YouTube has other apps show it (its embedded player, in the system's web view): its
 * controls and what it shows are its own. Used from the window's own thread.
 */
interface TubePlayer {
    /** Closed by itself (a window of its own, on a computer that has no other way to show it). */
    val gone: Boolean
    /** A link in it was pressed (its name, Watch on YouTube): its address, where the platform says. */
    var onLink: ((String?) -> Unit)?
    @Composable fun Page(modifier: Modifier)
    fun go(url: String)
    /** Something of StreamLah's is over it: put out of sight meanwhile where it lies above StreamLah's own drawing (a Mac's). */
    fun covered(on: Boolean) {}
    /** What [script] comes to in its page, as text; null where it can't be asked. */
    suspend fun ask(script: String): String? = null
    /** Out of its full screen; false where it isn't in it. */
    fun back(): Boolean = false
    fun close()
}

/** Who asks, as YouTube wants to be told by an app that shows its player (else it plays nothing): the app, never the person. */
val TUBE_HEADERS = mapOf("Referer" to "https://com.streamlah.app/")
/** YouTube's player for the video [id], from its address that keeps no cookies until it is played. */
fun tubeAddress(id: String) = "https://www.youtube-nocookie.com/embed/$id?autoplay=1&playsinline=1&rel=0"

/**
 * [title]'s trailers YouTube's player shows over its page (issue 53): [all] to choose from, [now] the one shown; [original] plays
 * its own trailer, where there is one to go back to.
 */
@Stable class Tube(val title: Title, val all: List<TrailerFound>, first: TrailerFound, val original: (() -> Unit)?) { var now by mutableStateOf(first) }

/** Opens [x], one YouTube plays: in the app where it may be shown there ([TrailerFound.embeds]), else on YouTube's page. */
fun Nav.openTube(store: Store, t: Title, x: TrailerFound, all: List<TrailerFound> = listOf(x), original: (() -> Unit)? = null) {
    if (x.embeds) tube = Tube(t, all.filter { it.embeds }, x, original) else x.page?.let { open(store, trailerName(x), it) }
}

/** A video an add-on gave by its YouTube id: in the app where YouTube lets it be shown, else its page; a television, its address and code for a phone. */
fun Nav.playTube(store: Store, t: Title, v: TubeStream) {
    val page = "https://www.youtube.com/watch?v=${v.id}"
    if (store.platform.isTv) { link = v.name to page; return }
    store.scope.launch { openTube(store, t, TrailerFound(null, null, page, embeds = store.platform.playsTube && store.trailers.embeds(v.id))) }
}

/** The panel [Tube] is shown in: large in the middle of a wide window, a sheet from the foot of a phone. */
@Composable
fun BoxScope.TubePanel(tube: Tube, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val open = nav.tube === tube
    val close = { if (nav.tube === tube) nav.tube = null }
    var player by remember(tube) { mutableStateOf<TubePlayer?>(null) }
    fun toYouTube(url: String?) { (url?.takeIf { it.startsWith("https://") } ?: tube.now.page)?.let { u -> close(); nav.open(store, trailerName(tube.now), u) } }
    LaunchedEffect(tube) {
        if (store.music.player.playing) store.music.player.pause()
        // Laid once the panel is where it stays: a Mac's lies above it in a window of its own, and would trail it.
        if (!store.light) delay(260)
        if (nav.tube !== tube) return@LaunchedEffect
        PrivatePages.on = store.space != null
        val made = store.platform.tubePlayer(tubeAddress(youTubeId(tube.now.page.orEmpty()).orEmpty()), TUBE_HEADERS)
        if (made == null) toYouTube(null) else if (nav.tube !== tube) made.close() else { made.onLink = { toYouTube(it) }; player = made }
    }
    // Gone the moment the panel is closed, before it has faded; and with the page it was opened on.
    LaunchedEffect(open) { if (!open) { player?.close(); player = null } }
    DisposableEffect(tube) { onDispose { player?.close(); player = null; close() } }
    val page = remember(tube) { nav.stack.lastOrNull() }
    LaunchedEffect(nav.stack.lastOrNull()) { if (nav.stack.lastOrNull() !== page) close() }
    val covers = nav.sheet != null || nav.link != null || nav.party != null || nav.remote != null || nav.filters != null
    LaunchedEffect(player, covers) { player?.covered(covers) }
    LaunchedEffect(player?.gone) { if (player?.gone == true) close() }
    store.platform.BackHandler(open && !covers) { if (player?.back() != true) close() }

    fun pick(x: TrailerFound) { if (x !== tube.now) { tube.now = x; player?.go(tubeAddress(youTubeId(x.page.orEmpty()).orEmpty())) } }
    val names = tube.all.map { x -> x.lang?.let { l -> tr(l).let { if (x.clip) tr("{1} clip", it) else it } } ?: tr("Trailer") }
    val choice: (@Composable () -> Unit)? = if (tube.all.size + (if (tube.original != null) 1 else 0) < 2) null else ({
        SlidingChoice(names + if (tube.original != null) listOf(tr("Original")) else emptyList(), tube.all.indexOf(tube.now), ground = Ink.well) { i -> tube.all.getOrNull(i)?.let(::pick) ?: run { val own = tube.original; close(); own?.invoke() } }
    })
    val said: @Composable (Modifier) -> Unit = { m -> Column(m) { Txt(tube.title.name, type.row, maxLines = 1); Txt(trailerName(tube.now), type.small.copy(color = Ink.mute)) } }
    val video: @Composable (Modifier) -> Unit = { m -> Box(m.clip(RoundedCornerShape(12.dp)).background(Color.Black).testTag("tube"), Alignment.Center) { player?.takeIf { open }?.Page(Modifier.fillMaxSize()) ?: Busy() } }
    val foot: @Composable () -> Unit = { Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Txt(tr("Played by YouTube"), type.small.copy(color = Ink.mute), Modifier.weight(1f), 2)
        Txt(tr("Open on YouTube") + " ↗", type.small, Modifier.pressable(10.dp) { toYouTube(null) }.padding(8.dp, 6.dp), 2)
    } }

    if (!wide) Drawer(close, slide, 480.dp, tall = 1f, fit = true) { Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 18.dp), Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { said(Modifier.weight(1f)); RoundKey(Icons.close, tr("Close")) { close() } }
        video(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
        choice?.let { Box(Modifier.fillMaxWidth(), Alignment.Center) { it() } }
        foot()
    } }
    else {
        Box(Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(null, null) { close() }.focusProperties { canFocus = false })
        BoxWithConstraints(Modifier.matchParentSize().safeDrawingPadding(), Alignment.Center) {
            // A phone on its side has little height: only the head and the video.
            val low = maxHeight < 480.dp
            val room = maxHeight - (if (low) 88.dp else 200.dp)
            val across = minOf(maxWidth - (if (low) 24.dp else 96.dp), 1120.dp, room * 16f / 9f)
            val shape = RoundedCornerShape(20.dp)
            Column(Modifier.width(across + 24.dp).floating(shape).pointerInput(Unit) { detectTapGestures { } }.keepsFocus().padding(12.dp), Arrangement.spacedBy(if (low) 6.dp else 12.dp)) {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { said(Modifier.weight(1f)); choice?.invoke(); RoundKey(Icons.close, tr("Close")) { close() } }
                video(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                if (!low) Box(Modifier.padding(horizontal = 4.dp)) { foot() }
            }
        }
    }
}
