package com.streamlah

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.input.key.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.gestures.animateScrollBy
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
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
import androidx.compose.ui.layout.onGloballyPositioned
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
private fun nowDos(s: Song, nav: Nav?, options: () -> Unit, find: () -> Unit): List<HeadDo> {
    val store = LocalStore.current; val m = store.music; val liked = m.saved.likes(s); val (sleep, on) = sleepWord()
    return listOfNotNull(
        HeadDo(if (liked) tr("Liked") else tr("Like"), if (liked) MusicIcons.heart else MusicIcons.heartLine, liked) { m.like(s) },
        if (!s.live) HeadDo(tr("Add to a playlist"), Icons.plus) { nav?.let { addToSheet(store, it, listOf(s)) } } else null,
        HeadDo(sleep, BookIcons.moon, on) { nav?.let { sleepSheet(store, it) } },
        if (s.live) null else if (m.lyrics.now(s) != null) HeadDo(tr("Lyrics options"), MusicIcons.words) { options() } else HeadDo(tr("Find lyrics"), Icons.search) { find() },
        // In a room, who listens is shown beside these ([RoomStrip]).
        if (!s.live && s.source != Books.SOURCE && LocalWide.current && !m.together.active) HeadDo(tr("Listen together"), Icons.people) { nav?.together = true } else null,
    )
}

/** Shuffle, back, play, on and repeat: left to right whatever is read, as the player's are. */
@Composable
private fun NowButtons(s: Song, first: FocusRequester, big: Dp = 68.dp, modifier: Modifier = Modifier.fillMaxWidth(), arrange: Arrangement.Horizontal = Arrangement.SpaceBetween, /** Back, play and on alone: shuffle and repeat are with the queue. */ few: Boolean = false, box: Dp = 44.dp, /** Where a remote's Right goes from the last of them. */ past: FocusRequester? = null) {
    val p = LocalStore.current.music.player; val last = if (past != null) Modifier.focusProperties { right = past } else Modifier
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { Row(modifier, arrange, Alignment.CenterVertically) {
        // In a room the queue is everyone's: neither shuffled nor gone round.
        if (!s.live && !few && p.together == null) Tap(MusicIcons.shuffle, p.queue.shuffled, said = tr("Shuffle"), box = box) { p.shuffle() }
        Tap(Icons.previous, size = big * .42f, said = tr("Previous song"), box = box) { p.previous() }
        // In ink, not the accent: the accent marks what is switched on.
        Box(Modifier.focusRequester(first).pressable(big / 2) { p.toggle() }.size(big).then(LocalNow.current.let { n -> if (n?.lined == true) Modifier.border(1.5.dp, n.ink, CircleShape) else Modifier.background(nowInk, if (n?.square == true) RoundedCornerShape(0.dp) else CircleShape) }).semantics { contentDescription = if (p.playing) tr("Pause") else tr("Play") }, Alignment.Center) {
            if (p.buffering && p.playing) Busy(Modifier.width(big * .56f)) else Icon(if (p.playing) Icons.pause else Icons.play, big * .44f, if (LocalNow.current?.lined == true) nowInk else nowOn)
        }
        Tap(Icons.next, size = big * .42f, said = tr("Next song"), box = box, modifier = if (s.live) last else Modifier) { p.next() }
        if (!s.live && !few && p.together == null) Tap(if (p.queue.repeat == Repeat.One) MusicIcons.repeatOne else MusicIcons.repeat, p.queue.repeat != Repeat.Off, said = if (p.queue.repeat == Repeat.One) tr("Repeat one") else tr("Repeat all"), box = box, modifier = last) { p.repeat() }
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
        // One with no words opens on the queue, as does a look that says them itself; asked for, that there are none is said.
        asked == null && (words.lyrics == null || m.tones.style.says) -> NowPart.Queue
        else -> NowPart.Lyrics
    }
    fun show(to: NowPart) { before = part; asked = to }
    // Over the player: its sound, its looks, or its words' options.
    var over by remember { mutableStateOf<NowOver?>(null) }
    var finding by remember { mutableStateOf(false) }; var moving by remember(s.key) { mutableStateOf(false) }
    LaunchedEffect(s.key) { finding = false; if (over == NowOver.Words) over = null }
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
    val options = { over = NowOver.Words }; val dos = nowDos(s, nav, options) { finding = true }
    val from: @Composable (Modifier, TextAlign) -> Unit = { mod, side ->
        if (m.together.active) Box(mod, if (side == TextAlign.Center) Alignment.Center else Alignment.CenterStart) { RoomStrip(nav) } else
        Column(mod, horizontalAlignment = if (side == TextAlign.Center) Alignment.CenterHorizontally else Alignment.Start) {
            Txt(p.queue.from?.let { tr("Playing from {1}", it.kind.label) } ?: p.queue.radio?.let { tr("Radio from {1}", it.title) } ?: tr("Now playing"), type.small.copy(textAlign = side, color = nowInk.copy(alpha = .7f)))
            p.queue.from?.let { Txt(it.name, type.label.copy(textAlign = side)) }
        }
    }
    // How it looks ([MusicLook.kt]); a station's page is as it always was, but for the radio.
    val tones = m.tones; val style = if (s.live && !(tones.style.scene == PlayerLook.KitchenRadio && tones.style.cover == null)) LookStyle() else tones.style; val hues = if (style.asEver) PlainHues else rememberCoverHues(s.art)
    val paint = remember(style, hues, Ink.pandan) { style.paint(hues, Ink.pandan) }
    val pane: @Composable (NowPart, Modifier) -> Unit = { which, mod ->
        when (which) {
            NowPart.Queue -> QueuePart(nav, mod, phone = !wide)
            NowPart.Cover -> {}
            NowPart.Lyrics -> LyricsPart(s, words, moving, mod, { moving = false }, whole, if (whole && !shown) ({ shown = true }) else null, huge = wide && style.sung == LookWords.Big && style.scene != PlayerLook.Quiet, middle = wide && paint != null && style.scene == PlayerLook.Quiet && style.cover == null) { finding = true }
        }
    }
    val life by androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val coverSeen = wide || part == NowPart.Cover
    val turning = rememberTurning(p.playing && style.moves, !store.light && coverSeen && !finding && life.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) { p.heard(it) }
    val head = playhead(p); val live = remember(p, turning) { LookLive(turning, part = { val long = p.durationMs; if (long > 0) (head.value.toFloat() / long).coerceIn(0f, 1f) else 0f }) }
    val scene by animateFloatAsState(if (coverSeen) 1f else 0f, tween(if (store.light) 0 else 260))
    // The clock and the battery are read on a light look, too.
    paint?.let { pt -> DisposableEffect(pt.light, Ink.light) { store.platform.bars(pt.light, store.prefs.hideBar); onDispose { store.platform.bars(Ink.light, store.prefs.hideBar) } } }
    val looks = { over = NowOver.Looks }
    // Closed, a remote is back on what opened it.
    val toPane = remember { FocusRequester() }; val toHead = remember { FocusRequester() }; val toSound = remember { FocusRequester() }; val toLooks = remember { FocusRequester() }; var wasOver by remember { mutableStateOf<NowOver?>(null) }
    if (store.platform.keys) LaunchedEffect(over) { val was = wasOver; wasOver = over; if (over == null && was != null) (if (!wide || was == NowOver.Words) first else if (was == NowOver.Sound) toSound else toLooks).take() }
    val menu = { nav?.let { n -> songSheet(store, n, s, find = { finding = true }, options = options, look = looks) }; Unit }
    Box(modifier.fillMaxSize().onSizeChanged { tall = it.height.toFloat().coerceAtLeast(1f) }
        .then(if (wide || finding || whole || over != null) Modifier else Modifier.pullsDown(drop, scope, { tall }) { p.open = false })
        .graphicsLayer { translationY = drop.value; if (drop.value > 0f) { shape = RoundedCornerShape(28.dp); clip = true } }.onGloballyPositioned { live.page = it }.then(if (paint == null) Modifier.coverLight(s.title, s.art, if (wide) .95f else 1.15f) else Modifier.background(paint.low)).keepsFocus()) {
        if (paint != null) LookGround(s, style, paint, live, { scene }, wide = wide)
        Dressed(style, paint) {
        if (wide) BoxWithConstraints { val roomy = maxWidth >= 1100.dp; val full = paint == null || style.full; val side = wideSide(maxWidth, maxHeight)
            // A cover that is the whole left side, going out into the page; null until its size is known, and true for one too small for it.
            val melting = if (s.live) true else if (full) smallCover(s.art, side) else null
            if (melting == false) WideMelt(s, side, maxHeight, paint)
            Column(Modifier.fillMaxSize().clearOfTop().navigationBarsPadding().padding(horizontal = 40.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Tap(Icons.down, size = 26.dp, said = tr("Close")) { p.open = false }
                if (!s.live) listOf(NowPart.Lyrics, NowPart.Queue).let { l -> SlidingChoice(l.map { it.label }, l.indexOf(part), ground = nowInk.copy(alpha = .1f), focus = toHead) { show(l[it]) } }
                if (roomy) from(Modifier.weight(1f), TextAlign.Start) else if (m.together.active) from(Modifier, TextAlign.Start)
                Row(Modifier.weight(3f, fill = true).horizontalScroll(rememberScrollState()).padding(3.dp), Arrangement.spacedBy(8.dp, Alignment.End)) {
                    if (!s.live) { HeadPill(SoundIcons.sliders, tr("Sound"), tones.now.plays != null, modifier = Modifier.focusRequester(toSound)) { over = NowOver.Sound }; HeadPill(Icons.palette, tr("Player's look"), modifier = Modifier.focusRequester(toLooks)) { looks() } }
                    for (d in dos) WordPill(d)
                }
                Tap(MusicIcons.dots, said = tr("More")) { nav?.let { n -> songSheet(store, n, s, look = looks) } }
            }
            // What it is drawn as alone at the left, as large as it fits; at the right its words (or what comes next), its name and the buttons. Quiet is words alone, in the middle.
            val quiet = paint != null && style.scene == PlayerLook.Quiet && style.cover == null
            Row(Modifier.fillMaxSize(), Arrangement.spacedBy(48.dp, Alignment.CenterHorizontally)) {
                if (!quiet) BoxWithConstraints(Modifier.weight(1.2f).fillMaxHeight().padding(bottom = 20.dp), contentAlignment = if (style.scene == PlayerLook.KitchenRadio && style.cover == null) Alignment.BottomCenter else Alignment.Center) {
                    if (melting == false || style.fills) {}
                    else if (full) { if (melting == true) Art(s.title, s.art, minOf(maxWidth, maxHeight, 460.dp), round = s.live, radius = 12.dp, sign = if (s.live) MusicIcons.radio else MusicIcons.note) }
                    // Its words are beside it here: what has no cover of its own on a phone has one.
                    else if (paint != null) LookCoverArt(s, if (style.bare()) style.copy(cover = LookCover.Square) else style, paint, live, minOf(maxWidth, 720.dp), minOf(maxHeight, if (style.bare()) 560.dp else 720.dp), lookSaid(s, words, style), store.light)
                }
                Column((if (quiet) Modifier.widthIn(max = 760.dp) else Modifier).weight(1f, fill = !quiet).fillMaxHeight().padding(bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    // With a remote a long queue needn't be gone through: left of it is the play button, right of the last button is the queue again.
                    pane(part, Modifier.weight(1f).fillMaxWidth().focusRequester(toPane).focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Left || requestedFocusDirection == FocusDirection.Right) first.requestFocus() } }.focusGroup())
                    // And above where the song is, the buttons at the top.
                    Column(Modifier.fillMaxWidth().focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Up && !s.live) toHead.requestFocus() } }.focusGroup(), horizontalAlignment = Alignment.CenterHorizontally) {
                        SongSaid(s, nav, 26, Modifier.padding(top = 14.dp), middle = quiet)
                        if (s.live) LiveSign(Modifier.align(Alignment.Start).padding(top = 12.dp)) else Box(Modifier.padding(top = 8.dp)) { PlayingBar(p, false, both = true, held = live.drag) }
                        NowButtons(s, first, if (store.platform.isTv) 60.dp else 68.dp, Modifier.widthIn(max = 460.dp).fillMaxWidth().padding(top = 6.dp), if (s.live) Arrangement.spacedBy(32.dp, Alignment.CenterHorizontally) else Arrangement.SpaceBetween, past = toPane)
                    }
                }
            }
        } } else Column(Modifier.fillMaxSize().then(if (s.live) Modifier else Modifier.turns(pager, { held = it }) { to -> if (NowPart.entries[to] != part) { whole = false; show(NowPart.entries[to]) }; turns++ })
            .then(if (whole) Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); touched.value++ } } } else Modifier)) {
            val bare = whole && !shown
            val page: @Composable (NowPart, Modifier) -> Unit = { which, mod ->
                if (which == NowPart.Cover) CoverPart(s, nav, words, mod, ::away, menu, style, paint, live, looks) { before = NowPart.Cover; asked = NowPart.Lyrics; shown = false; whole = true }
                else Column(mod.clearOfTop().padding(horizontal = PhoneEdge)) {
                    Around(!bare) { SmallHead(s, nav, menu) { whole = false; show(NowPart.Cover) } }
                    pane(which, Modifier.weight(1f).fillMaxWidth())
                }
            }
            if (s.live) page(part, Modifier.weight(1f).fillMaxWidth()) else HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), userScrollEnabled = false) { page(NowPart.entries[it], Modifier.fillMaxSize()) }
            // The same under each of them, and in the same place.
            Around(!bare) { Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = PhoneEdge)) {
                if (m.together.active) from(Modifier.fillMaxWidth().padding(top = 4.dp), TextAlign.Center)
                if (s.live) LiveSign(Modifier.padding(top = 12.dp, bottom = 14.dp)) else Box(Modifier.padding(top = 8.dp)) { PlayingBar(p, false, held = live.drag, elsewhere = style.ringed && part == NowPart.Cover && !store.platform.keys) }
                Box(Modifier.fillMaxWidth().padding(top = 6.dp), Alignment.Center) {
                    NowButtons(s, first, 72.dp, Modifier.fillMaxWidth(), Arrangement.spacedBy(40.dp, Alignment.CenterHorizontally), few = true)
                    if (p.sleepAt != null || p.holdAfter) SleepSign(Modifier.align(Alignment.CenterEnd)) { nav?.let { sleepSheet(store, it) } }
                }
                Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 16.dp), Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                    fun turn(to: NowPart) { whole = false; show(if (part == to) NowPart.Cover else to) }
                    if (!s.live) PartPill(NowPart.Lyrics.label, MusicIcons.words, part == NowPart.Lyrics) { turn(NowPart.Lyrics) }
                    if (!s.live) PartPill(tr("Sound"), SoundIcons.sliders, false, lit = tones.now.plays != null) { over = NowOver.Sound }
                    PartPill(NowPart.Queue.label, MusicIcons.queue, part == NowPart.Queue) { turn(NowPart.Queue) }
                }
            } }
            if (bare) ThinLine(p, Modifier.navigationBarsPadding().padding(horizontal = PhoneEdge).padding(top = 10.dp, bottom = 18.dp))
        }
        }
        // Said once: that how it looks can be changed. Not on a television, whose row of pills has it in sight.
        if (tones.told == false && !s.live && (wide || part == NowPart.Cover) && over == null && !finding && !whole && !store.platform.isTv) LookNews(Modifier.align(Alignment.TopCenter).clearOfTop().padding(top = 64.dp, start = 20.dp, end = 20.dp), { tones.toldOf() }) { tones.toldOf(); looks() }
        when (over) { NowOver.Sound -> SoundPanel(nav) { over = null }; NowOver.Looks -> LookPanel(nav, s, hues) { tones.trying = null; tones.toldOf(); over = null }
            NowOver.Words -> LyricsPanel(nav, s, words, { over = null }, { over = null; show(NowPart.Lyrics); moving = true }) { over = null; finding = true }; null -> {} }
        if (finding) FindLyrics(s, words, { finding = false }) { finding = false; show(NowPart.Lyrics); moving = it }
    }
}

/** What lies over the player: how the song sounds, how the player looks, or what goes with its words. */
private enum class NowOver { Sound, Looks, Words }

/** The line being sung; null for words that don't follow the song. */
@Composable
private fun sungNow(w: WordsNow): String? = if (w.lyrics?.timed == true) w.lyrics.lines.getOrNull(sungLine(w).value)?.second.orEmpty() else null

/** What a look's scene says of [s]; made again with each line, not as the song goes on. */
@Composable
private fun lookSaid(s: Song, w: WordsNow, style: LookStyle): LookSaid {
    val p = LocalStore.current.music.player; val next by remember(p) { derivedStateOf { p.queue.songs.drop(p.queue.at + 1).take(4) } }
    val timed = w.lyrics?.timed == true; val at = if (timed && (style.says || style.scene == PlayerLook.Print)) sungLine(w).value else -1
    return remember(w, at, next) { val l = w.lyrics?.lines.orEmpty(); LookSaid(if (timed) l.getOrNull(at)?.second.orEmpty() else null, at, l.map { it.second }, (l.getOrNull(at + 1)?.first ?: 0L).minus(l.getOrNull(at)?.first ?: 0L).takeIf { it > 0 } ?: 4_000, next) }
}

/** New: how the player looks can be changed. */
@Composable
private fun LookNews(modifier: Modifier, close: () -> Unit, look: () -> Unit) {
    val type = LocalType.current; val shape = RoundedCornerShape(20.dp)
    Row(modifier.widthIn(max = 460.dp).thickPane(shape).border(1.dp, Ink.line, shape).padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp).testTag("lookNews"), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Txt(tr("New: change how your player looks"), type.label.copy(lineHeight = 19.sp), Modifier.weight(1f), 3)
        Box(Modifier.pressable(17.dp, onClick = look).background(Ink.pandan, RoundedCornerShape(17.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) { Txt(tr("Try it"), type.label.copy(color = Ink.on, fontSize = 13.sp)) }
        Tap(Icons.close, size = 17.dp, said = tr("Close"), box = 36.dp, onClick = close)
    }
}

/** The sleep timer beside a phone's buttons: how long is left. */
@Composable
private fun SleepSign(modifier: Modifier, press: () -> Unit) {
    val (said, _) = sleepWord(); val timed = LocalStore.current.music.player.sleepAt != null
    Column(modifier.pressable(12.dp, onClick = press).widthIn(max = 54.dp).padding(horizontal = 4.dp, vertical = 6.dp).semantics { contentDescription = said }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Icon(BookIcons.moon, 17.dp, nowLit); if (timed) Txt(said, LocalType.current.small.copy(color = nowLit, fontSize = 11.sp))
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
    val at = playhead(p); val ink = nowInk
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { Canvas(modifier.fillMaxWidth().height(3.dp)) {
        val r = CornerRadius(size.height / 2); val long = p.durationMs
        drawRoundRect(ink.copy(alpha = .18f), cornerRadius = r)
        if (long > 0) drawRoundRect(ink.copy(alpha = .6f), size = Size(size.width * (at.value.toFloat() / long).coerceIn(0f, 1f), size.height), cornerRadius = r)
    } }
}

/** A song's name, and by whom: a touch goes to them, wherever their page is ([MusicStore.openArtist]). */
@Composable
private fun SongSaid(s: Song, nav: Nav?, size: Int, modifier: Modifier, /** In the middle of its line. */ middle: Boolean = false) {
    val type = LocalType.current; val store = LocalStore.current; val by = nav != null && store.music.artistOf(s) != null
    Column(modifier.fillMaxWidth(), horizontalAlignment = if (middle) Alignment.CenterHorizontally else Alignment.Start) {
        Txt(s.title, type.title.copy(fontSize = size.sp, lineHeight = (size * 1.2f).sp, textAlign = if (middle) TextAlign.Center else TextAlign.Unspecified), maxLines = if (size > 20) 2 else 1)
        Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            if (store.playsOffline(s)) OfflineMark()
            Txt(s.artist ?: "", type.body.copy(color = nowInk.copy(alpha = .7f), fontSize = if (size > 20) 16.sp else 14.sp), if (by) Modifier.pressable(8.dp) { store.music.openArtist(nav, s) } else Modifier)
        }
    }
}

/** A phone's player: how far its words and buttons are from its sides. */
private val PhoneEdge = 24.dp

/** A sign on a round ground of its own, read over any cover. */
@Composable
private fun Disc(icon: ImageVector, said: String, onClick: () -> Unit) =
    Box(Modifier.pressable(20.dp, onClick = onClick).size(40.dp).background(LocalNow.current?.ink?.copy(alpha = .12f) ?: nowOn.copy(alpha = .35f), CircleShape).border(1.dp, nowInk.copy(alpha = .14f), CircleShape).semantics { contentDescription = said }, Alignment.Center) { Icon(icon, 20.dp) }

/** The song liked or not, beside its name. */
@Composable
private fun Heart(s: Song) {
    val m = LocalStore.current.music; val on = m.saved.likes(s)
    Tap(if (on) MusicIcons.heart else MusicIcons.heartLine, on, 25.dp, said = if (on) tr("Remove from Liked songs") else tr("Add to Liked songs")) { m.like(s) }
}

/** At a phone's foot: what it turns to, in ivory while that is shown. */
@Composable
private fun RowScope.PartPill(text: String, icon: ImageVector, on: Boolean, /** Something is set there: in the accent. */ lit: Boolean = false, onClick: () -> Unit) {
    val dressed = LocalNow.current; val ground = if (on) nowInk else if (lit) nowLit else nowInk.copy(alpha = .12f)
    val ink = if (on) nowOn else if (lit) (if (dressed == null || dressed.lit == Ink.pandan) Ink.on else dressed.on) else nowInk
    Row(Modifier.weight(1f, fill = false).pressable(21.dp, onClick = onClick).height(42.dp).background(ground, RoundedCornerShape(if (dressed?.square == true) 0.dp else 21.dp)).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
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

/** A wide screen's left side filled by the cover, from the top and the side: it goes out into the page towards the words and the bottom. */
@Composable
private fun WideMelt(s: Song, side: Dp, high: Dp, paint: LookPaint?) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val goes = if (LocalStore.current.light && paint == null) Ink.base.let { base -> Modifier.drawWithContent { drawContent(); drawRect(sideways(rtl, .5f to Color.Transparent, 1f to base)); drawRect(Brush.verticalGradient(.7f to Color.Transparent, 1f to base)) } }
        else Modifier.sideFades(rtl, .5f, .7f)
    Box(Modifier.size(side, high).then(goes)) { Poster(Title(s.title, s.art!!, "music", s.art), side, high, url = s.art, radius = 0.dp) }
    // The buttons at the top are read over a pale one.
    Box(Modifier.size(side, 110.dp).sideFades(rtl, .5f).background(Brush.verticalGradient(listOf((paint?.top ?: Ink.base).copy(alpha = .5f), Color.Transparent))))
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
private fun LiveSign(modifier: Modifier = Modifier) = (LocalNow.current?.ink ?: Ink.chili).let { c -> Row(modifier.background(c.copy(alpha = .2f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 5.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
    Box(Modifier.size(7.dp).background(c, CircleShape)); Txt(tr("Live"), LocalType.current.small.copy(color = c, fontWeight = FontWeight.Bold))
} }

/**
 * A phone's cover, as the look has it ([MusicLooks.kt]): Melt's from edge to edge at the top, melting into its own colour (a picture too small
 * for that, or a station's, in a frame). Under it the line being sung (its place is kept, so nothing moves; touched, the words fill the
 * screen: [fill]), the song and who it is by. Held, the cover asks for another look ([held]).
 */
@Composable
private fun CoverPart(s: Song, nav: Nav?, w: WordsNow, modifier: Modifier, close: () -> Unit, menu: () -> Unit, style: LookStyle, paint: LookPaint?, live: LookLive, held: () -> Unit, fill: () -> Unit) = BoxWithConstraints(modifier) {
    val maxWidth = maxWidth; val maxHeight = maxHeight; val type = LocalType.current; val still = LocalStore.current.light; val big = style.sung == LookWords.Big
    val full = paint == null || style.full && !big
    // Null while its size isn't known: nothing is drawn in a frame only to fill the top.
    val small = if (s.live) true else if (full) smallCover(s.art, maxWidth) else null
    if (small == false) {
        val high = minOf(maxHeight - 60.dp, maxWidth * 1.25f)
        val melts = if (still && paint == null) Ink.base.let { base -> Modifier.drawWithContent { drawContent(); drawRect(Brush.verticalGradient(.6f to Color.Transparent, 1f to base)) } }
            else Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent { drawContent(); drawRect(Brush.verticalGradient(0f to Color.Black, .58f to Color.Black, .82f to Color.Black.copy(alpha = .4f), 1f to Color.Transparent), blendMode = BlendMode.DstIn) }
        Box(Modifier.fillMaxWidth().height(high).then(melts)) { Poster(Title(s.title, s.art!!, "music", s.art), maxWidth, high, url = s.art, radius = 0.dp) }
        // The clock and the buttons are read over a pale one.
        Box(Modifier.fillMaxWidth().height(130.dp).background(Brush.verticalGradient(listOf((paint?.top ?: Ink.base).copy(alpha = .4f), Color.Transparent))))
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().clearOfTop().padding(horizontal = PhoneEdge).padding(top = 12.dp), Arrangement.SpaceBetween) { Disc(Icons.down, tr("Close"), close); Disc(MusicIcons.dots, tr("More"), menu) }
        val holding by rememberUpdatedState(held); val sung = sungNow(w)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().then(if (s.live) Modifier else Modifier.pointerInput(Unit) { detectTapGestures(onLongPress = { holding() }) }).then(if (style.fills) Modifier.floors(live) else Modifier).padding(horizontal = PhoneEdge, vertical = 14.dp).testTag("cover"), Alignment.Center) {
            val wide = this.maxWidth; val high = this.maxHeight
            if (big) BigWords(s, w, style, wide, high)
            else if (full) { if (small == true) Art(s.title, s.art, minOf(wide, high, 340.dp).coerceAtLeast(0.dp), round = s.live, radius = 16.dp, sign = if (s.live) MusicIcons.radio else MusicIcons.note) }
            else if (!style.bare() && !style.fills && high > 40.dp) LookCoverArt(s, style, paint, live, wide, minOf(high, 460.dp), lookSaid(s, w, style), still)
        }
        // A print has the line in its margin, big words are the page: nothing is said twice.
        if (w.lyrics?.timed == true && !big && !style.says && !(style.scene == PlayerLook.Print && style.cover == null)) Box(Modifier.padding(horizontal = PhoneEdge - 6.dp).fillMaxWidth().pressable(10.dp, onClick = fill).padding(horizontal = 6.dp).height(if (style.sung == LookWords.Few) 96.dp else 46.dp).semantics { contentDescription = tr("Lyrics") }, Alignment.BottomStart) {
            val at = type.label.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = nowInk.copy(alpha = .8f), textDirection = TextDirection.Content)
            if (style.sung == LookWords.Few) { val n = sungLine(w).value; Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { for (i in n - 1..n + 1) { val lit = i == n
                Txt(w.lyrics.lines.getOrNull(i)?.second.orEmpty().ifBlank { if (lit) "♪" else " " }, at.copy(fontSize = 18.sp, lineHeight = 26.sp, color = nowInk.copy(alpha = if (lit) 1f else .42f))) } } }
            else Txt(sung.orEmpty().ifBlank { "♪" }, at, maxLines = 2)
        }
        val quiet = style.scene == PlayerLook.Quiet
        Row(Modifier.fillMaxWidth().padding(horizontal = PhoneEdge).padding(top = 12.dp, bottom = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            if (quiet) Spacer(Modifier.width(44.dp)) else if (big) Art(s.title, s.art, 52.dp, radius = 10.dp)
            SongSaid(s, nav, if (big) 18 else 27, Modifier.weight(1f), middle = quiet); Heart(s)
        }
    }
}

/** The line being sung large in the middle, the ones round it a small faint row each: the next grows into the middle as the last one shrinks up. A song without such words has its own name this big. */
@Composable
private fun BigWords(s: Song, w: WordsNow, style: LookStyle, wide: Dp, high: Dp) {
    val type = LocalType.current; val still = LocalStore.current.light; val quiet = style.scene == PlayerLook.Quiet; val lines = w.lyrics?.takeIf { it.timed }?.lines; val n = sungLine(w).value
    val side = if (quiet) TextAlign.Center else TextAlign.Start; val ink = nowInk
    fun big(t: String) = (if (quiet) 27f else when { t.length > 70 -> 28f; t.length > 42 -> 34f; else -> 42f }).let { k -> type.title.copy(fontSize = k.sp, lineHeight = (k * if (quiet) 1.4f else 1.1f).sp, fontWeight = if (quiet) FontWeight.Normal else FontWeight.Black, textAlign = side, textDirection = TextDirection.Content) }
    Column(Modifier.size(wide, high).clipToBounds(), Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
        if (lines == null) { Txt(s.title, big(s.title), Modifier.fillMaxWidth(), 6); return@Column }
        @Composable fun near(at: Int) = Txt(lines.getOrNull(at)?.second.orEmpty().ifBlank { " " }, type.label.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, color = ink.copy(alpha = .42f), textAlign = side, textDirection = TextDirection.Content), Modifier.fillMaxWidth(), 1)
        val round = if (quiet) 0 else if (high > 300.dp) 2 else if (high > 200.dp) 1 else 0
        for (i in round downTo 1) near(n - i)
        val from = TransformOrigin(if (quiet) .5f else if (LocalLayoutDirection.current == LayoutDirection.Rtl) 1f else 0f, .5f)
        AnimatedContent(n to lines.getOrNull(n)?.second.orEmpty().ifBlank { "♪" }, Modifier.fillMaxWidth(), transitionSpec = { (if (still) EnterTransition.None togetherWith ExitTransition.None
            else (scaleIn(tween(340), .36f, from) + slideInVertically(tween(340)) { it / 2 } + fadeIn(tween(260))) togetherWith (scaleOut(tween(300), .36f, from) + slideOutVertically(tween(300)) { -it / 2 } + fadeOut(tween(200)))).using(SizeTransform(false)) }, label = "line") { (_, t) -> Txt(t, big(t).copy(color = ink), Modifier.fillMaxWidth(), 5) }
        for (i in 1..round) near(n + i)
    }
}

/**
 * The song's words as it plays: the line sung lit and kept in sight; a line pressed is played from. Gone through by hand they stay where
 * they are put, and Now singing goes on with the song (on a remote, leaving them does). [moving]: with a bar to have them earlier or later. [large]: they fill a phone; [quiet]: nothing is
 * around them, and a touch brings that back, not another line.
 */
@Composable
internal fun LyricsPart(s: Song, w: WordsNow, moving: Boolean, modifier: Modifier, moved: () -> Unit, large: Boolean = false, quiet: (() -> Unit)? = null, /** As large as they fit ([LookWords.Big]). */ huge: Boolean = false, /** In the middle of the page (Quiet on a wide screen). */ middle: Boolean = false, find: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val m = store.music; val p = m.player; val l = w.lyrics; val wide = LocalWide.current
    if (l == null) return Box(modifier, Alignment.Center) {
        if (!w.asked) Busy() else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Txt(tr("No words for this song"), type.body.copy(textAlign = TextAlign.Center), maxLines = 3)
            Button(tr("Find lyrics"), Icons.search, onClick = find)
        }
    }
    val under = underOf(l); val now by sungLine(w); val list = rememberLazyListState(); /* As large as the person has them on this device. */ val by = store.music.tones.here.larger
    // By hand: scrolled, or gone along by keys or a remote. A finger that only lands on a line, or turns the page, leaves them following.
    var follow by remember(s.key) { mutableStateOf(true) }
    val dragged by list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) { if (dragged) follow = false }
    // On a television or a weak device it goes there at once: a glide draws the whole screen for each of its frames.
    // So too when the words are first shown: they begin at the line sung.
    // Its height comes while the page is being laid out, where a list can't be scrolled (it closed the app): asked for there, or done with the next frame.
    var there by remember(l) { mutableStateOf(false) }; val hushed by rememberUpdatedState(quiet)
    LaunchedEffect(l, w.shift, store.light, follow, under.latin, under.meaning) { if (follow) snapshotFlow { now to list.layoutInfo.viewportSize.height }.collectLatest { (n, high) -> if (n >= 0 && high > 0) (-high / 3).let { up -> val at = there; there = true; if (store.light || !at) list.requestScrollToItem(n, up) else { withFrameNanos {}; list.animateScrollToItem(n, up) } } } }
    val fades = if (store.light) Modifier else Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent(); drawRect(Brush.verticalGradient(0f to if (list.canScrollBackward) Color.Transparent else Color.Black, .14f to Color.Black, .84f to Color.Black, 1f to if (list.canScrollForward) Color.Transparent else Color.Black), blendMode = BlendMode.DstIn)
    }
    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth().then(if (quiet != null) Modifier.pointerInput(Unit) { detectTapGestures { hushed?.invoke() } } else Modifier)) {
            LazyColumn(Modifier.fillMaxSize().then(fades).onFocusChanged { if (store.platform.keys && !it.hasFocus && store.platform.isTv) follow = true }
                .pointerInput(Unit) { awaitPointerEventScope { while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Scroll) follow = false } }, list, contentPadding = PaddingValues(vertical = 40.dp)) {
                itemsIndexed(l.lines) { i, (at, words) ->
                    val lit = i == now
                    // The line sung in full ink, the rest faint; no box around it. Under it how it sounds and what it means, smaller.
                    val side = if (middle) TextAlign.Center else TextAlign.Unspecified; val faint = if (lit || !l.timed) 1f else if (i < now) .3f else .42f
                    Column(Modifier.fillMaxWidth().then(if (at != null) Modifier.pressable(8.dp, onFocus = { if (hushed == null && store.platform.keyed) follow = false }) { hushed?.let { it(); return@pressable }; p.seek((at + w.shift).coerceAtLeast(0)); follow = true } else Modifier).padding(vertical = if (under.latin?.getOrNull(i).isNullOrEmpty() && under.meaning?.getOrNull(i).isNullOrEmpty()) 8.dp else 12.dp)) {
                        Txt(words.ifEmpty { "♪" }, type.title.copy(fontSize = (if (huge) 38.sp else if (large) 30.sp else if (wide) 28.sp else 24.sp) * by, lineHeight = (if (huge) 46.sp else if (large) 38.sp else if (wide) 36.sp else 31.sp) * by, fontWeight = FontWeight.Bold, textAlign = side, textDirection = TextDirection.Content, color = nowInk.copy(alpha = faint)), Modifier.fillMaxWidth(), maxLines = 6)
                        @Composable fun small(t: String?, ink: Float) { if (!t.isNullOrEmpty()) Txt(t, type.body.copy(fontSize = (if (huge) 23.sp else if (large || wide) 19.sp else 16.5.sp) * by, lineHeight = (if (huge) 30.sp else if (large || wide) 26.sp else 22.5.sp) * by, fontWeight = FontWeight.Medium, textAlign = side, textDirection = TextDirection.Content, color = nowInk.copy(alpha = ink * faint)), Modifier.fillMaxWidth(), maxLines = 6) }
                        small(under.latin?.getOrNull(i), .92f); small(under.meaning?.getOrNull(i), .72f)
                    }
                }
                if (m.lyrics.from(s) == "lrclib") item { Txt(tr("Words from LRCLIB"), type.small, Modifier.padding(vertical = 10.dp)) }
            }
            if (!follow && l.timed && !store.platform.isTv) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).pressable(19.dp) { follow = true }.background(nowInk, RoundedCornerShape(19.dp)).padding(horizontal = 16.dp, vertical = 9.dp)) {
                Txt(tr("Now singing"), type.label.copy(color = nowOn, fontSize = 13.sp))
            }
        }
        if (under.busy && quiet == null) Txt(tr("Translating…"), type.small.copy(color = nowInk.copy(alpha = .8f)), Modifier.padding(top = 6.dp))
        if (under.failed && quiet == null) Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Txt(tr("Couldn't be translated just now"), type.small.copy(color = nowInk.copy(alpha = .8f)), Modifier.weight(1f), 2); Button(tr("Try again")) { under.tries++ } }
        if (moving && l.timed) MoveWords(s, l, moved)
    }
}

/** How much later (or earlier) words come: "0.5 s later". */
internal fun shiftSaid(ms: Long): String {
    val by = abs(ms).let { "${it / 1000}" + if (it % 1000 == 0L) "" else ".${it % 1000 / 100}" }
    return if (ms == 0L) tr("On time") else if (ms > 0) tr("{1} s later", by) else tr("{1} s earlier", by)
}

/** Under the words while they are put right: earlier, later, how far they are, and the song listened to for where they are sung. */
@Composable
private fun MoveWords(s: Song, l: Lyrics, done: () -> Unit) {
    val m = LocalStore.current.music; val type = LocalType.current; val own = m.saved.wordsFor(s); val at = own?.shift ?: 0; val first = remember { FocusRequester() }
    val scope = rememberCoroutineScope(); val match = remember(s.key, l) { Matching(m, s, scope) }; DisposableEffect(match) { onDispose { match.stop() } }
    fun to(ms: Long) { m.setWords(s, own?.text, own?.from, ms.coerceIn(-30_000, 30_000)); match.byHand() }
    if (LocalStore.current.platform.keys) LaunchedEffect(Unit) { first.take() }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp).background(nowInk.copy(alpha = .1f), RoundedCornerShape(18.dp)).padding(10.dp), Arrangement.spacedBy(8.dp)) {
        Txt(shiftSaid(at), type.label.copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Button(tr("Earlier"), modifier = Modifier.weight(1f).focusRequester(first)) { to(at - 500) }
            Button(tr("Later"), modifier = Modifier.weight(1f)) { to(at + 500) }
            Button(tr("Done"), look = Look.Primary, modifier = Modifier.weight(1f), onClick = done)
        }
        if (m.player.canMatch(s) && l.timed) {
            val say = when (match.at) {
                Matching.At.Idle -> tr("Listens to the song itself, not the microphone. All the lines move together.")
                Matching.At.Listening -> tr("Listening…"); Matching.At.Moved -> tr("Matched to the singing: {1}", shiftSaid(at))
                Matching.At.Right -> tr("The lyrics already match the singing"); Matching.At.Untold -> tr("Couldn't tell where the singing is. Nothing was moved.")
                Matching.At.Unheard -> tr("This song's sound couldn't be read. Nothing was moved.")
            }
            // One button, in its place whatever it does, so that a remote's focus stays on it.
            Button(when (match.at) { Matching.At.Listening -> tr("Stop"); Matching.At.Moved -> tr("Undo"); else -> tr("Match to the singing") }, modifier = Modifier.fillMaxWidth()) {
                when (match.at) { Matching.At.Listening -> match.stop(); Matching.At.Moved -> match.undo(); else -> match.start(l) } }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) { if (match.at == Matching.At.Listening) Busy(Modifier.width(26.dp)); Txt(say, type.small.copy(textAlign = TextAlign.Center, color = nowInk.copy(alpha = .8f)), Modifier.weight(1f, fill = false), 3) }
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
    val rows = next; val room = m.together.room.takeIf { p.together != null }; val mayArrange = room?.mayControl != false
    val grid = rememberLazyGridState()
    BoxWithConstraints(modifier) {
        val a = rememberGridArranging(grid, 1, maxWidth, 0.dp, 0.dp, { rows.map { it.key } }) { got -> val by = rows.associateBy { it.key }; p.arrangeAfter(got.mapNotNull { by[it]?.song }) }
        // Let go, it stays where it is.
        var carried by remember { mutableStateOf(false) }
        LaunchedEffect(a.dragging) { if (a.dragging) carried = true else if (carried) { carried = false; a.done() } }
        fun at(k: String) = coming(p.queue.songs.drop(p.queue.at + 1)).indexOfFirst { it.key == k }.let { if (it < 0) null else p.queue.at + 1 + it }
        fun menu(c: Coming) { nav?.sheet = menuOf(c.song.title, c.song.artist, listOf(
            Doing(tr("Play it"), Icons.play) { at(c.key)?.let(p::playAt) }.takeIf { mayArrange },
            Doing(tr("Play next"), Icons.next) { at(c.key)?.let { p.move(it, p.queue.at + 1) } }.takeIf { rows.firstOrNull()?.key != c.key && mayArrange },
            Doing(tr("Arrange"), MusicIcons.sort) { a.hold(c.key) }.takeIf { rows.size > 1 && mayArrange },
            Doing(tr("Add to a playlist"), Icons.plus, 2) { addToSheet(store, nav, listOf(c.song)) },
            Doing(tr("Take out of the queue"), Icons.close, danger = true) { at(c.key)?.let(p::remove) }.takeIf { p.together == null || at(c.key)?.let(m.together::mayRemove) == true },
        ), main = true) { Art(c.song.title, c.song.art, 56.dp, round = c.song.live, radius = 10.dp) } }
        Column(Modifier.fillMaxSize()) {
            if (!phone) QueueSong(s, true, Modifier) {}
            else if (!s.live && p.together == null) Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp), Arrangement.spacedBy(10.dp)) {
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
                if (rows.isNotEmpty() && room?.isHost != false) HeadPill(Icons.close, tr("Clear queue")) {
                    nav?.sheet = Sheet(tr("Clear the queue?"), tr("The song playing goes on, and stops at its end"), listOf(tr("Keep it") to {}, tr("Clear queue") to { p.clearAfter() }))
                }
            } }
            if (rows.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { Txt(tr("Nothing else in the queue"), type.body.copy(textAlign = TextAlign.Center), maxLines = 3) }
            else LazyVerticalGrid(GridCells.Fixed(1), Modifier.weight(1f).fillMaxWidth(), grid, contentPadding = PaddingValues(vertical = 4.dp)) {
                items(a.shown(rows) { it.key }, key = { it.key }) { c ->
                    val me = a.moving == c.key
                    Box(arranged(a, c.key, rows)) {
                        QueueSong(c.song, false, (if (store.platform.hasTouch && a.moving == null && (room == null || at(c.key)?.let(m.together::mayRemove) == true)) Modifier.swipeSideways(c.key) { at(c.key)?.let(p::remove) } else Modifier)
                            .pressable(12.dp, onLong = if (tv) ({ menu(c) }) else null) { if (a.moving != null) a.done() else at(c.key)?.let(p::playAt) }
                            .then(if (me) Modifier.background(Ink.panel, RoundedCornerShape(12.dp)).border(1.5.dp, nowLit, RoundedCornerShape(12.dp)) else Modifier)) {
                            room?.let { r -> at(c.key)?.let { r.queue.getOrNull(it) }?.let { RoomAdder(it, 24.dp) } }
                            if (!tv) {
                                if (!phone) Tap(MusicIcons.dots, size = 18.dp, tint = nowInk.copy(alpha = .65f), said = tr("More")) { menu(c) }
                                // By its handle it is taken at once; on a phone a touch on it is what else can be done.
                                Box((if (phone) Modifier.pressable(12.dp) { menu(c) } else Modifier).then(if (!mayArrange) Modifier else Modifier.pointerInput(c.key) {
                                    detectDragGestures({ a.hold(c.key); a.dragStart(c.key) }, { a.dragEnd(); a.done() }, { a.dragEnd(); a.done() }) { ch, by -> ch.consume(); a.dragAt += by; a.follow(); if (!a.pushing && a.edge() != 0f) a.pushing = true }
                                }).size(40.dp, 44.dp).semantics { contentDescription = tr("Arrange") }, Alignment.Center) { Icon(MusicIcons.grip, 20.dp, if (me) nowLit else nowInk.copy(alpha = .65f)) }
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
    val ink = if (on) nowOn else nowInk
    Row(modifier.pressable(21.dp, onClick = onClick).height(42.dp).background(if (on) nowInk else nowInk.copy(alpha = .12f), RoundedCornerShape(21.dp)).padding(horizontal = 10.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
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
            Txt(s.title, type.label.copy(color = if (now) nowLit else nowInk))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { if (store.playsOffline(s)) OfflineMark(13.dp); Txt(s.artist ?: if (s.live) tr("Live") else "", type.small) }
        }
        if (now) Icon(MusicIcons.note, 18.dp, nowLit)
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
    // One of those found, read before it is used; and the one read last, for the focus to come back to.
    var read by remember { mutableStateOf<WordsFound?>(null) }; var last by remember { mutableStateOf<WordsFound?>(null) }; val lastAt = remember { FocusRequester() }
    var tongue by remember { mutableStateOf<String?>(null) }; val at = rememberLazyListState()
    fun open() { if (!store.platform.pickFiles(setOf("lrc", "txt")) { got -> scope.launch { val w = wordsIn(store.platform, got); if (w == null) store.notice = tr("That file has no words") else file = w } }) store.notice = tr("This device has nothing to choose a file with") }
    fun up() { if (read != null) read = null else if (file != null) file = null else if (pasting) pasting = false else close() }
    LaunchedEffect(asked, again) {
        found = null; failed = null; tongue = null; last = null
        if (asked.isBlank()) { found = emptyList(); return@LaunchedEffect }
        try { found = m.lyrics.find(asked) } catch (e: CancellationException) { throw e } catch (_: Throwable) { failed = tr("It didn't answer"); found = emptyList() }
    }
    store.platform.BackHandler(true) { up() }
    val back = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(read) { if (read == null) (if (last != null) lastAt else back).take() }
    Box(Modifier.fillMaxSize().background(Ink.base).pointerInput(Unit) { detectTapGestures { } }.keepsFocus(), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize().clearOfTop().navigationBarsPadding().imePadding().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Box(Modifier.focusRequester(back).pressable(22.dp) { up() }.size(44.dp).semantics { contentDescription = tr("Back") }, Alignment.Center) { Icon(Icons.back, 22.dp) }
                Art(s.title, s.art, 48.dp, radius = 8.dp)
                Column(Modifier.weight(1f)) { Txt(read?.title ?: file?.name ?: if (pasting) tr("Write or paste your own") else if (now.lyrics != null) tr("Change lyrics") else tr("Find lyrics"), type.title.copy(fontSize = 21.sp, lineHeight = 25.sp), maxLines = 2); Txt((read?.let { listOfNotNull(it.artist, it.album) } ?: listOfNotNull(s.title, s.artist)).joinToString(" · "), type.small) }
            }
            read?.let { r -> r.words?.let { w -> WordsRead(w, r.tongue, tr("Other lyrics"), { read = null }) { m.setWords(s, r.text, "lrclib"); picked(false) }; return@Column } }
            file?.let { f -> WordsRead(f.words, remember(f) { tongueOf(f.words) }, tr("Another file"), { open() }) { m.setWords(s, f.text, null); picked(false) }; return@Column }
            if (pasting) {
                Box(Modifier.weight(1f, fill = false)) { WordsField(typed, tr("The song's words. Times such as [01:23.45] are followed."), SongWords.MOST, 16, Ink.raised) }
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), Arrangement.spacedBy(10.dp)) {
                    Button(tr("Paste"), modifier = Modifier.weight(1f)) { store.platform.pasted()?.trim()?.takeIf { it.isNotEmpty() }?.let { typed.setTextAndPlaceCursorAtEnd(it.take(SongWords.MOST)) } ?: run { store.notice = tr("Nothing to paste") } }
                    Button(tr("Save"), look = Look.Primary, modifier = Modifier.weight(1f), enabled = typed.text.isNotBlank()) { typed.text.toString().trim().takeIf { parseLyrics(it) != null }?.let { m.setWords(s, it, null); picked(false) } }
                }
                return@Column
            }
            Field(query, tr("Song, artist"), Modifier.fillMaxWidth(), icon = Icons.search) { asked = query.text.toString().trim(); again++ }
            val all = found; val using = m.lyrics.text(s); val got = remember(all, which, tongue) { all?.filter { (which == 0 || it.timed == (which == 1)) && (tongue == null || it.tongue == tongue) } }
            // The languages among them, the one most are in first; offered where there is more than one.
            val tongues = remember(all) { all.orEmpty().mapNotNull { it.tongue }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key } }
            if (!all.isNullOrEmpty()) SwitchLine(listOf(tr("All"), tr("Follow the song"), tr("Words only")), which, Modifier.padding(top = 12.dp), 42.dp) { which = it }
            if (tongues.size > 1) LazyRow(Modifier.fillMaxWidth().padding(top = 10.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Chip(tr("Any language"), tongue == null) { tongue = null } }
                items(tongues) { l -> Chip(tr(l), tongue == l) { tongue = if (tongue == l) null else l } }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), at, contentPadding = PaddingValues(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                item(key = "found") {
                    if (got == null) Box(Modifier.fillMaxWidth().height(120.dp), Alignment.Center) { Busy() }
                    else if (got.isEmpty()) Txt(failed ?: tr("Nothing found"), type.body.copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth().padding(vertical = 24.dp), maxLines = 3)
                    else MenuCard(got.map { r -> MenuRow(r.title, note = listOfNotNull(r.artist, r.album, length(r.ms).takeIf { r.ms > 0 }, if (r.timed) tr("follows the song") else tr("words only")).joinToString(" · ") + r.first?.let { "\n“${it.take(70)}”" }.orEmpty(),
                        value = r.tongue?.let { tr(it) }, one = r.text == using, focus = lastAt.takeIf { r === last }) { last = r; read = r } })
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

/** Words looked at before they are used: how many lines, whether they follow the song, their language, and all of them. [others]: back to choose again. */
@Composable
private fun ColumnScope.WordsRead(w: Lyrics, tongue: String?, others: String, back: () -> Unit, use: () -> Unit) {
    val type = LocalType.current; val keys = LocalStore.current.platform.keys; val list = rememberLazyListState(); val scope = rememberCoroutineScope(); val first = remember { FocusRequester() }
    if (keys) LaunchedEffect(Unit) { first.take() }
    Row(Modifier.padding(bottom = 12.dp).background(Ink.pandan.copy(alpha = .14f), RoundedCornerShape(12.dp)).padding(horizontal = 11.dp, vertical = 6.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        Icon(Icons.check, 14.dp, Ink.pandan); Txt(listOfNotNull(tongue?.let { tr(it) }, counted(w.lines.size, "line"), if (w.timed) tr("follows the song") else tr("words only")).joinToString(" · "), type.small.copy(color = Ink.pandan, fontWeight = FontWeight.SemiBold))
    }
    LazyColumn(Modifier.weight(1f).fillMaxWidth().background(Ink.raised, RoundedCornerShape(18.dp)), list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
        itemsIndexed(w.lines) { _, (at, words) -> Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(12.dp)) {
            if (w.timed) Txt(at?.let(::length).orEmpty(), type.small, Modifier.widthIn(min = 38.dp))
            Txt(words.ifEmpty { "♪" }, type.body.copy(color = Ink.ivory, textDirection = TextDirection.Content), Modifier.weight(1f), maxLines = 6)
        } }
    }
    // The words aren't buttons: a remote's Down and Up go through them from the two beneath, and Up at their start leaves.
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp).onPreviewKeyEvent { e ->
        val by = when (e.key) { Key.DirectionDown -> if (list.canScrollForward) 1 else 0; Key.DirectionUp -> if (list.canScrollBackward) -1 else 0; else -> 0 }
        if (by != 0 && e.type == KeyEventType.KeyDown) scope.launch { list.animateScrollBy(by * list.layoutInfo.viewportSize.height * .5f) }
        by != 0
    }, Arrangement.spacedBy(10.dp)) {
        Button(others, modifier = Modifier.weight(1f), onClick = back)
        Button(tr("Use these"), look = Look.Primary, modifier = Modifier.weight(1f).focusRequester(first), onClick = use)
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
