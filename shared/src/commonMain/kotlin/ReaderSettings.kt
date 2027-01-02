package com.streamlah

import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.draggable
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The manga reader's settings, in the frame both readers' are in ([ReaderSheet]). This title's way of reading first (as its kind is read, or as chosen), then how pages look and are read, for
 * every title. [auto] is scrolling by itself, for now; [onAuto] turns it on or off.
 */
@Composable
internal fun ReaderPanel(r: Screen.Read, nav: Nav, guessed: Reading, mode: Reading, wide: Boolean, slices: Boolean, auto: Boolean, onAuto: (Boolean) -> Unit, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val tall = !LocalWide.current
    val p = store.prefs
    store.platform.BackHandler(true, onClose)
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    fun <T> LazyListScope.choice(name: String, all: List<T>, now: T, label: (T) -> String, modifier: Modifier = Modifier, f: (T) -> Unit) = item(name, SettingRow) {
        ChoiceLine(name, all, now, label, modifier = modifier, sheet = { nav.sheet = Sheet(name, null, all.map { x -> label(x) to { f(x) } }, all.indexOf(now).coerceAtLeast(0)) }, set = f)
    }
    val paged = mode != Reading.Strip
    ReaderSheet(onClose, androidx.compose.foundation.lazy.rememberLazyListState()) { _ ->
        heading(tr("This title"))
        // As its kind is read (removing what was chosen), or one of the ways.
        val chosen = p.readingOf[r.title.key]
        val ways = listOf<Reading?>(null) + Reading.entries
        choice(tr("Pages"), ways, chosen, { it?.label ?: tr("Automatic ({1})", guessed.label) }, modifier = Modifier.focusRequester(first)) { x ->
            store.setPrefs { it.copy(readingOf = if (x == null) it.readingOf - r.title.key else it.readingOf + (r.title.key to x)) }
        }
        heading(tr("For every title"))
        mangaLook(store, nav, paged, wide && !slices, Auto(auto, onAuto))
    }
}

/**
 * Both readers' settings, in one frame: solid, over the pages dimmed. Where the window is wide enough for the pages
 * beside it, a card at the side; else from the bottom, as high whatever is shown (it doesn't jump). [top] is what goes
 * between its name and its lines (the novel reader's parts); Back, its key or a tap beside it closes it.
 * It slides in and out; from the bottom it is a drawer, as the player's is: its top, or its lines once at their first, pulled down
 * takes it down with the finger; let go a third of the way, or flicked, it closes, else it goes back up.
 */
@Composable
internal fun ReaderSheet(onClose: () -> Unit, list: androidx.compose.foundation.lazy.LazyListState, top: @Composable ColumnScope.() -> Unit = {}, /** Given whether it is at the side, in a wide window. */ items: LazyListScope.(Boolean) -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    // How far out of sight it is (0: open, 1: gone), and its height as last laid out.
    var gone by remember { mutableFloatStateOf(1f) }
    val tall = remember { floatArrayOf(1f) }
    val moves = rememberCoroutineScope()
    val going = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    var shutting by remember { mutableStateOf(false) }
    val still = store.still || store.motion == Motion.None
    val left by rememberUpdatedState(onClose)
    fun slide(to: Float, speed: Float = 0f) {
        if (shutting) return
        shutting = to == 1f
        going[0]?.cancel()
        going[0] = moves.launch {
            if (still) gone = to else androidx.compose.animation.core.animate(gone, to, speed, androidx.compose.animation.core.tween(if (to == 1f) 180 else 260, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { x, _ -> gone = x.coerceIn(0f, 1f) }
            if (to == 1f) left()
        }
    }
    fun shut() = slide(1f)
    LaunchedEffect(Unit) { slide(0f) }
    // Pulled by [px], and let go at [speed] (pixels a second).
    fun pull(px: Float) { if (!shutting) { going[0]?.cancel(); gone = (gone + px / tall[0]).coerceIn(0f, 1f) } }
    fun letGo(speed: Float) { if (gone > 0f) slide(if (speed > 900f || gone > 1 / 3f) 1f else 0f, speed / tall[0]) }
    val byTop = androidx.compose.foundation.gestures.rememberDraggableState { pull(it) }
    val byList = remember { object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
        // Pulled down and then up again: the drawer goes back up before the lines move.
        override fun onPreScroll(available: Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): Offset {
            if (available.y >= 0 || gone <= 0f || source != androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput) return Offset.Zero
            val by = maxOf(available.y, -gone * tall[0]); pull(by); return Offset(0f, by)
        }
        // Down at the first line: what the lines couldn't scroll takes it down (a finger's, not a fling's).
        override fun onPostScroll(consumed: Offset, available: Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): Offset {
            if (available.y <= 0 || source != androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput) return Offset.Zero
            pull(available.y); return Offset(0f, available.y)
        }
        override suspend fun onPreFling(available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
            if (gone <= 0f) return androidx.compose.ui.unit.Velocity.Zero
            letGo(available.y); return available
        }
    } }
    store.platform.BackHandler(true, ::shut)
    BoxWithConstraints(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = .45f * (1f - gone)) }.pointerInput(Unit) { detectTapGestures { shut() } }) {
        val side = maxWidth > maxHeight && maxWidth >= 720.dp
        val shape = if (side) RoundedCornerShape(24.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        fun Modifier.slid() = layout { m, c ->
            val p = m.measure(c); tall[0] = p.height.toFloat().coerceAtLeast(1f)
            layout(p.width, p.height) { if (side) p.placeRelative((gone * p.width).toInt(), 0) else p.place(0, (gone * p.height).toInt()) }
        }
        Column((if (side) Modifier.align(Alignment.CenterEnd).slid().padding(12.dp).clearOfTop().navigationBarsPadding().width(420.dp).fillMaxHeight()
                else Modifier.align(Alignment.BottomCenter).slid().fillMaxWidth().height(maxHeight * .74f).nestedScroll(byList))
            .thickPane(shape, Ink.base).border(1.dp, Ink.line, shape).pointerInput(Unit) { detectTapGestures { } }.keepsFocus()) {
            Column(Modifier.fillMaxWidth().then(if (side) Modifier else Modifier.draggable(byTop, androidx.compose.foundation.gestures.Orientation.Vertical, onDragStopped = { letGo(it) })).padding(top = 16.dp)) {
                if (!side) Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 6.dp).size(40.dp, 5.dp).background(Ink.line, RoundedCornerShape(3.dp)))
                Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Txt(tr("Reader settings"), type.row, Modifier.weight(1f))
                    PlayerKey(Icons.close, tr("Close"), 40, Ink.ivory, ::shut)
                }
                top()
            }
            // A narrow panel, even in a wide window: its lines' notes wrap as a phone's do.
            CompositionLocalProvider(LocalWide provides false) {
                LazyColumn(Modifier.weight(1f).fillMaxWidth().scrollBar(list), list, contentPadding = PaddingValues(16.dp, 2.dp, 16.dp, 24.dp)) { grouped { items(side) } }
            }
        }
    }
}

/** What every page is drawn with: around it, the words beside it, its colours, and its margins cut away. */
@Immutable
internal class PageLook(val ground: Color, val ink: Color, val filter: ColorFilter?, val crop: Boolean, /** Each picture's margins (by its file), once found. */ val crops: MutableMap<String, Crop>, /** The back of a page's paper, as the filter has white. */ val paper: Color = Color.White)
internal val LocalPageLook = staticCompositionLocalOf { PageLook(Color.Black, Color.White, null, false, mutableMapOf()) }

/** [ground] the colour around the pages, [app] the app's own. */
internal fun groundOf(g: PageGround, app: Color) = if (g == PageGround.Theme) app else Color(g.colour)
/** Dark words on a light ground. */
internal fun inkOn(ground: Color) = if ((ground.red * .3f + ground.green * .59f + ground.blue * .11f) > .55f) Color(0xFF17181C) else Color.White

internal fun filterOf(f: PageFilter): ColorFilter? = when (f) {
    PageFilter.None -> null
    PageFilter.Gray -> ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
    PageFilter.Sepia -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
        .393f, .769f, .189f, 0f, 0f,
        .349f, .686f, .168f, 0f, 0f,
        .272f, .534f, .131f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f)))
    PageFilter.Invert -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
        -1f, 0f, 0f, 0f, 255f,
        0f, -1f, 0f, 0f, 255f,
        0f, 0f, -1f, 0f, 255f,
        0f, 0f, 0f, 1f, 0f)))
}

/** How much of a picture's width and height is plain margin on each side, 0 to 1. [None]: nothing to cut. */
@Immutable
internal data class Crop(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val none get() = this == None
    /** The width over the height of what is left, of a picture [shape] (its width over its height). */
    fun shape(shape: Float) = shape * (1f - left - right) / (1f - top - bottom)
    companion object { val None = Crop(0f, 0f, 0f, 0f) }
}

/**
 * A scanned page's plain margins: rows and columns from each edge that are all the colour of its corner, where that is
 * white or black (a few stray dots allowed). Never more than leaves 40% of a side, which would be a light drawing
 * rather than a margin; [Crop.None] where there is little or nothing to cut.
 */
internal fun bordersOf(w: Int, h: Int, at: (x: Int, y: Int) -> Int): Crop {
    if (w < 8 || h < 8) return Crop.None
    val ground = at(0, 0)
    fun ch(c: Int, s: Int) = (c shr s) and 0xFF
    val light = ch(ground, 16) >= 200 && ch(ground, 8) >= 200 && ch(ground, 0) >= 200
    val dark = ch(ground, 16) <= 50 && ch(ground, 8) <= 50 && ch(ground, 0) <= 50
    if (!light && !dark) return Crop.None
    fun plain(c: Int) = abs(ch(c, 16) - ch(ground, 16)) <= 28 && abs(ch(c, 8) - ch(ground, 8)) <= 28 && abs(ch(c, 0) - ch(ground, 0)) <= 28
    val sx = maxOf(1, w / 240); val sy = maxOf(1, h / 240)
    fun rowPlain(y: Int, from: Int, to: Int): Boolean { var off = 0; var n = 0; var x = from; while (x < to) { n++; if (!plain(at(x, y))) off++; x += sx }; return off * 100 <= n }
    fun columnPlain(x: Int, from: Int, to: Int): Boolean { var off = 0; var n = 0; var y = from; while (y < to) { n++; if (!plain(at(x, y))) off++; y += sy }; return off * 100 <= n }
    var top = 0; while (top < h && rowPlain(top, 0, w)) top++
    if (top >= h) return Crop.None
    var bottom = h - 1; while (bottom > top && rowPlain(bottom, 0, w)) bottom--
    var left = 0; while (left < w && columnPlain(left, top, bottom + 1)) left++
    var right = w - 1; while (right > left && columnPlain(right, top, bottom + 1)) right--
    // A sliver of margin kept, so the drawing's own edge isn't touched.
    val keepX = w / 200; val keepY = h / 200
    left = maxOf(0, left - keepX); top = maxOf(0, top - keepY); right = minOf(w - 1, right + keepX); bottom = minOf(h - 1, bottom + keepY)
    if ((right - left + 1) * 10 < w * 4 || (bottom - top + 1) * 10 < h * 4) return Crop.None
    val c = Crop(left / w.toFloat(), top / h.toFloat(), (w - 1 - right) / w.toFloat(), (h - 1 - bottom) / h.toFloat())
    return if (maxOf(c.left, c.top, c.right, c.bottom) < .01f) Crop.None else c
}

/** A picture laid out larger than its room by [c] and moved, so its room shows what is inside the margins: clip the room. */
internal fun Modifier.cropped(c: Crop) = layout { m, room ->
    val w = room.maxWidth; val h = room.maxHeight
    val iw = (w / (1f - c.left - c.right)).roundToInt(); val ih = (h / (1f - c.top - c.bottom)).roundToInt()
    val placed = m.measure(Constraints.fixed(iw, ih))
    layout(w, h) { placed.place(-(c.left * iw).roundToInt(), -(c.top * ih).roundToInt()) }
}

/**
 * Pulled on past the end of the pages (or before the first): once far enough and let go, [onPull] with 1 (the next
 * chapter) or -1. A wheel or trackpad, which isn't let go, goes once it is pulled twice as far. [backwards]: a pager
 * laid out from the right, whose next page is to the left.
 */
internal class ChapterPull(private val vertical: Boolean, private val backwards: Boolean, private val room: Float, private val can: (Int) -> Boolean, private val onPull: (Int) -> Unit) : NestedScrollConnection {
    /** How far it is pulled: more than 0 towards the next chapter. */
    var far by mutableFloatStateOf(0f)
    /** A finger or the mouse's button is down. */
    var held = false
    val ready get() = abs(far) >= room
    private fun along(o: Offset) = if (vertical) -o.y else -o.x * (if (backwards) -1 else 1)
    private fun offset(d: Float) = if (vertical) Offset(0f, -d) else Offset(-d * (if (backwards) -1 else 1), 0f)
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        // Going back from a pull: what was pulled is undone first.
        val d = along(available)
        if (far == 0f || d == 0f || (far > 0) == (d > 0) || source != NestedScrollSource.UserInput) return Offset.Zero
        val take = if (abs(d) > abs(far)) -far else d
        far += take
        return offset(take)
    }
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        // A finger's, a wheel's: not what a fling carries on with after it is let go.
        val d = along(available)
        if (d == 0f || source != NestedScrollSource.UserInput || !can(if (d > 0) 1 else -1)) return Offset.Zero
        far += d
        if (!held && abs(far) >= room * 2) { val way = if (far > 0) 1 else -1; far = 0f; onPull(way) }
        return available
    }
    override suspend fun onPreFling(available: Velocity): Velocity {
        val f = far; far = 0f
        if (abs(f) >= room) { onPull(if (f > 0) 1 else -1); return available }
        return Velocity.Zero
    }
}

/** [bordersOf] a picture as it was drawn (Coil's); [Crop.None] where it can't be read. Slow: not on the main thread. */
internal expect fun bordersOfImage(image: coil3.Image): Crop

/** Scrolling by itself, for now: on or off ([on]), where it can be turned on (the reader's panel, not Settings). */
internal class Auto(val on: Boolean, val turn: (Boolean) -> Unit)

/**
 * The manga reader's settings for every title, as lines of a [grouped] list: in the reader's panel, and in Settings,
 * Manga reader. [paged]: null where any way of reading may be the one (Settings), so all are shown. [twoHere]: two
 * pages side by side could be shown now (in Settings, always offered). [auto]: only in the reader.
 */
internal fun LazyListScope.mangaLook(store: Store, nav: Nav, paged: Boolean?, twoHere: Boolean, auto: Auto?, first: Modifier = Modifier) {
    val p = store.prefs; val look = p.reader
    fun set(f: (ReaderLook) -> ReaderLook) = store.setPrefs { it.copy(reader = f(it.reader)) }
    // Each line with its picture on a tile of its colour, as on Settings' first page.
    fun tile(icon: androidx.compose.ui.graphics.vector.ImageVector, hue: Color): @Composable () -> Unit = { SettingIcon(icon, hue) }
    fun LazyListScope.switch(name: String, on: Boolean, note: String? = null, icon: androidx.compose.ui.graphics.vector.ImageVector, hue: Color, f: (ReaderLook) -> ReaderLook) =
        item(name, SettingRow) { Pick(name, on, value = if (on) tr("On") else tr("Off"), note = note, lead = tile(icon, hue)) { set(f) } }
    fun <T> LazyListScope.choice(name: String, all: List<T>, now: T, label: (T) -> String, note: String? = null, about: String? = null, modifier: Modifier = Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector, hue: Color, f: (T) -> Unit) = item(name, SettingRow) {
        ChoiceLine(name, all, now, label, note, about, modifier, { nav.sheet = Sheet(name, about, all.map { x -> label(x) to { f(x) } }, all.indexOf(now).coerceAtLeast(0)) }, f, tile(icon, hue))
    }
    val pages = paged != false
    // In Settings: the pages as they will look, above what makes them so.
    if (auto == null) item("preview") { MangaPreview(look, pages && twoHere && p.twoPages && LocalWide.current, Modifier.padding(top = 6.dp, bottom = 4.dp)) }
    if (auto == null) heading(tr("Pages"))
    // Page fit as a picture of each: the screen, and the page in it.
    if (pages) item("fit", SettingRow) { PictureTiles(tr("Page fit"), PageFit.entries, look.fit, { it.label }, note = tr("Automatic shows a book's page whole in a wide window, and as wide as a phone's screen, scrolling down"), focus = first,
        picture = { x, on -> FitPicture(x, on) }) { x -> set { it.copy(fit = x) } } }
    if (pages) pageTurn(store, look.turn, PageTurn.Slide) { x -> set { it.copy(turn = x) } }
    // Panel by panel: there in a long strip too, saying why nothing comes of it.
    switch(tr("Panel by panel"), look.panels, if (pages) tr("A tap glides to the next panel, close up. A double tap shows the whole page") else tr("Only page by page or right to left, not in a long strip"), Icons.full, Hue.amber) { it.copy(panels = !it.panels) }
    if (pages && look.panels) item("other panels", SettingRow) { PictureTiles(tr("The other panels"), OtherPanels.entries, look.otherPanels, { it.label }, note = tr("A page whose panels can't be told apart is shown whole"),
        lead = tile(Icons.picture, Hue.amber), height = 56.dp, picture = { x, on -> OtherPanelsPicture(x, on) }) { x -> set { it.copy(otherPanels = x) } } }
    // In a wide window, page by page: one page or two side by side. This screen's.
    if (pages && twoHere) item("two", SettingRow) { Pick(tr("Two pages side by side"), p.twoPages, value = if (p.twoPages) tr("On") else tr("Off"), note = tr("In a wide window, as a book lies open"), lead = tile(Icons.book, Hue.violet)) { store.setPrefs { it.copy(twoPages = !it.twoPages) } } }
    if (pages) switch(tr("Crop borders"), look.crop, tr("The plain white or black margins around a scanned page"), Icons.fit, Hue.green) { it.copy(crop = !it.crop) }
    switch(tr("Long strip for long pages"), look.stripWhenLong, tr("When a chapter's pages are a webtoon's tall slices"), Icons.phone, Hue.blue) { it.copy(stripWhenLong = !it.stripWhenLong) }
    // A long strip in a window: how wide its pages are. Its scroll bar is the app's (Appearance, Always show scroll bars).
    if (paged != true && store.platform.hasWindow) {
        choice(tr("Page width"), listOf(0, 600, 700, 800, 900, 1000, 1200, -1), look.width, { if (it == 0) tr("Automatic") else if (it < 0) tr("As wide as the window") else "$it" },
            about = tr("How wide a long strip's pages are. Automatic is narrower than a wide window, as a webtoon's site has it"), icon = Icons.full, hue = Hue.slate) { x -> set { it.copy(width = x) } }
    }
    heading(tr("Look"))
    // Colours as swatches; the filter as a small page through each.
    item("ground", SettingRow) { Swatches(tr("Background"), PageGround.entries, look.ground, { it.label }, { if (it == PageGround.Theme) Ink.base else Color(it.colour) }, lead = tile(Icons.palette, Hue.violet)) { x -> set { it.copy(ground = x) } } }
    item("filter", SettingRow) { PictureTiles(tr("Colour filter"), PageFilter.entries, look.filter, { it.label }, lead = tile(Icons.picture, Hue.teal), height = 48.dp, picture = { x, _ -> FilterPicture(x) }) { x -> set { it.copy(filter = x) } } }
    item("tint", SettingRow) { Swatches(tr("Tint"), PageTint.entries, look.tint, { it.label }, { if (it == PageTint.None) null else Color(it.colour) }, note = tr("A colour over the pages, as a night light"), lead = tile(Icons.sparkle, Hue.amber)) { x -> set { it.copy(tint = x) } } }
    if (look.tint != PageTint.None) item("tint strength", SettingRow) { NumberDial(tr("Tint strength"), look.tintStrength, 10..80, 10) { v -> set { it.copy(tintStrength = v) } } }
    item("light", SettingRow) {
        Dial(tr("Brightness"), listOf(-1) + (1..10).map { it * 10 }, look.light, { if (it < 0) tr("As the system") else "$it%" },
            note = if (store.platform.hasWindow) tr("Darkens the pages; the screen itself is the system's") else null, lead = tile(Icons.fill, Hue.slate)) { v -> set { it.copy(light = v) } }
    }
    // Translated as read: their words read on this device, sent to Google Translate (asked first), lettered over them.
    if (store.platform.readsPictures) {
        heading(tr("Translation"))
        item("translate", SettingRow) { Pick(tr("Translate pages"), p.mangaTranslate, value = if (p.mangaTranslate) tr("On") else tr("Off"), note = tr("Their words, with {1}", translatorName(store)), lead = tile(PlayerIcons.translate, Hue.blue)) { if (p.mangaTranslate) store.setPrefs { it.copy(mangaTranslate = false) } else turnTranslate(store, nav, true) } }
        item("translate into", SettingRow) { Pick(tr("Translate into"), false, value = targetName(p), lead = tile(Icons.globe, Hue.blue)) { chooseTarget(store, nav) } }
        item("translate with", SettingRow) { Pick(tr("Translate with"), false, value = translatorName(store), lead = tile(Icons.sparkle, Hue.blue)) { chooseTranslator(store, nav) } }
        // Read here, or online by Google Lens: more languages (Arabic on Android), the pictures sent.
        if (store.platform.readsOnline) choice(tr("Read the pages"), listOf(false, true), p.pagesOnline, ::pagesReaderName, tr("Google Lens reads more languages, Arabic among them; each page's picture is sent to Google"),
            icon = Icons.picture, hue = Hue.blue) { x -> store.setPrefs { it.copy(pagesOnline = x) } }
    }
    heading(tr("While reading"))
    switch(tr("Page number"), look.pageNumber, tr("At the bottom while the bars are hidden"), Icons.tag, Hue.slate) { it.copy(pageNumber = !it.pageNumber) }
    switch(tr("Time and battery"), look.clock.on, tr("At the bottom while the bars are hidden"), Icons.clock, Hue.slate) { it.copy(clock = it.clock.copy(on = !it.clock.on)) }
    if (look.clock.on) switch(tr("See-through background"), look.clock.clear, tr("The time and battery lie over the page, outlined, rather than in a strip under it"), Icons.fill, Hue.slate) { it.copy(clock = it.clock.copy(clear = !it.clock.clear)) }
    switch(tr("Load the whole chapter at once"), look.loadAll, tr("Every page is fetched as the chapter opens, so none waits as you scroll"), Icons.download, Hue.green) { it.copy(loadAll = !it.loadAll) }
    switch(tr("Go straight on to the next chapter"), look.flow, tr("In a long strip, the next chapter follows the last page, and the one before is above the first"), Icons.next, Hue.blue) { it.copy(flow = !it.flow) }
    switch(tr("Pull to change chapter"), look.pull, tr("Pulled on past the last page, the next chapter opens; before the first, the one before"), Icons.down, Hue.blue) { it.copy(pull = !it.pull) }
    auto?.let { a -> item("auto", SettingRow) { Pick(tr("Scroll by itself"), a.on, value = if (a.on) tr("On") else tr("Off"), note = tr("Until the end of the chapter, or until you turn it off"), lead = tile(Icons.play, Hue.red)) { a.turn(!a.on) } } }
    item("speed", SettingRow) { NumberDial(if (auto == null) tr("Speed of scrolling by itself") else tr("Speed"), look.speed, 1..10, 1, { "$it" }, lead = tile(Icons.speed, Hue.red)) { v -> set { it.copy(speed = v) } } }
    item("tap zones", SettingRow) { PictureTiles(tr("Tap zones"), TapZones.entries, look.tapZones, { it.label }, note = tr("Where a tap goes back or on; in the middle it shows the bars"), lead = tile(Icons.turn, Hue.blue), height = 56.dp, picture = { x, on -> TapZonesPicture(x, on) }) { x -> set { it.copy(tapZones = x) } } }
    if (store.platform.volumeKeys) {
        switch(tr("Volume keys turn pages"), look.volumeKeys, tr("Down for the next page"), Icons.sound, Hue.amber) { it.copy(volumeKeys = !it.volumeKeys) }
        if (look.volumeKeys) switch(tr("The other way round"), look.volumeInverted, tr("Up for the next page"), Icons.turn, Hue.amber) { it.copy(volumeInverted = !it.volumeInverted) }
    }
    switch(tr("Keep the screen on"), look.awake, null, Icons.sparkle, Hue.teal) { it.copy(awake = !it.awake) }
    // A computer's window fills the screen or not, as it does anywhere in the app; a phone hides its bars.
    if (store.platform.hasWindow) { if (auto != null) item("full", SettingRow) { Pick(tr("Full screen"), store.platform.full, value = if (store.platform.full) tr("On") else tr("Off"), lead = tile(Icons.full, Hue.slate)) { store.platform.toggleFull() } } }
    else switch(tr("Full screen"), look.fullScreen, tr("The system's bars are hidden while reading"), Icons.full, Hue.slate) { it.copy(fullScreen = !it.fullScreen) }
}
