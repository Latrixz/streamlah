package com.streamlah

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * The title's art from edge to edge, behind what is said before the picture: a wide picture, the source's own, else the one known by the
 * title's id; the poster where there is neither. On a phone held upright the poster first, already its shape: a wide one is cut to a strip.
 */
@Composable
private fun openingLight(s: Screen.Play, art: String?, imdb: String?, upright: Boolean): State<ImageBitmap?> {
    val known = imdb?.takeIf { it.startsWith("tt") }?.let { "https://images.metahub.space/background/medium/$it/img" }
    val poster = s.title.poster
    // Many sources' (anime's most of all) are small: the first big enough for the screen is taken, else the biggest.
    val all = remember(upright) { (if (upright) listOfNotNull(poster, art, known) else listOfNotNull(art, known, poster)).distinct() }
    val screen = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    return rememberAmbient { all.firstOrNull()?.let { Light(s.title, it, wide = true, full = true, screen = screen, more = all.drop(1), bare = known, clean = true) } }
}

/**
 * Before the picture: the title as a film's card over its own art, from the first moment until it plays, never moving. Its logo (its name
 * where it has none), its episode, a thin line with a light running along it while something is under way, in one piece for each stream once
 * they are found (one that didn't play stays grey), and what is being done. All the streams are a press away: at the side, or from the foot
 * on a phone held upright; a television's are in the player's own panel (Down). With [Prefs.openingStreams] off, no streams are named.
 * With [Orders.openingArt] off, a loading sign on black in place of the art, the logo and the line.
 */
@Composable
internal fun OpeningCard(
    s: Screen.Play, e: Episode, streams: Streams?, reach: Map<Int, Reach>, attempt: Attempt, tried: Set<Attempt>, slow: Set<Int>, menu: Boolean, away: Boolean, looking: Boolean,
    player: Player, art: String?, imdb: String?, logo: String?, renewing: Boolean, watched: Boolean, onPick: ((Int) -> Unit)?,
) = BoxWithConstraints(Modifier.fillMaxSize().then(if (LocalStore.current.prefs.orders.openingArt) Modifier.ground() else Modifier.background(Color.Black))) {
    val store = LocalStore.current; val plain = !store.prefs.orders.openingArt; val type = LocalType.current; val tv = store.platform.isTv
    val upright = maxHeight > maxWidth; val tall = maxHeight; val across = maxWidth
    val links = streams?.links.orEmpty()
    // Being chosen from by the person: the streams are named whatever is set.
    val named = store.prefs.openingStreams || attempt.stream < 0
    var listing by remember { mutableStateOf(false) }
    val list = listing && links.isNotEmpty() && onPick != null
    store.platform.BackHandler(list) { listing = false }
    if (!plain) Art(openingLight(s, art, imdb, upright), upright)
    // The card goes up over the picture's middle, for the list or the player's own panel: darker there too.
    val risen by animateFloatAsState(if (upright && (list || menu)) 1f else 0f, tween(260))
    if (risen > 0f && !plain) Canvas(Modifier.matchParentSize()) { drawRect(Brush.verticalGradient(.12f to Color.Transparent, .42f to Color(0xFF06070A).copy(alpha = .72f * risen), 1f to Color(0xFF06070A).copy(alpha = .8f * risen))) }
    // Beside the list, or above it: a press closes it.
    if (list) Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { listing = false } })
    val rows: @Composable (Modifier) -> Unit = { m -> StreamList(links, attempt, tried, slow, reach, player, m) { i -> listing = false; onPick?.invoke(i) } }

    val words = when {
        away -> tr("Playing in another app")
        attempt.stream < 0 && links.isNotEmpty() -> tr("Choose a stream to play")
        store.torrents.doing != null -> store.torrents.doing!!
        !named -> ""
        looking -> store.asking ?: store.lateAsking ?: tr("Its own didn't play. Looking in other sources")
        streams == null -> store.asking ?: tr("Asking {1} for streams", s.title.source.substringAfter('/'))
        attempt.software -> tr("Switching to software decoding")
        // The link last played with had aged: the source is asked for it afresh.
        renewing -> tr("Getting a fresh link for the one you watched")
        watched && tried.isEmpty() -> tr("Opening the one you watched")
        else -> links.getOrNull(attempt.stream)?.let { l -> (if (tried.isEmpty()) tr("Opening {1}", saidOf(l)) else tr("Trying {1}", saidOf(l))) }.orEmpty()
    }
    val dark = remember { Shadow(Color(0xCC000000), Offset(0f, 1f), 8f) }
    val some = named && links.size > 1 && !menu
    val button = some && onPick != null
    // Whether its server answers, and how many of those asked do: known before it plays, and said (a user missed it, as reassuring).
    val answer = reach[attempt.stream]?.takeIf { named && attempt.stream >= 0 && !away && !looking && !renewing && attempt.stream !in slow }
    val there = reach.values.count { it == Reach.Yes }
    val reached: @Composable (Modifier) -> Unit = { m -> if (named) Row(m.height(20.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) { if (answer != null) {
        Box(Modifier.size(7.dp).background(if (answer == Reach.Yes) Color(0xFF2FBF71) else if (answer == Reach.Asking || answer == Reach.Slow) Color.White.copy(alpha = .55f) else Color.White.copy(alpha = .3f), CircleShape))
        Txt(answer.label + if (reach.size > 1 && there > 0) "  ·  " + tr("{1} of {2} streams reachable", there, reach.size) else "", type.small.copy(color = Ink.ivory.copy(alpha = .7f), fontSize = 12.5.sp, shadow = dark), maxLines = 1)
    } } }
    val card: @Composable (Modifier) -> Unit = { m ->
        Column(m, horizontalAlignment = if (upright) Alignment.CenterHorizontally else Alignment.Start) {
            Name(s.title.name, logo, upright)
            if (s.episodes.size > 1 || e.number != null) Txt(e.full(), type.label.copy(textAlign = if (upright) TextAlign.Center else TextAlign.Start, shadow = dark), Modifier.padding(top = 12.dp), 2)
            Line(if (named && attempt.stream >= 0 && links.size in 2..MOST_PIECES) links.size else 1, attempt.stream, { i -> tried.any { it.stream == i } }, Modifier.padding(top = 16.dp))
            val said = type.small.copy(color = Ink.ivory.copy(alpha = .85f), fontSize = 13.5.sp, textAlign = if (upright) TextAlign.Center else TextAlign.Start, shadow = dark)
            // As tall with the button as before it comes: nothing above it moves.
            if (upright) {
                Box(Modifier.padding(top = 12.dp).heightIn(min = 20.dp)) { Txt(words, said, maxLines = 2) }
                reached(Modifier.padding(top = 6.dp))
                if (!list && named) Box(Modifier.padding(top = 14.dp).height(44.dp)) { if (button) AllStreams(links.size) { listing = true } }
            } else Row(Modifier.padding(top = 8.dp).fillMaxWidth().height(if (named) 60.dp else 44.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Txt(words, said, maxLines = 2); reached(Modifier.padding(top = 2.dp)) }
                if (button && !list) AllStreams(links.size) { listing = true } else if (some && onPick == null) Txt(tr("Press down to choose"), said.copy(color = Ink.ivory), maxLines = 1)
            }
        }
    }
    // The sign in the very middle, what is said under it: words that come or go don't move it.
    val sign: @Composable (Modifier) -> Unit = { m -> Box(m) {
        Busy(Modifier.align(Alignment.Center))
        Column(Modifier.align(Alignment.BottomCenter).fillMaxHeight(.5f).padding(start = 28.dp, end = 28.dp, top = 40.dp).widthIn(max = 430.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val said = type.small.copy(color = Ink.ivory.copy(alpha = .85f), fontSize = 13.5.sp, textAlign = TextAlign.Center)
            Txt(words, said, maxLines = 2)
            reached(Modifier.padding(top = 6.dp))
            if (button && !list) Box(Modifier.padding(top = 10.dp)) { AllStreams(links.size) { listing = true } }
            else if (some && onPick == null) Txt(tr("Press down to choose"), said.copy(color = Ink.ivory), Modifier.padding(top = 10.dp), maxLines = 1)
        }
    } }
    if (upright) Column(Modifier.fillMaxSize(), Arrangement.Bottom) {
        // Over the player's own panel, open to choose from.
        if (plain) sign(Modifier.weight(1f).fillMaxWidth().padding(bottom = if (menu) tall * .64f else 0.dp))
        else card(Modifier.fillMaxWidth().then(if (list) Modifier.padding(bottom = 22.dp) else Modifier.navigationBarsPadding().padding(bottom = if (menu) tall * .64f else 28.dp)).padding(horizontal = 28.dp))
        androidx.compose.animation.AnimatedVisibility(list, enter = androidx.compose.animation.expandVertically(tween(260)) + androidx.compose.animation.fadeIn(tween(200)), exit = androidx.compose.animation.shrinkVertically(tween(200)) + androidx.compose.animation.fadeOut(tween(160))) {
            var pulled by remember { mutableFloatStateOf(0f) }
            Column(Modifier.graphicsLayer { translationY = pulled }.navigationBarsPadding().padding(8.dp).fillMaxWidth().heightIn(max = tall * .5f).glassy(28)) {
                Column(Modifier.draggable(rememberDraggableState { d -> pulled = (pulled + d).coerceAtLeast(0f) }, Orientation.Vertical, onDragStopped = { v -> if (v > 900f || pulled > 160f) listing = false else pulled = 0f })) {
                    Box(Modifier.fillMaxWidth().height(20.dp), Alignment.Center) { Box(Modifier.size(38.dp, 4.dp).background(Color.White.copy(alpha = .28f), RoundedCornerShape(2.dp))) }
                    ListHead(attempt, links.size)
                }
                rows(Modifier)
            }
        }
    } else {
        // Beside the list or the player's own panel, not under it.
        if (plain) sign(Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(if (list || menu) .5f else 1f))
        else card(Modifier.align(Alignment.BottomStart).safeDrawingPadding().padding(start = if (tv) 56.dp else 40.dp, bottom = if (tv) 40.dp else 22.dp, end = 24.dp).widthIn(max = minOf(430.dp, across * .46f)).fillMaxWidth())
        androidx.compose.animation.AnimatedVisibility(list, Modifier.align(Alignment.CenterEnd), enter = androidx.compose.animation.slideInHorizontally(tween(260)) { it / 6 } + androidx.compose.animation.fadeIn(tween(200)), exit = androidx.compose.animation.slideOutHorizontally(tween(180)) { it / 6 } + androidx.compose.animation.fadeOut(tween(160))) {
            Column(Modifier.safeDrawingPadding().padding(24.dp).width(372.dp).heightIn(max = minOf(tall * .86f, 520.dp)).glassy(22)) {
                Spacer(Modifier.height(8.dp)); ListHead(attempt, links.size); rows(Modifier)
            }
        }
    }
}

/** More streams than this are one line, not a piece each: pieces too small to be seen. */
private const val MOST_PIECES = 12

/** A stream as it is said while it opens: its name, and its quality where the name doesn't say it. */
private fun saidOf(l: Stream) = listOfNotNull(l.name.trim().ifEmpty { null }, heightName(l.quality)?.takeIf { !l.name.contains(it, true) && !l.name.contains("${l.quality}p", true) }).joinToString(" · ")

private fun Modifier.glassy(round: Int) = pointerInput(Unit) { detectTapGestures { } }.background(Color(0xF012141A), RoundedCornerShape(round.dp)).border(1.dp, Color.White.copy(alpha = .12f), RoundedCornerShape(round.dp))

/** The art, coming very slowly nearer (still on a TV, and with light graphics), dark only where the card is. */
@Composable
private fun BoxScope.Art(light: State<ImageBitmap?>, upright: Boolean) {
    val store = LocalStore.current
    val near = if (store.still || store.platform.isTv) null else rememberInfiniteTransition().animateFloat(0f, 1f, infiniteRepeatable(tween(16_000, easing = FastOutSlowInEasing), RepeatMode.Reverse))
    Box(Modifier.matchParentSize().graphicsLayer { val k = 1f + .06f * (near?.value ?: 0f); scaleX = k; scaleY = k }.ambient(light))
    val ink = Color(0xFF06070A)
    Canvas(Modifier.matchParentSize()) {
        if (upright) drawRect(Brush.verticalGradient(0f to ink.copy(alpha = .3f), .14f to Color.Transparent, .38f to Color.Transparent, .68f to ink.copy(alpha = .72f), .92f to ink.copy(alpha = .96f)))
        else {
            drawRect(Brush.horizontalGradient(0f to ink.copy(alpha = .8f), .48f to ink.copy(alpha = .34f), .78f to Color.Transparent))
            drawRect(Brush.verticalGradient(.38f to Color.Transparent, 1f to ink.copy(alpha = .88f)))
        }
    }
}

/** Its logo, a shine crossing it now and then (not with light graphics); its name large where it has none, or until a logo late to be found is here. */
@Composable
private fun Name(name: String, logo: String?, upright: Boolean) {
    val type = LocalType.current; val still = LocalStore.current.still
    // The one drawn stays, should another address come for it.
    var drawn by remember { mutableStateOf<String?>(null) }
    var failed by remember(logo) { mutableStateOf(false) }
    // One already known is here in a moment: the name doesn't blink up before it.
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(if (logo != null) 1500 else 500); late = true }
    val here by animateFloatAsState(if (drawn != null) 1f else 0f, tween(500))
    val words by animateFloatAsState(if (drawn == null && (late || failed)) 1f else 0f, tween(350))
    val from = drawn ?: logo?.takeIf { !failed }
    Box(contentAlignment = if (upright) Alignment.BottomCenter else Alignment.BottomStart) {
        if (from != null) {
            val shine = if (still) null else rememberLoop(0f, 1f, 3400)
            coil3.compose.AsyncImage(from, name, Modifier.widthIn(max = 330.dp).fillMaxWidth().height(92.dp).graphicsLayer { alpha = here; compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                drawContent()
                // Let through a little but where the shine is, so it is seen on a logo of any colour, a white one too.
                shine?.value?.let { p ->
                    val x = size.width * (-.4f + 1.8f * ((p - .1f) / .7f).coerceIn(0f, 1f)); val half = size.width * .2f
                    drawRect(Brush.linearGradient(0f to Color.Black.copy(alpha = .84f), .5f to Color.Black, 1f to Color.Black.copy(alpha = .84f), start = Offset(x - half, 0f), end = Offset(x + half, size.height * .5f)), blendMode = BlendMode.DstIn)
                }
            }, alignment = if (upright) Alignment.BottomCenter else Alignment.BottomStart, contentScale = ContentScale.Fit, onSuccess = { drawn = from }, onError = { if (drawn == null) failed = true })
        }
        if (words > 0f) Txt(name, type.hero.copy(fontSize = 32.sp, lineHeight = 36.sp, textAlign = if (upright) TextAlign.Center else TextAlign.Start, shadow = Shadow(Color(0xCC000000), Offset(0f, 1f), 10f)), Modifier.graphicsLayer { alpha = words }, 3)
    }
}

/** A thin line in [pieces], a light running along the one [at]: under way, not how far. Those [gone] stay grey. Moves with light graphics too, as what says something is coming. */
@Composable
private fun Line(pieces: Int, at: Int, gone: (Int) -> Boolean, modifier: Modifier) {
    val run = rememberLoop(0f, 1f, 1700); val accent = Ink.pandan
    // A layer of its own, as [Busy]'s: its every frame redraws the line alone, not the picture and the shades of the page.
    Canvas(modifier.fillMaxWidth().height(3.dp).graphicsLayer()) {
        val gap = 5.dp.toPx(); val w = (size.width - gap * (pieces - 1)) / pieces; val round = CornerRadius(size.height / 2)
        for (i in 0 until pieces) {
            val x = i * (w + gap); val on = pieces == 1 || i == at
            drawRoundRect(Color.White.copy(alpha = if (!on && gone(i)) .45f else .2f), Offset(x, 0f), Size(w, size.height), round)
            if (on) clipRect(x, 0f, x + w, size.height) {
                val long = w * .36f; val from = x - long + (w + long) * FastOutSlowInEasing.transform(run.value)
                drawRoundRect(Brush.horizontalGradient(listOf(accent.copy(alpha = 0f), accent), from, from + long), Offset(from, 0f), Size(long, size.height), round)
            }
        }
    }
}

@Composable
private fun AllStreams(n: Int, onClick: () -> Unit) = Box(
    Modifier.pressable(22.dp, onClick = onClick).background(Color.White.copy(alpha = .14f), RoundedCornerShape(22.dp)).border(1.dp, Color.White.copy(alpha = .14f), RoundedCornerShape(22.dp)).height(44.dp).padding(horizontal = 18.dp), Alignment.Center,
) { Txt(tr("All {1} streams", n), LocalType.current.label.copy(color = Color.White), maxLines = 1) }

@Composable
private fun ListHead(attempt: Attempt, n: Int) = Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 4.dp, bottom = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    Txt(tr("Streams"), LocalType.current.row, maxLines = 1)
    if (attempt.stream >= 0) Txt(tr("{1} of {2}", attempt.stream + 1, n), LocalType.current.small, maxLines = 1)
}

/** Every stream with what is known of it; the one being tried kept in sight. */
@Composable
private fun StreamList(links: List<Stream>, attempt: Attempt, tried: Set<Attempt>, slow: Set<Int>, reach: Map<Int, Reach>, player: Player, modifier: Modifier, onPick: (Int) -> Unit) {
    // Its server answering ([reach], asked by the player) says only that it is there: until bytes come it is still being checked.
    val answered by remember(attempt) { derivedStateOf { player.durationMs > 0 || player.bufferedMs > 0 } }
    val list = rememberLazyListState((attempt.stream - 1).coerceAtLeast(0))
    // The next one tried is brought into sight when it isn't wholly there (scrolled away, or the last one cut).
    LaunchedEffect(attempt.stream) {
        val info = list.layoutInfo; val it = info.visibleItemsInfo.firstOrNull { it.index == attempt.stream }
        if (info.visibleItemsInfo.isNotEmpty() && (it == null || it.offset < 0 || it.offset + it.size > info.viewportEndOffset)) list.animateScrollToItem((attempt.stream - 1).coerceAtLeast(0))
    }
    LazyColumn(modifier.fillMaxWidth(), list, PaddingValues(start = 10.dp, end = 10.dp, bottom = 12.dp)) {
        items(links.size) { i ->
            val on = i == attempt.stream
            StreamLine(links[i], on, !on && tried.any { it.stream == i }, !on && i in slow, if (on && !answered && reach[i] == Reach.Yes) Reach.Asking else reach[i]) { onPick(i) }
        }
    }
}

@Composable
private fun StreamLine(l: Stream, on: Boolean, gone: Boolean, slow: Boolean, reach: Reach?, onClick: () -> Unit) {
    val type = LocalType.current
    val dead = !on && (gone || reach == Reach.No || reach == Reach.Gone || reach == Reach.Page)
    val dot = if (on) Ink.pandan else if (dead) Color.White.copy(alpha = .3f) else if (reach == Reach.Yes) Color(0xFF2FBF71) else Ink.mute
    val said = if (on) tr("Opening") else if (slow) tr("Slow to start") else if (gone) tr("Didn't play") else reach?.label.orEmpty()
    Row(
        Modifier.fillMaxWidth().pressable(14.dp, onClick = onClick).background(if (on) Color.White.copy(alpha = .1f) else Color.Transparent, RoundedCornerShape(14.dp)).heightIn(min = 50.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(dot, RoundedCornerShape(4.dp)))
        Txt(l.name, type.label.copy(color = Ink.ivory.copy(alpha = if (dead) .5f else 1f)), Modifier.weight(1f), 2)
        heightName(l.quality)?.takeIf { !l.name.contains(it, true) && !l.name.contains("${l.quality}p", true) }?.let {
            Txt(it, type.small.copy(color = Ink.ivory.copy(alpha = if (dead) .5f else 1f)), Modifier.background(Color.White.copy(alpha = .12f), RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 3.dp), 1)
        }
        if (said.isNotEmpty()) Txt(said, type.small.copy(color = if (gone && !slow) Ink.chili else Ink.mute, textAlign = TextAlign.End), Modifier.widthIn(min = 72.dp, max = 116.dp), 2)
    }
}
