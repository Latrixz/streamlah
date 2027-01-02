package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuComponent
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuDropdownProvider
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

/** Presses this item of a menu over chosen words (Copy, Select all), as its own menu would: false where it is no item. Its class is each platform's own. */
internal expect fun TextContextMenuComponent.press(session: TextContextMenuSession): Boolean
/** The words in what would be put on the clipboard. */
internal expect suspend fun ClipEntry.plainText(): String?
/** The key held with C to copy, as this computer names it: ⌘ on a Mac (and an iPhone's keyboard), Ctrl elsewhere. */
internal expect fun commandKey(): String

/**
 * The clipboard words chosen are copied to: the device's, unless [caught] is set, when the next words copied go to it
 * instead (Search takes the chosen words through Copy, the one way Compose gives them out, without the clipboard changing).
 */
private class CatchingClipboard(val real: Clipboard) : Clipboard {
    var caught: ((String) -> Unit)? = null
    override suspend fun getClipEntry() = real.getClipEntry()
    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        val c = caught ?: return real.setClipEntry(clipEntry)
        caught = null; clipEntry?.plainText()?.trim()?.takeIf { it.isNotEmpty() }?.let(c)
    }
    override val nativeClipboard get() = real.nativeClipboard
}

/** What the menu over chosen words can do, with the menu Compose would have shown as it was asked. */
private class WordsAsked(val session: TextContextMenuSession, val data: TextContextMenuDataProvider, val clip: CatchingClipboard, /** Lets go of the words chosen. */ val letGo: () -> Unit = {}) {
    private fun item(key: Any) = data.data().components.firstOrNull { it.key == key }
    val canCopy get() = item(TextContextMenuKeys.CopyKey) != null
    val canAll get() = item(TextContextMenuKeys.SelectAllKey) != null
    fun copy(store: Store) { if (item(TextContextMenuKeys.CopyKey)?.press(session) == true) store.notice = tr("Copied"); session.close() }
    fun all() { item(TextContextMenuKeys.SelectAllKey)?.press(session) }
    /** The chosen words, then searched in every source (a title's other name from its Details). */
    fun search(then: (String) -> Unit) {
        val c = item(TextContextMenuKeys.CopyKey) ?: return
        clip.caught = then
        if (!c.press(session)) clip.caught = null
        session.close()
    }
}

/** Searches [q] in every source, in Search's box to be changed there; Back returns here. */
fun Nav.searchEverywhere(store: Store, q: String) {
    backTo = tab to stack.toList()
    searchFor(q, everywhere = true)
}

/**
 * Words to be chosen and copied (a title's story, its details: to search by another of its names, or translate it): held on a phone,
 * dragged over with a mouse. Chosen, the app's own menu: a bar over them after a hold, a menu at the mouse on a right click
 * (Copy, Search "…", Select all), in the app's colours, not the system's white box. Not on a TV, whose remote has nowhere to copy them to.
 */
@Composable
fun Copyable(content: @Composable () -> Unit) {
    val store = LocalStore.current
    if (store.platform.keyed) return content()
    NewerMenus()
    val real = LocalClipboard.current
    val clip = remember(real) { CatchingClipboard(real) }
    val bar = remember { OwnMenu() }; val menu = remember { OwnMenu() }
    var here by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var cleared by remember { mutableIntStateOf(0) }
    val lit = TextSelectionColors(Ink.pandan, Ink.pandan.copy(alpha = .35f))
    Box(Modifier.onGloballyPositioned { here = it }) {
        CompositionLocalProvider(LocalTextContextMenuToolbarProvider provides bar, LocalTextContextMenuDropdownProvider provides menu, LocalClipboard provides clip, LocalTextSelectionColors provides lit) { key(cleared) { SelectionContainer { content() } } }
        val anchor = { here!! }
        // After the bar's Copy or Search the words are let go, as a phone's own bar does; a computer's menu leaves them chosen.
        bar.shown?.let { (session, data) -> if (here != null) WordsBar(WordsAsked(session, data, clip) { cleared++ }, anchor) }
        menu.shown?.let { (session, data) -> if (here != null) WordsMenu(WordsAsked(session, data, clip), anchor) }
    }
}

/** How many [Copyable]s are drawn, and whether Compose's newer menus were on before the first. */
private var menusAsked = 0
private var menusWere = true

/**
 * Compose's newer menus, which ask the app's own (Android's already; computers and iPhones still draw the old white box), while any
 * [Copyable] is drawn, and back as they were after the last. Turned on as it is first drawn, before its words are.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun NewerMenus() {
    remember { if (menusAsked++ == 0) { menusWere = androidx.compose.foundation.ComposeFoundationFlags.isNewContextMenuEnabled; androidx.compose.foundation.ComposeFoundationFlags.isNewContextMenuEnabled = true }; Unit }
    DisposableEffect(Unit) { onDispose { if (--menusAsked == 0) androidx.compose.foundation.ComposeFoundationFlags.isNewContextMenuEnabled = menusWere } }
}

/** A menu over chosen words, drawn by the app: [shown] while Compose asks for it, until it is closed (a press, a click away, the words let go). */
private class OwnMenu : TextContextMenuProvider {
    var shown by mutableStateOf<Pair<TextContextMenuSession, TextContextMenuDataProvider>?>(null); private set
    override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
        try {
            suspendCancellableCoroutine<Unit> { done ->
                val session = object : TextContextMenuSession { override fun close() { if (shown?.first === this) shown = null; if (done.isActive) done.resume(Unit) } }
                shown = session to dataProvider
            }
        } finally { shown = null }
    }
}

private val glass = RoundedCornerShape(16.dp)
// Nearly solid: nothing blurs what is under it here, and the page's buttons showed through.
// In a light theme its own panel: the words on it are the theme's, dark there, and couldn't be read on the dark ground.
private val GlassGround get() = if (Ink.light) Ink.panel.compositeOver(Ink.base) else Color(0xFF1E2027)
private val GlassEdge get() = Ink.ivory.copy(alpha = if (Ink.light) .12f else .18f)
// An Android popup draws no shadow past 8 dp: a deeper one was cut off in a square.
private val GlassShadow = 8.dp

/** At [place] in the window, kept whole inside it. */
private class At(val place: (IntSize, IntSize) -> IntOffset) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) = place(windowSize, popupContentSize)
}

/** After a hold: a bar over the chosen words (under them, past their handles, where there's no room over), each key an icon over its word. */
@Composable
private fun WordsBar(asked: WordsAsked, anchor: () -> LayoutCoordinates) {
    val store = LocalStore.current; val nav = LocalNav.current; val type = LocalType.current; val d = LocalDensity.current
    val edge = with(d) { 8.dp.roundToPx() }; val gap = with(d) { 12.dp.roundToPx() }; val under = with(d) { 36.dp.roundToPx() }; val top = with(d) { 48.dp.roundToPx() }
    val at = remember(asked) { At { window, size ->
        val a = anchor(); val r = asked.data.contentBounds(a); val tl = a.localToWindow(Offset(r.left, r.top)); val br = a.localToWindow(Offset(r.right, r.bottom))
        val x = (((tl.x + br.x) / 2).toInt() - size.width / 2).coerceIn(edge, (window.width - size.width - edge).coerceAtLeast(edge))
        val over = tl.y.toInt() - size.height - gap
        IntOffset(x, if (over >= top) over else (br.y.toInt() + under).coerceAtMost(window.height - size.height - edge))
    } }
    Popup(at, onDismissRequest = { asked.session.close() }, properties = PopupProperties(focusable = false)) {
        Row(Modifier.testTag("words-bar").shadow(GlassShadow, glass).background(GlassGround, glass).border(1.dp, GlassEdge, glass).padding(5.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
            @Composable fun key(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tag: String, lit: Boolean = false, does: () -> Unit) =
                // Pressed without taking the focus: the words stay chosen.
                Column(Modifier.testTag(tag).clip(RoundedCornerShape(12.dp)).background(if (lit) Ink.ivory.copy(alpha = .1f) else Color.Transparent).pointerInput(does) { detectTapGestures { does() } }
                    .semantics { contentDescription = label }.padding(horizontal = 12.dp, vertical = 7.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
                    Icon(icon, 19.dp, Ink.ivory); Txt(label, type.small.copy(color = Ink.ivory, fontSize = 11.5.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), maxLines = 1)
                }
            if (asked.canCopy) key(tr("Copy"), Icons.copy, "words-copy", lit = true) { asked.copy(store); asked.letGo() }
            if (asked.canCopy && nav != null) key(tr("Search"), Icons.search, "words-search") { asked.search { nav.searchEverywhere(store, it) }; asked.letGo() }
            if (asked.canAll) {
                Box(Modifier.padding(vertical = 6.dp).width(1.dp).height(30.dp).background(Ink.ivory.copy(alpha = .14f)))
                key(tr("Select all"), Icons.selectAll, "words-all") { asked.all() }
            }
        }
    }
}

/** On a right click: a menu at the mouse, as a computer's are (opening left or up near the window's edge), the keys beside each; Up, Down, Enter and Esc work in it. */
@Composable
private fun WordsMenu(asked: WordsAsked, anchor: () -> LayoutCoordinates) {
    val store = LocalStore.current; val nav = LocalNav.current; val type = LocalType.current; val d = LocalDensity.current
    val edge = with(d) { 6.dp.roundToPx() }
    val at = remember(asked) { At { window, size ->
        val a = anchor(); val p = a.localToWindow(asked.data.position(a))
        val x = p.x.toInt().let { if (it + size.width + edge > window.width) it - size.width else it }.coerceIn(edge, (window.width - size.width - edge).coerceAtLeast(edge))
        val y = p.y.toInt().let { if (it + size.height + edge > window.height) it - size.height else it }.coerceIn(edge, (window.height - size.height - edge).coerceAtLeast(edge))
        IntOffset(x, y)
    } }
    // Searched as chosen: the words are known only once copied, so the line says what it does, not which words.
    val lines = buildList {
        if (asked.canCopy) add(MenuLine(tr("Copy"), Icons.copy, "C") { asked.copy(store) })
        if (asked.canCopy && nav != null) add(MenuLine(tr("Search every source"), Icons.search) { asked.search { nav.searchEverywhere(store, it) } })
        if (asked.canAll) add(MenuLine(tr("Select all"), Icons.selectAll, "A") { asked.all(); asked.session.close() })
    }
    if (lines.isNotEmpty()) MenuOf(lines, at, "words-menu") { asked.session.close() }
}

/** A line of a small menu ([MenuOf]): [letter], pressed with Command or Ctrl, does it too; [lit] where it is so already. */
class MenuLine(val name: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val letter: String? = null, val lit: Boolean = false, val does: () -> Unit)

/** A computer's small menu at the button it is drawn in: under it, or over it where there is no room. */
@Composable
fun MoreMenu(lines: List<MenuLine>, close: () -> Unit) {
    val d = LocalDensity.current; val edge = with(d) { 8.dp.roundToPx() }; val gap = with(d) { 6.dp.roundToPx() }
    val at = remember(edge, gap) { object : PopupPositionProvider {
        override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
            val x = (anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2).coerceIn(edge, (windowSize.width - popupContentSize.width - edge).coerceAtLeast(edge))
            val below = anchorBounds.bottom + gap
            return IntOffset(x, if (below + popupContentSize.height + edge <= windowSize.height) below else (anchorBounds.top - gap - popupContentSize.height).coerceAtLeast(edge))
        }
    } }
    MenuOf(lines.map { l -> MenuLine(l.name, l.icon, l.letter, l.lit) { close(); l.does() } }, at, "more-menu", close)
}

/** A small menu: the mouse or the arrows light a line, a press or Enter does it, Escape or a press outside closes it. */
@Composable
private fun MenuOf(lines: List<MenuLine>, at: PopupPositionProvider, tag: String, close: () -> Unit) {
    val type = LocalType.current
    var lit by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    Popup(at, onDismissRequest = { close() }, properties = PopupProperties(focusable = true)) {
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        Column(Modifier.testTag(tag).width(IntrinsicSize.Max).widthIn(min = 220.dp).shadow(GlassShadow, RoundedCornerShape(14.dp)).background(GlassGround, RoundedCornerShape(14.dp)).border(1.dp, GlassEdge, RoundedCornerShape(14.dp)).padding(6.dp)
            .focusRequester(focus).focusable().onPreviewKeyEvent { k ->
                if (k.type != KeyEventType.KeyDown) false
                else when (k.key) {
                    Key.DirectionDown -> { lit = (lit + 1) % lines.size; true }
                    Key.DirectionUp -> { lit = (lit - 1 + lines.size) % lines.size; true }
                    Key.Enter, Key.NumPadEnter, Key.Spacebar -> { lines[lit].does(); true }
                    Key.Escape -> { close(); true }
                    else -> false
                }
            }) {
            lines.forEachIndexed { i, l ->
                if (i > 0 && l.letter == "A") Box(Modifier.padding(horizontal = 8.dp, vertical = 4.dp).fillMaxWidth().height(1.dp).background(Ink.ivory.copy(alpha = .1f)))
                val on = i == lit; val now by rememberUpdatedState(l)
                Row(Modifier.fillMaxWidth().testTag("$tag-$i").clip(RoundedCornerShape(9.dp)).background(if (on) Ink.pandan.copy(alpha = .16f) else Color.Transparent)
                    .pointerInput(i) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Enter || e.type == androidx.compose.ui.input.pointer.PointerEventType.Move) lit = i } } }
                    .pointerInput(i) { detectTapGestures { now.does() } }.padding(horizontal = 10.dp, vertical = 9.dp), Arrangement.spacedBy(11.dp), Alignment.CenterVertically) {
                    Icon(l.icon, 17.dp, if (on || l.lit) Ink.pandan else Ink.mute)
                    Txt(l.name, type.label.copy(color = Ink.ivory, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), Modifier.weight(1f, fill = false), 1)
                    l.letter?.let { letter ->
                        Spacer(Modifier.weight(1f).widthIn(min = 18.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) { for (k in listOf(commandKey(), letter)) Box(Modifier.heightIn(min = 20.dp).widthIn(min = 20.dp).background(Ink.ivory.copy(alpha = .08f), RoundedCornerShape(5.dp)).padding(horizontal = 5.dp), Alignment.Center) { Txt(k, type.small.copy(color = Ink.mute, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), maxLines = 1) } }
                    }
                }
            }
        }
    }
}
