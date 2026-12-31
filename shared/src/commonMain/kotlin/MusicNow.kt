package com.streamlah

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/*
 * The whole screen of what plays. A phone's opens on the cover, from edge to edge and melting into its own colour; Lyrics and Queue at the
 * foot turn to those, and nothing at the foot moves; drawn down it goes, onto the page it lay over. On a wide screen the cover and the
 * buttons stay at one side, its words or the queue at the other, turned between in one pill, and what else can be done each with its word.
 * Also the bar along a computer's foot in Music, and the page that finds a song's words.
 */

/** What Now Playing shows. */
enum class NowPart(val word: String) { Lyrics("Lyrics"), Cover("Cover"), Queue("Queue"); val label get() = tr(word) }

/** A song's words as they are now: none yet while they aren't [asked]; [shift] ms later than they say. */
@Immutable internal class WordsNow(val lyrics: Lyrics?, val asked: Boolean, val shift: Long)

/** [s]'s words, looked for after [wait]: a song passed over in a hurry isn't asked for. */
@Composable
internal fun wordsOf(s: Song, wait: Long = 0): WordsNow {
    val m = LocalStore.current.music; val own = m.saved.wordsFor(s)
    var got by remember(s.key, own?.text) { mutableStateOf(m.lyrics.now(s)) }
    var asked by remember(s.key, own?.text) { mutableStateOf(m.lyrics.asked(s)) }
    LaunchedEffect(s.key, own?.text) { if (!asked) { delay(wait); got = m.lyrics.of(s); asked = true } }
    return remember(got, asked, own?.shift) { WordsNow(got, asked, own?.shift ?: 0) }
}

/** The line being sung, -1 for none: told only when it changes, not at each tick of where the song is. */
@Composable
private fun sungLine(w: WordsNow): State<Int> {
    val p = LocalStore.current.music.player
    return remember(w, p) { derivedStateOf { w.lyrics?.takeIf { it.timed }?.lineAt(p.positionMs + 300 - w.shift) ?: -1 } }
}

/** In the small player: the song and by whom; while it is sung, those small, and the line under them. [after]: what follows who sings, never cut short. */
@Composable
internal fun NowSaid(s: Song, after: (@Composable () -> Unit)? = null) {
    val type = LocalType.current; val faint = type.small.copy(color = Ink.ivory.copy(alpha = .7f))
    val w = if (s.live || s.source == Books.SOURCE) null else wordsOf(s, 1500)
    val line = w?.let { w.lyrics?.lines?.getOrNull(sungLine(w).value)?.second }?.takeIf { it.isNotBlank() }
    @Composable fun small(t: String) = if (after == null) Txt(t, faint) else Row { Txt(t, faint, Modifier.weight(1f, fill = false)); after() }
    if (line == null) { Txt(s.title, type.label); small(s.artist ?: if (s.live) tr("Live") else "") }
    else { small(listOfNotNull(s.title, s.artist).joinToString(" · ")); Txt(line, type.label.copy(textDirection = TextDirection.Content)) }
}

/** The sleep timer's word: how long is left, while it is on. */
@Composable
private fun sleepWord(): Pair<String, Boolean> {
    val store = LocalStore.current; val p = store.music.player; val at = p.sleepAt
    val left by produceState(0L, at) { while (at != null) { value = ((at - store.platform.now() + 59_999) / 60_000).coerceAtLeast(1); delay(5_000) } }
    return if (at != null) tr("{1} min", left.coerceAtLeast(1)) to true else if (p.holdAfter) tr("End of the song") to true else tr("Sleep timer") to false
}

/** What can be done with the song playing, each with its word. */
@Composable
private fun nowDos(s: Song, nav: Nav?, find: () -> Unit): List<HeadDo> {
    val store = LocalStore.current; val m = store.music; val liked = m.saved.likes(s); val (sleep, on) = sleepWord()
    return listOfNotNull(
        HeadDo(if (liked) tr("Liked") else tr("Like"), if (liked) MusicIcons.heart else MusicIcons.heartLine, liked) { m.like(s) },
        if (!s.live) HeadDo(tr("Add to a playlist"), Icons.plus) { nav?.let { addToSheet(store, it, listOf(s)) } } else null,
        HeadDo(sleep, BookIcons.moon, on) { nav?.let { sleepSheet(store, it) } },
        if (!s.live) HeadDo(tr("Find lyrics"), Icons.search) { find() } else null,
    )
}

/** Shuffle, back, play, on and repeat: left to right whatever is read, as the player's are. */
@Composable
private fun NowButtons(s: Song, first: FocusRequester, big: Dp = 68.dp, modifier: Modifier = Modifier.fillMaxWidth(), arrange: Arrangement.Horizontal = Arrangement.SpaceBetween, /** Back, play and on alone: shuffle and repeat are with the queue. */ few: Boolean = false, box: Dp = 44.dp) {
    val p = LocalStore.current.music.player
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { Row(modifier, arrange, Alignment.CenterVertically) {
        if (!s.live && !few) Tap(MusicIcons.shuffle, p.queue.shuffled, said = tr("Shuffle"), box = box) { p.shuffle() }
        Tap(Icons.previous, size = big * .42f, said = tr("Previous song"), box = box) { p.previous() }
        // In ink, not the accent: the accent marks what is switched on.
        Box(Modifier.focusRequester(first).pressable(big / 2) { p.toggle() }.size(big).background(Ink.ivory, CircleShape).semantics { contentDescription = if (p.playing) tr("Pause") else tr("Play") }, Alignment.Center) {
            if (p.buffering && p.playing) Busy(Modifier.width(big * .56f)) else Icon(if (p.playing) Icons.pause else Icons.play, big * .44f, Ink.base)
        }
        Tap(Icons.next, size = big * .42f, said = tr("Next song"), box = box) { p.next() }
        if (!s.live && !few) Tap(if (p.queue.repeat == Repeat.One) MusicIcons.repeatOne else MusicIcons.repeat, p.queue.repeat != Repeat.Off, said = if (p.queue.repeat == Repeat.One) tr("Repeat one") else tr("Repeat all"), box = box) { p.repeat() }
    } }
}

/**
 * [pager]'s pages turned by a finger drawn along anywhere on it, one at a time: [held] while it is down, then [to] is told the page it was
 * left at. What takes the finger itself (a song swiped out of the queue, where the song is) keeps it.
 */
@Composable
private fun Modifier.turns(pager: PagerState, held: (Boolean) -> Unit, to: (Int) -> Unit): Modifier {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl; val now by rememberUpdatedState(to); val holding by rememberUpdatedState(held)
    return pointerInput(pager, rtl) {
        val speed = VelocityTracker(); var from = 0; val on = if (rtl) 1f else -1f
        detectHorizontalDragGestures({ speed.resetTracking(); from = pager.currentPage; holding(true) }, {
            val v = speed.calculateVelocity().x * on; val at = pager.currentPage + pager.currentPageOffsetFraction; val quick = 300.dp.toPx()
            holding(false); now((if (v > quick) floor(at).toInt() + 1 else if (v < -quick) ceil(at).toInt() - 1 else at.roundToInt()).coerceIn(from - 1, from + 1).coerceIn(0, pager.pageCount - 1))
        }, { holding(false); now(from) }) { c, by -> speed.addPosition(c.uptimeMillis, c.position); c.consume(); pager.dispatchRawDelta(by * on) }
    }
}

/** The whole screen of what plays: its words, its cover or the queue, where it is, and the buttons. */
@Composable
fun NowPlayingScreen(modifier: Modifier = Modifier) {
    val store = LocalStore.current; val m = store.music; val p = m.player; val type = LocalType.current
    val s = p.now ?: run { LaunchedEffect(Unit) { p.open = false }; return }
    // An audiobook's part: the book's own player.
    if (s.source == Books.SOURCE) return BookPlayingScreen(modifier)
    val wide = LocalWide.current; val nav = remember { NavHolder.nav }
    val words = wordsOf(s)
    // Pressed here, or on what opened it; until then a phone's cover, and beside a wide screen's cover the words.
    var asked by remember { mutableStateOf(m.openAt.also { m.openAt = null }) }
    var before by remember { mutableStateOf<NowPart?>(null) }
    val part = when {
        s.live -> if (asked == NowPart.Queue || wide) NowPart.Queue else NowPart.Cover
        !wide -> asked ?: NowPart.Cover
        asked == NowPart.Queue -> NowPart.Queue
        // One with no words opens on the queue; asked for, that there are none is said.
        asked == null && words.lyrics == null -> NowPart.Queue
        else -> NowPart.Lyrics
    }
    fun show(to: NowPart) { before = part; asked = to }
    var finding by remember { mutableStateOf(false) }; var moving by remember(s.key) { mutableStateOf(false) }
    LaunchedEffect(s.key) { finding = false }
    // A phone filled by the words alone; [shown]: with what is around them, for a while, once touched.
    var whole by remember { mutableStateOf(false) }; var shown by remember { mutableStateOf(false) }; val touched = remember { MutableStateFlow(0) }
    fun leaveWhole() { whole = false; asked = before?.takeIf { it != NowPart.Lyrics } ?: asked }
    // Turned wide, or on to a song with no words: there is nothing to fill it with.
    if (whole && (wide || s.live || words.asked && words.lyrics == null)) LaunchedEffect(Unit) { leaveWhole() }
    DisposableEffect(whole) { if (whole) store.platform.keepAwake(true); onDispose { if (whole) store.platform.keepAwake(false) } }
    LaunchedEffect(whole, shown) { if (whole && shown) touched.collectLatest { delay(4_000); shown = false } }
    val pager = rememberPagerState(part.ordinal) { NowPart.entries.size }; var held by remember { mutableStateOf(false) }; var turns by remember { mutableIntStateOf(0) }
    LaunchedEffect(part, turns, held) { if (!held) { if (store.light || whole) pager.scrollToPage(part.ordinal) else pager.animateScrollToPage(part.ordinal) } }
    store.platform.BackHandler(true) {
        when { moving -> moving = false
            whole -> leaveWhole()
            part != NowPart.Cover && !wide -> show(NowPart.Cover)
            else -> p.open = false }
    }
    // A phone's drawn down: it follows the finger, the page it lies over seen again, and let go far enough down it is gone.
    val drop = remember { Animatable(0f) }; val scope = rememberCoroutineScope(); var tall by remember { mutableFloatStateOf(1f) }
    fun away() { if (store.light || wide) p.open = false else scope.launch { drop.animateTo(tall, tween(220)); p.open = false } }
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    val dos = nowDos(s, nav) { finding = true }
    val from: @Composable (Modifier, TextAlign) -> Unit = { mod, side ->
        Column(mod, horizontalAlignment = if (side == TextAlign.Center) Alignment.CenterHorizontally else Alignment.Start) {
            Txt(p.queue.from?.let { tr("Playing from {1}", it.kind.label) } ?: p.queue.radio?.let { tr("Radio from {1}", it.title) } ?: tr("Now playing"), type.small.copy(textAlign = side, color = Ink.ivory.copy(alpha = .7f)))
            p.queue.from?.let { Txt(it.name, type.label.copy(textAlign = side)) }
        }
    }
    val pane: @Composable (NowPart, Modifier) -> Unit = { which, mod ->
        when (which) {
            NowPart.Queue -> QueuePart(nav, mod, phone = !wide)
            NowPart.Cover -> {}
            NowPart.Lyrics -> LyricsPart(s, words, moving, mod, { moving = false }, whole, if (whole && !shown) ({ shown = true }) else null) { finding = true }
        }
    }
    val menu = { nav?.let { n -> songSheet(store, n, s, find = { finding = true }) }; Unit }
    Box(modifier.fillMaxSize().onSizeChanged { tall = it.height.toFloat().coerceAtLeast(1f) }
        .then(if (wide || finding || whole) Modifier else Modifier.drawnDown(drop, scope, { tall }) { p.open = false })
        .graphicsLayer { translationY = drop.value; if (drop.value > 0f) { shape = RoundedCornerShape(28.dp); clip = true } }.coverLight(s.title, s.art, if (wide) .95f else 1.15f).keepsFocus()) {
        if (wide) BoxWithConstraints { val roomy = maxWidth >= 1100.dp; Column(Modifier.fillMaxSize().clearOfTop().navigationBarsPadding().padding(horizontal = 40.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Tap(Icons.down, size = 26.dp, said = tr("Close")) { p.open = false }
                if (!s.live) listOf(NowPart.Lyrics, NowPart.Queue).let { l -> SlidingChoice(l.map { it.label }, l.indexOf(part), ground = Ink.ivory.copy(alpha = .1f)) { show(l[it]) } }
                if (roomy) from(Modifier.weight(1f), TextAlign.Start)
                Row(Modifier.weight(3f, fill = true).horizontalScroll(rememberScrollState()).padding(3.dp), Arrangement.spacedBy(8.dp, Alignment.End)) { for (d in dos) WordPill(d) }
                Tap(MusicIcons.dots, said = tr("More")) { nav?.let { n -> songSheet(store, n, s) } }
            }
            Row(Modifier.fillMaxSize(), Arrangement.spacedBy(56.dp)) {
                Column(Modifier.weight(.8f).fillMaxHeight().padding(bottom = 20.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                    BoxWithConstraints(Modifier.weight(1f, fill = false).fillMaxWidth(), contentAlignment = Alignment.Center) { Art(s.title, s.art, minOf(maxWidth, maxHeight, 460.dp), round = s.live, radius = 12.dp, sign = if (s.live) MusicIcons.radio else MusicIcons.note) }
                    SongSaid(s, nav, 26, Modifier.padding(top = 18.dp))
                    if (s.live) LiveSign(Modifier.align(Alignment.Start).padding(top = 12.dp)) else Box(Modifier.padding(top = 8.dp)) { PlayingBar(p, false, both = true) }
                    NowButtons(s, first, if (store.platform.isTv) 60.dp else 68.dp, Modifier.widthIn(max = 460.dp).fillMaxWidth().padding(top = 6.dp), if (s.live) Arrangement.spacedBy(32.dp, Alignment.CenterHorizontally) else Arrangement.SpaceBetween)
                }
                pane(part, Modifier.weight(1f).fillMaxHeight().padding(bottom = 16.dp))
            }
        } } else Column(Modifier.fillMaxSize().then(if (s.live) Modifier else Modifier.turns(pager, { held = it }) { to -> if (NowPart.entries[to] != part) { whole = false; show(NowPart.entries[to]) }; turns++ })
            .then(if (whole) Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); touched.value++ } } } else Modifier)) {
            val bare = whole && !shown
            val page: @Composable (NowPart, Modifier) -> Unit = { which, mod ->
                if (which == NowPart.Cover) CoverPart(s, nav, words, mod, ::away, menu) { before = NowPart.Cover; asked = NowPart.Lyrics; shown = false; whole = true }
                else Column(mod.clearOfTop().padding(horizontal = PhoneEdge)) {
                    Around(!bare) { SmallHead(s, nav, menu) { whole = false; show(NowPart.Cover) } }
                    pane(which, Modifier.weight(1f).fillMaxWidth())
                }
            }
            if (s.live) page(part, Modifier.weight(1f).fillMaxWidth()) else HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), userScrollEnabled = false) { page(NowPart.entries[it], Modifier.fillMaxSize()) }
            // The same under each of them, and in the same place.
            Around(!bare) { Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = PhoneEdge)) {
                if (s.live) LiveSign(Modifier.padding(top = 12.dp, bottom = 14.dp)) else Box(Modifier.padding(top = 8.dp)) { PlayingBar(p, false) }
                NowButtons(s, first, 72.dp, Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(40.dp, Alignment.CenterHorizontally), few = true)
                Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 16.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    fun turn(to: NowPart) { whole = false; show(if (part == to) NowPart.Cover else to) }
                    if (!s.live) PartPill(NowPart.Lyrics.label, MusicIcons.words, part == NowPart.Lyrics) { turn(NowPart.Lyrics) }
                    Box(Modifier.weight(1f), Alignment.Center) { if (p.sleepAt != null || p.holdAfter) PartPill(sleepWord().first, BookIcons.moon, false, bare = true) { nav?.let { sleepSheet(store, it) } } }
                    PartPill(NowPart.Queue.label, MusicIcons.queue, part == NowPart.Queue) { turn(NowPart.Queue) }
                }
            } }
            if (bare) ThinLine(p, Modifier.navigationBarsPadding().padding(horizontal = PhoneEdge).padding(top = 10.dp, bottom = 18.dp))
        }
        if (finding) FindLyrics(s, words, { finding = false }) { finding = false; show(NowPart.Lyrics); moving = it }
    }
}

/** What is around the words, gone while they fill a phone. */
@Composable
private fun ColumnScope.Around(shown: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val still = LocalStore.current.light
    AnimatedVisibility(shown, enter = if (still) EnterTransition.None else fadeIn() + expandVertically(), exit = if (still) ExitTransition.None else fadeOut() + shrinkVertically()) { Column(Modifier.fillMaxWidth(), content = content) }
}

/** How far the song is, and no more: under the words while they fill a phone. */
@Composable
private fun ThinLine(p: MusicPlayer, modifier: Modifier) {
    val at = playhead(p); val ink = Ink.ivory
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { Canvas(modifier.fillMaxWidth().height(3.dp)) {
        val r = CornerRadius(size.height / 2); val long = p.durationMs
        drawRoundRect(ink.copy(alpha = .18f), cornerRadius = r)
        if (long > 0) drawRoundRect(ink.copy(alpha = .6f), size = Size(size.width * (at.value.toFloat() / long).coerceIn(0f, 1f), size.height), cornerRadius = r)
    } }
}

/** A song's name, and by whom: a touch goes to them, wherever their page is ([MusicStore.openArtist]). */
@Composable
private fun SongSaid(s: Song, nav: Nav?, size: Int, modifier: Modifier) {
    val type = LocalType.current; val store = LocalStore.current; val by = nav != null && store.music.artistOf(s) != null
    Column(modifier.fillMaxWidth()) {
        Txt(s.title, type.title.copy(fontSize = size.sp, lineHeight = (size * 1.2f).sp), maxLines = if (size > 20) 2 else 1)
        Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            if (store.playsOffline(s)) OfflineMark()
            Txt(s.artist ?: "", type.body.copy(color = Ink.ivory.copy(alpha = .7f), fontSize = if (size > 20) 16.sp else 14.sp), if (by) Modifier.pressable(8.dp) { store.music.openArtist(nav, s) } else Modifier)
        }
    }
}

/** A phone's player: how far its words and buttons are from its sides. */
private val PhoneEdge = 24.dp

/** Drawn down by a finger, all of it follows ([drop]); let go past a quarter of its height, or flung, it goes on down and is [gone]. A list drawn up and down keeps the finger. */
private fun Modifier.drawnDown(drop: Animatable<Float, AnimationVector1D>, scope: CoroutineScope, tall: () -> Float, gone: () -> Unit) = pointerInput(Unit) {
    val speed = VelocityTracker()
    fun back() { scope.launch { drop.animateTo(0f, spring()) } }
    detectVerticalDragGestures({ speed.resetTracking() }, {
        val v = speed.calculateVelocity().y
        if (drop.value > 0f && (v > 900.dp.toPx() || drop.value > tall() / 4 && v > -200.dp.toPx())) scope.launch { drop.animateTo(tall(), tween(200)); gone() } else back()
    }, ::back) { c, by -> speed.addPosition(c.uptimeMillis, c.position); c.consume(); scope.launch { drop.snapTo((drop.value + by).coerceAtLeast(0f)) } }
}

/** A sign on a round ground of its own, read over any cover. */
@Composable
private fun Disc(icon: ImageVector, said: String, onClick: () -> Unit) =
    Box(Modifier.pressable(20.dp, onClick = onClick).size(40.dp).background(Ink.base.copy(alpha = .35f), CircleShape).border(1.dp, Ink.ivory.copy(alpha = .14f), CircleShape).semantics { contentDescription = said }, Alignment.Center) { Icon(icon, 20.dp) }

/** The song liked or not, beside its name. */
@Composable
private fun Heart(s: Song) {
    val m = LocalStore.current.music; val on = m.saved.likes(s)
    Tap(if (on) MusicIcons.heart else MusicIcons.heartLine, on, 25.dp, said = if (on) tr("Remove from Liked songs") else tr("Add to Liked songs")) { m.like(s) }
}

/** At a phone's foot: what it turns to, in ivory while that is shown. [bare]: no ground of its own (the sleep timer's time). */
@Composable
private fun PartPill(text: String, icon: ImageVector, on: Boolean, bare: Boolean = false, onClick: () -> Unit) {
    val ink = if (on) Ink.base else if (bare) Ink.pandan else Ink.ivory
    Row(Modifier.pressable(21.dp, onClick = onClick).height(42.dp).background(if (on) Ink.ivory else if (bare) Color.Transparent else Ink.ivory.copy(alpha = .12f), RoundedCornerShape(21.dp)).padding(horizontal = if (bare) 8.dp else 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Icon(icon, 17.dp, ink); Txt(text, LocalType.current.label.copy(color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

/** Over a phone's words and queue: the song, small. Its cover goes back to the cover. */
@Composable
private fun SmallHead(s: Song, nav: Nav?, menu: () -> Unit, back: () -> Unit) = Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Box(Modifier.pressable(8.dp, onClick = back).semantics { contentDescription = tr("Cover") }) { Art(s.title, s.art, 46.dp, round = s.live, radius = 8.dp, sign = if (s.live) MusicIcons.radio else MusicIcons.note) }
    SongSaid(s, nav, 17, Modifier.weight(1f))
    Heart(s); Disc(MusicIcons.dots, tr("More"), menu)
}

/** Whether [art] is too small to be as wide as [width] without a blur, or isn't to be had; null until that is known. */
@Composable
private fun smallCover(art: String?, width: Dp): Boolean? {
    val context = coil3.compose.LocalPlatformContext.current; val px = with(androidx.compose.ui.platform.LocalDensity.current) { width.roundToPx() }
    return produceState<Boolean?>(if (art == null) true else null, art, px) {
        if (art == null) { value = true; return@produceState }
        // Asked for at half that, and never made larger: a smaller one comes as it is.
        val got = (coil3.SingletonImageLoader.get(context).execute(coil3.request.ImageRequest.Builder(context).data(art).size(px / 2, px / 2).precision(coil3.size.Precision.INEXACT).build()) as? coil3.request.SuccessResult)?.image
        value = got == null || minOf(got.width, got.height) < px * .4f
    }.value
}

/** A station's sign, in the place of where a song is. */
@Composable
private fun LiveSign(modifier: Modifier = Modifier) = Row(modifier.background(Ink.chili.copy(alpha = .2f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 5.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
    Box(Modifier.size(7.dp).background(Ink.chili, CircleShape)); Txt(tr("Live"), LocalType.current.small.copy(color = Ink.chili, fontWeight = FontWeight.Bold))
}

/**
 * A phone's cover: from edge to edge at the top, melting into its own colour; a picture too small for that, or a station's, in a frame. Under
 * it the line being sung (its place is kept, so nothing moves; touched, the words fill the screen: [fill]), the song and who it is by.
 */
@Composable
private fun CoverPart(s: Song, nav: Nav?, w: WordsNow, modifier: Modifier, close: () -> Unit, menu: () -> Unit, fill: () -> Unit) = BoxWithConstraints(modifier) {
    val maxWidth = maxWidth; val maxHeight = maxHeight; val type = LocalType.current; val still = LocalStore.current.light
    // Null while its size isn't known: nothing is drawn in a frame only to fill the top.
    val small = if (s.live) true else smallCover(s.art, maxWidth)
    if (small == false) {
        val high = minOf(maxHeight - 60.dp, maxWidth * 1.25f)
        val melts = if (still) Modifier.drawWithContent { drawContent(); drawRect(Brush.verticalGradient(.6f to Color.Transparent, 1f to Ink.base)) }
            else Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent { drawContent(); drawRect(Brush.verticalGradient(0f to Color.Black, .58f to Color.Black, .82f to Color.Black.copy(alpha = .4f), 1f to Color.Transparent), blendMode = BlendMode.DstIn) }
        Box(Modifier.fillMaxWidth().height(high).then(melts)) { Poster(Title(s.title, s.art!!, "music", s.art), maxWidth, high, url = s.art, radius = 0.dp) }
        // The clock and the buttons are read over a pale one.
        Box(Modifier.fillMaxWidth().height(130.dp).background(Brush.verticalGradient(listOf(Ink.base.copy(alpha = .4f), Color.Transparent))))
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().clearOfTop().padding(horizontal = PhoneEdge).padding(top = 12.dp), Arrangement.SpaceBetween) { Disc(Icons.down, tr("Close"), close); Disc(MusicIcons.dots, tr("More"), menu) }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = PhoneEdge, vertical = 14.dp), Alignment.Center) {
            if (small == true) Art(s.title, s.art, minOf(this.maxWidth, this.maxHeight, 340.dp).coerceAtLeast(0.dp), round = s.live, radius = 16.dp, sign = if (s.live) MusicIcons.radio else MusicIcons.note)
        }
        if (w.lyrics?.timed == true) Box(Modifier.padding(horizontal = PhoneEdge - 6.dp).fillMaxWidth().pressable(10.dp, onClick = fill).padding(horizontal = 6.dp).height(46.dp).semantics { contentDescription = tr("Lyrics") }, Alignment.BottomStart) {
            val line = w.lyrics.lines.getOrNull(sungLine(w).value)?.second.orEmpty().ifBlank { "♪" }
            Txt(line, type.label.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = Ink.ivory.copy(alpha = .8f), textDirection = TextDirection.Content), maxLines = 2)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = PhoneEdge).padding(top = 12.dp, bottom = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { SongSaid(s, nav, 27, Modifier.weight(1f)); Heart(s) }
    }
}

/**
 * The song's words as it plays: the line sung lit and kept in sight; a line pressed is played from. Gone through by hand they stay where
 * they are put, and Now singing goes on with the song (on a remote, leaving them does). [moving]: with a bar to have them earlier or later. [large]: they fill a phone; [quiet]: nothing is
 * around them, and a touch brings that back, not another line.
 */
@Composable
internal fun LyricsPart(s: Song, w: WordsNow, moving: Boolean, modifier: Modifier, moved: () -> Unit, large: Boolean = false, quiet: (() -> Unit)? = null, find: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val m = store.music; val p = m.player; val l = w.lyrics; val wide = LocalWide.current
    if (l == null) return Box(modifier, Alignment.Center) {
        if (!w.asked) Busy() else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Txt(tr("No words for this song"), type.body.copy(textAlign = TextAlign.Center), maxLines = 3)
            Button(tr("Find lyrics"), Icons.search, onClick = find)
        }
    }
    val now by sungLine(w); val list = rememberLazyListState()
    // By hand: scrolled, or gone along by keys or a remote. A finger that only lands on a line, or turns the page, leaves them following.
    var follow by remember(s.key) { mutableStateOf(true) }
    val dragged by list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) { if (dragged) follow = false }
    // On a television or a weak device it goes there at once: a glide draws the whole screen for each of its frames.
    // So too when the words are first shown: they begin at the line sung.
    // Its height comes while the page is being laid out, where a list can't be scrolled (it closed the app): asked for there, or done with the next frame.
    var there by remember(l) { mutableStateOf(false) }; val hushed by rememberUpdatedState(quiet)
    LaunchedEffect(l, w.shift, store.light, follow) { if (follow) snapshotFlow { now to list.layoutInfo.viewportSize.height }.collectLatest { (n, high) -> if (n >= 0 && high > 0) (-high / 3).let { up -> val at = there; there = true; if (store.light || !at) list.requestScrollToItem(n, up) else { withFrameNanos {}; list.animateScrollToItem(n, up) } } } }
    val fades = if (store.light) Modifier else Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent(); drawRect(Brush.verticalGradient(0f to if (list.canScrollBackward) Color.Transparent else Color.Black, .14f to Color.Black, .84f to Color.Black, 1f to if (list.canScrollForward) Color.Transparent else Color.Black), blendMode = BlendMode.DstIn)
    }
    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth().then(if (quiet != null) Modifier.pointerInput(Unit) { detectTapGestures { hushed?.invoke() } } else Modifier)) {
            LazyColumn(Modifier.fillMaxSize().then(fades).onFocusChanged { if (store.platform.keys && !it.hasFocus && store.platform.isTv) follow = true }
                .pointerInput(Unit) { awaitPointerEventScope { while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Scroll) follow = false } }, list, contentPadding = PaddingValues(vertical = 40.dp)) {
                itemsIndexed(l.lines) { i, (at, words) ->
                    val lit = i == now
                    // The line sung in full ink, the rest faint; no box around it.
                    Txt(words.ifEmpty { "♪" }, type.title.copy(fontSize = if (large) 30.sp else if (wide) 28.sp else 24.sp, lineHeight = if (large) 38.sp else if (wide) 36.sp else 31.sp, fontWeight = FontWeight.Bold, textDirection = TextDirection.Content, color = if (lit || !l.timed) Ink.ivory else Ink.ivory.copy(alpha = if (i < now) .3f else .42f)),
                        Modifier.fillMaxWidth().then(if (at != null) Modifier.pressable(8.dp, onFocus = { if (hushed == null && store.platform.keyed) follow = false }) { hushed?.let { it(); return@pressable }; p.seek((at + w.shift).coerceAtLeast(0)); follow = true } else Modifier).padding(vertical = 8.dp), maxLines = 6)
                }
                if (m.lyrics.from(s) == "lrclib") item { Txt(tr("Words from LRCLIB"), type.small, Modifier.padding(vertical = 10.dp)) }
            }
            if (!follow && l.timed && !store.platform.isTv) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).pressable(19.dp) { follow = true }.background(Ink.ivory, RoundedCornerShape(19.dp)).padding(horizontal = 16.dp, vertical = 9.dp)) {
                Txt(tr("Now singing"), type.label.copy(color = Ink.base, fontSize = 13.sp))
            }
        }
        if (moving && l.timed) MoveWords(s, moved)
    }
}

/** How much later (or earlier) words come: "0.5 s later". */
internal fun shiftSaid(ms: Long): String {
    val by = abs(ms).let { "${it / 1000}" + if (it % 1000 == 0L) "" else ".${it % 1000 / 100}" }
    return if (ms == 0L) tr("On time") else if (ms > 0) tr("{1} s later", by) else tr("{1} s earlier", by)
}

/** Under the words while they are put right: earlier, later, and how far they are. */
@Composable
private fun MoveWords(s: Song, done: () -> Unit) {
    val m = LocalStore.current.music; val type = LocalType.current; val own = m.saved.wordsFor(s); val at = own?.shift ?: 0; val first = remember { FocusRequester() }
    fun by(ms: Long) = m.setWords(s, own?.text, own?.from, (at + ms).coerceIn(-30_000, 30_000))
    if (LocalStore.current.platform.keys) LaunchedEffect(Unit) { first.take() }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp).background(Ink.ivory.copy(alpha = .1f), RoundedCornerShape(18.dp)).padding(10.dp), Arrangement.spacedBy(8.dp)) {
        Txt(shiftSaid(at), type.label.copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Button(tr("Earlier"), modifier = Modifier.weight(1f).focusRequester(first)) { by(-500) }
            Button(tr("Later"), modifier = Modifier.weight(1f)) { by(500) }
            Button(tr("Done"), look = Look.Primary, modifier = Modifier.weight(1f), onClick = done)
        }
    }
}

/** One of the queue's songs still to come: [key] tells the same song twice apart. */
@Immutable private class Coming(val key: String, val song: Song)
private fun coming(songs: List<Song>): List<Coming> {
    val seen = HashMap<String, Int>()
    // Counted from the end: a song played, gone from the front, changes no other's.
    return songs.asReversed().map { s -> val n = (seen[s.key] ?: 0) + 1; seen[s.key] = n; Coming(s.key + "#" + n, s) }.asReversed()
}

/**
 * What plays and what comes next: a touch plays it; its handle, or it held, takes it to another place; swiped away it is gone, and ⋮ has
 * the rest (on a phone its handle, touched). A remote's OK plays, held it opens the menu.
 */
@Composable
private fun QueuePart(nav: Nav?, modifier: Modifier, /** Under the song's own name, small: with Shuffle and Repeat, and each song's menu behind its handle. */ phone: Boolean = false) {
    val store = LocalStore.current; val m = store.music; val p = m.player; val type = LocalType.current; val tv = store.platform.isTv
    val s = p.now ?: return
    val next by remember(p) { derivedStateOf { coming(p.queue.songs.drop(p.queue.at + 1)) } }
    val rows = next
    val grid = rememberLazyGridState()
    BoxWithConstraints(modifier) {
        val a = rememberGridArranging(grid, 1, maxWidth, 0.dp, 0.dp, { rows.map { it.key } }) { got -> val by = rows.associateBy { it.key }; p.arrangeAfter(got.mapNotNull { by[it]?.song }) }
        // Let go, it stays where it is.
        var carried by remember { mutableStateOf(false) }
        LaunchedEffect(a.dragging) { if (a.dragging) carried = true else if (carried) { carried = false; a.done() } }
        fun at(k: String) = coming(p.queue.songs.drop(p.queue.at + 1)).indexOfFirst { it.key == k }.let { if (it < 0) null else p.queue.at + 1 + it }
        fun menu(c: Coming) { nav?.sheet = menuOf(c.song.title, c.song.artist, listOf(
            Doing(tr("Play it"), Icons.play) { at(c.key)?.let(p::playAt) },
            Doing(tr("Play next"), Icons.next) { at(c.key)?.let { p.move(it, p.queue.at + 1) } }.takeIf { rows.firstOrNull()?.key != c.key },
            Doing(tr("Arrange"), MusicIcons.sort) { a.hold(c.key) }.takeIf { rows.size > 1 },
            Doing(tr("Add to a playlist"), Icons.plus, 2) { addToSheet(store, nav, listOf(c.song)) },
            Doing(tr("Take out of the queue"), Icons.close, danger = true) { at(c.key)?.let(p::remove) },
        ), main = true) { Art(c.song.title, c.song.art, 56.dp, round = c.song.live, radius = 10.dp) } }
        Column(Modifier.fillMaxSize()) {
            if (!phone) QueueSong(s, true, Modifier) {}
            else if (!s.live) Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp), Arrangement.spacedBy(10.dp)) {
                TogglePill(tr("Shuffle"), MusicIcons.shuffle, p.queue.shuffled, Modifier.weight(1f)) { p.shuffle() }
                TogglePill(if (p.queue.repeat == Repeat.One) tr("Repeat one") else tr("Repeat"), if (p.queue.repeat == Repeat.One) MusicIcons.repeatOne else MusicIcons.repeat, p.queue.repeat != Repeat.Off, Modifier.weight(1f)) { p.repeat() }
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Txt(p.queue.radio?.let { tr("Radio from {1}", it.title) } ?: p.queue.from?.let { tr("Next from {1}", it.name) } ?: tr("Next"), type.row.copy(fontSize = 18.sp), Modifier.weight(1f))
                val sum = remember(rows, Lang.code) { rows.map { it.song }.let { l -> listOfNotNull(counted(l.size, "song"), lasting(l)).joinToString(" · ") } }
                if (rows.isNotEmpty() && !phone) Txt(sum, type.small)
            }
            val foot: @Composable () -> Unit = { Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 2.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                if (rows.any { !it.song.live } || !s.live) HeadPill(Icons.plus, tr("Save as playlist")) {
                    val all = p.queue.songs.filter { !it.live }
                    if (all.isNotEmpty()) { val name = p.queue.from?.name ?: p.queue.radio?.let { tr("Radio from {1}", it.title) } ?: tr("My playlist {1}", m.saved.lists.size + 1); m.newList(name, all); store.notice = tr("Added to {1}", name) }
                }
                if (rows.isNotEmpty()) HeadPill(Icons.close, tr("Clear queue")) {
                    nav?.sheet = Sheet(tr("Clear the queue?"), tr("The song playing goes on, and stops at its end"), listOf(tr("Keep it") to {}, tr("Clear queue") to { p.clearAfter() }))
                }
            } }
            if (rows.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { Txt(tr("Nothing else in the queue"), type.body.copy(textAlign = TextAlign.Center), maxLines = 3) }
            else LazyVerticalGrid(GridCells.Fixed(1), Modifier.weight(1f).fillMaxWidth(), grid, contentPadding = PaddingValues(vertical = 4.dp)) {
                items(a.shown(rows) { it.key }, key = { it.key }) { c ->
                    val me = a.moving == c.key
                    Box(arranged(a, c.key, rows)) {
                        QueueSong(c.song, false, (if (store.platform.hasTouch && a.moving == null) Modifier.swipeSideways(c.key) { at(c.key)?.let(p::remove) } else Modifier)
                            .pressable(12.dp, onLong = if (tv) ({ menu(c) }) else null) { if (a.moving != null) a.done() else at(c.key)?.let(p::playAt) }
                            .then(if (me) Modifier.background(Ink.panel, RoundedCornerShape(12.dp)).border(1.5.dp, Ink.pandan, RoundedCornerShape(12.dp)) else Modifier)) {
                            if (!tv) {
                                if (!phone) Tap(MusicIcons.dots, size = 18.dp, tint = Ink.mute, said = tr("More")) { menu(c) }
                                // By its handle it is taken at once; on a phone a touch on it is what else can be done.
                                Box((if (phone) Modifier.pressable(12.dp) { menu(c) } else Modifier).pointerInput(c.key) {
                                    detectDragGestures({ a.hold(c.key); a.dragStart(c.key) }, { a.dragEnd(); a.done() }, { a.dragEnd(); a.done() }) { ch, by -> ch.consume(); a.dragAt += by; a.follow(); if (!a.pushing && a.edge() != 0f) a.pushing = true }
                                }.size(40.dp, 44.dp).semantics { contentDescription = tr("Arrange") }, Alignment.Center) { Icon(MusicIcons.grip, 20.dp, if (me) Ink.pandan else Ink.mute) }
                            }
                        }
                        ArrangeArrows(a, c.key)
                    }
                }
                if (phone) item(key = "foot") { foot() }
            }
            if (!phone || rows.isEmpty()) foot()
        }
    }
}

/** Shuffle and Repeat over a phone's queue: in ivory while on. */
@Composable
private fun TogglePill(text: String, icon: ImageVector, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ink = if (on) Ink.base else Ink.ivory
    Row(modifier.pressable(21.dp, onClick = onClick).height(42.dp).background(if (on) Ink.ivory else Ink.ivory.copy(alpha = .12f), RoundedCornerShape(21.dp)).padding(horizontal = 10.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        Icon(icon, 18.dp, ink); Txt(text, LocalType.current.label.copy(color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

/** A line of the queue: its cover, name and artist, and what is at its end. */
@Composable
private fun QueueSong(s: Song, now: Boolean, modifier: Modifier, end: @Composable RowScope.() -> Unit) {
    val type = LocalType.current; val store = LocalStore.current
    Row(modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Art(s.title, s.art, 46.dp, round = s.live, radius = 6.dp, sign = if (s.live) MusicIcons.radio else MusicIcons.note)
        Column(Modifier.weight(1f)) {
            Txt(s.title, type.label.copy(color = if (now) Ink.pandan else Ink.ivory))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { if (store.playsOffline(s)) OfflineMark(13.dp); Txt(s.artist ?: if (s.live) tr("Live") else "", type.small) }
        }
        if (now) Icon(MusicIcons.note, 18.dp, Ink.pandan)
        end()
    }
}

/**
 * Other words for a song: looked for at LRCLIB by any words, pasted, or moved in time; or back to those found by themselves. [picked]: some
 * are chosen (true: to be put earlier or later).
 */
@Composable
private fun FindLyrics(s: Song, now: WordsNow, close: () -> Unit, picked: (Boolean) -> Unit) {
    val store = LocalStore.current; val m = store.music; val type = LocalType.current; val tv = store.platform.isTv; val own = m.saved.wordsFor(s)
    val query = rememberTextFieldState(listOfNotNull(s.title, s.artist).joinToString(" ")); var asked by remember { mutableStateOf(query.text.toString()) }; var again by remember { mutableIntStateOf(0) }
    var found by remember { mutableStateOf<List<WordsFound>?>(null) }; var failed by remember { mutableStateOf<String?>(null) }
    var pasting by remember { mutableStateOf(false) }; val typed = rememberTextFieldState(); val scope = rememberCoroutineScope()
    // Those that follow the song, or the words alone; and a file chosen, looked at before it is used.
    var which by remember { mutableIntStateOf(0) }; var file by remember { mutableStateOf<WordsFile?>(null) }
    fun open() { if (!store.platform.pickFiles(setOf("lrc", "txt")) { got -> scope.launch { val w = wordsIn(store.platform, got); if (w == null) store.notice = tr("That file has no words") else file = w } }) store.notice = tr("This device has nothing to choose a file with") }
    fun up() { if (file != null) file = null else if (pasting) pasting = false else close() }
    LaunchedEffect(asked, again) {
        found = null; failed = null
        if (asked.isBlank()) { found = emptyList(); return@LaunchedEffect }
        try { found = m.lyrics.find(asked) } catch (e: CancellationException) { throw e } catch (_: Throwable) { failed = tr("It didn't answer"); found = emptyList() }
    }
    store.platform.BackHandler(true) { up() }
    val back = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { back.take() }
    Box(Modifier.fillMaxSize().background(Ink.base).pointerInput(Unit) { detectTapGestures { } }.keepsFocus(), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize().clearOfTop().navigationBarsPadding().imePadding().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Box(Modifier.focusRequester(back).pressable(22.dp) { up() }.size(44.dp).semantics { contentDescription = tr("Back") }, Alignment.Center) { Icon(Icons.back, 22.dp) }
                Art(s.title, s.art, 48.dp, radius = 8.dp)
                Column(Modifier.weight(1f)) { Txt(file?.name ?: if (pasting) tr("Write or paste your own") else tr("Find lyrics"), type.title.copy(fontSize = 21.sp, lineHeight = 25.sp), maxLines = 2); Txt(listOfNotNull(s.title, s.artist).joinToString(" · "), type.small) }
            }
            file?.let { f ->
                Row(Modifier.padding(bottom = 12.dp).background(Ink.pandan.copy(alpha = .14f), RoundedCornerShape(12.dp)).padding(horizontal = 11.dp, vertical = 6.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                    Icon(Icons.check, 14.dp, Ink.pandan); Txt(counted(f.words.lines.size, "line") + " · " + if (f.words.timed) tr("follows the song") else tr("words only"), type.small.copy(color = Ink.pandan, fontWeight = FontWeight.SemiBold))
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth().background(Ink.raised, RoundedCornerShape(18.dp)), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
                    itemsIndexed(f.words.lines) { _, (at, words) -> Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(12.dp)) {
                        if (f.words.timed) Txt(at?.let(::length).orEmpty(), type.small, Modifier.widthIn(min = 38.dp))
                        Txt(words.ifEmpty { "♪" }, type.body.copy(color = Ink.ivory, textDirection = TextDirection.Content), Modifier.weight(1f), maxLines = 6)
                    } }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), Arrangement.spacedBy(10.dp)) {
                    Button(tr("Another file"), modifier = Modifier.weight(1f)) { open() }
                    Button(tr("Use these"), look = Look.Primary, modifier = Modifier.weight(1f)) { m.setWords(s, f.text, null); picked(false) }
                }
                return@Column
            }
            if (pasting) {
                Box(Modifier.weight(1f, fill = false)) { WordsField(typed, tr("The song's words. Times such as [01:23.45] are followed."), SongWords.MOST, 16, Ink.raised) }
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), Arrangement.spacedBy(10.dp)) {
                    Button(tr("Paste"), modifier = Modifier.weight(1f)) { store.platform.pasted()?.trim()?.takeIf { it.isNotEmpty() }?.let { typed.setTextAndPlaceCursorAtEnd(it.take(SongWords.MOST)) } ?: run { store.notice = tr("Nothing to paste") } }
                    Button(tr("Save"), look = Look.Primary, modifier = Modifier.weight(1f), enabled = typed.text.isNotBlank()) { typed.text.toString().trim().takeIf { parseLyrics(it) != null }?.let { m.setWords(s, it, null); picked(false) } }
                }
                return@Column
            }
            Field(query, tr("Song, artist"), Modifier.fillMaxWidth(), icon = Icons.search) { asked = query.text.toString().trim(); again++ }
            val all = found; val using = m.lyrics.text(s); val got = remember(all, which) { all?.filter { which == 0 || it.timed == (which == 1) } }
            if (!all.isNullOrEmpty()) SwitchLine(listOf(tr("All"), tr("Follow the song"), tr("Words only")), which, Modifier.padding(top = 12.dp), 42.dp) { which = it }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                item(key = "found") {
                    if (got == null) Box(Modifier.fillMaxWidth().height(120.dp), Alignment.Center) { Busy() }
                    else if (got.isEmpty()) Txt(failed ?: tr("Nothing found"), type.body.copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth().padding(vertical = 24.dp), maxLines = 3)
                    else MenuCard(got.map { r -> MenuRow(r.title, note = listOfNotNull(r.artist, r.album, length(r.ms).takeIf { r.ms > 0 }, if (r.timed) tr("follows the song") else tr("words only")).joinToString(" · "), one = r.text == using) { m.setWords(s, r.text, "lrclib"); picked(false) } })
                }
                item(key = "own") { MenuCard(listOfNotNull(
                    if (!tv) MenuRow(tr("Write or paste your own"), Icons.edit, tr("Synced to your other devices")) { pasting = true } else null,
                    if (!tv) MenuRow(tr("Open a file"), Icons.folder, tr(".lrc or .txt, from this device")) { open() } else null,
                    if (now.lyrics?.timed == true) MenuRow(tr("Earlier or later"), Icons.clock, tr("Move the words if they come at the wrong time"), value = shiftSaid(now.shift).takeIf { now.shift != 0L }) { picked(true) } else null,
                    if (own != null) MenuRow(tr("Back to the ones found by themselves"), Icons.refresh) { m.setWords(s, null, null); picked(false) } else null,
                ).ifEmpty { return@item }) }
            }
        }
    }
}

/** A file of words the person chose: its [name], its [text], and what it reads as. */
@Immutable internal class WordsFile(val name: String, val text: String, val words: Lyrics)
/** The words in the first of [files]; null where there are none to read. Copies made for this app are taken away. */
internal suspend fun wordsIn(platform: Platform, files: List<PickedFile>): WordsFile? {
    val f = files.firstOrNull() ?: return null
    try {
        val b = if (platform.fileSize(f.path) > 1_000_000) null else platform.readBytes(f.path)
        if (b == null || b.isEmpty()) return null
        // A film, a picture: not words, whatever its name ends in.
        val text = platform.textOf(b).takeIf { '\u0000' !in it }?.trim()?.take(SongWords.MOST) ?: return null
        return parseLyrics(text)?.let { WordsFile(f.name, text, it) }
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { return null } finally { for (x in files) if (x.copy) platform.delete(x.path) }
}

/** How tall a computer's bar in Music is, with the room its line of time takes above it. */
val MUSIC_BAR = 56.dp

/** The ground of a computer's bar: dark, with a little of the cover's colour. */
@Composable
internal fun barColour(art: String?): Color = rememberCoverColour(art).value.let { if (it == Ink.base) Ink.raised else androidx.compose.ui.graphics.lerp(Ink.raised, it, .35f) }

/**
 * At the foot of a computer's window while music plays, whatever the page, one slim line: what plays, its buttons, its words, queue and loudness, and a cross that stops
 * it and puts the bar away. Where the song is runs along its top edge ([EdgeSeek]). Its cover or name opens the whole screen.
 */
@Composable
fun MusicBar(modifier: Modifier = Modifier) {
    val store = LocalStore.current; val m = store.music; val p = m.player; val s = p.now ?: return
    val nav = remember { NavHolder.nav }; val behind = LocalBehind.current; val shape = RoundedCornerShape(14.dp); val first = MusicFocus.play
    val cover = barColour(s.art)
    BoxWithConstraints(modifier.fillMaxWidth().height(MUSIC_BAR).testTag("music bar").musicFocus()) {
        val roomy = maxWidth >= 740.dp; val tap = 36.dp
        Row(Modifier.fillMaxSize().padding(top = 8.dp).clip(shape).then(if (behind != null) Modifier.then(LiquidGlass(behind, shape, barGlass(cover.takeIf { it != Ink.raised }))) else Modifier.background(cover)).border(1.dp, Ink.ivory.copy(alpha = .1f), shape)
            .padding(start = 4.dp, end = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Row(Modifier.weight(1f), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
                Row(Modifier.weight(1f, fill = false).pressable(10.dp) { m.openNow() }.padding(horizontal = 6.dp, vertical = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Art(s.title, s.art, 34.dp, round = s.live, radius = 6.dp); Column(Modifier.weight(1f, fill = false)) { NowSaid(s, if (roomy && !s.live) ({ BarTime(p) }) else null) } }
                val liked = m.saved.likes(s)
                Tap(if (liked) MusicIcons.heart else MusicIcons.heartLine, liked, 17.dp, said = if (liked) tr("Remove from Liked songs") else tr("Add to Liked songs"), box = tap) { m.like(s) }
            }
            NowButtons(s, first, 32.dp, Modifier, Arrangement.spacedBy(2.dp), box = tap)
            Row(Modifier.weight(1f), Arrangement.spacedBy(0.dp, Alignment.End), Alignment.CenterVertically) {
                // The sleep timer is in the menu, and here while it is on.
                val (sleep, on) = sleepWord()
                if (on && roomy) Tap(BookIcons.moon, true, 17.dp, said = sleep, box = tap) { nav?.let { sleepSheet(store, it) } }
                if (!s.live) Tap(MusicIcons.words, size = 17.dp, said = tr("Lyrics"), box = tap) { m.openNow(NowPart.Lyrics) }
                Tap(MusicIcons.queue, size = 17.dp, said = tr("Queue"), box = tap) { m.openNow(NowPart.Queue) }
                VolumeSign(tap); if (roomy) VolumeLine(Modifier.width(64.dp).padding(end = 6.dp))
                Tap(MusicIcons.dots, size = 17.dp, said = tr("More"), box = tap) { nav?.let { songSheet(store, it, s, sleep = true) } }
                Tap(Icons.close, size = 15.dp, said = tr("Stop"), box = tap) { p.stop() }
            }
        }
        if (!s.live) EdgeSeek(p, Modifier.align(Alignment.TopCenter).padding(horizontal = 14.dp))
    }
}

/** 1:46 / 3:52, after who sings: read from the left whatever is read. */
@Composable
private fun BarTime(p: MusicPlayer) {
    val long = p.durationMs; if (long <= 0) return
    Txt(" · \u2066" + length(playhead(p).value) + " / " + length(long) + "\u2069", LocalType.current.small.copy(color = Ink.ivory.copy(alpha = .7f)))
}

/** Where the song is, thin along [MusicBar]'s top edge. With the mouse on it, thicker, with a knob, and the time where the mouse is; a click or a drag goes there. */
@Composable
private fun EdgeSeek(p: MusicPlayer, modifier: Modifier) {
    val at = playhead(p).value; val long = p.durationMs; val type = LocalType.current; val go by rememberUpdatedState<(Float) -> Unit> { if (long > 0) p.seek((it * long).toLong()) }
    var over by remember { mutableStateOf<Float?>(null) }; var drag by remember { mutableStateOf<Float?>(null) }
    val part = drag ?: if (long > 0) (at.toFloat() / long).coerceIn(0f, 1f) else 0f
    val seen = drag ?: over; val thick by animateDpAsState(if (seen != null) 5.dp else 2.dp)
    val line = Ink.ivory; val lit = Ink.pandan
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { BoxWithConstraints(modifier.fillMaxWidth().height(16.dp)
        .pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(PointerEventPass.Initial)
            over = if (e.type == PointerEventType.Exit) null else if (e.changes.any { it.type == androidx.compose.ui.input.pointer.PointerType.Mouse }) (e.changes.first().position.x / size.width).coerceIn(0f, 1f) else null } } }
        .pointerInput(Unit) { detectTapGestures { go((it.x / size.width).coerceIn(0f, 1f)) } }
        .pointerInput(Unit) { detectDragGestures(onDragStart = { drag = (it.x / size.width).coerceIn(0f, 1f) }, onDragEnd = { drag?.let { go(it) }; drag = null }, onDragCancel = { drag = null }) { c, _ -> drag = (c.position.x / size.width).coerceIn(0f, 1f) } }
        .semantics { progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(part, 0f..1f); setProgress { go(it.coerceIn(0f, 1f)); true } }) {
        Canvas(Modifier.fillMaxSize()) {
            val h = thick.toPx(); val y = size.height / 2; val x = size.width * part
            drawRoundRect(line.copy(alpha = .18f), Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h / 2))
            drawRoundRect(lit, Offset(0f, y - h / 2), Size(x, h), CornerRadius(h / 2)); if (seen != null) drawCircle(lit, 6.dp.toPx(), Offset(x, y))
        }
        // Over the line, inside its ends.
        if (seen != null && long > 0) Box(Modifier.offset(x = (maxWidth * seen - 24.dp).coerceIn(0.dp, maxWidth - 48.dp), y = (-24).dp).width(48.dp), Alignment.Center) {
            Txt(length((seen * long).toLong()), type.small.copy(color = Ink.ivory, textAlign = TextAlign.Center), Modifier.background(Ink.panel, RoundedCornerShape(7.dp)).border(1.dp, Ink.line, RoundedCornerShape(7.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) }
    } }
}

/** The sound off, or on as it was. */
@Composable
private fun VolumeSign(box: Dp) {
    val m = LocalStore.current.music; val v = m.player.volume; var was by remember { mutableFloatStateOf(1f) }
    Tap(if (v > 0f) Icons.sound else Icons.mute, size = 17.dp, said = if (v > 0f) tr("Mute") else tr("Unmute"), box = box) { if (v > 0f) { was = v; m.volume(0f) } else m.volume(was) }
}
@Composable
private fun VolumeLine(modifier: Modifier) { val m = LocalStore.current.music; CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { PartLine(m.player.volume, modifier.semantics { contentDescription = tr("Volume") }, live = true) { m.volume(it) } } }

/** A thin line filled so far, set by a click or a drag; [live]: as it is dragged, not once let go. */
@Composable
private fun PartLine(part: Float, modifier: Modifier, live: Boolean = false, set: (Float) -> Unit) {
    var dragging by remember { mutableStateOf<Float?>(null) }; val now by rememberUpdatedState(set)
    val ink = Ink.ivory
    Canvas(modifier.height(22.dp).pointerInput(Unit) { detectTapGestures { now((it.x / size.width).coerceIn(0f, 1f)) } }.pointerInput(Unit) {
        fun to(x: Float) { val f = (x / size.width).coerceIn(0f, 1f); dragging = f; if (live) now(f) }
        detectDragGestures(onDragStart = { to(it.x) }, onDragEnd = { dragging?.let { now(it) }; dragging = null }, onDragCancel = { dragging = null }) { c, _ -> to(c.position.x) }
    }) {
        val y = size.height / 2; val h = 3.dp.toPx(); val x = size.width * (dragging ?: part).coerceIn(0f, 1f)
        drawRoundRect(ink.copy(alpha = .22f), Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h / 2))
        drawRoundRect(ink, Offset(0f, y - h / 2), Size(x, h), CornerRadius(h / 2)); drawCircle(ink, (if (dragging != null) 7 else 5).dp.toPx(), Offset(x, y))
    }
}

/** Where Now Playing finds the app's Nav (it lies over every page). */
object NavHolder { var nav: Nav? = null }
