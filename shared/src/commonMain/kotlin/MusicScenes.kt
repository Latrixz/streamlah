package com.streamlah

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.*
import com.streamlah.res.*
import org.jetbrains.compose.resources.Font
import kotlin.math.*

/*
 * The player's looks that are a scene: Ring, Front page, Comic, Kitchen radio, Postcard, Orbit, Late desk, Manga page, Petals, Disc, Hi-fi, Café board, Paper layers, Neon, City lights and Headphones. Each is
 * drawn in the measures it was designed in, a page 390 across ([Stage]), and made as large as its place. What moves reads [LookLive] as it is drawn:
 * how long the song has played, its beat, and where it is; still, each stands as it does at the start.
 */

/** What a scene says of the song: the line sung (null for words that don't follow it), which it is, all of them, and the songs after this one. */
@Immutable internal class LookSaid(val line: String?, val at: Int = -1, val lines: List<String> = emptyList(), /** How long the line lasts, in ms. */ val lasts: Long = 4_000, val next: List<Song> = emptyList()) {
    /** The line sung, or [s]'s own name while none is; in a pause within the song, a note. */
    fun now(s: Song) = line?.ifBlank { if (at >= 0) "♪" else null } ?: s.title
}

/** Says the words itself, where the cover is: no line of them under it, and beside it on a wide screen what comes next. */
internal val LookStyle.says get() = cover == null && scene in setOf(PlayerLook.FrontPage, PlayerLook.Comic, PlayerLook.Postcard, PlayerLook.MangaPage)
/** Its scene fills a phone from edge to edge, and is drawn with the ground. */
internal val LookStyle.fills get() = cover == null && scene in setOf(PlayerLook.LateDesk, PlayerLook.Petals, PlayerLook.CityLights, PlayerLook.Headphones)
/** The ring round the cover is where the song is, and is drawn along. */
internal val LookStyle.ringed get() = cover == null && scene == PlayerLook.Ring

private val drawn = HashMap<String, Path>()
private fun p(d: String) = drawn.getOrPut(d) { androidx.compose.ui.graphics.vector.PathParser().parsePathString(d).toPath() }
private fun DrawScope.fill(d: String, c: Color) = drawPath(p(d), c)
private fun DrawScope.line(d: String, c: Color, w: Float) = drawPath(p(d), c, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
/** In the page's own measures, 390 across. */
private inline fun DrawScope.paged(across: Float = 390f, block: DrawScope.() -> Unit) { val k = size.width / across; withTransform({ scale(k, k, Offset.Zero) }) { block() } }
private fun frac(x: Float) = x - floor(x)
/** Comes a little too large, then settles. */
private fun popped(u: Float) = if (u < 1f) u * (1 + .32f * sin(u * PI.toFloat())) else 1f

/** The part of the page [l],[t] to [r],[b] as large as it fits in [w] by [h]; [content] has the whole page, and how large one of its measures is. */
@Composable
private fun Stage(w: Dp, h: Dp, l: Float, t: Float, r: Float, b: Float, content: @Composable BoxScope.(Dp) -> Unit) {
    val u = minOf(w / (r - l), h / (b - t))
    Box(Modifier.size(u * (r - l), u * (b - t))) { Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).offset(-u * l, -u * t).size(u * 390, u * PAGE)) { content(u) } }
}
private const val PAGE = 400f
@Composable private fun Page(modifier: Modifier = Modifier, draw: DrawScope.() -> Unit) = Canvas(modifier.fillMaxSize().graphicsLayer {}) { paged { draw() } }
/** A drawing that stays as it is, kept as a picture where that is quicker ([asPicture]). */
@Composable private fun Drawn(draw: DrawScope.() -> Unit) = Canvas(Modifier.fillMaxSize().asPicture()) { paged { draw() } }
/** Android makes a layer's picture once and lays it down again each frame; elsewhere it would be made anew for nothing. Nothing outside its place is drawn. */
@Composable internal fun Modifier.asPicture(): Modifier { val keeps = LocalStore.current.platform.androidHost; return graphicsLayer { if (keeps) compositingStrategy = CompositingStrategy.Offscreen } }
@Composable private fun Dp.txt(): TextUnit = with(LocalDensity.current) { toSp() }
@Composable private fun hand() = FontFamily(Font(Res.font.hand_400, FontWeight.Normal), Font(Res.font.hand_400, FontWeight.Bold))

/** [text] as large as all of it fits in [w] by [h], from [most] down to [least]. A letter the font hasn't is the device's own. */
@Composable
private fun Fit(text: AnnotatedString, style: TextStyle, w: Dp, h: Dp, most: Dp, least: Dp, leading: Float, modifier: Modifier = Modifier, /** What is measured, where it isn't all said yet. */ whole: String = text.text) {
    val m = rememberTextMeasurer(); val density = LocalDensity.current
    fun at(z: Dp) = with(density) { style.copy(fontSize = z.toSp(), lineHeight = (z * leading).toSp(), textDirection = TextDirection.Content) }
    val size = remember(whole, w, h, most, style, density) { with(density) {
        val across = w.roundToPx().coerceAtLeast(1); val down = h.roundToPx(); var z = most
        while (z > least) { val s = at(z); if (whole.split(' ', '\n').filterNot(::breaks).all { m.measure(it, s, maxLines = 1).size.width <= across } && m.measure(whole, s, constraints = Constraints(maxWidth = across)).size.height <= down) break; z *= .93f }
        maxOf(z, least) } }
    val s = at(size); val rows = with(density) { (h.toPx() / s.lineHeight.toPx()).toInt().coerceAtLeast(1) }
    androidx.compose.foundation.text.BasicText(text, modifier, s, maxLines = rows, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}

/** Written without spaces (Chinese, Japanese, Thai, Burmese…): its lines may end within it. */
internal fun breaks(t: String) = t.any { it.code in 0x0E00..0x0EFF || it.code in 0x1000..0x109F || it.code in 0x1780..0x17FF || it.code in 0x3000..0x9FFF || it.code in 0xFF00..0xFFEF }

/** 0 to 1 in [ms] from when [of] is another: a line that comes, a stamp that falls. At once where nothing moves. */
@Composable
private fun rememberComing(of: Any?, still: Boolean, ms: Int): Animatable<Float, androidx.compose.animation.core.AnimationVector1D> {
    val a = remember(of) { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(a) { a.animateTo(1f, tween(ms, easing = LinearEasing)) }
    return a
}

private val GreyPaint = Paint().apply { colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f); for (r in 0..2) { for (c in 0..2) this[r, c] *= 1.15f; this[r, 4] = -19f } }) }
private fun Modifier.grey() = drawWithContent { drawIntoCanvas { it.saveLayer(Rect(Offset.Zero, size), GreyPaint); drawContent(); it.restore() } }
/** A print's dots, [step] apart on lines [lean]ing. */
private fun Modifier.dotted(c: Color, step: Dp, across: Dp, lean: Float) = drawWithCache {
    val by = maxOf(step.toPx(), 2f); val a = lean * PI.toFloat() / 180; val n = (hypot(size.width, size.height) / 2 / by).toInt() + 1; val at = ArrayList<Offset>()
    for (i in -n..n) for (j in -n..n) { val o = Offset(size.width / 2 + by * (i * cos(a) - j * sin(a)), size.height / 2 + by * (i * sin(a) + j * cos(a))); if (o.x in 0f..size.width && o.y in 0f..size.height) at += o }
    onDrawBehind { drawPoints(at, PointMode.Points, c, across.toPx(), StrokeCap.Round) }
}

// Ring

/** The cover with the song as a ring round it: taken hold of anywhere on it, the song goes there. */
@Composable
internal fun RingScene(s: Song, w: Dp, h: Dp, paint: LookPaint, live: LookLive, small: Boolean) = Stage(w, h, 50f, 40f, 340f, 330f) { u ->
    val player = LocalStore.current.music.player; val said = tr("Where the song is"); val takes = !small && !s.live
    val on by rememberUpdatedState(live)
    Box(Modifier.offset(u * 91, u * 81).graphicsLayer { val k = .9f + .1f * live.turning.speed + .03f * live.turning.beat; scaleX = k; scaleY = k }) { Cover(s, u * 208, u * 208, u * 104) }
    Canvas(Modifier.offset(u * 45, u * 35).size(u * 300).then(if (!takes) Modifier else Modifier.pointerInput(s.key) {
        fun at(o: Offset) = frac(atan2(o.x - size.width / 2f, size.height / 2f - o.y) / (2 * PI.toFloat()) + 1f)
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false); val far = hypot(down.position.x - size.width / 2f, down.position.y - size.height / 2f); val r = size.width * 130f / 300
            if (abs(far - r) > maxOf(24.dp.toPx(), r * .12f) || player.durationMs <= 0) return@awaitEachGesture
            down.consume(); on.drag = at(down.position)
            val kept = drag(down.id) { c -> c.consume(); val to = at(c.position); val was = on.drag ?: to
                // Round past the top it stays at the end it came to.
                on.drag = if (abs(to - was) < .5f) to else if (was > .5f) 1f else 0f }
            if (kept) on.drag?.let { player.seek((it * player.durationMs).toLong()) }
            on.drag = null
        }
    }.semantics { contentDescription = said; progressBarRangeInfo = ProgressBarRangeInfo(live.part(), 0f..1f); setProgress { player.seek((it * player.durationMs).toLong()); true } })) {
        paged(300f) {
            val c = Offset(150f, 150f); val part = (live.drag ?: live.part()).coerceIn(0f, 1f); val thick = if (live.drag != null) 12f else 9f
            drawCircle(paint.ink.copy(alpha = .18f), 130f, c, style = Stroke(thick))
            if (part > 0f) drawArc(paint.second, -90f, 360 * part, false, Offset(20f, 20f), Size(260f, 260f), style = Stroke(thick, cap = StrokeCap.Round))
            val a = part * 2 * PI.toFloat(); drawCircle(paint.ink, if (live.drag != null) 16f else 13f, Offset(150 + 130 * sin(a), 150 - 130 * cos(a)))
        }
    }
}

// Front page

/** A newspaper: the line sung is its headline, the cover its photograph, and the lines after it the story. */
@Composable
internal fun FrontPageScene(s: Song, w: Dp, h: Dp, paint: LookPaint, live: LookLive, said: LookSaid?, still: Boolean) {
    val wide = minOf(w, h / .88f); val u = wide / 338; val ink = paint.ink; val book = lookFaces(LookLetters.Book)!!.second; val type = TextStyle(ink, fontFamily = book)
    val head = said?.now(s) ?: s.title; val come = rememberComing(said?.at to s.key, still, 420)
    val story = said?.lines?.let { l -> if (said.line != null) l.drop(said.at + 1) else l }?.filter { it.isNotBlank() }?.take(12)?.joinToString(" ").orEmpty()
        .ifBlank { (listOfNotNull(s.artist, s.album) + said?.next.orEmpty().take(3).let { l -> if (l.isEmpty()) emptyList() else listOf(tr("Up next")) + l.map { it.title } }).joinToString("\n") }
    Column(Modifier.size(wide, minOf(h, wide * 1.16f))) {
        Fit(AnnotatedString(tr("The Evening Song")), type.copy(fontWeight = FontWeight.Bold, textAlign = TextAlign.Center), wide, u * 34, u * 25, u * 12, 1.25f, Modifier.fillMaxWidth())
        Box(Modifier.padding(top = u * 2).fillMaxWidth().height(u * 1.5f).background(ink))
        Row(Modifier.fillMaxWidth().padding(vertical = u * 2), Arrangement.spacedBy(u * 10)) { val small = type.copy(fontSize = (u * 11).txt(), lineHeight = (u * 15).txt()); Txt(s.artist.orEmpty(), small, Modifier.weight(1f)); if (s.ms > 0) Txt(length(s.ms), small) }
        Box(Modifier.fillMaxWidth().height(u * 1.5f).background(ink))
        Box(Modifier.fillMaxWidth().height(u * 80).graphicsLayer { alpha = come.value }, Alignment.CenterStart) { Fit(AnnotatedString(head), type.copy(fontWeight = FontWeight.Bold, letterSpacing = (-.02f).em), wide, u * 76, u * 33, u * 13, 1.06f, Modifier.fillMaxWidth()) }
        Row(Modifier.fillMaxWidth().weight(1f), Arrangement.spacedBy(u * 14)) {
            BoxWithConstraints(Modifier.width(u * 190).fillMaxHeight().clipToBounds(), Alignment.Center) { val z = maxOf(maxWidth, maxHeight)
                Box(Modifier.requiredSize(z).graphicsLayer { val k = 1.12f + .08f * sin(live.turning.secs * .4f); scaleX = k; scaleY = k }.asPicture().grey()) { Cover(s, z, z, 0.dp) }
                Box(Modifier.fillMaxSize().asPicture().dotted(Color(0x8C141217), u * 5, u * 2.4f, 45f)) }
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) { val line = u * 20; Txt(story, type.copy(fontSize = (u * 14.5f).txt(), lineHeight = line.txt(), textDirection = TextDirection.Content), Modifier.fillMaxWidth().graphicsLayer { alpha = come.value }, (maxHeight / line).toInt().coerceAtLeast(1)) }
        }
    }
}

// Comic

private val ComicInk = Color(0xFF17141C)
private const val PANEL = "M24 42L366 24V300L24 326z"
private const val HILLS = "M0 262Q90 200 190 250T390 226V340H0z"
private val PanelShape = androidx.compose.foundation.shape.GenericShape { size, _ -> val k = size.width / 390; moveTo(24 * k, 42 * k); lineTo(366 * k, 24 * k); lineTo(366 * k, 300 * k); lineTo(24 * k, 326 * k); close() }

/** A comic's panel: the cover printed in dots is its sun, and the line sung is said in the balloon. */
@Composable
internal fun ComicScene(s: Song, w: Dp, h: Dp, live: LookLive, said: LookSaid?, still: Boolean) = Stage(w, h, 20f, 20f, 378f, 338f) { u ->
    Drawn { withTransform({ translate(7f, 8f) }) { fill(PANEL, ComicInk) } }
    Box(Modifier.matchParentSize().clip(PanelShape).background(Color(0xFF37B3C9))) {
        Page { rotate(live.turning.secs * 10f % 360f, Offset(265f, 125f)) { scale(2f, 2f, Offset(265f, 125f)) { fill("M265 125L390 20v60zM265 125L200 0h60zM265 125L60 0h60zM265 125L0 110v50zM265 125L0 300v60h60zM265 125L390 200v60z", Color.White.copy(alpha = .28f)) } } }
        Box(Modifier.offset(u * 203, u * 63).size(u * 124).graphicsLayer { val k = .97f + .11f * live.turning.beat; scaleX = k; scaleY = k }.asPicture().background(Color(0xFFFFD23F), CircleShape).clip(CircleShape)) { Cover(s, u * 124, u * 124, u * 62); Box(Modifier.fillMaxSize().dotted(Color(0x66E2483D), u * 7, u * 2.8f, 30f).border(u * 5, ComicInk, CircleShape)) }
        Box(Modifier.matchParentSize().asPicture()) {
        Canvas(Modifier.fillMaxSize()) { paged { fill(HILLS, Color(0xFFEF6F8C)) } }
        Box(Modifier.fillMaxSize().clip(androidx.compose.foundation.shape.GenericShape { size, _ -> val k = size.width / 390; moveTo(0f, 262 * k); quadraticTo(90 * k, 200 * k, 190 * k, 250 * k); quadraticTo(290 * k, 300 * k, 390 * k, 226 * k); lineTo(390 * k, 340 * k); lineTo(0f, 340 * k); close() })) {
            Box(Modifier.offset(0.dp, u * 200).size(u * 390, u * 140).dotted(Color(0xFFE2483D), u * 11, u * 5.2f, 30f)) }
        Canvas(Modifier.fillMaxSize()) { paged { line(HILLS, ComicInk, 5f) } }
        }
    }
    Drawn { line(PANEL, ComicInk, 6f) }
    val come = rememberComing(said?.at to s.key, still, 340)
    Box(Modifier.matchParentSize().graphicsLayer { transformOrigin = TransformOrigin(90f / 390, 230f / PAGE); val k = .15f + .85f * popped(come.value); scaleX = k; scaleY = k; rotationZ = 2 * sin(live.turning.secs * 2) * live.turning.speed }) {
        Drawn { val b = "M120 60c60 0 98 26 98 62s-38 62-98 62c-8 0-15 0-22-2l-34 32 8-40c-32-10-50-28-50-52 0-36 38-62 98-62z"; fill(b, Color.White); line(b, ComicInk, 5f) }
        Box(Modifier.offset(u * 40, u * 76).size(u * 160, u * 92), Alignment.Center) { Fit(AnnotatedString(said?.now(s) ?: s.title), TextStyle(ComicInk, fontFamily = hand(), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center), u * 160, u * 92, u * 23, u * 10, 1.14f, Modifier.fillMaxWidth()) }
    }
}

// Kitchen radio

/** A radio on a shelf: its needle runs along the dial as the song goes on. A station's has no end to run to. */
@Composable
internal fun RadioScene(s: Song, w: Dp, h: Dp, live: LookLive) = Stage(w, h, 24f, 2f, 366f, 334f) { u ->
    Notes(live, Color(0xFF7D3328))
    Box(Modifier.matchParentSize().graphicsLayer { transformOrigin = TransformOrigin(.5f, 332f / PAGE); rotationZ = .7f * sin(live.turning.secs * 1.6f * PI.toFloat()) * live.turning.speed; translationY = -3 * live.turning.beat * u.toPx() }) {
        val red = Color(0xFFDF6A4D); val cream = Color(0xFFFBECCB); val brown = Color(0xFF6B3A24)
        Drawn {
            line("M290 90L352 14", Color(0xFF5B6A66), 5f); drawCircle(Color(0xFF5B6A66), 6f, Offset(352f, 14f)); line("M130 88V70q0-12 12-12h106q12 0 12 12v18", Color(0xFF7D3328), 12f)
            drawRoundRect(Color(0xFFC9573F), Offset(28f, 86f), Size(334f, 246f), CornerRadius(38f)); drawRoundRect(red, Offset(28f, 86f), Size(334f, 232f), CornerRadius(38f))
            drawRoundRect(cream, Offset(50f, 108f), Size(290f, 62f), CornerRadius(14f)); line("M68 132h254M68 124v16M100 128v8M132 124v16M164 128v8M196 124v16M228 128v8M260 124v16M292 128v8M322 124v16", brown, 2f)
            drawRoundRect(Color(0xFFF4DCAE), Offset(50f, 184f), Size(162f, 116f), CornerRadius(16f)); drawCircle(cream, 25f, Offset(318f, 278f)); drawCircle(cream, 14f, Offset(318f, 206f)); line("M232 270h52M232 284h34", cream, 5f)
        }
        Box(Modifier.offset(u * 58, u * 192).size(u * 146, u * 100).graphicsLayer { val k = 1 + .035f * live.turning.beat; scaleX = k; scaleY = k }.asPicture().dotted(brown, u * 9, u * 4.4f, 0f))
        val dial = TextStyle(brown, (u * 13).txt(), FontWeight.SemiBold, lineHeight = (u * 16).txt())
        Row(Modifier.offset(u * 64, u * 145).width(u * 262), Arrangement.SpaceBetween) { Txt(if (s.live) tr("Live") else length(0), dial); if (!s.live && s.ms > 0) Txt(length(s.ms), dial) }
        Box(Modifier.offset(u * 228, u * 184).size(u * 66).background(cream, RoundedCornerShape(u * 4)).padding(u * 3)) { Cover(s, u * 60, u * 60, u * 2) }
        Page {
            val x = 68 + 254 * if (s.live) .5f + .04f * sin(live.turning.secs * .6f) else live.part().coerceIn(0f, 1f)
            drawLine(Color(0xFFC4392B), Offset(x, 112f), Offset(x, 166f), 4f); rotate(20 * sin(live.turning.secs * .7f), Offset(318f, 278f)) { line("M318 278l11-17", brown, 4f) }
        }
    }
}
/** Notes that go up from the radio while it plays. */
@Composable
private fun Notes(live: LookLive, c: Color) = Page {
    val on = live.turning.speed; if (on == 0f || live.turning.secs == 0f) return@Page
    for (i in 0..3) { val u = frac(live.turning.secs * .16f + i * .25f); val x = 44 + 26 * i + 10 * sin(u * 7 + i); val y = 92 - 90 * u; val a = sin(u * PI.toFloat()) * on
        rotate(12 * sin(u * 6 + i), Offset(x, y)) { drawOval(c.copy(alpha = a), Offset(x - 5, y - 4), Size(10f, 7.5f)); drawLine(c.copy(alpha = a), Offset(x + 4, y), Offset(x + 4, y - 18), 2.2f); drawLine(c.copy(alpha = a), Offset(x + 4, y - 18), Offset(x + 11, y - 13), 3f, StrokeCap.Round) } }
}

// Postcard

/** A postcard: the words are written on it as they are sung, the cover is its stamp, and the postmark has today's date. */
@Composable
internal fun PostcardScene(s: Song, w: Dp, h: Dp, live: LookLive, said: LookSaid?, still: Boolean) = Stage(w, h, 12f, 50f, 380f, 332f) { u ->
    val pen = Color(0xFF2B3F7A); val card = Color(0xFFFBF4E4); val rule = Color(0xFFC9B99A); val hand = TextStyle(pen, fontFamily = hand(), fontWeight = FontWeight.Bold)
    val platform = LocalStore.current.platform; val date = remember(s.key) { val n = platform.now(); today(n + zoneOffsetMs(n)).let { (y, m, d) -> "$d.$m.${(y % 100).toString().padStart(2, '0')}" } }
    Box(Modifier.matchParentSize().graphicsLayer { transformOrigin = TransformOrigin(.5f, 190f / PAGE); rotationZ = -3 + 1.3f * sin(live.turning.secs * .8f); translationY = 3 * sin(live.turning.secs) * u.toPx() }) {
        Drawn {
            drawRoundRect(Color(0xFF1A3A48).copy(alpha = .3f), Offset(28f, 75f), Size(342f, 246f), CornerRadius(4f)); drawRoundRect(card, Offset(24f, 66f), Size(342f, 246f), CornerRadius(4f)); line("M212 84v210M228 226h120M228 252h120M228 278h84", rule, 1.5f)
            drawRect(Color.White, Offset(254f, 82f), Size(96f, 96f)); for (i in 0..10) { val at = i * 9.6f; for (o in listOf(Offset(254 + at, 82f), Offset(254 + at, 178f), Offset(254f, 82 + at), Offset(350f, 82 + at))) drawCircle(card, 3f, o) }
        }
        Box(Modifier.offset(u * 261, u * 89)) { Cover(s, u * 82, u * 82, 0.dp) }
        // Two lines to a card: the one before stays while the next is written.
        val from = if (said?.line != null && said.at >= 0) said.at / 2 * 2 else -1; val before = if (from >= 0 && said!!.at > from) said.lines.getOrNull(from).orEmpty() else ""; val now = said?.now(s) ?: s.title
        val whole = if (from >= 0) (from..from + 1).mapNotNull { said!!.lines.getOrNull(it)?.ifBlank { null } }.joinToString("\n").ifBlank { now } else now
        val written = rememberComing(said?.at to s.key, still || from < 0, ((said?.lasts ?: 4_000) * .6f).toInt().coerceIn(400, 4_500))
        val n by remember(now, written) { derivedStateOf { penned(now, written.value) } }
        Box(Modifier.offset(u * 40, u * 94).size(u * 164, u * 200)) { Fit(buildAnnotatedString { if (before.isNotBlank()) append(before + "\n"); append(now.take(n)); withStyle(SpanStyle(Color.Transparent)) { append(now.drop(n)) } }, hand, u * 164, u * 200, u * 25, u * 12, 1.28f, Modifier.fillMaxWidth(), whole) }
        Box(Modifier.offset(u * 230, u * 196).size(u * 118, u * 31), Alignment.BottomStart) { Fit(AnnotatedString(s.artist ?: s.title), hand, u * 118, u * 28, u * 21, u * 12, 1.2f) }
        val stamp = rememberComing(s.key, still, 260)
        Box(Modifier.matchParentSize().graphicsLayer { transformOrigin = TransformOrigin(264f / 390, 154f / PAGE); val k = 2.2f - 1.2f * stamp.value; scaleX = k; scaleY = k; alpha = stamp.value }) {
            val ink = Color(0xFF3A3440)
            Drawn { for (r in listOf(33f, 23f)) drawCircle(ink.copy(alpha = .8f), r, Offset(248f, 154f), style = Stroke(2f)); line("M284 142q12-7 24 0t24 0 24 0M284 154q12-7 24 0t24 0 24 0M284 166q12-7 24 0t24 0 24 0", ink.copy(alpha = .8f), 2f) }
            Box(Modifier.offset(u * 226, u * 144).size(u * 44, u * 20), Alignment.Center) { Fit(AnnotatedString(date), TextStyle(ink, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center), u * 44, u * 18, u * 12, u * 7, 1.2f) }
        }
    }
}
/** How many of [t]'s letters are written at [part]: letter by letter, or by whole words in a script whose letters join or stand on each other. */
internal fun penned(t: String, part: Float): Int {
    val n = (t.length * part).toInt().coerceIn(0, t.length); if (n == t.length || t.all { it.code < 0x530 || it.code in 0x2000..0x206F || it.code in 0x3000..0xD7A3 }) return n
    return if (n == 0) 0 else t.lastIndexOf(' ', n).coerceAtLeast(0)
}

// Orbit

/** The cover is a sun, and a planet for each of the next songs, four at most, goes round it. */
@Composable
internal fun OrbitScene(s: Song, w: Dp, h: Dp, paint: LookPaint, live: LookLive, next: Int) = Stage(w, h, 11f, 6f, 379f, 374f) { u ->
    Page {
        val c = Offset(195f, 190f); val r = 74 + 14 * live.turning.speed + 14 * live.turning.beat
        drawCircle(Brush.radialGradient(.5f to paint.second.copy(alpha = .75f), 1f to Color.Transparent, center = c, radius = r), r, c)
        for (o in listOf(92f, 132f, 172f)) drawCircle(paint.ink.copy(alpha = .26f), o, c, style = Stroke(1.5f))
    }
    Box(Modifier.offset(u * 137, u * 132).graphicsLayer { val k = 1 + .05f * live.turning.beat; scaleX = k; scaleY = k }) { Cover(s, u * 116, u * 116, u * 58) }
    Page {
        fun planet(x: Float, y: Float, fast: Float, draw: DrawScope.() -> Unit) { val a = live.turning.secs * fast * 57 % 360f; rotate(a, Offset(195f, 190f)) { rotate(-a, Offset(x, y)) { draw() } } }
        if (next > 0) planet(275f, 236f, .62f) { drawCircle(Color(0xFF3FA7A0), 19f, Offset(275f, 236f)); line("M259 233q16-9 33 1", Color(0xFFD8F2EC), 4f) }
        if (next > 1) planet(102f, 96f, .34f) { drawCircle(Color(0xFFE0A63A), 24f, Offset(102f, 96f)); line("M82 92h40M82 102h40", Color(0xFFA8542F), 5f); rotate(-18f, Offset(102f, 96f)) { drawOval(Color(0xFFF7DFAE), Offset(64f, 87f), Size(76f, 18f), style = Stroke(3f)) } }
        if (next > 2) planet(332f, 86f, .2f) { drawCircle(Color(0xFF6D8DF0), 14f, Offset(332f, 86f)); drawCircle(Color(0xFFA9BDFA), 5f, Offset(338f, 82f)) }
        if (next > 3) planet(78f, 316f, .2f) { drawCircle(Color(0xFFD8577C), 11f, Offset(78f, 316f)) }
    }
}

// Late desk

/** The sky over the desk, the houses under it, their windows, and what shines there. */
internal class DeskSky(val sky: Color, val near: Color, val lit: Color, val orb: Color)
internal fun deskSky(hour: Int) = when (hour) {
    in 8..16 -> DeskSky(Color(0xFF86B4D6), Color(0xFF5F86B0), Color(0xFFC9DFF2), Color(0xFFFFF0BE))
    6, 7, 17, 18, 19 -> DeskSky(Color(0xFFD98A78), Color(0xFF7A5478), Color(0xFFFFD98A), Color(0xFFFFE0A3))
    else -> DeskSky(Color(0xFF1B2A5C), Color(0xFF31447F), Color(0xFFFFD98A), Color(0xFFFBEEC4))
}

/** Someone at a desk by a wet window, a cat for company; the cover stands on the desk. [w] by [h]: what is over the desk is as high as there is room. */
@Composable
internal fun DeskScene(s: Song, w: Dp, h: Dp, live: LookLive) {
    val u = w / 390; val rise = (h / u - 364).coerceAtLeast(-40f); val platform = LocalStore.current.platform; val sky = remember(s.key) { deskSky(platform.hour) }
    // The window's top, in the measures of the scene under it: higher where there is room, and no higher than under the buttons.
    val top = 34 - rise * .72f; val frame = Color(0xFF7A5A86)
    Box(Modifier.size(w, h).clipToBounds()) { Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).offset(0.dp, u * rise).size(u * 390, u * PAGE)) {
        Page { drawRect(Color(0xFF3A2B55), Offset(0f, -rise), Size(390f, 310 + rise)); drawRect(sky.sky, Offset(34f, top), Size(322f, 230 - top))
            drawCircle(sky.orb, 20f, Offset(300f, top + 38)); fill("M34 150h40v80H34zM84 120h44v110H84zM138 160h34v70h-34zM230 130h46v100h-46zM286 104h34v126h-34zM326 156h30v74h-30z", sky.near)
            fill("M92 130h8v8h-8zM110 146h8v8h-8zM92 164h8v8h-8zM240 142h8v8h-8zM258 160h8v8h-8zM294 116h8v8h-8zM306 134h8v8h-8zM294 154h8v8h-8zM46 164h8v8h-8zM148 172h8v8h-8z", sky.lit) }
        Page {
            clipRect(34f, top, 356f, 230f) { val deep = 270 - top; for (i in 0 until 26) { val way = (seeded(i, 31) * deep + live.turning.secs * (190 + 60 * seeded(i, 32))) % deep; val x = 40 + 330 * seeded(i, 33) - way * .28f; val y = top - 34 + way; drawLine(Color(0xFFD5E3FF).copy(alpha = .5f), Offset(x, y), Offset(x - 9, y + 30), 2f, StrokeCap.Round) } }
            drawRect(frame, Offset(34f, top), Size(322f, 196 + 34 - top), style = Stroke(9f)); drawLine(frame, Offset(195f, top), Offset(195f, 230f), 9f); drawRect(frame, Offset(22f, 228f), Size(346f, 13f))
            val cat = Color(0xFF15101F); rotate(16 * sin(live.turning.secs * 1.5f), Offset(354f, 226f)) { line("M352 224q20 6 14 32", cat, 7f) }; fill("M306 228q-6-30 12-38l0-16 9 8h8l9-8v16q20 14 14 38z", cat)
            fill("M66 196L0 330h200z", Color(0xFFFFCF7D).copy(alpha = .14f + .12f * live.turning.speed))
        }
        Drawn {
            fill("M0 306h390v94H0z", Color(0xFF8A4F3C)); fill("M0 300h390v12H0z", Color(0xFFA9644A)); val lamp = Color(0xFFE8587C); line("M34 300v-60l34-38", lamp, 7f); fill("M46 206l32-28 24 28-26 20z", lamp); drawRoundRect(lamp, Offset(18f, 296f), Size(36f, 8f), CornerRadius(4f))
            drawRect(Color(0xFFF5F1E8), Offset(274f, 244f), Size(60f, 60f)); fill("M94 278h24v24H94z", Color(0xFF6FC7C0)); line("M118 284q10 0 10 7t-10 7", Color(0xFF6FC7C0), 4f)
        }
        Box(Modifier.offset(u * 279, u * 249)) { Cover(s, u * 50, u * 50, 0.dp) }
        Page {
            for ((j, x) in listOf(102f, 112f).withIndex()) { val steam = Path(); steam.moveTo(x, 272f); var y = 0f; while (y < 34 - j * 8) { steam.lineTo(x + 4 * sin(y * .25f + live.turning.secs * 2.4f + j), 270 - y); y += 4 }; drawPath(steam, Color.White.copy(alpha = .15f + .35f * live.turning.speed), style = Stroke(2.5f, cap = StrokeCap.Round)) }
            fill("M122 380q2-84 74-90 70 6 72 90z", Color(0xFFE9DFF5))
            rotate(3.4f * sin(live.turning.secs * 1.6f * PI.toFloat() / 2) * live.turning.speed, Offset(196f, 290f)) {
                fill("M150 236q-2-62 46-62t46 62l6 56q-52 20-104 0z", Color(0xFF5B3346)); line("M160 208q34-24 70 0", Color(0xFF9A5F72), 6f); line("M148 246q-8-82 48-82t48 82", Color(0xFFF5F1E8), 9f)
                for (x in listOf(136f, 234f)) drawRoundRect(Color(0xFF6FC7C0), Offset(x, 228f), Size(22f, 44f), CornerRadius(11f)) }
        }
    } }
}

// Petals

private val Blossoms = listOf(97f to 141f to 46, 97f to 79f to 42, 122f to 106f to 36, 219f to 41f to 46, 245f to 67f to 38, 183f to 191f to 46, 208f to 162f to 36, 162f to 212f to 32, 355f to 159f to 50, 335f to 113f to 42, 366f to 126f to 36, 305f to 75f to 46, 355f to 47f to 50, 266f to 106f to 40)

/** The cover is a full moon behind a cherry branch, over hills; petals fall while the song plays. [far]: how far down the hills' colour goes on, under what is written. */
@Composable
internal fun PetalsScene(s: Song, w: Dp, h: Dp, live: LookLive, hills: Color, far: Dp = h) {
    val u = w / 390; val rise = h / u - 364; val up = rise * if (rise > 0) .5f else .8f
    Box(Modifier.size(w, far).clipToBounds()) { Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).size(u * 390, u * PAGE)) {
        Page { val c = Offset(206f, 176 + up); val r = 128 + 8 * sin(live.turning.secs) + 6 * live.turning.beat; drawCircle(Brush.radialGradient(.72f to Color.White.copy(alpha = .8f), 1f to Color.Transparent, center = c, radius = r), r, c) }
        Box(Modifier.offset(u * 102, u * (72 + up))) { Cover(s, u * 208, u * 208, u * 104) }
        Page { withTransform({ translate(0f, rise) }) {
            fill("M0 330q70-50 130-20t120-14 140 20v60H0z", Color(0xFFE79AB2).copy(alpha = .7f)); fill("M52 262q50 10 100 0l3 11q-53 10-106 0zM60 284h84v7H60zM68 272h9v66h-9zM127 272h9v66h-9z", Color(0xFFC23B4E))
            fill("M0 346q100-26 200-6t190-10v40H0z", hills); drawRect(hills, Offset(0f, 369.5f), Size(390f, (far / u - rise - 369).coerceAtLeast(0f))) } }
        Box(Modifier.matchParentSize().graphicsLayer { transformOrigin = TransformOrigin(400f / 390, (40 + up) / PAGE); rotationZ = 1.6f * sin(live.turning.secs * .8f) }) { Canvas(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).size(u * 430, u * (PAGE + 60)).asPicture()) { paged(430f) { withTransform({ translate(0f, up) }) {
            val bark = Color(0xFF4A2433); line("M400 40Q300 60 236 118T96 142", bark, 13f); line("M290 82q-30-34-70-42M236 118q-10 50-54 72M330 60q-8 60 20 100", bark, 7f); line("M150 136q-30-20-52-54", bark, 5f)
            for ((at, z) in Blossoms) withTransform({ translate(at.first, at.second); scale(z / 40f, z / 40f, Offset.Zero) }) { for (k in 0..4) rotate(k * 72f, Offset.Zero) { fill("M0 0C-11-6-9-18-3-18L0-15 3-18C9-18 11-6 0 0z", Color(0xFFFFC2D4)) }; drawCircle(Color(0xFFD8456F), 3.5f, Offset.Zero) }
        } } } }
        Page { val t = live.turning.secs; for (i in 0 until 24) { val way = frac(seeded(i, 41) + t * (.045f + .05f * seeded(i, 42))); val x = (430 * seeded(i, 43) - way * 150 + 18 * sin(t * 1.3f + i)).mod(420f) - 15; val y = -14 + way * (390 + rise)
            rotate((t * 70 + i * 50) % 360f, Offset(x, y)) { drawOval(Color(0xFFF0809F).copy(alpha = ((1 - way) * 5).coerceIn(0f, 1f)), Offset(x - 8, y - 4), Size(16f, 8f)) } } }
    } }
}

// Manga page

private val MangaInk = Color(0xFF141217)
private val First = androidx.compose.foundation.shape.GenericShape { size, _ -> val k = size.width / 390; moveTo(26 * k, 30 * k); lineTo(364 * k, 30 * k); lineTo(364 * k, 168 * k); lineTo(26 * k, 196 * k); close() }
private val Second = androidx.compose.foundation.shape.GenericShape { size, _ -> val k = size.width / 390; moveTo(26 * k, 208 * k); lineTo(240 * k, 190 * k); lineTo(240 * k, 348 * k); lineTo(26 * k, 348 * k); close() }
private val Eye = listOf("M10 26Q44 2 82 24L76 48Q48 60 20 50z", "M4 30Q14 6 48 6t38 20", "M4 30l-3 9M12 18L3 17M22 52q26 9 50-1")

/** A page of a manga, in black and white: the cover among lines of speed, a face that listens, and the line sung in a balloon. */
@Composable
internal fun MangaScene(s: Song, w: Dp, h: Dp, live: LookLive, said: LookSaid?, still: Boolean) = Stage(w, h, 23f, 27f, 367f, 352f) { u ->
    Box(Modifier.matchParentSize().clip(First).background(Color.White)) {
        // Drawn anew nine times a second, as by hand.
        val step by remember(live) { derivedStateOf { floor(live.turning.secs * 9).toInt() } }
        Page { rotate(seeded(step, 51) * 7, Offset(195f, 100f)) { scale(1.35f, 1.35f, Offset(195f, 100f)) { fill("M195 100L0 0h22zM195 100L50 0h12zM195 100L98 0h20zM195 100L160 0h8zM195 100L210 0h18zM195 100L268 0h10zM195 100L320 0h24zM195 100L390 10v16zM195 100L390 56v8zM195 100L390 94v18zM195 100L390 140v8zM195 100L390 176v24zM195 100L320 220h-18zM195 100L250 220h-10zM195 100L196 220h-20zM195 100L130 220h-10zM195 100L76 220H50zM195 100L0 190v-14zM195 100L0 150v-8zM195 100L0 116V98zM195 100L0 66v-8zM195 100L0 40V28z", MangaInk) } }; drawCircle(Color.White, 82f, Offset(195f, 106f)) }
        Box(Modifier.offset(u * 138, u * 46).size(u * 114).graphicsLayer { rotationZ = -4f; translationX = 2.5f * sin(live.turning.secs * 31) * live.turning.beat * u.toPx(); translationY = -3 * live.turning.beat * u.toPx() }.asPicture()) {
            Box(Modifier.grey()) { Cover(s, u * 114, u * 114, 0.dp) }; Box(Modifier.fillMaxSize().dotted(Color(0x80141217), u * 5, u * 2.2f, 45f).border(u * 4, MangaInk)) }
    }
    Box(Modifier.matchParentSize().clip(Second).background(Color.White)) {
        Box(Modifier.offset(u * 20, u * 300).size(u * 230, u * 60).asPicture().dotted(Color(0x73141217), u * 6, u * 3, 45f))
        Page {
            // They blink now and then, and are half closed while nothing plays.
            val t = live.turning.secs; val m = (t + 1f).mod(3.4f); val open = if (live.turning.speed < .4f) .42f else if (m < .18f) maxOf(.08f, abs(m - .09f) / .09f) else 1f
            fun eye() { fill(Eye[0], Color.White); drawOval(MangaInk, Offset(27f, 9f), Size(40f, 48f)); drawOval(Color(0xFF8F8A96), Offset(33f, 30f), Size(28f, 24f)); drawOval(MangaInk, Offset(39f, 23f), Size(16f, 22f)); drawCircle(Color.White, 7f, Offset(39f, 22f)); drawCircle(Color.White, 4f, Offset(55f, 45f)); line(Eye[1], MangaInk, 8f); line(Eye[2], MangaInk, 3f) }
            withTransform({ translate(0f, 276f); scale(1f, open, Offset.Zero); translate(0f, -276f) }) { withTransform({ translate(41f, 244f); scale(.95f, .95f, Offset.Zero) }) { eye() }; withTransform({ translate(233f, 240f); scale(-.95f, .95f, Offset.Zero) }) { eye() } }
            fill("M20 180h230v44l-30 30-8-32-34 34-10-34-26 40-12-38-34 34-6-30-34 34-14-24-22 20z", MangaInk); line("M40 212l40-6M150 200l44-4", Color.White, 5f); line("M132 316l-4 8h8M116 336q16 6 30 0", MangaInk, 3f); line("M58 318l-8 12M70 318l-8 12M206 314l-8 12M218 314l-8 12", MangaInk, 2f)
        }
    }
    Drawn { line("M26 30h338v138L26 196z", MangaInk, 4f); line("M26 208l214-18v158H26z", MangaInk, 4f); fill("M252 189l112-9v168H252z", MangaInk); line("M252 189l112-9v168H252z", MangaInk, 4f) }
    val come = rememberComing(said?.at to s.key, still, 340)
    Box(Modifier.matchParentSize().graphicsLayer { transformOrigin = TransformOrigin(308f / 390, 266f / PAGE); val k = .3f + .7f * popped(come.value); scaleX = k; scaleY = k }) {
        Drawn { fill("M308 192c38 0 50 32 50 74s-12 78-50 78-50-36-50-78 12-74 50-74z", Color.White) }
        Box(Modifier.offset(u * 265, u * 212).size(u * 86, u * 110), Alignment.Center) { Fit(AnnotatedString(said?.now(s) ?: s.title), TextStyle(MangaInk, fontFamily = hand(), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center), u * 86, u * 110, u * 21, u * 9, 1.12f, Modifier.fillMaxWidth()) }
    }
}

// Disc

private val Shine = arrayOf(0f to Color(0xFFF4F5F8), .075f to Color(0xFFB9D9EE), .15f to Color(0xFFCDBBE8), .225f to Color(0xFFF0C4D6), .3f to Color(0xFFF7E6B8), .375f to Color(0xFFC5ECD2), .45f to Color(0xFFF4F5F8), .52f to Color(0xFFC3C8D2), .6f to Color(0xFFB9D9EE), .7f to Color(0xFFE3C0E6), .8f to Color(0xFFF7DCBC), .9f to Color(0xFFCDEEDB), 1f to Color(0xFFF4F5F8))

/** A shining disc half out of its case: it comes out and spins as the song plays, and goes back in as it is paused. */
@Composable
internal fun DiscScene(s: Song, w: Dp, h: Dp, live: LookLive) = Stage(w, h, 24f, 56f, 372f, 318f) { u ->
    Box(Modifier.offset(u * 150, u * 74).size(u * 214).graphicsLayer { translationX = -104 * (1 - eased(live.turning.speed)) * u.toPx() }) {
        Canvas(Modifier.fillMaxSize()) { drawCircle(Brush.radialGradient(.8f to Color(0x591E2230), 1f to Color.Transparent, center = center + Offset(0f, size.height * .05f), radius = size.width * .56f), size.width * .56f, center + Offset(0f, size.height * .05f)) }
        Canvas(Modifier.fillMaxSize().graphicsLayer { rotationZ = live.turning.secs * 260 % 360 }.asPicture()) { val k = size.width / 214
            drawCircle(Brush.sweepGradient(*Shine)); drawCircle(Color.White.copy(alpha = .5f), 106 * k, style = Stroke(1.5f * k)); drawCircle(Color(0xFFEEF0F4), 34 * k); drawCircle(Color(0xFFAAB0BD), 17 * k); drawCircle(Color(0xFFD9DDE6), 15 * k) }
    }
    Drawn { drawRoundRect(Color(0x2E1E2230), Offset(35f, 71f), Size(238f, 238f), CornerRadius(6f)); drawRoundRect(Color(0xFF23262F), Offset(30f, 62f), Size(238f, 238f), CornerRadius(6f)); line("M36 68v226M42 68v226", Color(0xFF4A4F5E), 2f) }
    Box(Modifier.offset(u * 50, u * 68)) { Cover(s, u * 213, u * 226, 0.dp) }
    Drawn { fill("M50 68h112L50 226z", Color.White.copy(alpha = .16f)) }
}
private fun eased(x: Float) = x * x * (3 - 2 * x)

// Hi-fi

/** An old amplifier: its needles go with how loud the song is, left and right, where the player hears it ([RecordTurn.level]). */
@Composable
internal fun HifiScene(s: Song, w: Dp, h: Dp, live: LookLive) = Stage(w, h, 20f, 48f, 370f, 346f) { u ->
    val dark = Color(0xFF2A2520); val red = Color(0xFFC4392B)
    Drawn {
        drawRoundRect(Color(0x801B110B), Offset(22f, 60f), Size(346f, 284f), CornerRadius(12f)); drawRoundRect(Color(0xFFCFCAC0), Offset(22f, 52f), Size(346f, 284f), CornerRadius(12f)); line("M22 206h346", Color(0xFFA9A396), 2f)
        for (x in listOf(0f, 162f)) withTransform({ translate(x, 0f) }) {
            drawRoundRect(dark, Offset(40f, 72f), Size(148f, 112f), CornerRadius(8f)); drawRoundRect(Color(0xFFF8DD9C), Offset(46f, 78f), Size(136f, 100f), CornerRadius(4f))
            line("M62 128Q114 88 166 128", dark, 2f); line("M138 110Q154 117 166 128", red, 5f); line("M62 128l-4-7M88 113l-3-8M114 108v-8M140 113l3-8M166 128l4-7", dark, 2f) }
        for ((x, to) in listOf(92f to "M92 268L74 246", 298f to "M298 268L314 245")) { drawCircle(Color(0xFF8F897D), 36f, Offset(x, 270f)); drawCircle(Color(0xFFEEEAE2), 31f, Offset(x, 268f)); line(to, dark, 4f) }
        drawRoundRect(dark, Offset(144f, 219f), Size(102f, 102f), CornerRadius(4f))
    }
    Page { val t = live.turning; for ((i, x) in listOf(114f, 276f).withIndex()) { rotate(-48 + 84 * ((t.level(i + 1) + if (t.heard) 0f else .17f * t.beat) * t.speed).coerceIn(0f, 1.05f), Offset(x, 176f)) { drawLine(Color(0xFF1B1613), Offset(x, 176f), Offset(x, 102f), 2.5f, StrokeCap.Round) }
        drawArc(dark, 180f, 180f, true, Offset(x - 16, 162f), Size(32f, 32f)) } }
    Box(Modifier.offset(u * 147, u * 222)) { Cover(s, u * 96, u * 96, 0.dp) }
}

// Café board

/** The queue chalked up as the day's menu, the song that plays ringed; another is pressed to play it. */
@Composable
internal fun CafeScene(s: Song, w: Dp, h: Dp, live: LookLive, said: LookSaid?, still: Boolean) = Stage(w, h, 14f, 34f, 376f, 350f) { u ->
    val chalk = Color(0xFFF5F1E8); val yellow = Color(0xFFF3C37A); val green = Color(0xFFA9E0CF); val player = LocalStore.current.music.player; val next = said?.next.orEmpty().take(3)
    val hand = TextStyle(chalk, (u * 21).txt(), FontWeight.Bold, fontFamily = hand(), lineHeight = (u * 27).txt(), textDirection = TextDirection.Content)
    val ring = remember { Path().apply { addPath(p("M188 168c90-8 184-2 182 20s-90 24-186 23S18 208 20 188s90-19 176-19")) } }; val long = remember(ring) { PathMeasure().apply { setPath(ring, false) }.length }; val come = rememberComing(s.key, still, 1100)
    Drawn { drawRect(chalk, Offset(40f, 44f), Size(84f, 84f), style = Stroke(2.5f)); line("M26 152q170-7 338 0", chalk.copy(alpha = .6f), 2.5f) }
    Box(Modifier.offset(u * 44, u * 48)) { Cover(s, u * 76, u * 76, 0.dp) }
    Column(Modifier.offset(u * 146, u * 44).size(u * 212, u * 84), Arrangement.Center) {
        Fit(AnnotatedString(if (next.isEmpty() && said != null) tr("Now playing") else tr("Up next")), hand, u * 212, u * 42, u * 30, u * 12, 1.25f)
        if (said != null && next.isNotEmpty()) { val rest by remember(player) { derivedStateOf { player.queue.songs.drop(player.queue.at + 1) } }
            Fit(AnnotatedString(remember(rest, Lang.code) { listOfNotNull(counted(rest.size, "song"), lasting(rest)).joinToString(" · ") }), hand.copy(green), u * 212, u * 30, u * 18, u * 9, 1.25f) }
    }
    Canvas(Modifier.fillMaxSize()) { paged { drawPath(ring, yellow.copy(alpha = .45f + .55f * live.turning.speed), style = Stroke(2.5f, cap = StrokeCap.Round, pathEffect = if (come.value >= 1f) null else PathEffect.dashPathEffect(floatArrayOf((long * come.value).coerceAtLeast(.01f), long * 2)))) } }
    @Composable fun words(t: String, c: Color, most: Dp) = androidx.compose.foundation.text.BasicText(t, Modifier.widthIn(max = most), hand.copy(c), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    Row(Modifier.offset(u * 38, u * 168).size(u * 314, u * 42), Arrangement.spacedBy(u * 8), Alignment.CenterVertically) {
        words(s.title, yellow, u * 190)
        Canvas(Modifier.size(u * 40, u * 24)) { val k = size.width / 40; for (i in 0..3) { val x = (4 + 11 * i) * k; drawLine(green, Offset(x, 22 * k), Offset(x, (19 - (if (live.turning.speed > 0) 15 * live.turning.level(3 + i % 3, i) * live.turning.speed + 3 * live.turning.beat else 0f)) * k), 5 * k, StrokeCap.Round) } }
        Spacer(Modifier.weight(1f))
        if (s.ms > 0) { val left by remember(live, s.ms) { derivedStateOf { ((1 - live.part()) * s.ms / 1000).toLong() } }; words("-" + length(left * 1000), yellow, u * 80) }
    }
    // At a glance, where no queue is told of: lines alone.
    for (i in 0..2) { val n = next.getOrNull(i); if (n == null && said != null) break
        Row(Modifier.offset(u * 28, u * (218 + 44 * i)).then(if (n == null) Modifier else Modifier.pressable(u * 8) { player.playAt(player.queue.at + 1 + i) }).size(u * 334, u * 42).padding(horizontal = u * 10), Arrangement.spacedBy(u * 8), Alignment.CenterVertically) {
            if (n != null) words(n.title, chalk, u * 236)
            Canvas(Modifier.weight(1f).height(u * 4)) { val k = u.toPx(); drawLine(chalk.copy(alpha = .5f), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2 * k, StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(.1f * k, 9 * k))) }
            if (n != null && n.ms > 0) words(length(n.ms), chalk, u * 80)
        } }
}

// Paper layers

private val Holes = listOf("M195 72c60-14 112 26 104 82s-20 104-92 106-122-30-116-92 50-84 104-96z", "M190 50c76-18 142 30 134 102s-30 134-118 134S58 246 66 166 122 66 190 50z",
    "M196 28c92-16 164 42 154 126s-42 158-146 156S30 260 40 164 112 42 196 28z", "M190 6c110-14 196 54 184 150s-56 180-172 178S4 276 16 164 90 20 190 6z")
private val Sheets by lazy { Holes.map { Path().apply { addRect(Rect(-60f, -60f, 450f, 420f)); addPath(p(it)); fillType = PathFillType.EvenOdd } } }

/** Sheets of cut paper, one behind the other, the cover at the bottom: they shift as the song plays, and as the phone is tilted. */
@Composable
internal fun PaperScene(s: Song, w: Dp, h: Dp, paint: LookPaint, live: LookLive, still: Boolean) = Stage(w, h, 4f, 0f, 386f, 342f) { u ->
    val tilt = if (still) Offset.Zero else rememberTilt().value
    fun way(i: Int): Offset { val t = live.turning.secs; return Offset((3 + i * 3.2f) * sin(t * .7f) + tilt.x * (5 + i * 7), (2 + i * 2.4f) * sin(t * .55f) + tilt.y * (4 + i * 5)) }
    Box(Modifier.offset(u * 4).size(u * 382, u * 342).clipToBounds()) { Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).offset(-u * 4).size(u * 390, u * PAGE)) {
        Box(Modifier.offset(u * 58, u * 34).graphicsLayer { val o = way(0); val k = 1 + .03f * live.turning.beat; translationX = -.7f * o.x * u.toPx(); translationY = -.7f * o.y * u.toPx(); scaleX = k; scaleY = k }) { Cover(s, u * 268, u * 268, 0.dp) }
        val colours = listOf(paint.second, lerp(paint.second, paint.third, .5f), paint.third, paint.top)
        for (i in 0..3) Canvas(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).offset(-u * 30, -u * 30).size(u * 450).graphicsLayer { val o = way(i); translationX = o.x * u.toPx(); translationY = o.y * u.toPx() }.asPicture()) { paged(450f) { withTransform({ translate(30f, 30f) }) {
            // What the sheet throws on those under it.
            clipPath(p(Holes[i])) { withTransform({ translate(0f, 5f) }) { for ((z, a) in listOf(30f to .07f, 21f to .09f, 13f to .11f, 7f to .13f)) drawPath(p(Holes[i]), Color(0xFF1A0D26).copy(alpha = a), style = Stroke(z)) } }
            drawPath(Sheets[i], colours[i]) } } }
    } }
}
/** How a phone is tilted from how it is mostly held, -1 to 1 each way; still where there is no sensor, and while the app is out of sight. */
@Composable
private fun rememberTilt(): State<Offset> {
    val platform = LocalStore.current.platform; val at = remember { mutableStateOf(Offset.Zero) }
    val life by androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState(); val seen = life.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
    DisposableEffect(seen) {
        var rest: Offset? = null
        if (seen) platform.tilt { x, y -> val now = Offset(x, y); val r = rest ?: now; rest = r + (now - r) * .01f; at.value += ((now - r) - at.value) * .2f }
        onDispose { if (seen) platform.tilt(null) }
    }
    return at
}

// Neon

/** The song's name as a lit sign: it comes on with a few flickers as a song starts (never more than three a second), and is dark while paused. */
@Composable
internal fun NeonScene(s: Song, w: Dp, h: Dp, live: LookLive, still: Boolean) = Stage(w, h, 54f, 46f, 336f, 326f) { u ->
    val on by remember(live) { derivedStateOf { live.turning.speed > .05f } }; val come = rememberComing(s.key to on, still || !on, 1500)
    // Two flickers, then it stays: the ring a little after the name.
    fun lit(late: Float): Float { val t = come.value * 1.5f - late; return (if (!on) 0f else if (t < .1f) 0f else if (t < .25f) .7f else if (t < .55f) .12f else if (t < .75f) .9f else if (t < 1f) .3f else 1f) * (.93f + .07f * live.turning.beat) }
    fun DrawScope.tube(c: Color, z: Float, draw: DrawScope.(Color, Float) -> Unit) { for ((by, a) in listOf(26f to .07f, 18f to .1f, 11f to .16f, 5f to .3f)) draw(c.copy(alpha = a), z + by); draw(c, z); draw(Color.White.copy(alpha = .55f), z * .3f) }
    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = .14f + .86f * lit(.3f) }.asPicture()) { paged { tube(Color(0xFFFFAB5E), 5f) { c, z -> for ((from, by) in listOf(0f to 250f, 273f to 67f)) drawArc(c, from, by, false, Offset(67f, 58f), Size(256f, 256f), style = Stroke(z, cap = StrokeCap.Round)) } } }
    Canvas(Modifier.offset(u * 110, u * 242).size(u * 170, u * 60).graphicsLayer { alpha = .14f + .86f * lit(.3f) }) { paged(170f) { withTransform({ translate(-110f, -242f) }) { val wave = Path(); var x = 132f; while (x <= 258f) { val y = 272 + 7 * sin(x / 10 + live.turning.secs * 3); if (x == 132f) wave.moveTo(x, y) else wave.lineTo(x, y); x += 3 }; tube(Color(0xFF6FE3FF), 4f) { c, z -> drawPath(wave, c, style = Stroke(z, cap = StrokeCap.Round, join = StrokeJoin.Round)) } } } }
    val pink = Color(0xFFFF8FC2); val name = TextStyle(pink, fontFamily = FontFamily(Font(Res.font.sign_400, FontWeight.Normal)), textAlign = TextAlign.Center)
    // Kept as a picture, with room for its glow: blurred anew each frame it was too slow for a phone.
    Box(Modifier.offset(u * 54, u * 60).size(u * 282, u * 230).graphicsLayer { rotationZ = -5f; alpha = .14f + .86f * lit(0f) }.asPicture().padding(u * 30), Alignment.Center) { val glow = with(LocalDensity.current) { (u * 16).toPx() }
        for (z in listOf(glow, glow * .45f)) Fit(AnnotatedString(s.title), name.copy(shadow = Shadow(Color(0xFFFF4F9E), Offset.Zero, z)), u * 214, u * 166, u * 56, u * 17, 1.3f, Modifier.fillMaxWidth()) }
}
/** A wall of bricks, [wide] each. */
internal fun DrawScope.bricks(wide: Float) { val high = wide * .3f; val gap = maxOf(1f, wide * .035f); var y = 0f; var odd = false; while (y < size.height) { var x = if (odd) -wide / 2 else 0f; while (x < size.width) { drawRect(Color.White.copy(alpha = .045f), Offset(x + gap / 2, y + gap / 2), Size(wide - gap, high - gap)); x += wide }; y += high; odd = !odd } }

// City lights

/** A city at dusk: its houses rise and fall with the music, the low notes at the left, and the cover is on the billboard. [far]: how far down its ground goes on. */
@Composable
internal fun CityScene(s: Song, w: Dp, h: Dp, live: LookLive, ground: Color, far: Dp = h) {
    val u = w / 390; val rise = h / u - 372; val up = maxOf(0f, rise) * .5f; val house = Color(0xFF1D1630); val lit = Color(0xFFFFD58A); val unlit = Color(0xFF4D3A63)
    fun DrawScope.windows(x: Float, y: Float, across: Int, down: Int, half: Boolean) { for (j in 0 until down) for (i in 0 until across) drawRect(if (half && j % 2 == 1) unlit else lit, Offset(x + i * 13 + 4, y + j * 16 + 5), Size(5f, 7f)) }
    Box(Modifier.size(w, far).clipToBounds()) { Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).offset(0.dp, u * rise).size(u * 390, u * PAGE)) {
        Page { drawRect(Brush.verticalGradient(0f to Color(0xFF1A1636), .6f to Color(0xFF5B3466), 1f to Color(0xFFD27A63), startY = -rise, endY = 372f), Offset(0f, -rise), Size(390f, 372 + rise))
            for (i in 0 until 22) drawCircle(Color.White.copy(alpha = .2f + .5f * seeded(i, 61)), .8f + seeded(i, 62), Offset(390 * seeded(i, 63), -rise + (150 + rise) * seeded(i, 64)))
            withTransform({ translate(0f, -up * .6f) }) { fill("M0 210h48v365H0zM60 170h40v405H60zM150 230h50v345h-50zM232 200h40v375h-40zM318 240h72v335h-72z", Color(0xFF4B2F5C)) } }
        for ((i, x) in listOf(0f, 40f, 80f, 120f, 160f, 352f).withIndex()) Canvas(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).offset(u * x).size(u * 38, u * (420 + up)).graphicsLayer { val t = live.turning; val v = ((t.level(if (i < 2) 3 else if (i < 4) 4 else 5, i) * (1 - i * .07f) + .2f * t.beat) * t.speed).coerceIn(0f, 1.1f); translationY = (340 - (215 + up) * v) * u.toPx() }.asPicture()) { paged(38f) { drawRect(house); windows(0f, 10f, 3, ((size.height / size.width * 38 - 10) / 16).toInt(), i % 2 == 1) } }
        Box(Modifier.offset(u * 200, u * (44 - up)).graphicsLayer { translationY = (10 - 10 * live.turning.speed - 4 * live.turning.beat) * u.toPx() }) {
            Canvas(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).size(u * 150, u * (400 + up)).asPicture()) { paged(150f) { line("M25 166v-24M125 166v-24", house, 6f); drawRect(house, Offset(0f, 162f), Size(150f, 300 + up)); windows(8f, 180f, 10, ((220 + up) / 16).toInt(), false) } }
            Box(Modifier.offset(u * 2).size(u * 146).background(Color(0xFFF7E9CF), RoundedCornerShape(u * 4)).padding(u * 6)) { Cover(s, u * 134, u * 134, 0.dp) }
        }
        Page { drawRect(ground, Offset(0f, 371.5f), Size(390f, (far / u - rise - 371).coerceAtLeast(0f))) }
    } }
}

// Headphones

/** Someone listening along, before the cover: they sway with the song, and look up when it is paused. [ground]: what it goes out into at its foot; [over]: what is left free at the top, for buttons there. */
@Composable
internal fun HeadphonesScene(s: Song, w: Dp, h: Dp, live: LookLive, ground: Color, over: Dp = 0.dp) {
    val u = w / 390; val rise = h / u - 378; val big = minOf((1 + rise / 520).coerceIn(.9f, 1.3f), (h - over) / (u * 348)).coerceAtLeast(.5f); val down = Offset(195f, 378f)
    Box(Modifier.size(w, h).clipToBounds()) {
        Cover(s, w, h, 0.dp)
        Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).offset(0.dp, u * rise).size(u * 390, u * PAGE)) {
            Page { withTransform({ translate(20 * sin(live.turning.secs * .4f), (live.turning.secs * 14).mod(60f) - 30) }) { for (k in -2 * (rise / 60).toInt()..4) fill("M-30 ${90 + k * 60}l450-69v${if (k % 2 == 0) 16 else 8}l-450 69z", Color.White.copy(alpha = .07f)) } }
            Page { drawRect(Brush.verticalGradient(0f to ground.copy(alpha = .55f), 1f to Color.Transparent, startY = -rise, endY = -rise + 120), Offset(0f, -rise), Size(390f, 120f)) }
            // Head and shoulders, as large as there is room over what is written.
            Box(Modifier.matchParentSize().graphicsLayer { transformOrigin = TransformOrigin(.5f, 378f / PAGE); scaleX = big; scaleY = big }) {
                fun androidx.compose.ui.graphics.GraphicsLayerScope.sway() { transformOrigin = TransformOrigin(.5f, 285f / PAGE); val t = live.turning; rotationZ = 5 * sin(t.secs * 1.6f * PI.toFloat() / 2) * t.speed - 1.5f * t.beat; translationY = (3 * t.beat - 6 * (1 - t.speed)) * u.toPx() }
                Canvas(Modifier.fillMaxSize().graphicsLayer { sway() }.asPicture()) { paged { fill("M114 164Q106 46 195 44q89 2 81 120l10 92q4 34-30 26-20 8-61 6-41 2-61-6-34 8-30-26z", Color(0xFF2B2860)) } }
                Drawn { fill("M176 240h38v56h-38z", Color(0xFFF3BFAE)); fill("M54 460Q62 316 156 284l39 26 39-26q94 32 102 176z", Color(0xFFECE6F7)); line("M156 284q8 40 39 50 31-10 39-50", Color(0xFFB9AED8), 6f); line("M176 330v46M214 330v46", Color(0xFFB9AED8), 4f) }
                Canvas(Modifier.fillMaxSize().graphicsLayer { sway() }.asPicture()) { paged {
                    fill("M138 150q-4 66 26 94 20 18 31 20 11-2 31-20 30-28 26-94-6-60-57-60t-57 60z", Color(0xFFFFE2D3)); fill("M134 178Q122 78 195 72q73 6 61 106-6-20-16-36-2 20-10 32-8-26-20-42 0 26-10 42-10-22-14-44-10 28-22 44-2-14-2-28-14 14-28 32z", Color(0xFF3A3680))
                    line("M146 116q20-11 42-13", Color(0xFF8A86DC), 7f); line("M199 103q24 1 44 11", Color(0xFF8A86DC), 7f)
                    for (x in listOf(158f, 232f)) drawOval(Color(0xFFFF9D9D).copy(alpha = .6f), Offset(x - 12, 212f), Size(24f, 12f)); line("M186 236q9 8 18 0", Color(0xFFB9505C), 3f)
                    line("M124 170Q116 38 195 36t71 134", Color(0xFFF5F1E8), 12f); for (x in listOf(104f, 254f)) drawRoundRect(Color(0xFFE8587C), Offset(x, 152f), Size(32f, 66f), CornerRadius(16f)); for (x in listOf(104f, 275f)) drawRoundRect(Color(0xFFF5F1E8), Offset(x, 166f), Size(11f, 38f), CornerRadius(5f)) } }
                Page(Modifier.graphicsLayer { sway() }) { val c = Color(0xFF2B2350)
                    if (live.turning.speed >= .45f) { line("M152 198q14 12 29 1M209 199q15 11 29-1", c, 4.5f); line("M153 199l-6 1M158 204l-5 4M237 199l6 1M232 204l5 4M156 178q10-6 20-3M214 175q10-3 20 3", c, 2.5f) }
                    else for (x in listOf(167f, 223f)) { withTransform({ translate(x, 0f) }) { fill("M-15 196q15-16 30 0-3 16-15 17-12-1-15-17z", Color.White); drawOval(Color(0xFF5B4BC4), Offset(-9f, 189f), Size(18f, 22f)); drawOval(Color(0xFF1D1740), Offset(-4.5f, 195f), Size(9f, 12f)); drawCircle(Color.White, 3.4f, Offset(-3f, 195f)); line("M-17 197q17-19 34 0M-11 178q11-6 22-1", c, 4f) } } }
            }
            // What is written under it is read on any cover.
            Page { drawRect(Brush.verticalGradient(0f to ground.copy(alpha = 0f), 1f to ground, startY = 296f, endY = 377f), Offset(0f, 296f), Size(390f, 104f)) }
        }
    }
}
