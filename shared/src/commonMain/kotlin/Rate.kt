package com.streamlah

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.sign

/*
 * Rate what you watched (boards rate-watched-phone and rate-watched-wide, A): the titles a profile finished and never rated, one at a
 * time, each liked, not liked or skipped, for For you to learn its taste. A phone swipes them, or presses; a remote's light stays on
 * the button last pressed. Each answer is kept at once. Home's card leads here, and a line of Settings.
 */

/** Home's card comes from so many titles on, and the page asks of so many at a time. */
internal const val RATE_FROM = 5
internal const val RATE_AT_ONCE = 50

/** What waits to be rated ([toRate]), worked out away from the screen's thread as what it is made of changes. */
@Composable
fun rememberToRate(): List<ToRate> {
    val store = LocalStore.current; val s = store.saved
    val got by produceState(emptyList<ToRate>(), store.space, store.forYouOn, s.profile, s.done, s.taste, store.trackers.lists.all) { value = withContext(Dispatchers.Default) { store.toRate() } }
    return got
}

/** Under Home's For you: how many titles wait, and the way to them; its cross closes it for good. */
@Composable
fun RateCard(all: List<ToRate>, nav: Nav, modifier: Modifier = Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    Row(modifier.widthIn(max = 520.dp).fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Row(Modifier.weight(1f).pressable(20.dp) { nav.push(Screen.Rate()) }.background(Ink.raised, RoundedCornerShape(20.dp)).padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Box(Modifier.size(68.dp, 54.dp)) { all.take(3).withIndex().reversed().forEach { (i, x) -> Poster(x.title, 36.dp, 54.dp, Modifier.offset(x = 16.dp * i), radius = 8.dp) } }
            Column(Modifier.weight(1f)) {
                Txt(tr("Rate what you watched"), type.label, maxLines = 2)
                Txt(counted(all.size, "title") + "  ·  " + tr("For you learns your taste"), type.small, Modifier.padding(top = 2.dp), 3)
            }
        }
        Box(Modifier.semantics { contentDescription = tr("Close") }.pressable(20.dp) { store.closeRateCard() }.size(40.dp), Alignment.Center) { Icon(Icons.close, 16.dp, Ink.mute) }
    }
}

@Composable
fun RateScreen(r: Screen.Rate, nav: Nav) {
    val store = LocalStore.current; val scope = rememberCoroutineScope()
    val like = remember { FocusRequester() }
    suspend fun begin() {
        val all = withContext(Dispatchers.Default) { store.toRate() }
        r.before = store.forYou.of(false).all.take(60) + store.forYou.of(true).all.take(60)
        r.said = emptyList(); r.at = 0; r.titles = all.take(RATE_AT_ONCE); r.ended = false
    }
    LaunchedEffect(r) { if (r.titles == null) begin() }
    val titles = r.titles
    val now = titles?.getOrNull(r.at)
    fun answer(on: Boolean?) {
        val x = r.titles?.getOrNull(r.at) ?: return
        store.rate(x.title, on); r.said += x.title to on
        if (r.at + 1 >= r.titles!!.size) r.ended = true else r.at++
    }
    // The last one back, as it was: not said.
    fun undo() { val (t, _) = r.said.lastOrNull() ?: return; store.setTaste(t, null); r.said = r.said.dropLast(1); r.at = (r.at - 1).coerceAtLeast(0) }
    if (store.platform.keys) LaunchedEffect(now != null, r.ended) { if (now != null && !r.ended) like.take() }
    Box(Modifier.fillMaxSize().ground().ambient(rememberAmbient(now?.title, LocalWide.current, now?.title?.poster)).clearOfTop()) {
        if (titles == null) return@Box
        if (r.ended || now == null) RateEnd(r, nav) { scope.launch { begin() } }
        else Asked(titles, r, like, { if (r.said.isEmpty()) nav.pop() else r.ended = true }, ::undo, ::answer)
    }
}

/** One title asked of: its poster, what it is, and the three answers; beside each other on a wide window. */
@Composable
private fun Asked(titles: List<ToRate>, r: Screen.Rate, like: FocusRequester, done: () -> Unit, undo: () -> Unit, answer: (Boolean?) -> Unit) {
    val type = LocalType.current; val x = titles[r.at]
    val head: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Txt(tr("{1} of {2}", r.at + 1, titles.size), type.small, Modifier.weight(1f))
            Button(tr("Undo"), enabled = r.said.isNotEmpty(), onClick = undo)
            Button(tr("Done"), onClick = done)
        }
        Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Ink.line)) { Box(Modifier.fillMaxWidth((r.at + 1f) / titles.size).fillMaxHeight().background(Ink.pandan)) }
    }
    val about = listOfNotNull(x.title.year?.toString(), x.title.type?.let(::typeName), x.tracker?.label ?: x.at.takeIf { it > 0 }?.let { tr("Finished {1}", dayText(localDay(it))) }).joinToString("  ·  ")
    // Backspace takes the last answer back, as Undo.
    val keys = Modifier.onPreviewKeyEvent { k -> if (k.key != Key.Backspace) false else { if (k.type == KeyEventType.KeyDown) undo(); true } }
    BoxWithConstraints(Modifier.fillMaxSize().then(keys).navigationBarsPadding()) {
        if (maxWidth > maxHeight) {
            val low = maxHeight < 420.dp; val h = minOf(maxHeight - 72.dp, 520.dp).coerceAtLeast(120.dp)
            Row(Modifier.align(Alignment.Center).widthIn(max = 1040.dp).padding(horizontal = 56.dp), Arrangement.spacedBy(44.dp), Alignment.CenterVertically) {
                Swiped(x, h, null, answer)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(8.dp)) {
                    head()
                    if (about.isNotEmpty()) Txt(about, type.small, Modifier.padding(top = if (low) 12.dp else 28.dp), 2)
                    Txt(x.title.name, type.hero, Modifier.padding(top = 6.dp), 2)
                    Row(Modifier.padding(top = if (low) 14.dp else 28.dp).widthIn(max = 460.dp), Arrangement.spacedBy(12.dp)) { Answers(like, answer) }
                }
            }
        } else Column(Modifier.fillMaxSize().padding(horizontal = 20.dp).padding(top = 14.dp, bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            head()
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(vertical = 18.dp), Alignment.Center) {
                Swiped(x, minOf(maxHeight, maxWidth * .72f * 1.5f).coerceAtLeast(90.dp), titles.getOrNull(r.at + 1), answer)
            }
            Txt(x.title.name, type.title.copy(textAlign = TextAlign.Center), maxLines = 2)
            if (about.isNotEmpty()) Txt(about, type.small.copy(textAlign = TextAlign.Center), Modifier.padding(top = 4.dp), 2)
            Row(Modifier.padding(top = 20.dp).widthIn(max = 460.dp).fillMaxWidth(), Arrangement.spacedBy(10.dp)) { Answers(like, answer) }
        }
    }
}

@Composable
private fun RowScope.Answers(like: FocusRequester, answer: (Boolean?) -> Unit) {
    Answer(Icons.close, tr("Didn't like it"), Modifier.weight(1f)) { answer(false) }
    Answer(Icons.forward, tr("Skip"), Modifier.weight(1f)) { answer(null) }
    Answer(Icons.heart, tr("I like it"), Modifier.weight(1f).focusRequester(like), main = true) { answer(true) }
}

@Composable
private fun Answer(icon: ImageVector, name: String, modifier: Modifier, main: Boolean = false, run: () -> Unit) {
    val shape = RoundedCornerShape(20.dp); val ink = if (main) Ink.on else Ink.ivory
    Column(modifier.pressable(20.dp, if (main) Ink.ivory else Ink.pandan, onClick = run).background(if (main) Ink.pandan else Ink.raised, shape).heightIn(min = 84.dp).padding(horizontal = 3.dp, vertical = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Icon(icon, 24.dp, ink)
        Txt(name, LocalType.current.small.copy(color = ink, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center), maxLines = 3)
    }
}

/**
 * The poster of what is asked, [h] high, the [next] one showing behind it: dragged towards an answer's button (right to like, left not;
 * the other way round where one reads from the right) and let go past a third of its width, or flung, it goes and is answered so.
 */
@Composable
private fun Swiped(x: ToRate, h: androidx.compose.ui.unit.Dp, next: ToRate?, answer: (Boolean?) -> Unit) {
    val store = LocalStore.current; val scope = rememberCoroutineScope(); val w = h / 1.5f
    val on by rememberUpdatedState(answer); val way = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    Box(Modifier.size(w, h)) {
        if (next != null) key(next.title.key) { Poster(next.title, w, h, Modifier.graphicsLayer { translationX = way * 40.dp.toPx(); scaleX = .9f; scaleY = .9f; alpha = .45f }, radius = 18.dp) }
        key(x.title.key) {
            val by = remember { Animatable(0f) }; val come = remember { Animatable(if (store.light) 1f else 0f) }
            var going by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { come.animateTo(1f, tween(180)) }
            Box(Modifier.size(w, h).graphicsLayer {
                translationX = by.value; rotationZ = by.value / size.width.coerceAtLeast(1f) * 8f
                val c = .94f + .06f * come.value; scaleX = c; scaleY = c; alpha = come.value
            }.pointerInput(way) {
                val speed = VelocityTracker(); var moved = 0f
                fun back() { scope.launch { by.animateTo(0f, spring()) } }
                detectHorizontalDragGestures({ speed.resetTracking(); moved = by.value }, {
                    val v = speed.calculateVelocity().x
                    if (!going && (abs(moved) > size.width / 3f || abs(v) > 1200f && sign(v) == sign(moved))) {
                        going = true; val to = sign(moved)
                        scope.launch { by.animateTo(to * size.width * 1.8f, tween(if (store.light) 0 else 160)); on(to == way) }
                    } else if (!going) back()
                }, { if (!going) back() }) { c, d ->
                    c.consume(); if (going) return@detectHorizontalDragGestures
                    moved += d; speed.addPosition(c.uptimeMillis, androidx.compose.ui.geometry.Offset(moved, 0f)); scope.launch { by.snapTo(moved) }
                }
            }) {
                Poster(x.title, w, h, radius = 18.dp)
                // Which answer it goes to, coming as it is dragged.
                for (liked in listOf(true, false)) Box(Modifier.align(Alignment.Center).graphicsLayer {
                    val far = by.value * way / size.width.coerceAtLeast(1f) / 1.2f; alpha = (if (liked) far else -far).coerceIn(0f, 1f)
                }.size(76.dp).background(if (liked) Ink.pandan else Ink.ivory, CircleShape), Alignment.Center) { Icon(if (liked) Icons.heart else Icons.close, 34.dp, if (liked) Ink.on else Ink.base) }
            }
        }
    }
}

/** What was said, and what For you suggests for it that it didn't before; then its page, or the titles left. */
@Composable
private fun RateEnd(r: Screen.Rate, nav: Nav, again: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    // Only now is For you worked out again: not at each answer.
    FollowForYou()
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    val left = rememberToRate(); val films = store.forYou.of(false); val anime = store.forYou.of(true)
    val now = films.all + anime.all; val said = r.said
    val had = remember(r.before) { r.before.mapTo(HashSet()) { it.title.key } }
    val fresh = remember(films, anime, had) { (films.all.take(40) + anime.all.take(40)).filter { it.title.key !in had }.take(20) }
    // The one not liked that took the most suggestions with it.
    val less = remember(films, anime, said) {
        val here = now.mapTo(HashSet()) { it.title.key }; val lost = r.before.filter { it.title.key !in here }
        said.filter { it.second == false }.map { (t, _) -> t to lost.count { t.name in it.because } }.maxByOrNull { it.second }?.takeIf { it.second > 0 }
    }
    val edge = if (wide) 56.dp else 20.dp
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(top = 28.dp, bottom = 40.dp)) {
        Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { BackKey(nav); Txt(if (said.isEmpty()) tr("Rate what you watched") else tr("For you is updated"), if (wide) type.hero else type.title, maxLines = 3) }
        Column(Modifier.padding(horizontal = edge).padding(top = 10.dp)) {
            if (said.isEmpty()) Txt(tr("Nothing to rate now. Films and shows you finish come here"), type.body, maxLines = 4)
            else {
                val likes = said.count { it.second == true }; val nots = said.count { it.second == false }; val skips = said.count { it.second == null }
                Txt(listOfNotNull(tr("{1} liked", likes).takeIf { likes > 0 }, tr("{1} not liked", nots).takeIf { nots > 0 }, tr("{1} skipped", skips).takeIf { skips > 0 }).joinToString("  ·  "), type.body, maxLines = 3)
            }
        }
        if (said.isNotEmpty() && fresh.isNotEmpty()) Box(Modifier.padding(top = 24.dp)) {
            val byKey = remember(fresh) { fresh.associateBy { it.title.key } }
            TitleRow(tr("New for you"), fresh.map { it.title }, cardWidth(), edge, {}, note = { likeNote(byKey[it.key]) }) { nav.push(Screen.DetailsOf(it)) }
        }
        less?.let { (t, n) ->
            Row(Modifier.padding(horizontal = edge).padding(top = 8.dp).widthIn(max = 520.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(20.dp)).padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Poster(t, 36.dp, 54.dp, radius = 8.dp)
                Column(Modifier.weight(1f)) { Txt(tr("Less like {1}", t.name), type.label, maxLines = 2); Txt(tr("Suggestions gone: {1}", n), type.small, Modifier.padding(top = 2.dp), 2) }
            }
        }
        if (said.isNotEmpty() && fresh.isEmpty() && less == null) Txt(tr("For you goes by what you said from now on"), type.small, Modifier.padding(horizontal = edge).padding(top = 18.dp), 3)
        FlowRow(Modifier.padding(horizontal = edge).padding(top = 28.dp), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(12.dp)) {
            val picks = if (films.all.isNotEmpty()) films else anime
            if (said.isNotEmpty() && picks.all.isNotEmpty()) Button(tr("See For you"), Icons.sparkle, Look.Primary, Modifier.focusRequester(first)) { nav.pop(); nav.push(forYouPage(store, picks)) }
            else Button(tr("Done"), Icons.check, Look.Primary, Modifier.focusRequester(first)) { nav.pop() }
            if (left.isNotEmpty()) Button(tr("Rate more ({1})", left.size), Icons.heart) { again() }
        }
    }
}
