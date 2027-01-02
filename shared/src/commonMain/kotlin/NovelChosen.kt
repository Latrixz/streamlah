package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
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
 * reader's own small bar over them copies, chooses all, or highlights them ([MarkedWords]; a highlight held is taken away there).
 * With a mouse, words are dragged over: the same bar where they end, and Ctrl+C or ⌘C copies them.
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
    /** Chosen with a mouse, Compose asks for no bar: where the button was let go of, for it to be there too. */
    private var mouse by mutableStateOf<Rect?>(null)
    /** Where the bar goes: over the words, or at the mouse. None while nothing is chosen. */
    val bar get() = at ?: mouse?.takeIf { by() != null }
    /** The words themselves, for a card under them: Compose tells of a finger's with room for the handles, [HANDLES] of it. */
    val spot get() = at?.let { it.copy(bottom = (it.bottom - HANDLES).coerceAtLeast(it.top + 1f)) } ?: bar
    private fun by() = states.firstOrNull { it.selectedTexts.isNotEmpty() }
    /** Copied: as Compose does it, or with a mouse, by [put] with the words. */
    fun copy(put: (String) -> Boolean): Boolean {
        val c = copy
        if (at != null) { if (c == null) return false; c(); at = null; return true }
        return by()?.let { put(it.selectedTexts.joinToString("\n") { t -> t.text }) } == true
    }
    fun all() { if (at != null) all?.invoke() else by()?.selectAll() }
    fun letGo() { at = null; mouse = null; card = null; cleared++ }
    /** What a word chosen means, or words translated: a card at them, in the bar's place ([WordCard]). */
    var card by mutableStateOf<WordAsk?>(null)
    /** The words chosen, as they are drawn. */
    fun words() = by()?.selectedTexts?.joinToString("\n") { it.text }.orEmpty()

    /** What each page composed has chosen (the pages beside the one read are there too, with nothing chosen). */
    private val states = mutableStateListOf<SelectionState>()
    @Composable fun state(): SelectionState { val s = remember { SelectionState() }; DisposableEffect(s) { states += s; onDispose { states -= s } }; return s }
    /** The words chosen, as a place in [all]: where they begin and end in the chapter, whatever part of it is drawn. Null where only a name over it is chosen. */
    fun span(all: List<Passage>): WordSpan? {
        val s = by() ?: return null
        val parts = s.selectedTexts.mapNotNull { t -> if (t.isEmpty()) null else t.getStringAnnotations(DRAWN_WORDS, 0, t.length).firstOrNull()?.item?.split(':')?.map { it.toInt() }?.let { it to t.text } }
        val (a, first) = parts.firstOrNull() ?: return null; val (z, end) = parts.last()
        fun words(at: Int) = (all.getOrNull(at) as? Passage.Text)?.text
        // Over several, the first is chosen to its end. One alone: where in it, as the selection says, else where those words are.
        val off = if (parts.size > 1) a[2] - first.length else {
            val drawn = words(a[0])?.let { it.substring(a[1].coerceAtMost(it.length), (a[1] + a[2]).coerceAtMost(it.length)) } ?: return null
            offset(s)?.takeIf { drawn.startsWith(first, it) } ?: drawn.indexOf(first)
        }
        if (off < 0) return null
        var from = NovelPlace(a[0], a[1] + off); var to = NovelPlace(z[0], z[1] + (if (parts.size > 1) 0 else off) + end.length)
        // Spaces at either end left out.
        val w = words(from.at) ?: return null; val e = words(to.at) ?: return null
        while (from.char < w.length && w[from.char].isWhitespace() && (from.at != to.at || from.char < to.char)) from = from.copy(char = from.char + 1)
        while (to.char > 0 && e[(to.char - 1).coerceAtMost(e.lastIndex)].isWhitespace() && (from.at != to.at || to.char > from.char)) to = to.copy(char = to.char - 1)
        return WordSpan(from, to).takeIf { from < to }
    }
    /** How far into its text a selection within one begins: Compose tells it only as what the state saves. Checked against the words by [span]. */
    private fun offset(s: SelectionState): Int? = runCatching {
        val kept = with(SelectionState.Saver) { SaverScope { true }.save(s) } as List<*>
        minOf(kept[1] as Int, kept[4] as Int)
    }.getOrNull()

    /** Words were chosen when the press began (they are let go before its tap is told). */
    private var held = false
    /** Over what is read: whether words were chosen as a press began. */
    @Composable fun watch(): Modifier {
        val here = remember { arrayOfNulls<LayoutCoordinates>(1) }
        return Modifier.onGloballyPositioned { here[0] = it }.pointerInput(Unit) {
            awaitPointerEventScope { while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial); val p = e.changes.firstOrNull() ?: continue
                if (e.type == PointerEventType.Press) { held = bar != null || card != null; mouse = null
                    // Pressed beside a word's card, it goes at once (what is chosen may take the tap for itself), and its bar doesn't come back.
                    if (card != null) { card = null; at = null } }
                else if (e.type == PointerEventType.Release && p.type == PointerType.Mouse) here[0]?.takeIf { it.isAttached }?.localToRoot(p.position)?.let { mouse = Rect(it, it).inflate(MOUSE_ROOM) }
            } }
        }
    }
    /** The bars are up and moved about in with keys: the focus goes past the page to them, not onto its words (Down from the chapter's name stopped there). */
    var passed by mutableStateOf(false)
    /** A tap that only lets go of the words chosen: true where it was one. */
    fun tapLetsGo(): Boolean { if (!held && bar == null && card == null) return false; held = false; letGo(); return true }

    /** The passage the chosen words begin in, on [page]: the one their top is in, else the last above it. */
    fun passage(page: Int): Int? {
        val r = bar ?: return null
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
    CompositionLocalProvider(LocalTextToolbar provides chosen, androidx.compose.foundation.text.selection.LocalTextSelectionColors provides lit) { key(chosen.cleared) { SelectionContainer(chosen.state(), Modifier.focusProperties { canFocus = !chosen.passed || chosen.bar != null }) { content() } } }
}

/** What the bar over the chosen words can do besides copying them: each null where it can't. */
internal class ChosenDoes(
    /** Highlighted in a colour, or in another, or not any more: the one they have already (null: none), and what pressing one does. */ val pen: Pen? = null, val mark: ((Pen) -> Unit)? = null,
    /** One word, or a name of a few: what it means, and into the novel's glossary. */ val define: (() -> Unit)? = null, val glossary: (() -> Unit)? = null, val translate: (() -> Unit)? = null)

/** The bar over the chosen words (under them where there's no room over), in the window [origin] is the top of: the pens' colours, and what can be done with the words. */
@Composable
internal fun ChosenBar(chosen: ChosenWords, origin: Offset, does: ChosenDoes) {
    val at = chosen.bar ?: return
    if (chosen.card != null) return
    val store = LocalStore.current; val type = LocalType.current
    // A word's bar has more than fits: the rest behind its dots, until another is chosen.
    var more by remember(at) { mutableStateOf(false) }
    @Composable fun RowScope.key(label: String, tag: String, run: () -> Unit) =
        // Pressed without taking the focus: the words keep it, and stay chosen (a remote never chooses words).
        // Cut short only where they are more than fit, the longest having the most room.
        Box(Modifier.weight(label.length + 5f, fill = false).testTag(tag).clip(RoundedCornerShape(18.dp)).pointerInput(run) { detectTapGestures { run() } }.padding(horizontal = 14.dp, vertical = 9.dp)) { Txt(label, type.label.copy(color = Color.White), maxLines = 1) }
    Column(Modifier.layout { m, c ->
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
    }.smokeGlass(RoundedCornerShape(22.dp), Color(0xF0000000), PAGE_VEIL).padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        does.mark?.let { mark ->
            Row(Modifier.padding(horizontal = 6.dp)) { for (p in Pen.entries) {
                val on = does.pen == p; val name = if (on) tr("Remove highlight") else p.label
                Box(Modifier.testTag(if (p == Pen.Orange) "chosen-bookmark" else "chosen-ink-" + p.key).semantics { contentDescription = name; role = Role.Button }.size(42.dp, 40.dp)
                    .pointerInput(on) { detectTapGestures { mark(p) } }, Alignment.Center) { PenDot(p, on, 24) }
            } }
            Box(Modifier.width(236.dp).height(1.dp).background(Color.White.copy(alpha = .14f)))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            val word = does.define != null || does.glossary != null
            if (!word || more) does.translate?.let { key(tr("Translate"), "chosen-translate", it) }
            if (!more) { does.define?.let { key(tr("Define"), "chosen-define", it) }; does.glossary?.let { key(tr("Glossary"), "chosen-glossary", it) } }
            if (!word || !more) key(tr("Copy"), "chosen-copy") { if (chosen.copy(store.platform::copy)) store.notice = tr("Copied") }
            if (!word || more) key(tr("Select all"), "chosen-all") { chosen.all() }
            else { val name = tr("More"); Box(Modifier.testTag("chosen-more").semantics { contentDescription = name; role = Role.Button }.size(40.dp, 38.dp).pointerInput(Unit) { detectTapGestures { more = true } }, Alignment.Center) { Icon(Icons.dots, 18.dp, Color.White) } }
        }
    }
}

/** About a line's half, around the mouse: the bar doesn't cover the words it ends in. */
private const val MOUSE_ROOM = 14f
/** What Compose adds under words chosen by a finger: four times its handles' height, in pixels whatever the screen. */
private const val HANDLES = 100f

/** Where this is in the window, for the bar to be placed against. */
internal fun Modifier.origin(set: (Offset) -> Unit) = onGloballyPositioned { set(it.positionInRoot()) }
