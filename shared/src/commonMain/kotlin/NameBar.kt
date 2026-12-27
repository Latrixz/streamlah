package com.streamlah

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.ceil

/**
 * A title's name kept in its page's bar ([BackBar]) once the one at the top of the page has gone up beneath it (a user on
 * Discord): its logo where the page shows one, else its name in words. Pressed, the page goes back to its top.
 */
class NameBar(val name: String, private val list: LazyListState) {
    /** As the page shows it ([TitleName]): 0 while its logo is looked for, 1 its logo, 2 in words. */
    var how by mutableIntStateOf(0)
    var logo by mutableStateOf<String?>(null)
    // Where the page's own name ends and where the bar does, in the window.
    private var nameEnd by mutableFloatStateOf(Float.MAX_VALUE)
    private var barEnd by mutableFloatStateOf(0f)
    /** On the page's list ([underBar]): Down from the bar goes into it. */
    val page = FocusRequester()
    /** The page's own name is out of sight, all of it. */
    val shown by derivedStateOf { how != 0 && (list.firstVisibleItemIndex > 0 || nameEnd <= barEnd) }
    fun named(how: Int, logo: String?) { this.how = how; this.logo = logo }
    /** On the name in the page. */
    val ofName = Modifier.onGloballyPositioned { nameEnd = it.positionInWindow().y + it.size.height }
    /** On the bar. */
    val ofBar = Modifier.onGloballyPositioned { barEnd = it.positionInWindow().y + it.size.height; tall = it.size.height.toFloat() }
    /** How tall the bar is, the status bar above it with it. */
    var tall by mutableFloatStateOf(0f); private set
    /** Where the page is scrolled to, read where it is drawn: the glass follows it. */
    val at get() = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
    suspend fun toTop(light: Boolean) { if (light) list.scrollToItem(0) else list.animateScrollToItem(0) }
}

@Composable
fun rememberNameBar(t: Title, list: LazyListState) = remember(t.key, t.name, list) { NameBar(t.name, list) }

/** What comes to the bar once the page's own name is gone: faded in, rising a little; at once where graphics are light. */
@Composable
fun BarArrives(shown: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val light = LocalStore.current.light
    AnimatedVisibility(shown, modifier, if (light) EnterTransition.None else fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 3 },
        if (light) ExitTransition.None else fadeOut(tween(140)) + slideOutVertically(tween(140)) { it / 3 }) { content() }
}

/**
 * On the list beneath the bar: once the name is in the bar, the bar is glass, not black. The page's own colours ([ambient]) show in
 * it, and what passes beneath is blurred and dimmed, ending at the bar's edge. Where graphics are light or the device can't blur
 * (Android before 12), what passes beneath only ends there. A television has no bar.
 */
@Composable
fun Modifier.underBar(bar: NameBar): Modifier {
    val store = LocalStore.current
    if (store.platform.isTv) return this
    val blur = with(LocalDensity.current) { 22.dp.toPx() }
    val effect = remember(blur) { BlurEffect(blur, blur, TileMode.Clamp) }
    val blurs = !store.light && remember(effect) { effect.isSupported() }
    val glass by animateFloatAsState(if (bar.shown) 1f else 0f, tween(if (store.light) 0 else 220), label = "bar glass")
    val page = rememberGraphicsLayer(); val sharp = rememberGraphicsLayer(); val soft = rememberGraphicsLayer()
    return focusRequester(bar.page).drawWithContent {
        val g = glass; val h = bar.tall
        if (g == 0f || h == 0f) { drawContent(); return@drawWithContent }
        bar.at
        page.record { this@drawWithContent.drawContent() }
        clipRect(top = h) { drawLayer(page) }
        // Only the strip beneath the bar is blurred, not the page.
        val strip = IntSize(size.width.toInt(), ceil(h).toInt())
        clipRect(bottom = h) {
            if (g < 1f) { sharp.record(size = strip) { drawLayer(page) }; sharp.clip = true; sharp.alpha = 1f - g; drawLayer(sharp) }
            if (blurs) { soft.record(size = strip) { drawLayer(page) }; soft.clip = true; soft.renderEffect = effect; soft.alpha = g; drawLayer(soft) }
            drawRect(Ink.base.copy(alpha = .5f * g))
        }
    }
}

@Composable
fun BarName(bar: NameBar, modifier: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val scope = rememberCoroutineScope()
    BarArrives(bar.shown, modifier) {
        Box(Modifier.testTag("bar name").height(40.dp).pointerInput(bar) { detectTapGestures { scope.launch { bar.toTop(store.light) } } }, Alignment.Center) {
            val logo = bar.logo
            var failed by remember(logo) { mutableStateOf(false) }
            if (bar.how == 1 && logo != null && !failed) coil3.compose.AsyncImage(logo, bar.name, Modifier.height(36.dp).widthIn(max = 200.dp), contentScale = ContentScale.Fit, onError = { failed = true })
            else Txt(bar.name, type.row.copy(textAlign = TextAlign.Center), Modifier.widthIn(max = 420.dp))
        }
    }
}

/** My list in the bar, once the page's own name has gone up: a ribbon where it is kept already. */
@Composable
fun BarKeep(bar: NameBar, start: Title, modifier: Modifier = Modifier, onKeep: () -> Unit) {
    val store = LocalStore.current
    BarArrives(bar.shown, modifier) {
        val kept = remember(start.key, store.savedMarks, store.trackers.lists.all) { store.savedWhere(start) }.any
        val word = if (kept) tr("In Library") else tr("My list")
        Box(Modifier.semantics { contentDescription = word }.pressable(20.dp) { onKeep() }.size(40.dp).background(Ink.raised, RoundedCornerShape(20.dp)), Alignment.Center) { Icon(if (kept) Icons.bookmark else Icons.plus, 18.dp, Ink.ivory) }
    }
}
