package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What a page has of the Browser's tabs ([BrowserWindow]): their strip above its bar and the bookmarks under it (a computer's), their number in its dock (a phone's). */
@Stable
class TabsChrome(
    val strip: (@Composable () -> Unit)?,
    val marksBar: (@Composable () -> Unit)?,
    val count: @Composable () -> Unit,
    /** The Browser closed (its cross): its tabs stay, asleep. */
    val leave: () -> Unit,
    val newTab: () -> Unit,
    val showMarks: () -> Unit,
    /** Something of the tabs' is over the page (the switcher, the bookmarks): it is put out of sight meanwhile. */
    val over: Boolean,
)

/**
 * A key pressed with ⌘ (a Mac's) or Ctrl (elsewhere), as a browser's keys are: [k] the key ("t", "[", "tab", "1"…); [shift]. Also
 * F5, F6, Alt with an arrow (Windows' Back and Forward), Ctrl+Page Down and Up, and Escape alone. From StreamLah's window, or from a
 * Mac's or Windows' page, whose helper tells it ([BrowserKeys]).
 */
@Immutable data class KeyPress(val k: String, val shift: Boolean = false)

/** Where the keys of a page that has the keyboard (in its helper) go: the tabs' first, then the page's. */
object BrowserKeys {
    var tabs: ((KeyPress) -> Boolean)? = null
    var page: ((KeyPress) -> Boolean)? = null
    /** ⌘L or Ctrl+L in a private space: it locked (the app's, [App]), as everywhere else; the address is then F6's. */
    var space: (() -> Boolean)? = null
    fun press(p: KeyPress): Boolean = p.k == "l" && !p.shift && space?.invoke() == true || tabs?.invoke(p) == true || page?.invoke(p) == true
}

/** The browser's key [e] is, if it is one. */
fun pressOf(e: KeyEvent, platform: Platform): KeyPress? {
    val mac = platform.deviceName.startsWith("Mac")
    val cmd = if (mac) e.isMetaPressed else e.isCtrlPressed
    val shift = e.isShiftPressed
    if (e.isCtrlPressed && e.key == Key.Tab) return KeyPress("tab", shift)
    // Picture in picture (⌘⌥P, Ctrl+Alt+P) and the page's inspector (⌘⌥I; F12 and Ctrl+Shift+I elsewhere), as Chrome's.
    if (cmd && e.isAltPressed && !shift && e.key == Key.P) return KeyPress("pip")
    if (mac && cmd && e.isAltPressed && e.key == Key.I || !mac && cmd && shift && !e.isAltPressed && e.key == Key.I) return KeyPress("inspect")
    if (!e.isMetaPressed && !e.isCtrlPressed && !e.isAltPressed) return when (e.key) { Key.F5 -> KeyPress("r"); Key.F6 -> KeyPress("f6"); Key.Escape -> KeyPress("esc"); Key.F12 -> if (mac) null else KeyPress("inspect"); else -> null }
    if (!mac && e.isAltPressed && !cmd) return when (e.key) { Key.DirectionLeft -> KeyPress("["); Key.DirectionRight -> KeyPress("]"); else -> null }
    if (!cmd) return null
    if (mac && e.isAltPressed) return when (e.key) { Key.DirectionRight -> KeyPress("tab"); Key.DirectionLeft -> KeyPress("tab", true); else -> null }
    if (!mac && (e.key == Key.PageDown || e.key == Key.PageUp)) return KeyPress("tab", e.key == Key.PageUp)
    val k = when (e.key) {
        Key.T -> "t"; Key.W -> "w"; Key.R -> "r"; Key.L -> "l"; Key.D -> "d"; Key.F -> "f"; Key.B -> "b"
        Key.LeftBracket -> "["; Key.RightBracket -> "]"; Key.Equals, Key.Plus, Key.NumPadAdd -> "="; Key.Minus, Key.NumPadSubtract -> "-"
        Key.Zero, Key.NumPad0 -> "0"; Key.One -> "1"; Key.Two -> "2"; Key.Three -> "3"; Key.Four -> "4"; Key.Five -> "5"; Key.Six -> "6"; Key.Seven -> "7"; Key.Eight -> "8"; Key.Nine -> "9"
        else -> return null
    }
    return KeyPress(k, shift)
}

/** A page's own keys: Reload, the address, its bookmark, Back and Forward, find, how large it is drawn; Escape closes a find or the address typed. */
internal fun sitePress(p: KeyPress, store: Store, view: SiteView, s: Screen.Site, edit: () -> Unit, find: () -> Unit, done: () -> Unit, pic: String?, back: () -> Unit, starShown: Boolean): Boolean {
    when (p.k) {
        "r" -> view.reload()
        "l", "f6" -> edit()
        "d" -> { val on = !store.marked(view.at); store.mark(view.at, view.title, pic, on); if (!starShown) store.notice = if (on) tr("Bookmarked") else tr("Bookmark removed") }
        "[" -> back()
        "]" -> view.forward()
        "f" -> find()
        "=" -> s.zoom = (s.zoom + .1f).coerceAtMost(3f)
        "-" -> s.zoom = (s.zoom - .1f).coerceAtLeast(.3f)
        "0" -> s.zoom = 1f
        "esc" -> done()
        else -> return false
    }
    // Back to its own size: what was drawn larger is set back by the script too.
    if (p.k == "0") store.scope.launch { runCatching { view.eval(zoomScript(1f)) } }
    return p.k != "esc" || true
}
/** The page drawn [z] times its size. */
internal fun zoomScript(z: Float) = "document.documentElement.style.zoom='${(z * 100).toInt()}%'"

/** The tabs' keys: a new tab, closing one, the one closed brought back, the next and the one before, tab 1 to 8 and the last, the bookmarks bar. */
private fun tabsPress(p: KeyPress, store: Store, chrome: TabsChrome): Boolean {
    when {
        p.k == "t" && p.shift -> store.reopenTab()
        p.k == "t" -> chrome.newTab()
        p.k == "w" -> store.openTabs.front?.let { store.closeTab(it.id) }
        p.k == "tab" -> store.nextTab(if (p.shift) -1 else 1)
        p.k.length == 1 && p.k[0] in '1'..'9' -> store.tabNumber(p.k[0] - '1')
        p.k == "b" && p.shift -> store.setPrefs { it.copy(browser = it.browser.copy(marksBar = !it.browser.marksBar)) }
        else -> return false
    }
    return true
}

/**
 * The Browser's tabs, on computers and phones: the one in front, its page or a new tab's start; a computer's strip of tabs above
 * its bar and the bookmarks under it; a phone's number of tabs in its dock, opening the switcher. Left with its cross, they stay.
 */
@Composable
fun BrowserWindow(nav: Nav) {
    val store = LocalStore.current; val wide = LocalWide.current
    val o = store.openTabs
    val front = o.front
    // None left: the Browser is left, its start the Browser's tab.
    LaunchedEffect(front == null) { if (front == null) { BrowserSession.over = 0; nav.stack.remove(Screen.Browse) } }
    // A space opened or locked meanwhile: its tabs aren't this one's.
    val spaceId = store.space?.file?.id
    val came = remember { spaceId }
    LaunchedEffect(spaceId) { if (spaceId != came) { BrowserSession.over = 0; nav.stack.remove(Screen.Browse) } }
    DisposableEffect(Unit) { onDispose { if (Screen.Browse !in nav.stack) { BrowserSession.over = 0; BrowserSession.sleepAll() } } }
    if (front == null) return
    val computer = top(store, wide)
    val leave = { BrowserSession.left = true; BrowserSession.over = 0; nav.stack.remove(Screen.Browse); Unit }
    val newTab = { store.openTab(); BrowserSession.over = 0 }
    val openHere: (String) -> Unit = { url ->
        BrowserSession.over = 0
        val t = store.openTabs.front
        if (t == null || t.fresh) { if (t == null) store.openTab(url) else store.tabWent(t.id, url, hostIn(url)?.removePrefix("www.").orEmpty(), t.back) }
        else BrowserSession.holder(t).view?.go(url) ?: run { BrowserSession.sleep(t.id); store.tabWent(t.id, url, hostIn(url)?.removePrefix("www.").orEmpty(), t.back + t.url) }
    }
    val openNew: (String) -> Unit = { url -> store.openTab(url, behind = true); store.notice = tr("Opened in a new tab") }
    val chrome = TabsChrome(
        strip = if (computer) ({ TabStrip(store, nav, o, leave, newTab) }) else null,
        marksBar = if (computer && store.prefs.browser.marksBar) ({ MarksBar(store, nav, openHere, openNew) }) else null,
        count = { TabCount(o.tabs.size) { BrowserSession.over = 1 } },
        leave = leave, newTab = newTab, showMarks = { BrowserSession.over = 2 }, over = BrowserSession.over != 0,
    )
    val press: (KeyPress) -> Boolean = { p -> tabsPress(p, store, chrome) }
    DisposableEffect(press) { BrowserKeys.tabs = press; onDispose { if (BrowserKeys.tabs === press) BrowserKeys.tabs = null } }
    LaunchedEffect(front.id) { BrowserSession.woke(front.id, if (store.platform.mobile) 2 else 4) }
    // What plays in each awake tab, looked at now and then: a tab sounding is marked, and kept awake.
    LaunchedEffect(Unit) {
        while (true) {
            delay(3000)
            for (t in store.openTabs.tabs) if (BrowserSession.awake(t.id)) {
                val v = BrowserSession.holder(t).view ?: continue
                // Its site muted: what began on a page loaded since is silenced too.
                if (siteMuted(t.url)) runCatching { v.eval(MUTE) }
                val on = runCatching { v.eval(SOUNDING) }.getOrNull()?.contains("true") == true
                if (BrowserSession.sounding[t.id] != on) BrowserSession.sounding[t.id] = on
            }
        }
    }
    // A site muted or heard again: every awake tab of it at once (the one in front's own page does so too).
    val muted = BrowserSession.muted.toList()
    LaunchedEffect(muted) {
        for (t in store.openTabs.tabs) if (BrowserSession.awake(t.id)) {
            val v = BrowserSession.holder(t).view ?: continue
            runCatching { v.eval(if (siteMuted(t.url)) MUTE else UNMUTE) }
        }
    }
    // A tab's menu where it is gone (closed meanwhile), or the Browser no longer in front.
    LaunchedEffect(o.tabs.map { it.id }) { if (BrowserSession.tabMenu?.first?.let { id -> o.tabs.none { it.id == id } } == true) BrowserSession.tabMenu = null }
    DisposableEffect(Unit) { onDispose { BrowserSession.tabMenu = null } }
    store.platform.BackHandler(BrowserSession.over != 0 || BrowserSession.tabMenu != null) { if (BrowserSession.tabMenu != null) BrowserSession.tabMenu = null else BrowserSession.over = 0 }
    Box(Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { e -> e.type == KeyEventType.KeyDown && pressOf(e, store.platform)?.let(press) == true }) {
        key(front.id) {
            if (front.fresh) NewTabPage(nav, chrome, openHere)
            else SiteBrowser(BrowserSession.holder(front), nav, chrome)
        }
        // A tab's menu over a new tab's start (a page's own hangs over its page, in SiteBrowser).
        if (front.fresh && computer) BrowserSession.tabMenu?.let { (id, r) -> o.tabs.firstOrNull { it.id == id }?.let { t ->
            val d = androidx.compose.ui.platform.LocalDensity.current
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { BrowserSession.tabMenu = null } })
            with(d) { TabDrop(store, t, store.platform.deviceName.startsWith("Mac"), { BrowserSession.tabMenu = null }, Modifier.offset(r.left.toDp(), r.bottom.toDp() + 6.dp)) }
        } }
        when (BrowserSession.over) {
            1 -> TabSwitcher(store, nav, o, openHere, newTab)
            2 -> MarksPage(store, nav, openHere, openNew) { BrowserSession.over = 0 }
        }
    }
}

/** Whether the page plays sound now. */
private const val SOUNDING = "String(Array.prototype.some.call(document.querySelectorAll('video,audio'),function(m){return !m.paused && (!m.muted || m.__slm) && m.volume > 0}))"

/**
 * A computer's tabs along the top: the cross that leaves the Browser, the pinned (their pictures alone, no cross), then each other tab
 * (its picture, name, 🔊 while it sounds: pressed, its site muted; its cross), and + for a new one. Right-clicked or held, a tab's menu.
 */
@Composable
private fun TabStrip(store: Store, nav: Nav, o: OpenTabs, leave: () -> Unit, newTab: () -> Unit) {
    val type = LocalType.current
    // Where each tab is drawn: its menu hangs from it.
    val where = remember { HashMap<Long, androidx.compose.ui.geometry.Rect>() }
    val menuOf = { t: OpenTab -> BrowserSession.tabMenu = where[t.id]?.let { t.id to it } }
    Row(Modifier.fillMaxWidth().height(40.dp).focusGroup(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        RoundKey(Icons.close, tr("Close the Browser"), lit = true) { leave() }
        val pinned = o.tabs.filter { it.pinned }; val others = o.tabs.filter { !it.pinned }
        if (pinned.isNotEmpty()) {
            val along = rememberLazyListState()
            val arr = rememberRowArranging(along, PINNED_WIDTH, 4.dp, { store.openTabs.tabs.filter { it.pinned }.map { it.id.toString() } }, grabs = true) { store.arrangeTabs(it) }
            val shown = arr.shown(pinned) { it.id.toString() }
            LazyRow(Modifier.widthIn(max = (PINNED_WIDTH + 4.dp) * 12), along, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                items(shown, key = { it.id }) { t ->
                    val k = t.id.toString(); val on = t.id == o.at; val me = k == arr.moving
                    Box(arranged(arr, k, Unit).width(PINNED_WIDTH).onGloballyPositioned { where[t.id] = it.boundsInRoot() }) {
                        Box(Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(12.dp))
                            .pressable(12.dp, onLong = { menuOf(t) }) { if (arr.moving != null) { if (me) arr.done() else arr.moving = k } else store.chooseTab(t.id) }
                            .background(if (on) Color.White.copy(alpha = if (Ink.light) .8f else .14f) else Color.White.copy(alpha = if (Ink.light) .35f else .05f), RoundedCornerShape(12.dp))
                            .then(if (me) Modifier.border(2.dp, Ink.pandan, RoundedCornerShape(12.dp)) else if (on) Modifier.border(1.5.dp, Ink.pandan.copy(alpha = .55f), RoundedCornerShape(12.dp)) else Modifier)
                            .semanticsSaid(t.label()), Alignment.Center) {
                            TabPicture(t, 18.dp)
                            // Sounding: a dot in the accent; its site muted, the sign of it.
                            if (siteMuted(t.url)) Box(Modifier.align(Alignment.TopEnd).padding(3.dp).size(13.dp).background(Ink.base, RoundedCornerShape(7.dp)), Alignment.Center) { Icon(Icons.mute, 9.dp, Ink.mute) }
                            else if (BrowserSession.sounding[t.id] == true) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(7.dp).background(Ink.pandan, RoundedCornerShape(4.dp)))
                        }
                        ArrangeArrows(arr, k)
                    }
                }
            }
            Box(Modifier.size(1.dp, 20.dp).background(Ink.line))
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val n = maxOf(1, others.size)
            // As wide as Chrome's, narrower as there are more, down to their pictures alone.
            val w = ((maxWidth - 48.dp) / n - 4.dp).coerceIn(44.dp, 230.dp)
            val along = rememberLazyListState()
            val arr = rememberRowArranging(along, w, 4.dp, { store.openTabs.tabs.filter { !it.pinned }.map { it.id.toString() } }, grabs = true) { store.arrangeTabs(it) }
            val shown = arr.shown(others) { it.id.toString() }
            LaunchedEffect(o.at) { shown.indexOfFirst { it.id == o.at }.takeIf { it >= 0 }?.let { runCatching { along.animateScrollToItem(it) } } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                LazyRow(Modifier.weight(1f, fill = false).mouseDrags(along), along, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(shown, key = { it.id }) { t ->
                        val k = t.id.toString(); val on = t.id == o.at; val me = k == arr.moving
                        Box(arranged(arr, k, Unit).width(w).onGloballyPositioned { where[t.id] = it.boundsInRoot() }) {
                            Row(Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(12.dp))
                                .pressable(12.dp, onLong = { menuOf(t) }) { if (arr.moving != null) { if (me) arr.done() else arr.moving = k } else store.chooseTab(t.id) }
                                .background(if (on) Color.White.copy(alpha = if (Ink.light) .8f else .14f) else Color.White.copy(alpha = if (Ink.light) .35f else .05f), RoundedCornerShape(12.dp))
                                .then(if (me) Modifier.border(2.dp, Ink.pandan, RoundedCornerShape(12.dp)) else Modifier).padding(horizontal = 10.dp),
                                Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                                TabPicture(t, 18.dp)
                                if (w >= 90.dp) Txt(t.label(), type.small.copy(color = if (on) Ink.ivory else Ink.mute, fontWeight = FontWeight.SemiBold), Modifier.weight(1f), 1)
                                if (w >= 90.dp) SoundKey(t, 20.dp)
                                if (w >= 90.dp || on) Box(Modifier.size(20.dp).clip(RoundedCornerShape(10.dp)).pressable(10.dp) { store.closeTab(t.id) }, Alignment.Center) { Icon(Icons.close, 11.dp, Ink.mute) }
                            }
                            ArrangeArrows(arr, k)
                        }
                    }
                }
                Spacer(Modifier.width(6.dp))
                RoundKey(Icons.plus, tr("New tab")) { newTab() }
            }
        }
    }
}
private val PINNED_WIDTH = 44.dp

/** A tab's 🔊 while it sounds, or its site's muted sign: pressed, its site muted or heard again, as Chrome's. */
@Composable
private fun SoundKey(t: OpenTab, size: androidx.compose.ui.unit.Dp) {
    val muted = siteMuted(t.url)
    if (!muted && BrowserSession.sounding[t.id] != true) return
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 2)).pressable(size / 2) { muteSite(t.url, !muted) }.semanticsSaid(if (muted) tr("Unmute site") else tr("Mute site")), Alignment.Center) {
        Icon(if (muted) Icons.mute else Icons.sound, size * .62f, if (muted) Ink.mute else Ink.pandan)
    }
}

/** A tab's name as it shows: its page's, its site's, or New tab. */
@Composable
private fun OpenTab.label() = if (fresh) tr("New tab") else name.ifBlank { hostIn(url)?.removePrefix("www.") ?: url }

/** A tab's picture: its site's, or a new tab's search sign. */
@Composable
private fun TabPicture(t: OpenTab, size: androidx.compose.ui.unit.Dp) {
    if (t.fresh) Icon(Icons.search, size, Ink.pandan) else Logo(hostIn(t.url)?.let { "https://$it/favicon.ico" }, hostIn(t.url) ?: t.name, size)
}

/** A phone's: how many tabs are open, in a rounded square, opening the switcher. */
@Composable
private fun TabCount(n: Int, onClick: () -> Unit) {
    val type = LocalType.current
    Box(Modifier.pressable(20.dp, onClick = onClick).size(40.dp).semanticsSaid(tr("Your tabs")), Alignment.Center) {
        Box(Modifier.size(22.dp).border(2.dp, Ink.ivory, RoundedCornerShape(6.dp)), Alignment.Center) { Txt(if (n > 99) ":D" else n.toString(), type.small.copy(color = Ink.ivory, fontWeight = FontWeight.Black)) }
    }
}
private fun Modifier.semanticsSaid(said: String) = semantics { contentDescription = said }
/** Pressed anywhere here: [f] (what is under it isn't). */
private fun Modifier.pressableBare(f: () -> Unit) = pointerInput(Unit) { detectTapGestures { f() } }
/** Dragged sideways by a finger or a mouse, it follows and fades; let go past a third of its width, or flung, it goes ([gone]). Up and down stay the page's. */
internal fun Modifier.swipeSideways(key: Any?, gone: () -> Unit): Modifier = composed {
    val x = remember(key) { androidx.compose.animation.core.Animatable(0f) }
    val scope = rememberCoroutineScope()
    val goneNow by rememberUpdatedState(gone)
    graphicsLayer { translationX = x.value; alpha = (1f - kotlin.math.abs(x.value) / size.width.coerceAtLeast(1f)).coerceIn(0f, 1f) }
        .pointerInput(key) {
            val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
            detectHorizontalDragGestures(onDragStart = { tracker.resetTracking() }, onDragCancel = { scope.launch { x.animateTo(0f) } }, onDragEnd = {
                val v = tracker.calculateVelocity().x; val w = size.width.toFloat()
                if (kotlin.math.abs(x.value) > w / 3 || kotlin.math.abs(v) > 1200f && kotlin.math.sign(v) == kotlin.math.sign(x.value)) scope.launch { x.animateTo(kotlin.math.sign(x.value) * w * 1.2f, androidx.compose.animation.core.tween(160)); goneNow() }
                else scope.launch { x.animateTo(0f) }
            }) { ch, d -> tracker.addPosition(ch.uptimeMillis, ch.position); ch.consume(); scope.launch { x.snapTo(x.value + d) } }
        }
}

/** A computer's bookmarks bar: as many as fit, and All bookmarks at its end. Pressed, one opens in this tab; held, its menu. */
@Composable
private fun MarksBar(store: Store, nav: Nav, open: (String) -> Unit, openNew: (String) -> Unit) {
    val type = LocalType.current
    val marks = store.marks
    Row(Modifier.fillMaxWidth().height(30.dp).padding(horizontal = 6.dp).focusGroup(), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        if (marks.isEmpty()) Txt(tr("Bookmark a page with the star, and it shows here"), type.small, Modifier.weight(1f).padding(horizontal = 6.dp), 1)
        else Row(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
            for (m in marks.take(24)) Row(Modifier.clip(RoundedCornerShape(14.dp)).pressable(14.dp, onLong = { markSheet(store, nav, m, open, openNew) }) { open(m.url) }.padding(start = 6.dp, end = 10.dp).height(28.dp),
                Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                Logo(hostIn(m.url)?.let { "https://$it/favicon.ico" }, hostIn(m.url) ?: m.name, 16.dp)
                Txt(m.name.ifBlank { hostIn(m.url).orEmpty() }.take(28), type.small.copy(color = Ink.ivory, fontWeight = FontWeight.SemiBold), maxLines = 1)
            }
        }
        Row(Modifier.clip(RoundedCornerShape(14.dp)).pressable(14.dp) { BrowserSession.over = 2 }.padding(horizontal = 10.dp).height(28.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Icon(Icons.folder, 15.dp, Ink.mute)
            Txt(tr("All bookmarks"), type.small.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
        }
    }
}

/** What can be done with a bookmark: opened here or in a new tab, its address copied, its name changed, taken away. */
private fun markSheet(store: Store, nav: Nav, m: SitePin, open: ((String) -> Unit)?, openNew: ((String) -> Unit)?, rename: (() -> Unit)? = null, arrange: (() -> Unit)? = null) {
    nav.sheet = menuOf(m.name.ifBlank { hostIn(m.url).orEmpty() }, hostIn(m.url), listOf(
        open?.let { o -> Doing(tr("Open"), Icons.globe) { o(m.url) } },
        openNew?.let { o -> Doing(tr("Open in a new tab"), Icons.newTab) { o(m.url) } },
        Doing(tr("Copy the address"), Icons.copy) { if (store.platform.copy(m.url)) store.notice = tr("Copied") },
        rename?.let { r -> Doing(tr("Change its name"), Icons.edit, 2) { r() } },
        arrange?.let { a -> Doing(tr("Move"), Icons.grid, 2) { a() } },
        Doing(tr("Remove the bookmark"), Icons.bin, danger = true) { store.mark(m.url, m.name, m.pic, false) },
    ), main = open != null) { Logo(hostIn(m.url)?.let { "https://$it/favicon.ico" }, hostIn(m.url) ?: m.name, 56.dp) }
}

/** The star in the address: the page bookmarked (filled, in the accent) or not; pressed, it is, or isn't any more. It says so itself:
 *  filled, it pops and a ring goes out from it; emptied, it shrinks back (the address stays as it is, no notice over it). */
@Composable
internal fun StarKey(store: Store, url: String, name: String, pic: String?) {
    val on = store.marked(url)
    val pop = remember { androidx.compose.animation.core.Animatable(1f) }
    val ring = remember { androidx.compose.animation.core.Animatable(0f) }
    var was by remember(url) { mutableStateOf(on) }
    LaunchedEffect(on) {
        if (on == was) return@LaunchedEffect
        was = on
        if (store.light) return@LaunchedEffect
        launch { if (on) { ring.snapTo(0f); ring.animateTo(1f, androidx.compose.animation.core.tween(420)) } }
        pop.snapTo(if (on) .55f else 1.2f)
        pop.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = .38f, stiffness = 520f))
    }
    val lit by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, androidx.compose.animation.core.tween(if (store.light) 0 else 200))
    val tint = androidx.compose.ui.graphics.lerp(Ink.mute, Ink.pandan, lit)
    Box(Modifier.clip(RoundedCornerShape(16.dp)).pressable(16.dp) { store.mark(url, name, pic, !on) }
        .size(32.dp).background(Ink.pandan.copy(alpha = .16f * lit), RoundedCornerShape(16.dp)).semanticsSaid(if (on) tr("Remove the bookmark") else tr("Bookmark this page")), Alignment.Center) {
        if (ring.value in .001f..0.999f) Box(Modifier.size(32.dp).graphicsLayer { val k = .5f + ring.value * .5f; scaleX = k; scaleY = k; alpha = 1f - ring.value }
            .border(2.dp, Ink.pandan, RoundedCornerShape(16.dp)))
        Box(Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value }) { Icon(if (on) Icons.starOn else Icons.star, 17.dp, tint) }
    }
}

/** The address typed in the bar's place: Enter goes there (or searches for the words), Escape or leaving it puts the page's back. */
@Composable
internal fun AddressField(text: TextFieldState, modifier: Modifier, go: (String) -> Unit, done: () -> Unit) {
    val store = LocalStore.current
    val f = remember { FocusRequester() }
    LaunchedEffect(Unit) { f.take() }
    Field(text, tr("Search or type an address"), modifier.height(40.dp).focusRequester(f).onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { done(); true } else false },
        androidx.compose.ui.text.input.ImeAction.Go, icon = Icons.globe, badge = store.prefs.engineName(), onClear = { text.clearText() }) { go(text.text.toString()) }
}

/** Finding words on the page: each next one lit by the page itself (its own find), how many there are; Escape or the cross closes it. */
@Composable
internal fun FindBar(view: SiteView, close: () -> Unit) {
    val type = LocalType.current; val store = LocalStore.current
    val text = rememberTextFieldState()
    val q = text.text.toString()
    var count by remember { mutableStateOf<Int?>(null) }
    val f = remember { FocusRequester() }
    LaunchedEffect(Unit) { f.take() }
    fun next(back: Boolean) = store.scope.launch { if (q.isNotBlank()) runCatching { view.eval("window.find(${quoted(q)}, false, $back, true)") } }
    LaunchedEffect(q) { delay(250); count = if (q.isBlank()) null else runCatching { view.eval(countScript(q))?.trim('"')?.toIntOrNull() }.getOrNull(); if (q.isNotBlank()) next(false) }
    Row(Modifier.fillMaxWidth().glassy(RoundedCornerShape(22.dp)).padding(horizontal = 6.dp, vertical = 4.dp).focusGroup(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Field(text, tr("Find on the page"), Modifier.weight(1f).focusRequester(f).onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { close(); true } else false },
            androidx.compose.ui.text.input.ImeAction.Search, icon = Icons.search, onClear = { text.clearText() }) { next(false) }
        count?.let { Txt(if (it == 0) tr("Not found") else tr("{1} found", it), type.small, maxLines = 1) }
        RoundKey(Icons.back, tr("Previous"), Modifier.size(36.dp)) { next(true) }
        RoundKey(Icons.forward, tr("Next"), Modifier.size(36.dp)) { next(false) }
        RoundKey(Icons.close, tr("Close"), Modifier.size(36.dp)) { close() }
    }
}
private fun quoted(s: String) = kotlinx.serialization.json.JsonPrimitive(s).toString()
/** How many times [q] is on the page, as its words show. */
private fun countScript(q: String) = "String((document.body.innerText.toLowerCase().split(${quoted(q.lowercase())}).length - 1))"

/** A new tab: its start, the Browser's (the box, your websites, bookmarks, pages opened lately), under the tabs' strip and with a computer's bar of keys. */
@Composable
private fun NewTabPage(nav: Nav, chrome: TabsChrome, open: (String) -> Unit) {
    val store = LocalStore.current; val wide = LocalWide.current
    val computer = top(store, wide)
    var drawer by remember { mutableStateOf(false) }
    var keyAt by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var at by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val more = { newTabSheet(store, nav, chrome) }
    val text = rememberTextFieldState()
    Box(Modifier.fillMaxSize().ground().onGloballyPositioned { at = it.boundsInRoot() }) {
        Column(Modifier.fillMaxSize()) {
            if (computer) Column(Modifier.fillMaxWidth().clearOfTop().padding(10.dp), Arrangement.spacedBy(6.dp)) {
                chrome.strip?.invoke()
                Row(Modifier.fillMaxWidth().glassy(RoundedCornerShape(26.dp)).padding(horizontal = 6.dp, vertical = 5.dp).focusGroup(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    // The address, as Chrome's new tab has it: the keys go to it at once.
                    val f = remember { FocusRequester() }
                    LaunchedEffect(Unit) { f.take() }
                    Field(text, tr("Search or type an address"), Modifier.weight(1f).height(40.dp).focusRequester(f), androidx.compose.ui.text.input.ImeAction.Go,
                        icon = Icons.globe, badge = store.prefs.engineName(), onClear = { text.clearText() }) { browserGoes(text.text.toString(), store.prefs)?.let { open(it); text.clearText() } }
                    DownloadsKey(store, drawer, Modifier.onGloballyPositioned { keyAt = it.boundsInRoot() }) { drawer = !drawer }
                    RoundKey(Icons.dots, tr("More")) { more() }
                }
                chrome.marksBar?.invoke()
            }
            Box(Modifier.weight(1f)) { StartPage(nav, text, field = !computer, open) }
            if (!computer) Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp).glassy(RoundedCornerShape(26.dp)).padding(6.dp).focusGroup(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                RoundKey(Icons.close, tr("Close"), lit = true) { chrome.leave() }
                chrome.count()
                DownloadsKey(store, drawer) { drawer = !drawer }
                RoundKey(Icons.dots, tr("More"), flat = true) { more() }
            }
        }
        if (drawer) {
            val k = keyAt; val a = at
            val place = if (computer && k != null && a != null) with(androidx.compose.ui.platform.LocalDensity.current) { Modifier.align(Alignment.TopEnd).padding(end = (a.right - k.right).coerceAtLeast(0f).toDp()).offset(y = (k.bottom - a.top).toDp() + 8.dp) }
                else Modifier.align(Alignment.BottomCenter).padding(bottom = 90.dp)
            DownloadsDrawer(store, nav, place.width(340.dp))
        }
    }
}

/** A new tab's menu: the bookmarks, the one closed brought back, closing this one. */
private fun newTabSheet(store: Store, nav: Nav, chrome: TabsChrome) {
    nav.sheet = menuOf(tr("New tab"), null, listOf(
        Doing(tr("Bookmarks"), Icons.bookmark) { chrome.showMarks() },
        if (store.openTabs.closed.isNotEmpty()) Doing(tr("Bring back the closed tab"), Icons.turn) { store.reopenTab() } else null,
        Doing(tr("Close the tab"), Icons.close, 2) { store.openTabs.front?.let { store.closeTab(it.id) } },
    ), art = null)
}

/** A phone's tabs, all at once: a card for each (its page's picture, its name), Tabs | Bookmarks above, New tab and Close all beneath. */
@Composable
private fun TabSwitcher(store: Store, nav: Nav, o: OpenTabs, open: (String) -> Unit, newTab: () -> Unit) {
    val type = LocalType.current
    var which by remember { mutableStateOf(0) }
    // The tab held: its menu (a sheet); Move lifts it in the grid to be arranged.
    var held by remember { mutableStateOf<OpenTab?>(null) }
    var arranging by remember { mutableStateOf<GridArranging?>(null) }
    var moving by remember { mutableStateOf(false) }
    val closeHeld = { held = null; if (!moving) arranging?.takeIf { it.moving != null && it.dragKey == null }?.done(); moving = false }
    store.platform.BackHandler(held != null) { closeHeld() }
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().ground().clearOfTop()) {
        Row(Modifier.fillMaxWidth().padding(16.dp, 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            SlidingChoice(listOf(counted(o.tabs.size, "tab"), tr("Bookmarks")), which, Modifier.weight(1f, fill = false)) { which = it }
            Spacer(Modifier.weight(1f))
            Button(tr("Done")) { BrowserSession.over = 0 }
        }
        if (which == 1) { Box(Modifier.weight(1f)) { MarksList(store, nav, open, { url -> store.openTab(url); BrowserSession.over = 0 }) }; return@Column }
        // The pinned: their pictures in a row above the others, the one in front lit; pressed, it; held, its menu.
        val pinned = o.tabs.filter { it.pinned }; val others = o.tabs.filter { !it.pinned }
        if (pinned.isNotEmpty()) {
            Row(Modifier.padding(start = 18.dp, top = 4.dp, bottom = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Icon(Icons.pin, 13.dp, Ink.mute)
                Txt(tr("Pinned"), type.small.copy(fontWeight = FontWeight.Bold), maxLines = 1)
            }
            LazyRow(Modifier.fillMaxWidth().focusGroup(), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(pinned, key = { it.id }) { t ->
                    val on = t.id == o.at; val shape = RoundedCornerShape(16.dp)
                    Box(Modifier.padding(4.dp).size(56.dp).clip(shape).pressable(16.dp, onLong = { held = t }) { store.chooseTab(t.id); BrowserSession.over = 0 }
                        .background(Ink.raised, shape).border(if (on) 2.dp else 1.dp, if (on) Ink.pandan else Ink.line, shape).semanticsSaid(t.label()), Alignment.Center) {
                        TabPicture(t, 28.dp)
                        if (siteMuted(t.url) || BrowserSession.sounding[t.id] == true) Box(Modifier.align(Alignment.BottomEnd).padding(3.dp).size(18.dp).background(if (siteMuted(t.url)) Ink.base else Ink.pandan, RoundedCornerShape(9.dp)), Alignment.Center) {
                            Icon(if (siteMuted(t.url)) Icons.mute else Icons.sound, 11.dp, if (siteMuted(t.url)) Ink.mute else Ink.base)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val columns = if (maxWidth > 600.dp) 3 else 2
            val w = (maxWidth - 24.dp - 10.dp * (columns - 1)) / columns
            val arr = rememberGridArranging(grid, columns, w, 10.dp, 10.dp, { store.openTabs.tabs.filter { !it.pinned }.map { it.id.toString() } }) { store.arrangeTabs(it) }
            arranging = arr
            // Dragged once held: the menu gives way to the arranging.
            LaunchedEffect(arr.dragKey) { if (arr.dragKey != null) { moving = true; held = null } }
            val shown = arr.shown(others) { it.id.toString() }
            LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize().focusGroup(), grid, contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 110.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                gridItemsIndexed(shown, key = { _, t -> t.id }) { _, t ->
                    val k = t.id.toString(); val me = k == arr.moving
                    Box(arranged(arr, k, Unit).width(w)) {
                        TabCard(t, t.id == o.at, me, { if (arr.moving != null) { if (me) arr.done() else arr.moving = k } else { store.chooseTab(t.id); BrowserSession.over = 0 } }, { arr.hold(k); held = t }) { store.closeTab(t.id) }
                        ArrangeArrows(arr, k)
                    }
                }
                val there = store.tabsElsewhere
                if (there.isNotEmpty()) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(columns) }) {
                    Column(Modifier.padding(top = 14.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(16.dp)).padding(12.dp), Arrangement.spacedBy(6.dp)) {
                        Txt(tr("On your other devices"), type.small.copy(fontWeight = FontWeight.Bold))
                        for ((device, pages) in there) for (pg in pages.take(10)) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).pressable(10.dp) { store.openTab(pg.url); BrowserSession.over = 0 }.padding(6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                            Logo(hostIn(pg.url)?.let { "https://$it/favicon.ico" }, hostIn(pg.url) ?: pg.name, 20.dp)
                            Txt(pg.name.ifBlank { hostIn(pg.url).orEmpty() }, type.label, Modifier.weight(1f), 1)
                            Txt(device, type.small, maxLines = 1)
                        }
                    }
                }
            }
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(12.dp).glassy(RoundedCornerShape(26.dp)).padding(6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Button(tr("Close all")) { store.closeTabs { _, _ -> true } }
                Button(tr("New tab"), Icons.plus, Look.Primary) { newTab() }
            }
        }
    }
    TabSheet(store, held, { t -> moving = true; arranging?.hold(t.id.toString()) }) { closeHeld() }
    }
}

/** A tab in the switcher: its page's picture (its site's where it gives none), its name and site, a cross; swiped sideways, it closes. */
@Composable
private fun TabCard(t: OpenTab, front: Boolean, moving: Boolean, onClick: () -> Unit, onLong: () -> Unit, close: () -> Unit) {
    val type = LocalType.current
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxWidth().swipeSideways(t.id) { close() }.clip(shape).pressable(16.dp, onLong = onLong, onClick = onClick).background(Ink.raised, shape)
        .border(if (front || moving) 2.5.dp else 1.dp, if (front || moving) Ink.pandan else Ink.line, shape)) {
        Row(Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            TabPicture(t, 16.dp)
            Txt(t.label(), type.small.copy(color = Ink.ivory, fontWeight = FontWeight.SemiBold), Modifier.weight(1f), 1)
            SoundKey(t, 24.dp)
            Box(Modifier.size(24.dp).clip(RoundedCornerShape(12.dp)).pressable(12.dp) { close() }, Alignment.Center) { Icon(Icons.close, 12.dp, Ink.mute) }
        }
        Box(Modifier.fillMaxWidth().height(130.dp).background(Ink.base), Alignment.Center) {
            if (t.pic != null) Poster(directTitle(t.url, t.name), 400.dp, 130.dp, url = t.pic, radius = 0.dp) {}
            else if (t.fresh) Icon(Icons.search, 30.dp, Ink.mute)
            else Logo(hostIn(t.url)?.let { "https://$it/favicon.ico" }, hostIn(t.url) ?: t.name, 44.dp)
        }
    }
}

/** All the bookmarks, over the tabs (a computer's All bookmarks, a phone's menu): found by what is typed, arranged, opened. */
@Composable
private fun MarksPage(store: Store, nav: Nav, open: (String) -> Unit, openNew: (String) -> Unit, close: () -> Unit) {
    val type = LocalType.current; val wide = LocalWide.current
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .55f)).pressableBare { close() }, if (wide) Alignment.TopEnd else Alignment.BottomCenter) {
        Column(Modifier.clearOfTop().navigationBarsPadding().padding(if (wide) 16.dp else 0.dp).padding(top = if (wide) 96.dp else 40.dp).widthIn(max = 460.dp).fillMaxWidth().fillMaxHeight(if (wide) .86f else 1f)
            .background(Ink.panel, RoundedCornerShape(24.dp)).border(1.dp, Ink.line, RoundedCornerShape(24.dp)).pressableBare {}.padding(14.dp), Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(tr("Bookmarks"), type.row, Modifier.weight(1f), 1)
                Button(tr("Done")) { close() }
            }
            MarksList(store, nav, open, openNew)
        }
    }
}

/** The bookmarks as lines: a box that finds them, each opened when pressed, held to arrange (as a planner's page is) or for its menu. */
@Composable
private fun MarksList(store: Store, nav: Nav, open: (String) -> Unit, openNew: (String) -> Unit) {
    val type = LocalType.current
    val text = rememberTextFieldState()
    val q = text.text.toString().trim()
    val all = store.marks
    var renaming by remember { mutableStateOf<SitePin?>(null) }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp), Arrangement.spacedBy(10.dp)) {
        renaming?.let { m ->
            // Its name changed here: Save keeps it, Cancel leaves it as it was.
            val name = remember(m) { TextFieldState(m.name) }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Field(name, tr("Change its name"), Modifier.weight(1f), androidx.compose.ui.text.input.ImeAction.Done) { store.renameMark(m.url, name.text.toString()); renaming = null }
                Button(tr("Save"), null, Look.Primary) { store.renameMark(m.url, name.text.toString()); renaming = null }
                Button(tr("Cancel")) { renaming = null }
            }
        }
        Field(text, if (all.isEmpty()) tr("Bookmarks") else tr("Find in {1}", counted(all.size, "bookmark")), Modifier.fillMaxWidth(), icon = Icons.search, onClear = { text.clearText() }) {}
        if (all.isEmpty()) { Txt(tr("Bookmark a page with the star, and it shows here"), type.small, maxLines = 3); return@Column }
        val found = if (q.isEmpty()) all else all.filter { it.name.contains(q, true) || it.url.contains(q, true) }
        val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val w = maxWidth
            val arr = rememberGridArranging(grid, 1, w, 0.dp, 6.dp, { found.map { it.url } }) { if (q.isEmpty()) store.arrangeMarks(it) }
            val shown = arr.shown(found) { it.url }
            Column {
                if (arr.moving != null) Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Txt(tr("Drag it into place, or use the arrows"), type.small, Modifier.weight(1f), 2)
                    Button(tr("Done"), Icons.check, Look.Primary) { arr.done() }
                }
                LazyVerticalGrid(GridCells.Fixed(1), Modifier.fillMaxSize().focusGroup(), grid, contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    gridItemsIndexed(shown, key = { _, m -> m.url }) { _, m ->
                        val me = m.url == arr.moving
                        Box(arranged(arr, m.url, Unit).width(w)) {
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).pressable(14.dp, onLong = { markSheet(store, nav, m, open, openNew, { renaming = m }, if (q.isEmpty() && all.size > 1) ({ arr.hold(m.url) }) else null) }) {
                                if (arr.moving != null) { if (me) arr.done() else arr.moving = m.url } else open(m.url)
                            }.background(Ink.raised, RoundedCornerShape(14.dp)).then(if (me) Modifier.border(2.dp, Ink.pandan, RoundedCornerShape(14.dp)) else Modifier).padding(horizontal = 12.dp, vertical = 9.dp),
                                Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                                Logo(hostIn(m.url)?.let { "https://$it/favicon.ico" }, hostIn(m.url) ?: m.name, 30.dp)
                                Column(Modifier.weight(1f)) {
                                    Txt(m.name.ifBlank { hostIn(m.url).orEmpty() }, type.label, maxLines = 1)
                                    Txt(hostIn(m.url)?.removePrefix("www.").orEmpty(), type.small, maxLines = 1)
                                }
                            }
                            ArrangeArrows(arr, m.url)
                        }
                    }
                }
            }
        }
    }
}
