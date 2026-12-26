package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/**
 * Words chosen in the novel reader (Lims: to select and copy them): held, a word is chosen and its ends dragged; the
 * reader's own small bar over them copies, chooses all, or keeps a bookmark at their paragraph, as holding one did.
 * With a mouse, words are dragged over, and copied with Ctrl+C or ⌘C.
 */
internal class ChosenWords : TextToolbar {
    /** Where the chosen words are, in the window; none when nothing is chosen. */
    var at by mutableStateOf<Rect?>(null); private set
    private var copy: (() -> Unit)? = null
    private var all: (() -> Unit)? = null
    /** Counted up to let go of what is chosen: what is read is laid out afresh. */
    var cleared by mutableIntStateOf(0); private set
    /** Each passage where it is drawn, by the page it is on (0 scrolling). */
    private val placed = HashMap<Pair<Int, Int>, LayoutCoordinates>()

    override val status get() = if (at != null) TextToolbarStatus.Shown else TextToolbarStatus.Hidden
    override fun showMenu(rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?, onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?) {
        copy = onCopyRequested; all = onSelectAllRequested; at = rect
    }
    override fun hide() { at = null }

    fun place(page: Int, passage: Int) = Modifier.onGloballyPositioned { placed[page to passage] = it }
    fun copy(): Boolean { val c = copy ?: return false; c(); at = null; return true }
    fun all() { all?.invoke() }
    fun letGo() { at = null; cleared++ }

    /** Words were chosen when the press began (they are let go before its tap is told). */
    private var held = false
    /** Over what is read: whether words were chosen as a press began. */
    val watch = Modifier.pointerInput(Unit) {
        awaitPointerEventScope { while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); if (e.type == PointerEventType.Press) held = at != null } }
    }
    /** The bars are up and moved about in with keys: the focus goes past the page to them, not onto its words (Down from the chapter's name stopped there). */
    var passed by mutableStateOf(false)
    /** A tap that only lets go of the words chosen: true where it was one. */
    fun tapLetsGo(): Boolean { if (!held && at == null) return false; held = false; letGo(); return true }

    /** The passage the chosen words begin in, on [page]: the one their top is in, else the last above it. */
    fun passage(page: Int): Int? {
        val r = at ?: return null
        val here = placed.filter { it.key.first == page && it.value.isAttached }.map { it.key.second to it.value.boundsInRoot() }
            .filter { it.second.right > r.left && it.second.left < r.right }
        return here.firstOrNull { r.top + 1f in it.second.top..it.second.bottom }?.first
            ?: here.filter { it.second.top <= r.top }.maxByOrNull { it.second.top }?.first
            ?: here.minByOrNull { it.second.top }?.first
    }
}

/**
 * The reader's own bar over words chosen, on Android too: there Compose's newer menu (the system's, with no Bookmark)
 * would show instead, so it is turned off while a novel is open, and back as it was after.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun OwnWordsBar() {
    // Turned off as it is first drawn, before the words are.
    val was = remember { androidx.compose.foundation.ComposeFoundationFlags.isNewContextMenuEnabled.also { androidx.compose.foundation.ComposeFoundationFlags.isNewContextMenuEnabled = false } }
    DisposableEffect(Unit) { onDispose { androidx.compose.foundation.ComposeFoundationFlags.isNewContextMenuEnabled = was } }
}

/** What is read, its words to be chosen with [chosen]'s own bar. */
@Composable
internal fun Choosable(chosen: ChosenWords, content: @Composable () -> Unit) {
    // Lit in the app's own colour.
    val lit = androidx.compose.foundation.text.selection.TextSelectionColors(Ink.pandan, Ink.pandan.copy(alpha = .35f))
    CompositionLocalProvider(LocalTextToolbar provides chosen, androidx.compose.foundation.text.selection.LocalTextSelectionColors provides lit) { key(chosen.cleared) { SelectionContainer(Modifier.focusProperties { canFocus = !chosen.passed || chosen.at != null }) { content() } } }
}

/** The bar over the chosen words (under them where there's no room over), in the window [origin] is the top of. */
@Composable
internal fun ChosenBar(chosen: ChosenWords, origin: Offset, onBookmark: (() -> Unit)?) {
    val at = chosen.at ?: return
    val store = LocalStore.current; val type = LocalType.current
    @Composable fun RowScope.key(label: String, tag: String, does: () -> Unit) =
        // Pressed without taking the focus: the words keep it, and stay chosen (a remote never chooses words).
        Box(Modifier.weight(1f, fill = false).testTag(tag).clip(RoundedCornerShape(18.dp)).pointerInput(does) { detectTapGestures { does() } }.padding(horizontal = 14.dp, vertical = 9.dp)) { Txt(label, type.label.copy(color = Color.White), maxLines = 1) }
    Row(Modifier.layout { m, c ->
        val edge = 8.dp.roundToPx(); val gap = 12.dp.roundToPx()
        // As wide as its words, the window's at most (each key's words cut short there).
        val p = m.measure(c.copy(minWidth = 0, minHeight = 0, maxWidth = (c.maxWidth - 2 * edge).coerceAtLeast(0)))
        layout(c.maxWidth, c.maxHeight) {
            val r = at.translate(-origin)
            val x = (r.center.x.toInt() - p.width / 2).coerceIn(edge, (c.maxWidth - p.width - edge).coerceAtLeast(edge))
            // Over the words, else under them past the handles that drag their ends.
            val over = r.top.toInt() - p.height - gap
            val y = if (over >= 48.dp.roundToPx()) over else (r.bottom.toInt() + 36.dp.roundToPx()).coerceAtMost(c.maxHeight - p.height - edge)
            p.place(x, y)
        }
    }.background(Color(0xF0000000), RoundedCornerShape(22.dp)).padding(4.dp), Arrangement.spacedBy(2.dp)) {
        key(tr("Copy"), "chosen-copy") { if (chosen.copy()) store.notice = tr("Copied") }
        key(tr("Select all"), "chosen-all") { chosen.all() }
        if (onBookmark != null) key(tr("Bookmark"), "chosen-bookmark") { onBookmark(); chosen.letGo() }
    }
}

/** Where this is in the window, for the bar to be placed against. */
internal fun Modifier.origin(set: (Offset) -> Unit) = onGloballyPositioned { set(it.positionInRoot()) }
