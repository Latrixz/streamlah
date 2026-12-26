package com.streamlah

import androidx.compose.ui.unit.sp

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign

/** How the next picture settles in: quick to start, long to rest. */
private val Settle = CubicBezierEasing(.2f, .7f, .2f, 1f)

/**
 * What the source puts first, its words down the middle (at the start on a TV, a tablet and a phone on its side), its name as drawn
 * for it where there is a logo ([BannerLooks]). On a remote it is one stop: left and right turn its pages, OK opens.
 * A wide screen's picture is the window's backdrop (Ambient), so turning a page swaps one picture. As [list] is scrolled (the
 * banner its first item), a phone's picture goes up at half the pace, nearer and darker, and the words go first.
 */
@Composable
fun Banner(titles: List<Title>, nav: Nav, edge: Dp, modifier: Modifier = Modifier, list: LazyListState? = null, /** A slide's mark over its name, by title: Out today. */ tags: Map<String, String> = emptyMap(), onOpen: (Title) -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val page = nav.banner.coerceIn(0, titles.size - 1)
    // What is said follows what is shown: the words go out, then the next ones come.
    var told by remember { mutableIntStateOf(page) }
    val seen = if (store.light) page else told.coerceIn(0, titles.size - 1)
    val t = titles[seen]
    val context = coil3.compose.LocalPlatformContext.current
    val looks = remember(store, wide, store.space) { BannerLooks(store, wide) { t, url -> Shapes.measure(context, t, url) } }
    val details = looks.details(t)
    val touch = remember { MutableInteractionSource() }
    val focused = touch.collectIsFocusedAsState()
    // By where it is now: what hears a swipe outlives the page it began on.
    var way by remember { mutableFloatStateOf(1f) }; var from by remember { mutableFloatStateOf(0f) }
    fun turn(by: Int) { way = if ((by > 0) != Lang.rtl) 1f else -1f; from = 0f; nav.banner = (nav.banner.coerceIn(0, titles.size - 1) + by + titles.size) % titles.size }
    val scope = rememberCoroutineScope(); val slide = remember { Animatable(0f) }; val faint = remember { Animatable(1f) }; val words = remember { Animatable(1f) }
    var sliding by remember { mutableStateOf<Job?>(null) }
    /** On from where the hand left it. */
    fun swipe(by: Int) {
        if (titles.size < 2) return
        sliding?.cancel(); val at = slide.value
        sliding = scope.launch { slide.snapTo(0f) }
        turn(by); from = at
    }
    fun back() { sliding?.cancel(); sliding = scope.launch { slide.animateTo(0f, tween(200)) } }
    val was = remember { intArrayOf(page) }
    val past = remember(page) { was[0].also { was[0] = page } }
    val come = remember(page) { Animatable(if (past == page || store.light) 1f else 0f) }
    val landed by remember(page) { derivedStateOf { come.value >= 1f } }
    LaunchedEffect(page) {
        if (store.light) { told = page; words.snapTo(1f); faint.snapTo(1f); return@LaunchedEffect }
        launch { if (from != 0f) come.animateTo(1f, tween(360, easing = LinearOutSlowInEasing)) else come.animateTo(1f, tween(900, easing = Settle)) }
        if (told != page) { faint.animateTo(0f, tween(180)); words.snapTo(0f); told = page }
        faint.snapTo(1f); words.animateTo(1f, tween(560, easing = LinearEasing))
    }
    // Its picture, logo and story: asked of the source one title at a time, the one up first (once the person has stayed, where it was
    // turned to), then the one after it, ready by the time it comes.
    LaunchedEffect(page, titles, looks) {
        looks.leave(setOfNotNull(titles[page].key, titles.getOrNull(past)?.key))
        if (past != page) delay(250)
        looks.look(titles[page])
        if (titles.size > 1) { delay(600); looks.look(titles[(page + 1) % titles.size]) }
    }
    Waits(looks, titles[page])
    SideEffect { looks.settle(titles[page]) }
    // While its picture is looked for, its poster only lights the room: the poster has the name on it.
    val glows = looks.held(t); val art = looks.picture(t) ?: t.poster
    LaunchedEffect(t.key, art, glows, nav.stage) { if (nav.stage) { nav.lead = t; nav.artGlows = glows; nav.art = art } }
    // How far it has been scrolled away, 0 to 1. Past half gone, it waits to turn until it is back.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val by = with(density) { 420.dp.toPx() }
    fun away() = if (list == null) 0f else gone(list, 0f, by)
    val hidden by remember(list) { derivedStateOf { away() > .5f } }
    // How far it is through its wait to turn, for the bar that fills.
    val waited = remember { Animatable(0f) }
    LaunchedEffect(page, nav.stage, focused.value, hidden, store.away) {
        waited.snapTo(0f)
        // Timed by the clock, the bar only shows it: with Android's animations off (power saving, or the developer setting) an
        // animation ends at once, and timed by the bar it turned as soon as each page had come.
        if (nav.stage && titles.size > 1 && !hidden && !store.still) { val ms = if (focused.value) 12_000 else 8_000; if (!store.light) launch { waited.animateTo(1f, tween(ms, easing = LinearEasing)) }; delay(ms.toLong()); turn(1) }
    }
    // On a phone the picture drifts in a little while it stays; the one going keeps where it had got to.
    val drift = remember { Animatable(1f) }
    val drifted = remember(page) { drift.value }
    if (!wide) LaunchedEffect(page, store.away) { if (store.away) return@LaunchedEffect; drift.snapTo(1f); if (!store.light) drift.animateTo(1.07f, tween(9_000, easing = LinearEasing)) }

    // A computer: its words down the middle, as the owner chose. A phone on its side and a tablet: at the start. Everywhere the picture
    // itself opens the title (a computer's had a Details button for it, which the owner took away); a mouse over it is told so.
    val computer = store.platform.hasWindow
    var over by remember { mutableStateOf(false) }
    val glow by androidx.compose.animation.core.animateFloatAsState(if (over) 1f else 0f, tween(if (store.light) 0 else 220), label = "over")
    val keys = Modifier.onPreviewKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown) false else when (e.key) {
            if (Lang.rtl) Key.DirectionLeft else Key.DirectionRight -> { turn(1); true }
            if (Lang.rtl) Key.DirectionRight else Key.DirectionLeft -> if (page > 0) { turn(-1); true } else false
            else -> false
        }
    }.pointerInput(titles) {
        var moved = 0f
        detectHorizontalDragGestures({ moved = 0f; sliding?.cancel() }, {
            val far = minOf(size.width * .14f, 70.dp.toPx())
            if (abs(moved) > far) swipe(if ((moved < 0) != Lang.rtl) 1 else -1) else back()
        }, { back() }) { e, by -> e.consume(); moved += by; if (!wide) scope.launch { slide.snapTo(moved) } }
    }.pointerInput(titles) {
        // Two fingers on a trackpad, or a wheel that goes sideways: one page for each push, however long it rolls on.
        var sum = 0f; var down = 0f; var last = 0L; var done = false
        awaitPointerEventScope { while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            if (e.type != PointerEventType.Scroll) continue
            val c = e.changes.first(); val d = c.scrollDelta
            if (c.uptimeMillis - last > 180) { sum = 0f; down = 0f; done = false }
            last = c.uptimeMillis; sum += d.x; down += abs(d.y)
            // The page's own scrolling, if not quite straight.
            if (abs(d.x) <= abs(d.y) || abs(sum) < down * 2) continue
            c.consume()
            if (!done && abs(sum) >= 1f) { done = true; swipe(if ((sum > 0) != Lang.rtl) 1 else -1) }
        } }
    }.clickable(touch, null) { onOpen(titles[page]) }
        .then(if (!computer) Modifier else Modifier.pointerHoverIcon(PointerIcon.Hand).pointerInput(Unit) {
            awaitPointerEventScope { while (true) when (awaitPointerEvent(PointerEventPass.Initial).type) { PointerEventType.Enter -> over = true; PointerEventType.Exit -> over = false } }
        }.drawBehind {
            // A soft light in its middle, gone before its edges: the picture is the window's, and goes on past them.
            if (glow > 0f) scale(1f, size.height / size.width, center) { drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = .1f * glow), Color.Transparent), center, size.width / 2), size.width / 2, center) }
        })

    // Bars: the one shown fills as it waits to turn. Small, each with room around it to be pressed.
    val bars = @Composable { m: Modifier ->
        val narrow = if (wide) (if (titles.size > 7) 14.dp else 18.dp) else if (titles.size > 7) 10.dp else 14.dp
        Row(m, verticalAlignment = Alignment.CenterVertically) {
            for (i in titles.indices) Box(Modifier.semantics { contentDescription = "${i + 1} / ${titles.size}" }.pointerInput(titles) { detectTapGestures { if (i != nav.banner) turn(i - nav.banner.coerceIn(0, titles.size - 1)) } }.height(40.dp).padding(horizontal = 2.dp), Alignment.Center) {
                Box(Modifier.size(if (i == page) (if (wide) 40.dp else 28.dp) else narrow, 4.dp).clip(RoundedCornerShape(2.dp)).background(Ink.ivory.copy(alpha = .32f)).drawBehind {
                    if (i == page) drawRect(Ink.pandan, size = Size(size.width * (if (nav.stage && titles.size > 1 && !store.light) waited.value else 1f), size.height))
                })
            }
        }
    }
    // Its own page's name where the row's is blank (LiveSports draws its names into its posters).
    val name = t.name.ifBlank { details?.title?.name.orEmpty() }
    // The pictures to either side, ready before they are turned to.
    var room by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val ahead = titles[(page + 1) % titles.size].let { looks.picture(it) }
    if (!wide) LaunchedEffect(page, room, titles, ahead) {
        if (room.width == 0) return@LaunchedEffect
        delay(500)
        for (n in listOf(1, -1)) { val o = titles[(page + n + titles.size) % titles.size]; val u = looks.picture(o) ?: continue; coil3.SingletonImageLoader.get(context).execute(coil3.request.ImageRequest.Builder(context).poster(o, u).size(room.width, room.height).scale(coil3.size.Scale.FILL).lean().build()) }
    }
    // Each line a little after the one above it, rising a little into place, slowing as it comes; the ones going only fade,
    // where they stand. Drawn lighter, not through a layer of its own: a TV's chip has little to spare. On a phone a finger
    // dragging the picture takes them along; a wide screen's picture is the window's, and stays, so they stay too.
    val rise = with(density) { 12.dp.toPx() }
    fun line(i: Int) = Modifier.graphicsLayer {
        compositingStrategy = CompositingStrategy.ModulateAlpha
        val q = LinearOutSlowInEasing.transform(((words.value - i * .12f) / .76f).coerceIn(0f, 1f))
        alpha = q * faint.value; translationY = rise * (1f - q)
        if (!wide) translationX = slide.value + (if (told != page) from else 0f)
    }
    // The words as it is scrolled away: gone before the picture, going up a little faster than the page.
    val leaving = Modifier.graphicsLayer { val p = away(); alpha = (1f - p * 1.9f).coerceIn(0f, 1f); translationY = -p * by * .18f }
    val low = store.prefs.bannerSize == BannerSize.Low
    if (wide && store.oldTvBanner) Column(modifier.then(keys).fillMaxWidth().height(wideBannerHeight()).padding(start = edge, end = edge, bottom = 22.dp), Arrangement.Bottom) {
        // A television's as it was until 0.9.0-beta.13: the name at the start, what it is about under it, Watch and the dots.
        val story = details?.plot
        BannerWords(
            Modifier.weight(1f).fillMaxWidth(),
            { tags[t.key]?.let { BannerTag(it, line(0).padding(bottom = 12.dp)) } },
            { BannerName(name, looks.logo(t), if (low) 60.dp else 84.dp, 400.dp, false, line(0), { looks.inWords(t) }) { Txt(name, type.hero, line(0).fillMaxWidth(.6f), 2) } },
            { Meta(details?.title ?: t, details?.minutes, line(1).padding(top = 10.dp), details?.rating) },
            // Room for it while it is asked for: the name stays where it is.
            { if (details == null || story != null) Box(line(2).padding(top = STORY_GAP).fillMaxWidth(.5f).height(44.dp)) { if (story != null) Txt(story, type.body.copy(color = Ink.ivory.copy(alpha = .78f)), maxLines = 2) } },
            type.body.lineHeight,
        )
        Row(Modifier.padding(top = 16.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
            Row(
                Modifier.drawWithContent {
                    if (focused.value && store.platform.keyed) drawRoundRect(Ink.ivory, Offset(-6.dp.toPx(), -6.dp.toPx()), Size(size.width + 12.dp.toPx(), size.height + 12.dp.toPx()), CornerRadius(30.dp.toPx()), Stroke(3.dp.toPx()))
                    drawContent()
                }.background(Ink.pandan, RoundedCornerShape(24.dp)).height(46.dp).padding(horizontal = 20.dp),
                Arrangement.spacedBy(9.dp), Alignment.CenterVertically,
            ) { val read = t.read; Icon(if (read) Icons.book else Icons.play, 18.dp, Ink.on); Txt(if (read) tr("Read") else tr("Watch"), type.label.copy(color = Ink.on)) }
            // Small dots, the one shown long. No stop for a remote: left and right turn the pages.
            Row(Modifier.offset(x = (-3).dp)) {
                for (i in titles.indices) Box(Modifier.semantics { contentDescription = "${i + 1} / ${titles.size}" }.pointerInput(titles) { detectTapGestures { if (i != nav.banner) turn(i - nav.banner.coerceIn(0, titles.size - 1)) } }.padding(horizontal = 3.dp, vertical = 14.dp)) {
                    Box(Modifier.size(if (i == page) 22.dp else 8.dp, 8.dp).background(if (i == page) Ink.pandan else Ink.ivory.copy(alpha = .4f), RoundedCornerShape(4.dp)))
                }
            }
        }
    } else if (wide && !computer) Column(modifier.then(keys).fillMaxWidth().height(wideBannerHeight()).then(leaving).padding(start = edge, end = edge, bottom = 8.dp), Arrangement.Bottom) {
        // Nothing to press but the picture, as on a phone held upright. With a keyboard, ringed where it is.
        Column(Modifier.drawWithContent {
            if (focused.value && store.platform.keyed) drawRoundRect(Ink.ivory, Offset(-10.dp.toPx(), -8.dp.toPx()), Size(size.width + 20.dp.toPx(), size.height + 16.dp.toPx()), CornerRadius(14.dp.toPx()), Stroke(3.dp.toPx()))
            drawContent()
        }.widthIn(max = 400.dp)) {
            tags[t.key]?.let { BannerTag(it, line(0).padding(bottom = 10.dp)) }
            BannerName(name, looks.logo(t), if (low) 68.dp else 96.dp, 360.dp, false, line(0), { looks.inWords(t) }) { Txt(name, type.hero.copy(fontSize = 34.sp, lineHeight = 37.sp), line(0), 2) }
            Meta(details?.title ?: t, details?.minutes, line(1).padding(top = 10.dp), details?.rating)
        }
        bars(Modifier.padding(top = 6.dp).offset(x = (-2).dp))
    } else if (wide) Column(modifier.then(keys).fillMaxWidth().height(wideBannerHeight()).then(leaving).padding(start = edge, end = edge, bottom = 14.dp), Arrangement.Bottom, Alignment.CenterHorizontally) {
        // With a keyboard, ringed where it is.
        Column(Modifier.drawWithContent {
            if (focused.value && store.platform.keyed) drawRoundRect(Ink.ivory, Offset(-14.dp.toPx(), -8.dp.toPx()), Size(size.width + 28.dp.toPx(), size.height + 16.dp.toPx()), CornerRadius(14.dp.toPx()), Stroke(3.dp.toPx()))
            drawContent()
        }.widthIn(max = 620.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            tags[t.key]?.let { BannerTag(it, line(0).padding(bottom = 12.dp)) }
            BannerName(name, looks.logo(t), if (low) 72.dp else 100.dp, 440.dp, true, line(0), { looks.inWords(t) }) {
                Evened(name, type.hero.copy(fontSize = 34.sp, lineHeight = 37.sp, textAlign = TextAlign.Center, lineBreak = LineBreak.Heading), line(0).fillMaxWidth())
            }
            Meta(details?.title ?: t, details?.minutes, line(1).padding(top = 10.dp), details?.rating)
        }
        bars(Modifier.padding(top = 10.dp))
    } else BoxWithConstraints(modifier.then(keys).fillMaxWidth()) {
        // From the very top, edge to edge, and gone by where the rows begin.
        val w = maxWidth; val h = bannerHeight(w)
        SideEffect { room = with(density) { androidx.compose.ui.unit.IntSize(w.toPx().toInt(), h.toPx().toInt()) } }
        // Its frame stays, gone by where the rows begin; the picture within it goes up at half the pace as it is scrolled, nearer and darker.
        Box(Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; clip = true }.drawWithContent {
            drawContent()
            val p = away(); if (p > 0f) drawRect(Ink.base.copy(alpha = p * .6f))
            drawRect(Brush.verticalGradient(.5f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
        }) { Box(Modifier.graphicsLayer { val p = away(); translationY = p * by * .5f; val k = 1f + p * .08f; scaleX = k; scaleY = k; transformOrigin = TransformOrigin(.5f, .3f) }) {
            val far = with(density) { w.toPx() }
            // A push goes on as a strip does, with the next one beside it; by itself one settles over the other.
            val side by remember(page) { derivedStateOf { if (slide.value < 0f) 1 else if (slide.value > 0f) -1 else 0 } }
            val peek = if (side == 0 || titles.size < 2) -1 else (page + (if (Lang.rtl) -side else side) + titles.size) % titles.size
            val under = if (past != page && past in titles.indices && !landed) past else -1
            for (i in listOf(under, page, peek).filter { it >= 0 }.distinct()) key(titles[i].key) {
                Box(Modifier.graphicsLayer {
                    val c = come.value; val pushed = from != 0f
                    when (i) {
                        page -> {
                            // By itself it settles in from a little nearer over the one going, which dims.
                            translationX = slide.value + if (pushed) (way * far + from) * (1f - c) else 0f
                            val k = (if (pushed) 1f else 1f + .12f * (1f - c)) * drift.value; scaleX = k; scaleY = k
                            if (!pushed) alpha = c
                        }
                        peek -> translationX = slide.value + side * far
                        else -> { if (pushed) translationX = from + (-way * far - from) * c else alpha = 1f - .5f * c; scaleX = drifted; scaleY = drifted }
                    }
                }) { val x = titles[i]; if (!looks.held(x)) Poster(x, w, h, url = looks.picture(x), radius = 0.dp, or = listOf(x.poster)) }
            }
        } }
        // For what lies over it.
        Box(Modifier.size(w, h).drawBehind { drawRect(Brush.verticalGradient(0f to Ink.base.copy(alpha = .55f), .22f to Color.Transparent, .5f to Color.Transparent, .88f to Ink.base.copy(alpha = .6f), 1f to Color.Transparent)) })
        Column(Modifier.size(w, h).then(leaving).padding(start = edge, end = edge, bottom = 4.dp), Arrangement.Bottom, Alignment.CenterHorizontally) {
            tags[t.key]?.let { BannerTag(it, line(0).padding(bottom = 10.dp)) }
            // A phone's screen is narrow: the name smaller, so a long one keeps to two lines and leaves the picture seen; its lines evened out.
            BannerName(name, looks.logo(t), if (low) 68.dp else 92.dp, 300.dp, true, line(0), { looks.inWords(t) }) {
                Evened(name, type.hero.copy(fontSize = 27.sp, lineHeight = 30.sp, letterSpacing = (-0.5).sp, textAlign = TextAlign.Center, lineBreak = LineBreak.Heading), line(0).fillMaxWidth())
            }
            // What it is, on one quiet line: its genres as the source says them, in the reader's words, and its year. The pill above says the source.
            val about = (details?.tags?.filter { it.isNotBlank() }?.take(3)?.map { said(it) }?.takeIf { it.isNotEmpty() } ?: listOfNotNull(t.type?.let { typeName(it) })) + listOfNotNull(t.year?.toString())
            Txt(about.joinToString("  ·  "), type.small.copy(color = Ink.ivory.copy(alpha = .8f), textAlign = TextAlign.Center), line(1).padding(top = 8.dp).fillMaxWidth())
            // Nothing to press but the picture, which opens the title: keeping it is on its page.
            bars(Modifier.padding(top = 10.dp))
        }
    }
}

/**
 * [text] centred in up to [lines] lines of even length: as narrow as it can be in as few lines as it takes at the width it
 * has, so a long name breaks in its middle, not with a word left alone on the second line. Android evens them itself
 * ([LineBreak.Heading]); computers and iPhones don't. One that doesn't fit ends with "…", as wide as it may be.
 */
@Composable
private fun Evened(text: String, style: androidx.compose.ui.text.TextStyle, modifier: Modifier, lines: Int = 2) = BoxWithConstraints(modifier, contentAlignment = Alignment.TopCenter) {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val full = constraints.maxWidth
    // With light graphics, as wide as it has: Android balances the lines itself (LineBreak.Heading), and the search measured the name
    // eight to ten times as each page came, on a weak TV's one thread for the screen.
    val light = LocalStore.current.light
    val px = remember(text, style, full, light) {
        if (light) return@remember full
        fun at(w: Int) = measurer.measure(text, style, maxLines = lines, constraints = androidx.compose.ui.unit.Constraints(maxWidth = w))
        val whole = at(full)
        if (whole.lineCount < 2 || whole.hasVisualOverflow) full else {
            var lo = full / 3; var hi = full
            while (hi - lo > 4) { val mid = (lo + hi) / 2; val r = at(mid); if (r.lineCount <= whole.lineCount && !r.hasVisualOverflow) hi = mid else lo = mid }
            hi
        }
    }
    Txt(text, style, Modifier.width(with(androidx.compose.ui.platform.LocalDensity.current) { px.toDp() }), lines)
}

private val STORY_GAP = 10.dp

/**
 * A television's words above Watch, at the foot of the room it leaves them. The banner's height never changes (nothing below moves
 * as it turns), so where they don't all fit (a name of two lines in the compact one) the story gives way: a line of it, or none.
 * In a plain column what came last did, and that was Watch, squashed to a line.
 */
@Composable
private fun BannerWords(modifier: Modifier, tag: @Composable () -> Unit, name: @Composable () -> Unit, meta: @Composable () -> Unit, story: @Composable () -> Unit, storyLine: androidx.compose.ui.unit.TextUnit) =
    androidx.compose.ui.layout.Layout(listOf(tag, name, meta, story), modifier) { (tags, names, metas, stories), c ->
        val free = c.copy(minWidth = 0, minHeight = 0)
        var left = c.maxHeight
        fun List<androidx.compose.ui.layout.Measurable>.fit() = map { m -> m.measure(free.copy(maxHeight = left)).also { left = (left - it.height).coerceAtLeast(0) } }
        val above = tags.fit(); val facts = metas.fit(); val named = names.fit()
        // Whole lines only.
        val gap = STORY_GAP.roundToPx(); val one = storyLine.roundToPx()
        val told = if (left >= gap + one * 2) stories.fit() else if (left >= gap + one) { left = gap + one; stories.fit() } else emptyList()
        val all = above + named + facts + told
        layout(c.maxWidth, c.maxHeight) { var y = c.maxHeight - all.sumOf { it.height }; for (p in all) { p.placeRelative(0, y); y += p.height } }
    }

/** A television's banner as it was until 0.9.0-beta.13 (BannerBones too), as the owner chose. */
val Store.oldTvBanner get() = platform.isTv

/** On a phone, with the system's signs above it. */
@Composable
private fun bannerHeight(w: Dp): Dp = (if (LocalStore.current.prefs.bannerSize == BannerSize.Low) minOf(w * .72f, 320.dp) else minOf(w * 1.08f, 470.dp)) + barHeight()

/** A wide screen's: low where Compact is chosen (Settings → Appearance → Home); the big one leaves more of the picture seen. */
@Composable
private fun wideBannerHeight(): Dp { val store = LocalStore.current; val low = store.prefs.bannerSize == BannerSize.Low
    return if (store.platform.hasWindow) (if (low) 262.dp else 356.dp) else (if (low) 206.dp else 268.dp) }

/** Where the banner will be, of its very size: nothing below moves when it comes. */
@Composable
fun BannerBones(edge: Dp) {
    if (LocalWide.current && LocalStore.current.oldTvBanner) Column(Modifier.fillMaxWidth().height(wideBannerHeight()).padding(start = edge, end = edge, bottom = 22.dp), Arrangement.Bottom) {
        Bone(Modifier.fillMaxWidth(.42f).height(40.dp)); Spacer(Modifier.height(14.dp)); Bone(Modifier.width(190.dp).height(13.dp)); Spacer(Modifier.height(14.dp))
        Bone(Modifier.fillMaxWidth(.5f).height(13.dp)); Spacer(Modifier.height(9.dp)); Bone(Modifier.fillMaxWidth(.4f).height(13.dp)); Spacer(Modifier.height(16.dp))
        Bone(Modifier.size(118.dp, 46.dp), 23.dp)
    } else if (LocalWide.current && !LocalStore.current.platform.hasWindow) Column(Modifier.fillMaxWidth().height(wideBannerHeight()).padding(start = edge, end = edge, bottom = 8.dp), Arrangement.Bottom) {
        Bone(Modifier.fillMaxWidth(.36f).height(40.dp)); Spacer(Modifier.height(14.dp)); Bone(Modifier.width(190.dp).height(13.dp)); Spacer(Modifier.height(24.dp)); Bone(Modifier.width(150.dp).height(4.dp), 2.dp); Spacer(Modifier.height(18.dp))
    } else if (LocalWide.current) Column(Modifier.fillMaxWidth().height(wideBannerHeight()).padding(start = edge, end = edge, bottom = 14.dp), Arrangement.Bottom, Alignment.CenterHorizontally) {
        Bone(Modifier.fillMaxWidth(.42f).height(40.dp)); Spacer(Modifier.height(14.dp)); Bone(Modifier.width(190.dp).height(13.dp)); Spacer(Modifier.height(18.dp))
        Spacer(Modifier.height(10.dp)); Bone(Modifier.width(150.dp).height(4.dp), 2.dp); Spacer(Modifier.height(18.dp))
    } else BoxWithConstraints(Modifier.fillMaxWidth()) {
        val w = maxWidth; val h = bannerHeight(w)
        Box(Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent { drawContent(); drawRect(Brush.verticalGradient(.3f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn) }) { Bone(Modifier.size(w, h), 0.dp) }
        Column(Modifier.size(w, h).padding(start = edge, end = edge, bottom = 4.dp), Arrangement.Bottom, Alignment.CenterHorizontally) { Bone(Modifier.fillMaxWidth(.7f).height(34.dp)); Spacer(Modifier.height(12.dp)); Bone(Modifier.fillMaxWidth(.4f).height(13.dp)); Spacer(Modifier.height(24.dp)); Bone(Modifier.width(110.dp).height(4.dp), 2.dp); Spacer(Modifier.height(18.dp)) }
    }
}
