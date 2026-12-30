package com.streamlah

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Scale
import kotlinx.coroutines.delay

/** How far a remote's Left or Right goes along a reader's bar, the [run]th without a rest: held, it goes faster. */
internal fun barStep(step: Int, run: Int) = step * when { run < 8 -> 1; run < 20 -> 2; else -> 5 }

/**
 * Both readers' bar: the chapter's places (its pages, or a scrolled novel's percents) along a line, the one read marked. A tap or a
 * drag goes to one, when it is let go; while it is held, [held] is the one under the finger and a ring stays where it is read.
 * With a remote or a keyboard, Left and Right hold it [step] on or back, OK goes there, and Back (the reader's own, as it sees the
 * key first) or going off the bar lets go of it. [card] says over it what is there, while it is held or a mouse rests on it.
 */
@Composable
internal fun PageBar(at: Int, count: Int, backwards: Boolean, held: MutableState<Int?>, marks: List<Int>, said: String, modifier: Modifier, step: Int = 1, cardWide: Dp = 236.dp, card: (@Composable (Int) -> Unit)? = null, go: (Int) -> Unit) {
    val toGo by rememberUpdatedState(go); val now by rememberUpdatedState(at)
    var over by remember { mutableStateOf<Int?>(null) }
    var focused by remember { mutableStateOf(false) }
    var run by remember { mutableIntStateOf(0) }
    val last = (count - 1).coerceAtLeast(1)
    fun page(x: Float, w: Int): Int {
        val f = (x / w.coerceAtLeast(1)).coerceIn(0f, 1f)
        return ((if (backwards) 1f - f else f) * last + .5f).toInt().coerceIn(0, count - 1)
    }
    /** How far across the bar a place is, 0 to 1. */
    fun across(p: Int) = (p.coerceIn(0, count - 1).toFloat() / last).let { if (backwards) 1f - it else it }
    val fill = Ink.pandan
    Box(modifier.height(32.dp).testTag("page-bar")
        .semantics {
            contentDescription = said
            progressBarRangeInfo = ProgressBarRangeInfo(at.toFloat(), 0f..last.toFloat())
            setProgress { toGo((it + .5f).toInt().coerceIn(0, count - 1)); true }
        }
        .onFocusChanged { if (focused && !it.isFocused) held.value = null; focused = it.isFocused; run = 0 }
        .onKeyEvent { k ->
            val way = when (k.key) { Key.DirectionRight -> 1; Key.DirectionLeft -> -1; else -> 0 } * if (backwards) -1 else 1
            when {
                way != 0 -> {
                    if (k.type == KeyEventType.KeyDown) { held.value = ((held.value ?: now) + way * barStep(step, run)).coerceIn(0, count - 1); run++ } else if (k.type == KeyEventType.KeyUp) run = 0
                    true
                }
                k.isOk -> { if (k.type == KeyEventType.KeyDown) held.value?.let { held.value = null; toGo(it) }; true }
                else -> false
            }
        }
        .focusable()
        .pointerInput(count, backwards) { detectTapGestures { over = null; toGo(page(it.x, size.width)) } }
        .pointerInput(count, backwards) {
            detectHorizontalDragGestures(onDragEnd = { held.value?.let { toGo(it) }; held.value = null }, onDragCancel = { held.value = null }) { c, _ ->
                c.consume(); held.value = page(c.position.x, size.width)
            }
        }
        .pointerInput(count, backwards) {
            // A mouse resting on it.
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent()
                    when (e.type) {
                        PointerEventType.Enter, PointerEventType.Move -> over = e.changes.firstOrNull()?.takeIf { it.type == PointerType.Mouse && !it.pressed }?.let { page(it.position.x, size.width) }
                        PointerEventType.Exit, PointerEventType.Press -> over = null
                    }
                }
            }
        }
        .drawBehind {
            val h = 4.dp.toPx(); val y = (size.height - h) / 2; val r = CornerRadius(h / 2); val w = size.width
            val x = w * across(held.value ?: at)
            drawRoundRect(Color(0x40FFFFFF), Offset(0f, y), Size(w, h), r)
            if (backwards) drawRoundRect(fill, Offset(x, y), Size(w - x, h), r) else drawRoundRect(fill, Offset(0f, y), Size(x, h), r)
            // The chapter's bookmarks, a short line across the bar at each.
            for (m in marks) { val mx = w * across(m); drawRoundRect(Color.White, Offset(mx - 1.5.dp.toPx(), size.height / 2 - 6.dp.toPx()), Size(3.dp.toPx(), 12.dp.toPx()), CornerRadius(1.5.dp.toPx())) }
            // Where it is read, while another is held.
            if (held.value != null && held.value != at) Offset(w * across(at), size.height / 2).let { drawCircle(Color.Black, 4.dp.toPx(), it); drawCircle(Color.White, 4.dp.toPx(), it, style = Stroke(2.dp.toPx())) }
            drawCircle(Color.White, (if (held.value != null) 9 else 7).dp.toPx(), Offset(x, size.height / 2))
            if (focused) Offset(-8.dp.toPx(), 1.dp.toPx()).let { drawRoundRect(fill, it, Size(w - 2 * it.x, size.height - 2 * it.y), CornerRadius(12.dp.toPx()), style = Stroke(2.5.dp.toPx())) }
        }) {
        val shown = held.value ?: over
        if (card != null && shown != null) {
            // Over the bar (and over what is above it), its foot pointing at the place, never past the bar's ends.
            var tip by remember { mutableFloatStateOf(0f) }
            Box(Modifier.layout { m, c ->
                val p = m.measure(c.copy(minWidth = 0, minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity))
                layout(c.maxWidth, 0) {
                    val at = c.maxWidth * across(shown); val x = (at - p.width / 2f).coerceIn(0f, (c.maxWidth - p.width).coerceAtLeast(0).toFloat())
                    tip = at - x
                    p.place(x.toInt(), -p.height - 4.dp.roundToPx())
                }
            }.testTag("page-card").width(cardWide).drawBehind {
                val a = 8.dp.toPx(); val t = tip.coerceIn(20.dp.toPx(), size.width - 20.dp.toPx())
                drawPath(Path().apply { moveTo(t - a, size.height - 1f); lineTo(t, size.height + a * .8f); lineTo(t + a, size.height - 1f); close() }, CARD)
            }.background(CARD, RoundedCornerShape(14.dp)).border(1.dp, Color.White.copy(alpha = .12f), RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 12.dp)) { card(shown) }
        }
    }
}

/** Dark on every paper, as the readers' bars are. */
private val CARD = Color(0xFF1E2027)

/** A place in a novel's chapter: the passage, and the character in it. */
internal data class NovelPlace(val at: Int, val char: Int) : Comparable<NovelPlace> {
    override fun compareTo(other: NovelPlace) = compareValuesBy(this, other, { it.at }, { it.char })
}

/** The words from [from] on, over as many paragraphs as fill the bar's card. Begun inside a paragraph, it says so and starts with a whole word. */
internal fun wordsAt(all: List<Passage>, from: NovelPlace, most: Int = 170): String {
    val out = StringBuilder()
    for (i in from.at until all.size) {
        val x = all[i] as? Passage.Text ?: if (out.isEmpty()) return "" else break
        var s = x.text
        if (i == from.at && from.char > 0) {
            val c = from.char.coerceAtMost(s.length)
            // To the next word, where the words are apart (Chinese and Japanese's aren't).
            val next = if (c < s.length && !s[c - 1].isWhitespace()) (c until minOf(s.length, c + 24)).firstOrNull { s[it].isWhitespace() } ?: c else c
            s = s.substring(next).trim(); if (s.isNotEmpty()) s = "…$s"
        }
        s = s.replace(Regex("\\s+"), " ").trim()
        if (s.isEmpty()) continue
        if (out.isNotEmpty()) out.append(' ')
        out.append(s)
        if (out.length >= most) break
    }
    return if (out.length > most) out.take(most).trimEnd().toString() + "…" else out.toString()
}

/** Where [part] of the way through a scrolled chapter is: the measure Keep watching and "% read" go by. */
internal fun placeAt(all: List<Passage>, part: Float): NovelPlace {
    if (all.isEmpty()) return NovelPlace(0, 0)
    val x = part.coerceIn(0f, 1f) * all.size; val i = x.toInt().coerceIn(0, all.lastIndex)
    return NovelPlace(i, ((all[i] as? Passage.Text)?.text?.length ?: 0).let { ((x - i).coerceIn(0f, 1f) * it + .01f).toInt() })
}

/** The first sentence that begins at [from] or after it, to read aloud from: its passage and which of its sentences. */
internal fun sentenceFrom(all: List<Passage>, from: NovelPlace): Pair<Int, Int> {
    val x = all.getOrNull(from.at) as? Passage.Text ?: return from.at to 0
    val k = sentences(x.text).indexOfFirst { it.first >= from.char }
    return if (k >= 0) from.at to k else if (from.at < all.lastIndex) from.at + 1 to 0 else from.at to 0
}

/** What the card over a novel's bar says: which page (or how far), and its first words, or its picture. */
@Composable
internal fun PlaceCard(said: String, all: List<Passage>, from: NovelPlace?, letters: FontFamily?) {
    val type = LocalType.current
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Txt(said, type.label.copy(color = Ink.pandan), maxLines = 1)
        if (from == null) return@Column
        val picture = all.getOrNull(from.at) as? Passage.Picture
        if (picture != null) AsyncImage(picture.url, null, Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
        else wordsAt(all, from).takeIf { it.isNotEmpty() }?.let {
            BasicText(it, Modifier.fillMaxWidth(), TextStyle(color = Color(0xFFF5F1E8), fontSize = 14.sp, lineHeight = 21.sp, fontFamily = letters, textDirection = TextDirection.Content), maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * What the card over a manga's bar shows: which page, and its picture, small (Lims, Discord). One not here yet is asked for once the
 * bar has rested on it a moment, not each page passed on the way; its room is kept meanwhile. A webtoon's long slice shows its
 * top, where going to it begins, only that much of it read.
 */
@Composable
internal fun PageCard(page: Int, count: Int, file: String?, failed: Boolean, filter: ColorFilter?, want: () -> Unit) {
    val type = LocalType.current; val context = LocalPlatformContext.current; val density = LocalDensity.current
    val asked by rememberUpdatedState(want)
    LaunchedEffect(page) { delay(150); asked() }
    // As high as a page is, but never past the top of a phone on its side.
    val high = minOf(188.dp, with(density) { LocalWindowInfo.current.containerSize.height.toDp() } * .4f)
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(high), Alignment.Center) {
            val w = with(density) { maxWidth.roundToPx() }; val h = with(density) { high.roundToPx() }
            if (file.isNullOrEmpty()) { if (failed) Txt(tr("This page could not be loaded"), type.small.copy(color = Color.White.copy(alpha = .7f)), maxLines = 4) else Busy() }
            else key(file) {
                // Null while it is being found out; a long slice's top, or none where the picture is shown whole.
                val top by produceState<Pair<Boolean, ImageBitmap?>?>(null, file) {
                    val d = runCatching { pageDims(file) }.getOrNull()
                    val long = d != null && d.first > 0 && d.second > d.first * 2
                    value = long to if (long) runCatching { pagePiece(file, 0, (d!!.first.toLong() * h / w).toInt().coerceIn(1, d.second), w) }.getOrNull() else null
                }
                val said = Modifier.testTag("page-card-picture").clip(RoundedCornerShape(6.dp))
                top?.let { (long, piece) ->
                    if (piece != null) Image(piece, null, said.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, colorFilter = filter)
                    else {
                        val request = remember(file, w, h) { ImageRequest.Builder(context).data("file://$file").size(w, h).scale(if (long) Scale.FILL else Scale.FIT).software().moving().build() }
                        AsyncImage(request, null, if (long) said.fillMaxSize() else said, contentScale = if (long) ContentScale.Crop else ContentScale.Fit, alignment = if (long) Alignment.TopCenter else Alignment.Center, colorFilter = filter)
                    }
                }
            }
        }
        Txt("${page + 1} / $count", type.label.copy(color = Ink.pandan), maxLines = 1)
    }
}
